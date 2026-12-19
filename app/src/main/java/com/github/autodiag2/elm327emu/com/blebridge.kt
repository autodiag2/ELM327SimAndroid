package com.github.autodiag2.elm327emu.com
import kotlinx.coroutines.*
import java.io.*
import java.util.UUID
import android.content.Context
import android.content.pm.PackageManager
import com.github.autodiag2.elm327emu.R
import android.bluetooth.*
import android.bluetooth.le.*
import android.os.ParcelUuid
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothGatt
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.MainActivity
import java.nio.ByteBuffer
import java.nio.ByteOrder
import android.os.Build
import kotlinx.coroutines.channels.Channel
import kotlin.reflect.typeOf
import androidx.annotation.RequiresApi
import com.github.autodiag2.elm327emu.sim.EmuInterface
import android.util.Log
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.EmulatorForegroundService
import com.github.autodiag2.elm327emu.com.tpms.*
import com.github.autodiag2.elm327emu.com.ble.Elm327Service
import com.github.autodiag2.elm327emu.com.ble.TpmsService
import com.github.autodiag2.elm327emu.com.ble.TpmsSensorAdvertisement

private data class PendingRequest(
    val device: BluetoothDevice,
    val requestId: Int,
    val responseNeeded: Boolean,
    val value: ByteArray
)

@RequiresApi(Build.VERSION_CODES.LOLLIPOP)
class BLEBridge(
    emuProvider: EmuInterface.Provider,
    scope: CoroutineScope,
    service: EmulatorForegroundService,
    listener: Bridge.Listener? = null
) : Bridge(emuProvider = emuProvider, scope = scope, service = service, LOG_TAG = "BLE", listener = listener) {
    private val prefs = service.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
    private val requestQueue = Channel<PendingRequest>(Channel.UNLIMITED)
    private var originalBluetoothAdapterName: String? = null
    private var tpmsBluetoothNameOverrideActive = false

    // Client Characteristic Configuration Descriptor
    private lateinit var gattServer: BluetoothGattServer
    private lateinit var advertiser: BluetoothLeAdvertiser
    private val negotiatedMtu = mutableMapOf<String, Int>()
    private val tpmsIndicationsEnabled = mutableSetOf<String>()
    private var gattReady = false
    private var pendingGattServiceUuid: UUID? = null
    private var gattServiceAddResult: Boolean? = null
    private val elm327Service: Elm327Service = Elm327Service(service, scope)
    private val tpmsService: TpmsService = TpmsService(service, scope, ::onAdvertisingDataChanged)
    @Volatile private var legacyElmCallback: AdvertiseCallback? = null
    @Volatile private var legacyTpmsCallback: AdvertiseCallback? = null
    private val onAdvertisingDataChangedRestartMs = 100L
    private val advertisingSetLock = Any()
    private var advertisingSetGeneration = 0L
    private var elmAdvertisingSet: AdvertisingSet? = null
    private var elmAdvertisingSetCallback: AdvertisingSetCallback? = null
    private val tpmsAdvertisingSets = mutableMapOf<String, AdvertisingSet>()
    private val tpmsAdvertisingSetCallbacks = mutableMapOf<String, AdvertisingSetCallback>()
    private val pendingTpmsAdvertisingData = mutableMapOf<String, AdvertiseData>()

    public fun updateTpmsSensorConfiguration() {
        tpmsService.updateSensorConfiguration()
    }

    @Suppress("DEPRECATION")
    private fun notifyCharacteristicChangedCompat(
        device: BluetoothDevice,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gattServer.notifyCharacteristicChanged(
                device,
                characteristic,
                false,
                value
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            characteristic.value = value
            gattServer.notifyCharacteristicChanged(
                device,
                characteristic,
                false
            )
        }
    }

    companion object {
        fun logDebug(message: String) {
            if (BuildConfig.DEBUG) {
                Log.d(
                    "com.blebridge",
                    message
                )
            }
        }
        val getScanResponseAvailableSpace: Int = com.github.autodiag2.elm327emu.com.ble.BLE_SCAN_RESPONSE_MAX_BYTES
        const val DEFAULT_ENABLED = Bridge.DEFAULT_ENABLED
    }
    data class NotificationPacket(
        val device: BluetoothDevice,
        val data: ByteArray
    )
    private val notificationQueue = Channel<NotificationPacket>(Channel.UNLIMITED)
    private var notificationJob: Job? = null

    public fun updateTmpsSensor(
        signalPath: String,
        value: Double
    ) {
        tpmsService.updateTmpsSensor(signalPath, value)
    }

    @Suppress("DEPRECATION")
    private fun notifyIndicationCompat(
        device: BluetoothDevice,
        characteristic: BluetoothGattCharacteristic,
        value: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gattServer.notifyCharacteristicChanged(
                device,
                characteristic,
                true,
                value
            ) == BluetoothStatusCodes.SUCCESS
        } else {
            characteristic.value = value
            gattServer.notifyCharacteristicChanged(
                device,
                characteristic,
                true
            )
        }
    }

    private fun sendTx(device: BluetoothDevice?, input: Any): Boolean {
        if (device == null) return false
        if (elm327Service.txNotificationsEnabled[device.address] != true) {
            return false
        }
        var bytes: Any
        if ( input is String ) {
            bytes = input.toByteArray(Charsets.US_ASCII)
        } else if ( input is ByteArray ) {
            bytes = input
        } else {
            return false
        }
        val mtu = negotiatedMtu[device.address] ?: 23
        val payloadSize = mtu - 3
        var i = 0
        while (i < bytes.size) {
            val end = minOf(i + payloadSize, bytes.size)
            val result = notificationQueue.trySend(
                NotificationPacket(device, bytes.copyOfRange(i, end))
            )
            if (result.isFailure) {
                appendLog(
                    getString(R.string.log_ble_notification_queue_failed),
                    LogLevel.ERROR
                )
                return false
            }
            i = end
        }
        if (notificationJob?.isActive != true) {
            notificationJob = scope.launch {
                for (notification in notificationQueue) {
                    appendLog(
                        getString(
                            R.string.log_ble_notification_sent,
                            notification.data.size,
                            notification.data.joinToString(" ") { "%02X".format(it) }
                        ),
                        LogLevel.DEBUG
                    )
                    if (!notifyCharacteristicChangedCompat(notification.device, elm327Service.txChar, notification.data)) {
                        appendLog(
                            getString(R.string.log_ble_notification_failed),
                            LogLevel.ERROR
                        )
                    }
                }
            }
        }
        return true
    }

    private val gattCallback = object : BluetoothGattServerCallback() {

        @RequiresApi(Build.VERSION_CODES.O)
        override fun onPhyUpdate(
            device: BluetoothDevice,
            txPhy: Int,
            rxPhy: Int,
            status: Int
        ) {
            appendLog(
                getString(
                    R.string.log_ble_phy_update,
                    phyToString(txPhy),
                    phyToString(rxPhy),
                    status
                ),
                LogLevel.DEBUG
            )
        }

        @RequiresApi(Build.VERSION_CODES.O)
        override fun onPhyRead(
            device: BluetoothDevice,
            txPhy: Int,
            rxPhy: Int,
            status: Int
        ) {
            appendLog(
                getString(
                    R.string.log_ble_phy_read,
                    phyToString(txPhy),
                    phyToString(rxPhy),
                    status
                ),
                LogLevel.DEBUG
            )
        }

        @RequiresApi(Build.VERSION_CODES.O)
        private fun phyToString(phy: Int): String = when (phy) {
            BluetoothDevice.PHY_LE_1M -> "1M"
            BluetoothDevice.PHY_LE_2M -> "2M"
            BluetoothDevice.PHY_LE_CODED -> "CODED"
            else -> phy.toString()
        }

        override fun onMtuChanged(
            device: BluetoothDevice,
            mtu: Int
        ) {
            logDebug("onMtuChanged")
            negotiatedMtu[device.address] = mtu
            appendLog(
                getString(
                    R.string.log_ble_mtu_changed,
                    mtu,
                    mtu - 3
                ),
                LogLevel.DEBUG
            )
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            logDebug("onDescriptorWriteRequest")
            if (responseNeeded) {
                gattServer.sendResponse(
                    device,
                    requestId,
                    BluetoothGatt.GATT_SUCCESS,
                    0,
                    null
                )
            }
            appendLog(
                getString(
                    R.string.log_ble_descriptor_write,
                    descriptor.uuid,
                    value.joinToString(" ") { "%02X".format(it) }
                ),
                LogLevel.DEBUG
            )
            if (descriptor.uuid == elm327Service.cccdUuid) {
                elm327Service.onDescriptorWriteRequest(device, requestId, descriptor, preparedWrite, responseNeeded, offset, value)
            }
            if (descriptor.uuid == TeslaTpmsEncoder.CCCD_UUID) {
                if (value.size >= 2 && (value[0].toInt() and 0x02) != 0) {
                    tpmsIndicationsEnabled.add(device.address)
                } else {
                    tpmsIndicationsEnabled.remove(device.address)
                }
            }
        }

        override fun onConnectionStateChange(
            device: BluetoothDevice,
            status: Int,
            newState: Int
        ) {
            val statusString =
                when (status) {
                    BluetoothGatt.GATT_SUCCESS ->
                        "GATT_SUCCESS"
                    8 ->
                        "GATT_CONN_TIMEOUT"
                    19 ->
                        "GATT_CONN_TERMINATE_PEER_USER"
                    22 ->
                        "GATT_CONN_TERMINATE_LOCAL_HOST"
                    34 ->
                        "GATT_LMP_TIMEOUT"
                    62 ->
                        "GATT_CONN_FAIL_ESTABLISH"
                    133 ->
                        "GATT_ERROR"
                    else ->
                        "UNKNOWN"
                }
            val addr = device.address ?: getString(R.string.log_ble_unknown_device_address)
            when(newState) {
                BluetoothProfile.STATE_CONNECTED     -> {
                    val clientName = try {
                        device.name?.trim()?.takeIf { it.isNotEmpty() }
                    } catch (_: SecurityException) {
                        null
                    }
                    listener?.onClientConnect("${addr}", this@BLEBridge, clientName)
                    appendLog(getString(R.string.log_ble_connected, addr, status, statusString), LogLevel.INFO)
                }
                BluetoothProfile.STATE_DISCONNECTED  -> {
                    negotiatedMtu.remove(addr)
                    elm327Service.txNotificationsEnabled.remove(addr)
                    tpmsIndicationsEnabled.remove(addr)
                    appendLog(getString(R.string.log_ble_disconnected, addr, status, statusString), LogLevel.INFO)
                    listener?.onClientDisconnect("${addr}", this@BLEBridge)
                }
                BluetoothProfile.STATE_CONNECTING    -> appendLog(getString(R.string.log_ble_connecting, addr, status, statusString), LogLevel.DEBUG)
                BluetoothProfile.STATE_DISCONNECTING -> appendLog(getString(R.string.log_ble_disconnecting, addr, status, statusString), LogLevel.DEBUG)
            }
        }

        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            logDebug("onServiceAdded : $status : ${service.uuid}")
            if (service.uuid == pendingGattServiceUuid) {
                gattServiceAddResult = status == BluetoothGatt.GATT_SUCCESS
                gattReady = true
            }
            if (status == BluetoothGatt.GATT_SUCCESS) {
                appendLog(getString(R.string.log_ble_gatt_service_added), LogLevel.DEBUG)
            } else {
                appendLog(getString(R.string.log_ble_gatt_service_add_failed, status), LogLevel.ERROR)
            }
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray
        ) {
            logDebug("onCharacteristicWriteRequest")
            val tpmsResponse = tpmsService.handleGattWrite(characteristic.uuid, value)
            if (tpmsResponse != null) {
                if (responseNeeded) {
                    gattServer.sendResponse(
                        device,
                        requestId,
                        BluetoothGatt.GATT_SUCCESS,
                        0,
                        null
                    )
                }
                val indication = tpmsService.getIndicationCharacteristic(characteristic.uuid)
                if (indication != null && device.address in tpmsIndicationsEnabled) {
                    notifyIndicationCompat(device, indication, tpmsResponse)
                }
                appendLog(
                    getString(R.string.log_ble_tpms_data_requested, value.size),
                    LogLevel.DEBUG
                )
                return
            }
            if (characteristic.uuid != elm327Service.ELM_RX_UUID) {
                if (responseNeeded) {
                    gattServer.sendResponse(
                        device,
                        requestId,
                        BluetoothGatt.GATT_SUCCESS,
                        0,
                        null
                    )
                }
                return
            }
            service.onRequestReceived(value, value.size)
            appendLog(
                getString(R.string.log_ble_request_queued, value.size),
                LogLevel.DEBUG
            )
            requestQueue.trySend(
                PendingRequest(
                    device,
                    requestId,
                    responseNeeded,
                    value.copyOf()
                )
            )
        }
    }

    private fun dumpAdvertiseData(
        name: String?,
        serviceUuid: UUID?,
        includeFlags: Boolean = true
    ) {
        val bytes = ByteArrayOutputStream()
        if (includeFlags) {
            bytes.write(byteArrayOf(
                0x02,
                0x01,
                0x06
            ))
        }
        if (name != null) {
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            bytes.write(nameBytes.size + 1)
            bytes.write(0x09)
            bytes.write(nameBytes)
        }
        if (serviceUuid != null) {
            val uuidBytes = ByteBuffer
                .allocate(16)
                .order(ByteOrder.LITTLE_ENDIAN)
                .putLong(serviceUuid.leastSignificantBits)
                .putLong(serviceUuid.mostSignificantBits)
                .array()
            bytes.write(17)
            bytes.write(0x07)
            bytes.write(uuidBytes)
        }
        val payload = bytes.toByteArray()
        appendLog(getString(R.string.log_ble_advertising_data, payload.size), LogLevel.DEBUG)
        appendLog(payload.joinToString(" ") { "%02X".format(it) }, LogLevel.DEBUG)
    }

    private fun currentTimeMs(): Long {
        return System.currentTimeMillis()
    }

    private suspend fun addGattService(gattService: BluetoothGattService): Boolean {
        pendingGattServiceUuid = gattService.uuid
        gattReady = false
        gattServiceAddResult = null
        if (!gattServer.addService(gattService)) {
            pendingGattServiceUuid = null
            appendLog(
                getString(R.string.log_ble_gatt_add_service_failed, gattService.uuid),
                LogLevel.ERROR
            )
            return false
        }
        return try {
            withTimeout(5000L) {
                while (!gattReady) delay(10L)
            }
            gattServiceAddResult == true
        } catch (_: TimeoutCancellationException) {
            appendLog(
                getString(R.string.log_ble_gatt_service_add_timeout, gattService.uuid),
                LogLevel.ERROR
            )
            false
        } finally {
            pendingGattServiceUuid = null
            gattReady = false
        }
    }

    private fun updateBluetoothAdapterNameForTpms(sensors: List<TpmsSensorAdvertisement>) {
        val requiredName = sensors.firstNotNullOfOrNull { it.advertisedLocalName } ?: run {
            restoreBluetoothAdapterName()
            return
        }

        try {
            if (!tpmsBluetoothNameOverrideActive) {
                originalBluetoothAdapterName = service.btAdapter.name
                tpmsBluetoothNameOverrideActive = true
            }
            if (service.btAdapter.name != requiredName && !service.btAdapter.setName(requiredName)) {
                appendLog(
                    getString(R.string.log_ble_set_name_failed, requiredName),
                    LogLevel.ERROR
                )
            }
        } catch (e: Exception) {
            appendLog(
                getString(R.string.log_ble_configure_name_failed, e.message ?: e.javaClass.simpleName),
                LogLevel.ERROR
            )
        }
    }

    private fun restoreBluetoothAdapterName() {
        if (!tpmsBluetoothNameOverrideActive) return
        val name = prefs.getString("com_bt_name", null)
            ?.takeIf { it.isNotBlank() }
            ?: originalBluetoothAdapterName
        try {
            if (name != null && service.btAdapter.isEnabled && service.btAdapter.name != name) {
                if (!service.btAdapter.setName(name)) {
                    appendLog(
                        getString(R.string.log_ble_restore_name_failed, name),
                        LogLevel.WARNING
                    )
                }
            }
        } catch (e: Exception) {
            appendLog(
                getString(R.string.log_ble_restore_name_error, e.message ?: e.javaClass.simpleName),
                LogLevel.WARNING
            )
        } finally {
            originalBluetoothAdapterName = null
            tpmsBluetoothNameOverrideActive = false
        }
    }

    fun isElmEnabled(): Boolean {
        return prefs.getBoolean("com_ble_elm_enabled", DEFAULT_ENABLED)
    }
    override suspend fun start() {
        val elmEnabled = isElmEnabled()
        if (!service.btAdapter.isEnabled) {
            throw IllegalStateException("Bluetooth is disabled")
        }
        if ( elmEnabled ) {
            if ( ! elm327Service.prepareStart() ) {
                throw IllegalStateException("Invalid ELM327 BLE configuration")
            }
        }
        if ( tpmsService.enabled ) {
            if ( ! tpmsService.prepareStart() ) {
                throw IllegalStateException("Invalid TPMS BLE configuration")
            }
        }
        withContext(Dispatchers.IO) {
            advertiser = service.btAdapter.bluetoothLeAdvertiser ?: run {
                appendLog(getString(R.string.log_ble_advertiser_null), LogLevel.DEBUG)
                appendLog(getString(R.string.log_ble_peripherical_mode_error), LogLevel.ERROR)
                throw IllegalStateException("BLE advertising is unavailable")
            }

            val btManager = service.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            gattServer = btManager.openGattServer(service, gattCallback)
                ?: throw IllegalStateException("Unable to open the BLE GATT server")
            if ( elmEnabled ) {
                val elmService = elm327Service.start()
                appendLog(getString(R.string.log_ble_service_adding), LogLevel.DEBUG)
                logDebug("XXX: Add service elm")
                if (elmService == null || !addGattService(elmService)) {
                    logDebug("elm service null or failed to add elm service")
                    throw IllegalStateException("Unable to add the ELM327 GATT service")
                }
            }
            if (tpmsService.enabled) {
                val gattService = tpmsService.start()

                if (gattService != null && !addGattService(gattService)) {
                    appendLog(
                        getString(R.string.log_ble_tpms_gatt_service_add_failed),
                        LogLevel.ERROR
                    )
                    throw IllegalStateException("Unable to add the TPMS GATT service")
                }

                tpmsService.additionalGattServices.forEach { additionalService ->
                    if (!addGattService(additionalService)) {
                        appendLog(
                            getString(
                                R.string.log_ble_tpms_additional_gatt_service_add_failed,
                                additionalService.uuid
                            ),
                            LogLevel.ERROR
                        )
                        throw IllegalStateException("Unable to add an additional TPMS GATT service")
                    }
                }
            }
            appendLog(getString(R.string.log_ble_advertising_starting), LogLevel.DEBUG)
            val tpmsSensors = tpmsService.getSensors()
            if (tpmsService.enabled && tpmsSensors.isEmpty()) {
                throw IllegalStateException("No TPMS BLE sensors could be started")
            }
            val firstTpmsFrame = tpmsSensors.firstOrNull()
            updateBluetoothAdapterNameForTpms(tpmsSensors)
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                service.btAdapter.isMultipleAdvertisementSupported
            ) {
                startIndependentAdvertisingSets(elmEnabled, tpmsSensors)
            } else {
                appendLog(
                    getString(R.string.log_ble_independent_sets_unsupported),
                    LogLevel.WARNING
                )
                onAdvertisingDataChanged(firstTpmsFrame)
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun startIndependentAdvertisingSets(
        elmEnabled: Boolean,
        tpmsSensors: List<TpmsSensorAdvertisement>
    ) {
        stopIndependentAdvertisingSets()
        if (
            tpmsSensors.isNotEmpty() &&
            service.checkSelfPermission("android.permission.BLUETOOTH_PRIVILEGED") !=
            PackageManager.PERMISSION_GRANTED
        ) {
            appendLog(
                getString(R.string.log_ble_unique_address_unsupported),
                LogLevel.WARNING
            )
        }
        val generation = synchronized(advertisingSetLock) {
            advertisingSetGeneration += 1
            advertisingSetGeneration
        }

        if (elmEnabled) {
            val advertiseData = AdvertiseData.Builder()
                .addServiceUuid(ParcelUuid(elm327Service.ELM_SERVICE_UUID))
                .build()
            val scanResponse = AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .build()
            startIndependentAdvertisingSet(
                generation,
                null,
                true,
                true,
                advertiseData,
                scanResponse
            )
        }

        if (tpmsService.enabled) {
            tpmsSensors.forEach { sensor ->
                val scanResponse = AdvertiseData.Builder().apply {
                    if (sensor.advertisedLocalName != null) {
                        setIncludeDeviceName(true)
                    }
                }.build()
                startIndependentAdvertisingSet(
                    generation,
                    sensor.position,
                    tpmsService.connectable,
                    tpmsService.connectable || sensor.advertisedLocalName != null,
                    sensor.toAdvertiseData(),
                    scanResponse
                )
            }
        }

        appendLog(
            getString(R.string.log_ble_independent_sets_starting, elmEnabled, tpmsSensors.size),
            LogLevel.INFO
        )
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun startIndependentAdvertisingSet(
        generation: Long,
        position: String?,
        connectable: Boolean,
        scannable: Boolean,
        advertiseData: AdvertiseData,
        scanResponse: AdvertiseData
    ) {
        val label = position ?: "ELM327"
        // Android controls advertiser addresses. The privileged system API can request a private
        // address per TPMS set; ordinary app installs must rely on the device privacy policy.
        // Legacy PDUs preserve compatibility with existing ELM327 and TPMS scanners.
        val parametersBuilder = AdvertisingSetParameters.Builder()
            .setLegacyMode(true)
            .setConnectable(connectable)
            .setScannable(scannable)
            .setInterval(AdvertisingSetParameters.INTERVAL_LOW)
            .setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH)

        if (position != null) {
            requestNonResolvableAddress(parametersBuilder, label)
        }

        val parameters = parametersBuilder.build()

        val callback = object : AdvertisingSetCallback() {
            override fun onAdvertisingSetStarted(
                advertisingSet: AdvertisingSet?,
                txPower: Int,
                status: Int
            ) {
                if (status != AdvertisingSetCallback.ADVERTISE_SUCCESS || advertisingSet == null) {
                    val current = synchronized(advertisingSetLock) {
                        if (generation == advertisingSetGeneration) {
                            if (position == null) {
                                elmAdvertisingSetCallback = null
                            } else {
                                tpmsAdvertisingSetCallbacks.remove(position)
                            }
                            true
                        } else false
                    }
                    if (current) listener?.onBridgeFailure(this@BLEBridge, getString(R.string.log_ble_set_failed, label, status))
                    appendLog(
                        getString(R.string.log_ble_set_failed, label, status),
                        LogLevel.ERROR
                    )
                    return
                }

                var pendingData: AdvertiseData? = null
                val accepted = synchronized(advertisingSetLock) {
                    if (generation != advertisingSetGeneration) {
                        false
                    } else {
                        if (position == null) {
                            elmAdvertisingSet = advertisingSet
                        } else {
                            tpmsAdvertisingSets[position] = advertisingSet
                            pendingData = pendingTpmsAdvertisingData.remove(position)
                        }
                        true
                    }
                }

                if (!accepted) {
                    try {
                        advertiser.stopAdvertisingSet(this)
                    } catch (e: Exception) {
                        logDebug("Unable to stop stale advertising set '$label': ${e.message}")
                    }
                    return
                }

                pendingData?.let { data ->
                    try {
                        advertisingSet.setAdvertisingData(data)
                    } catch (e: Exception) {
                        appendLog(
                            getString(R.string.log_ble_pending_advertisement_failed, label, e.message ?: e.javaClass.simpleName),
                            LogLevel.ERROR
                        )
                    }
                }
                appendLog(
                    getString(R.string.log_ble_set_started, label, txPower),
                    LogLevel.DEBUG
                )
            }

            override fun onAdvertisingDataSet(
                advertisingSet: AdvertisingSet,
                status: Int
            ) {
                if (status != AdvertisingSetCallback.ADVERTISE_SUCCESS) {
                    appendLog(
                        getString(R.string.log_ble_update_data_failed, label, status),
                        LogLevel.ERROR
                    )
                }
            }
        }

        synchronized(advertisingSetLock) {
            if (generation != advertisingSetGeneration) return
            if (position == null) {
                elmAdvertisingSetCallback = callback
            } else {
                tpmsAdvertisingSetCallbacks[position] = callback
            }
        }

        try {
            advertiser.startAdvertisingSet(
                parameters,
                advertiseData,
                scanResponse,
                null,
                null,
                callback
            )
        } catch (e: Exception) {
            synchronized(advertisingSetLock) {
                if (generation == advertisingSetGeneration) {
                    if (position == null) {
                        elmAdvertisingSetCallback = null
                    } else {
                        tpmsAdvertisingSetCallbacks.remove(position)
                    }
                }
            }
            appendLog(
                getString(R.string.log_ble_start_set_failed, label, e.message ?: e.javaClass.simpleName),
                LogLevel.ERROR
            )
            listener?.onBridgeFailure(this, getString(R.string.log_ble_start_set_failed, label, e.message ?: e.javaClass.simpleName))
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun requestNonResolvableAddress(
        parametersBuilder: AdvertisingSetParameters.Builder,
        label: String
    ): Boolean {
        if (
            service.checkSelfPermission("android.permission.BLUETOOTH_PRIVILEGED") !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }

        return try {
            val setter = parametersBuilder.javaClass.getMethod(
                "setOwnAddressType",
                Int::class.javaPrimitiveType!!
            )
            try {
                setter.invoke(parametersBuilder, 2)
            } catch (_: Exception) {
                setter.invoke(parametersBuilder, 1)
                appendLog(
                    getString(R.string.log_ble_private_address_fallback, label),
                    LogLevel.WARNING
                )
            }
            true
        } catch (e: Exception) {
            appendLog(
                getString(R.string.log_ble_private_address_failed, label, e.message ?: e.javaClass.simpleName),
                LogLevel.WARNING
            )
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun updateTpmsAdvertisingSet(sensor: TpmsSensorAdvertisement) {
        val data = sensor.toAdvertiseData()
        val advertisingSet = synchronized(advertisingSetLock) {
            val current = tpmsAdvertisingSets[sensor.position]
            if (current == null) {
                pendingTpmsAdvertisingData[sensor.position] = data
            }
            current
        }

        if (advertisingSet != null) {
            try {
                advertisingSet.setAdvertisingData(data)
            } catch (e: Exception) {
                appendLog(
                    getString(R.string.log_ble_tpms_update_failed, sensor.position, e.message ?: e.javaClass.simpleName),
                    LogLevel.ERROR
                )
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.O)
    private fun stopIndependentAdvertisingSets() {
        val callbacks = synchronized(advertisingSetLock) {
            advertisingSetGeneration += 1
            val active = buildList<AdvertisingSetCallback> {
                elmAdvertisingSetCallback?.let { add(it) }
                addAll(tpmsAdvertisingSetCallbacks.values)
            }
            elmAdvertisingSet = null
            elmAdvertisingSetCallback = null
            tpmsAdvertisingSets.clear()
            tpmsAdvertisingSetCallbacks.clear()
            pendingTpmsAdvertisingData.clear()
            active
        }

        callbacks.forEach { callback ->
            try {
                advertiser.stopAdvertisingSet(callback)
            } catch (e: Exception) {
                logDebug("Unable to stop advertising set: ${e.message}")
            }
        }
    }

    private fun stopLegacyAdvertising(elm: Boolean) {
        val callback = if (elm) legacyElmCallback else legacyTpmsCallback
        if (elm) legacyElmCallback = null else legacyTpmsCallback = null
        if (callback != null && this::advertiser.isInitialized) advertiser.stopAdvertising(callback)
    }

    private fun startLegacyAdvertising(
        settings: AdvertiseSettings,
        data: AdvertiseData,
        response: AdvertiseData,
        elm: Boolean
    ) {
        val delegate = if (elm) elm327Service.advertiseCallback else tpmsService.advertiseCallback
        val callback = object : AdvertiseCallback() {
            private fun isCurrent() = (if (elm) legacyElmCallback else legacyTpmsCallback) === this
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                if (isCurrent()) delegate.onStartSuccess(settingsInEffect)
            }
            override fun onStartFailure(errorCode: Int) {
                if (isCurrent()) {
                    delegate.onStartFailure(errorCode)
                    listener?.onBridgeFailure(this@BLEBridge, getString(R.string.log_ble_advertising_failed_code, errorCode))
                }
            }
        }
        if (elm) legacyElmCallback = callback else legacyTpmsCallback = callback
        try {
            advertiser.startAdvertising(settings, data, response, callback)
        } catch (e: Exception) {
            listener?.onBridgeFailure(this, getString(R.string.log_ble_advertising_start_failed, e.message ?: e.javaClass.simpleName))
            throw e
        }
    }

    suspend fun onAdvertisingDataChanged(tpmsSensor: TpmsSensorAdvertisement?) {
        logDebug("advertising data changed")
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            service.btAdapter.isMultipleAdvertisementSupported
        ) {
            if (tpmsSensor != null) {
                updateTpmsAdvertisingSet(tpmsSensor)
            }
            return
        }
        val elmEnabled = isElmEnabled()
        val settings = if (tpmsService.connectable) tpmsService.getSettings() else elm327Service.getSettings()
        val tpmsSettings = tpmsService.getSettings()
        if ( service.btAdapter.isMultipleAdvertisementSupported ) {
            stopLegacyAdvertising(elm = true)
            if ( elmEnabled ) {
                val advData =
                    AdvertiseData.Builder()
                        .addServiceUuid(ParcelUuid(elm327Service.ELM_SERVICE_UUID))
                        .build()
                val scanResp = 
                    AdvertiseData.Builder()
                        .setIncludeDeviceName(true)
                        .build()
                delay(onAdvertisingDataChangedRestartMs)
                startLegacyAdvertising(settings, advData, scanResp, elm = true)
            }
            stopLegacyAdvertising(elm = false)
            if ( tpmsService.enabled && tpmsSensor != null ) {
                delay(onAdvertisingDataChangedRestartMs)
                startLegacyAdvertising(
                    tpmsSettings, 
                    tpmsSensor.toAdvertiseData(),
                    AdvertiseData.Builder().build(), 
                    elm = false
                )
            }
        } else {
            stopLegacyAdvertising(elm = true)
            val builder = AdvertiseData.Builder()
            if ( elmEnabled ) {
                builder.addServiceUuid(ParcelUuid(elm327Service.ELM_SERVICE_UUID))
            } else {
                if (tpmsSensor != null) {
                    tpmsSensor.addTo(builder)
                    if (tpmsSensor.advertisedLocalName != null) {
                        builder.setIncludeDeviceName(true)
                    }
                }
            }
            val advData = builder.build()
            val scanRespBuilder = if (tpmsService.enabled && tpmsSensor != null) {
                AdvertiseData.Builder()
            } else {
                AdvertiseData.Builder()
                    .setIncludeDeviceName(true)
            }
            if (tpmsService.enabled && tpmsSensor != null) {
                tpmsSensor.addTo(scanRespBuilder)
                if (tpmsSensor.advertisedLocalName != null) {
                    scanRespBuilder.setIncludeDeviceName(true)
                }
            }
            if ( elmEnabled || tpmsService.enabled ) {
                delay(onAdvertisingDataChangedRestartMs)
                startLegacyAdvertising(settings, advData, scanRespBuilder.build(), elm = true)
            }
        }
    }

    override suspend fun accept() {
        val request = requestQueue.receive()

        try {
            appendLog(
                getString(
                    R.string.log_ble_request_processing,
                    request.value.size
                ),
                LogLevel.DEBUG
            )

            if (request.responseNeeded) {
                gattServer.sendResponse(
                    request.device,
                    request.requestId,
                    BluetoothGatt.GATT_SUCCESS,
                    0,
                    null
                )
            }

            emuProvider.getEmu().submit(
                request.value,
                request.value.size,
                onOutput = { data ->
                    if (sendTx(request.device, data)) {
                        service.onResponseSent(data, data.size)
                    } else {
                        service.log.append(
                            getString(R.string.log_ble_failed_to_send_2)
                        )
                    }
                }
            )
        } catch (e: Exception) {
            appendLog(
                getString(
                    R.string.log_ble_loopback_failed,
                    e.message
                ),
                LogLevel.DEBUG
            )
        }
    }

    override fun stop() {
        elm327Service.stop()
        tpmsService.stop()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && this::advertiser.isInitialized) {
            stopIndependentAdvertisingSets()
        }
        try {
            stopLegacyAdvertising(elm = false)
        } catch (e: Exception) {
            logDebug("Unable to stop TPMS advertising: ${e.message}")
        }
        try {
            stopLegacyAdvertising(elm = true)
        } catch (e: Exception) {
            appendLog(getString(R.string.log_ble_stop_advertising_failed, e.message),
                LogLevel.DEBUG
            )
        }
        try {
            gattServer.clearServices()
            gattServer.close()
        } catch (e: Exception) {
            appendLog(getString(R.string.log_ble_gatt_server_close_failed, e.message),
                LogLevel.DEBUG
            )
        }
        restoreBluetoothAdapterName()
        clearNotificationQueue()
        notificationJob?.cancel()
        notificationJob = null
        gattReady = false
        negotiatedMtu.clear()
        tpmsIndicationsEnabled.clear()
        logDebug("BLE bridge stop end")
    }

    private fun clearNotificationQueue() {
        while (notificationQueue.tryReceive().isSuccess) {
        }
    }
}
