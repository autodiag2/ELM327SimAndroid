package com.github.autodiag2.elm327emu.com

import android.net.LocalSocket
import android.net.LocalSocketAddress
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.libautodiag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import com.github.autodiag2.elm327emu.sim.EmuInterface
import android.util.Log
import com.github.autodiag2.elm327emu.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.github.autodiag2.elm327emu.sim.EmuManaged
import com.github.autodiag2.elm327emu.EmulatorForegroundService
import com.github.autodiag2.elm327emu.com.ble.DEFAULT_TPMS_ENABLED
/**
 * Driven by the need of hotpluging and unplugging interfaces, this class orchestrates the bridges and the emulator.
 */
class BridgeOrchestrator(
    private val service: EmulatorForegroundService,
    private val basePort: Int = 35000,
    private val clientConnectionListener: ClientConnectionListener? = null
): EmuInterface.Provider, Bridge.Listener {

    private val emuManaged = EmuManaged()
    private var emu: EmuInterface = emuManaged
    protected val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    // BLE peripheral advertising and GATT servers require Android 5.0.
    public val bleBridge: BLEBridge? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
        BLEBridge(emuProvider = this, scope = scope, service = service, listener = this)
    } else null
    private var bleBridgeJob: Job? = null
    public val ntBridge = NetworkBridge(emuProvider = this, scope = scope, service = service, basePort = basePort, listener = this)
    private var ntBridgeJob: Job? = null
    public val btBridge = BluetoothBridge(emuProvider = this, scope = scope, service = service, listener = this)
    private var btBridgeJob: Job? = null
    private val prefs = service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
    private val bridgeSetupMutex = Mutex()

    data class ConnectedClient(
        val clientIdentifier: String,
        val bridge: Bridge,
        val clientName: String? = null
    )

    interface ClientConnectionListener {
        fun onClientConnectUpdate(
            clients: List<ConnectedClient>
        )
    }
    private val connectedClients = mutableListOf<ConnectedClient>()
    @Volatile private var started = false
    private enum class BridgeState { STOPPED, STARTING, RUNNING, FAILED }
    private val stateLock = Any()
    private val bridgeStates = mutableMapOf<Bridge, BridgeState>()

    private fun setBridgeState(bridge: Bridge, state: BridgeState) {
        val changed = synchronized(stateLock) {
            if (bridgeStates[bridge] == state) false else {
                bridgeStates[bridge] = state
                true
            }
        }
        if (changed) service.notifyBridgeStatusChanged()
    }

    fun hasFailed(bridge: Bridge?): Boolean = synchronized(stateLock) {
        bridge != null && bridgeStates[bridge] == BridgeState.FAILED
    }

    override fun onBridgeFailure(bridge: Bridge, reason: String) {
        val changed = synchronized(stateLock) {
            if (!started || bridgeStates[bridge] !in listOf(BridgeState.STARTING, BridgeState.RUNNING)) false
            else {
                bridgeStates[bridge] = BridgeState.FAILED
                true
            }
        }
        if (changed) {
            appendLog(getString(R.string.log_bridge_reason, bridge.javaClass.simpleName, reason), LogLevel.WARNING)
            service.notifyBridgeStatusChanged()
        }
    }

    suspend fun start() {
        service.clearSocketFiles()
        emuStart()

        started = true
        setupBridges(requestBluetoothEnable = true)
        service.notifyBridgeStatusChanged()
    }

    override fun setEmu(emu: EmuInterface) {
        this.emu = emu
    }
    override fun resetEmu() {
        this.emu = emuManaged
    }
    override fun getEmu(): EmuInterface {
        return emu
    }
    override fun onClientConnect(
        clientIdentifier: String,
        bridge: Bridge,
        clientName: String?
    ) {
        connectedClients.removeAll {
            it.clientIdentifier == clientIdentifier
        }

        connectedClients.add(
            ConnectedClient(
                clientIdentifier,
                bridge,
                clientName
            )
        )

        clientConnectionListener?.onClientConnectUpdate(
            connectedClients.toList()
        )
    }

    override fun onClientDisconnect(
        clientIdentifier: String,
        bridge: Bridge
    ) {
        connectedClients.removeAll {
            it.clientIdentifier == clientIdentifier &&
                it.bridge === bridge
        }

        clientConnectionListener?.onClientConnectUpdate(
            connectedClients.toList()
        )
    }

    fun logDebug(message: String) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "com.BridgeOrchestrator",
                message
            )
        }
    }
    fun setupNetworkBridge() {
        scheduleBridgeSetup("com_nt_enabled", ntBridge)
    }
    fun setupBleBridge(requestBluetoothEnable: Boolean = false) {
        val bridge = bleBridge ?: return
        scheduleBridgeSetup("com_ble_elm_enabled", bridge, requestBluetoothEnable)
    }
    fun setupBluetoothBridge(requestBluetoothEnable: Boolean = false) {
        scheduleBridgeSetup("com_bt_enabled", btBridge, requestBluetoothEnable)
    }

    private fun scheduleBridgeSetup(pref: String, bridge: Bridge, requestBluetoothEnable: Boolean = false) {
        if (!started) return
        scope.launch {
            bridgeSetupMutex.withLock {
                setupBridge(pref, bridge, requestBluetoothEnable)
            }
        }
    }

    private suspend fun setupBridge(pref: String, bridge: Bridge, requestBluetoothEnable: Boolean) {
        if (!started) return

        val elmServiceEnabled = prefs.getBoolean("com_ble_elm_enabled", Bridge.DEFAULT_ENABLED)
        val tpmsServiceEnabled = prefs.getBoolean("com_ble_tpms_enabled", DEFAULT_TPMS_ENABLED)
        val enabled: Boolean
        if (bridge === bleBridge) {
            enabled = elmServiceEnabled || tpmsServiceEnabled
        } else {
            enabled = prefs.getBoolean(pref, Bridge.DEFAULT_ENABLED)
        }
        if (enabled && (bridge === bleBridge || bridge === btBridge)) {
            val permissionMissing = BluetoothPermissions.missing(service, advertising = bridge === bleBridge).isNotEmpty()
            val adapterEnabled = if (permissionMissing) false else try {
                service.isBluetoothEnabled()
            } catch (_: SecurityException) {
                false
            }
            if (permissionMissing || !adapterEnabled) {
                stopBridge(bridge)
                setBridgeState(bridge, BridgeState.FAILED)
                appendLog(if (permissionMissing) getString(R.string.log_bridge_permission_required) else getString(R.string.log_bridge_bluetooth_unavailable), LogLevel.WARNING)
                if (!permissionMissing && requestBluetoothEnable && service.hasBluetoothAdapter()) {
                    EmulatorForegroundService.activity?.showBluetoothEnablePopup()
                }
                return
            }
        }
        val job = when (bridge) {
            bleBridge -> bleBridgeJob
            ntBridge -> ntBridgeJob
            btBridge -> btBridgeJob
            else -> null
        }
        val setJob = { local_job: Job? -> 
            when(bridge) {
                bleBridge -> bleBridgeJob = local_job 
                ntBridge -> ntBridgeJob = local_job 
                btBridge -> btBridgeJob = local_job 
            }
        }
        if (enabled) {
            if (job != null || bridge === bleBridge) {
                stopBridge(bridge)
                setJob(null)
            }
            setBridgeState(bridge, BridgeState.STARTING)
            try {
                bridge.start()
            } catch (e: CancellationException) {
                stopBridge(bridge)
                throw e
            } catch (e: Exception) {
                stopBridge(bridge)
                setBridgeState(bridge, BridgeState.FAILED)
                appendLog(getString(R.string.log_bridge_start_failed, bridge.javaClass.simpleName, e.message ?: e.javaClass.simpleName), LogLevel.WARNING)
                return
            }
            if (!started) {
                stopBridge(bridge)
                return
            }
            synchronized(stateLock) {
                if (bridgeStates[bridge] == BridgeState.STARTING) bridgeStates[bridge] = BridgeState.RUNNING
            }
            service.notifyBridgeStatusChanged()

            if (bridge === bleBridge) {
                if ( tpmsServiceEnabled && ! elmServiceEnabled ) {
                    setJob(null)
                    return
                }
            }

            setJob(scope.launch {

                logDebug("Accept job STARTED bridge=${bridge.javaClass.simpleName}")

                try {
                    while (isActive && started) {
                        logDebug(
                            "Before accept bridge=${bridge.javaClass.simpleName} " +
                            "active=$isActive"
                        )

                        if (
                            (bridge === bleBridge || bridge is BluetoothBridge) &&
                            !service.btAdapter.isEnabled
                        ) {
                            logDebug("bluetooth not enabled, abort launch")
                            break
                        }

                        bridge.accept()

                        logDebug(
                            "After accept bridge=${bridge.javaClass.simpleName} " +
                            "active=$isActive " +
                            "cancelled=${coroutineContext.job.isCancelled}"
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onBridgeFailure(bridge, getString(R.string.log_bridge_unexpected_stop, e.message ?: e.javaClass.simpleName))
                }

                logDebug(
                    "Accept job exited bridge=${bridge.javaClass.simpleName} " +
                    "active=$isActive " +
                    "cancelled=${coroutineContext.job.isCancelled}"
                )
            })
        } else {
            stopBridge(bridge)
        }
    }

    /**
     * Refresh interfaces with correct settings (cause a disconnection/reconnection of scantool)
     */
    fun setupBridges(requestBluetoothEnable: Boolean = false) {
        setupNetworkBridge()
        setupBleBridge(requestBluetoothEnable)
        setupBluetoothBridge(requestBluetoothEnable)
    }

    private fun stopBridge(bridge: Bridge) {
        setBridgeState(bridge, BridgeState.STOPPED)
        val job = when (bridge) {
            bleBridge -> bleBridgeJob
            ntBridge -> ntBridgeJob
            btBridge -> btBridgeJob
            else -> null
        }
        job?.cancel()
        when (bridge) {
            bleBridge -> bleBridgeJob = null
            ntBridge -> ntBridgeJob = null
            btBridge -> btBridgeJob = null
        }
        try {
            bridge.stop()
        } catch (e: SecurityException) {
            appendLog(getString(R.string.log_bridge_stop_permission_denied, e.message ?: e.javaClass.simpleName), LogLevel.WARNING)
        }
    }
    fun stopBridges() {
        if (!started) return
        stopAllBridges()
    }

    private fun stopAllBridges() {
        bleBridge?.let(::stopBridge)
        stopBridge(ntBridge)
        stopBridge(btBridge)
    }

    fun stop() {
        started = false
        scope.coroutineContext.cancelChildren()
        stopAllBridges()
        emuStop()
        connectedClients.clear()
        clientConnectionListener?.onClientConnectUpdate(
            connectedClients.toList()
        )
    }

    fun isStarted(): Boolean {
        return started
    }

    protected fun appendLog(text: String, level: LogLevel = LogLevel.DEBUG) {
        service.log.append(text, level)
    }

    protected fun getString(resId: Int, vararg formatArgs: Any?): String {
        return service.getString(resId, *formatArgs.map { it ?: "" }.toTypedArray())
    }

    protected fun emuStart() {
        val filesDirPath = service.filesDir.absolutePath
        if (BuildConfig.DEBUG) {
            libautodiag.setLogLevel("error")
        } else {
            libautodiag.setLogLevel("none")
        }
        val location = libautodiag.launchEmu(filesDirPath)
        appendLog(getString(R.string.log_network_native_sim_location, location),
            LogLevel.DEBUG
        )
        emuManaged.socket = LocalSocket()
        emuManaged.socket?.connect(
            LocalSocketAddress(location, LocalSocketAddress.Namespace.FILESYSTEM)
        )
        appendLog(getString(R.string.log_network_loopback_connected), LogLevel.DEBUG)

        emuManaged.input = emuManaged.socket?.inputStream
        emuManaged.output = emuManaged.socket?.outputStream
    }

    protected fun emuStop() {
        emuManaged.input?.close()
        emuManaged.output?.close()
        emuManaged.socket?.close()
    }

}
