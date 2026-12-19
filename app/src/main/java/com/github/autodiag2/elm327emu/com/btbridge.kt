package com.github.autodiag2.elm327emu.com

import kotlinx.coroutines.*

import java.io.*
import java.util.UUID

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.MainActivity

import kotlinx.coroutines.channels.Channel

import com.github.autodiag2.elm327emu.sim.EmuInterface

import android.util.Log
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.EmulatorForegroundService

class BluetoothBridge(
    emuProvider: EmuInterface.Provider,
    scope: CoroutineScope,
    service: EmulatorForegroundService,
    listener: Bridge.Listener? = null
) : Bridge(
    emuProvider = emuProvider,
    scope = scope,
    service = service,
    LOG_TAG = "BT SPP",
    listener = listener
) {

    private val classicalBtUUID =
        UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    private val acceptedSockets =
        Channel<BluetoothSocket>(Channel.UNLIMITED)

    /*
     * Independent from BridgeOrchestrator.scope.
     *
     * Cancellation of a connection worker cannot cancel the
     * orchestrator accept job.
     */
    private val bluetoothScope =
        CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var secureServer: BluetoothServerSocket? = null
    private var insecureServer: BluetoothServerSocket? = null

    private var secureAcceptJob: Job? = null
    private var insecureAcceptJob: Job? = null

    private var socket: BluetoothSocket? = null
    private var bt_input: InputStream? = null
    private var bt_output: OutputStream? = null

    fun logDebug(message: String) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "com.BluetoothBridge",
                message
            )
        }
    }

    override suspend fun accept() {

        appendLog(
            getString(R.string.log_bt_waiting_for_connection),
            LogLevel.INFO
        )

        var activeConnectionScope: CoroutineScope? = null

        try {
            val acceptedSocket = acceptedSockets.receive()
            socket = acceptedSocket

            var clientIdentifier = ""

            try {
                clientIdentifier = acceptedSocket.remoteDevice.address
                val clientName = try {
                    acceptedSocket.remoteDevice.name?.trim()?.takeIf { it.isNotEmpty() }
                } catch (_: SecurityException) {
                    null
                }

                appendLog(
                    getString(
                        R.string.log_bt_client_connected,
                        clientIdentifier
                    ),
                    LogLevel.INFO
                )

                listener?.onClientConnect(
                    clientIdentifier,
                    this@BluetoothBridge,
                    clientName
                )

                val input = acceptedSocket.inputStream
                val output = acceptedSocket.outputStream

                bt_input = input
                bt_output = output

                val requestQueue = Channel<ByteArray>(Channel.UNLIMITED)
                val responseQueue = Channel<ByteArray>(Channel.UNLIMITED)
                val connectionScope =
                    CoroutineScope(Dispatchers.IO + SupervisorJob())
                activeConnectionScope = connectionScope

                val reader = connectionScope.launch {
                    try {
                        while (isActive) {
                            val bufferBT = ByteArray(1024)
                            val count = input.read(bufferBT)

                            if (count <= 0) {
                                break
                            }

                            requestQueue.send(bufferBT.copyOf(count))
                        }
                    } catch (e: Exception) {
                        if (isActive) {
                            appendLog(
                                getString(
                                    R.string.log_bt_btToLoop_failed,
                                    e.message
                                ),
                                LogLevel.DEBUG
                            )
                        }
                    } finally {
                        requestQueue.close()
                    }
                }

                val worker = connectionScope.launch {
                    try {
                        for (request in requestQueue) {
                            service.onRequestReceived(request, request.size)

                            emuProvider.getEmu().submit(
                                request,
                                request.size,
                                onOutput = { data ->
                                    responseQueue.trySend(data.copyOf())
                                }
                            )
                        }
                    } catch (e: Exception) {
                        appendLog(
                            getString(
                                R.string.log_bt_loopToBt_failed,
                                e.message
                            ),
                            LogLevel.DEBUG
                        )
                    } finally {
                        responseQueue.close()
                    }
                }

                val writer = connectionScope.launch {
                    try {
                        for (response in responseQueue) {
                            output.write(response)
                            output.flush()
                            service.onResponseSent(response, response.size)
                        }
                    } catch (e: Exception) {
                        appendLog(
                            getString(
                                R.string.log_bt_loopToBt_failed,
                                e.message
                            ),
                            LogLevel.DEBUG
                        )
                        try {
                            acceptedSocket.close()
                        } catch (_: Exception) {
                        }
                    }
                }

                reader.join()
                requestQueue.close()
                worker.join()
                responseQueue.close()
                writer.join()
                connectionScope.cancel()

            } finally {
                activeConnectionScope?.cancel()
                activeConnectionScope = null

                listener?.onClientDisconnect(
                    clientIdentifier,
                    this@BluetoothBridge
                )

                try {
                    acceptedSocket.close()
                } catch (_: Exception) {
                }

                bt_input?.close()
                bt_output?.close()

                bt_input = null
                bt_output = null
                socket = null

                appendLog(
                    getString(R.string.log_bt_connection_closed),
                    LogLevel.INFO
                )
            }

        } catch (e: CancellationException) {
            appendLog(
                getString(R.string.log_bt_cancelled),
                LogLevel.DEBUG
            )
            throw e
        } catch (e: Exception) {
            appendLog(
                getString(
                    R.string.log_bt_error,
                    e.message
                ),
                LogLevel.DEBUG
            )
        }
    }

    override suspend fun start() {

        if (!service.btAdapter.isEnabled) {
            throw IllegalStateException("Bluetooth is disabled")
        }

        secureServer =
            service.btAdapter.listenUsingRfcommWithServiceRecord(
                getString(R.string.app_name),
                classicalBtUUID
            )

        insecureServer =
            service.btAdapter.listenUsingInsecureRfcommWithServiceRecord(
                getString(R.string.app_name),
                classicalBtUUID
            )

        /*
         * Independent accept loops.
         *
         * There is no select(), therefore we never need to cancel
         * one accept operation when the other one succeeds.
         */
        secureAcceptJob =
            bluetoothScope.launch {

                try {

                    while (isActive) {

                        val accepted =
                            secureServer?.accept()
                                ?: break

                        acceptedSockets.send(
                            accepted
                        )
                    }

                } catch (e: Exception) {

                    if (isActive) {
                        listener?.onBridgeFailure(this@BluetoothBridge, getString(R.string.log_bt_secure_listener_failed, e.message ?: e.javaClass.simpleName))
                        appendLog(
                            getString(
                                R.string.log_bt_error,
                                e.message
                            ),
                            LogLevel.DEBUG
                        )
                    }
                }
            }

        insecureAcceptJob =
            bluetoothScope.launch {

                try {

                    while (isActive) {

                        val accepted =
                            insecureServer?.accept()
                                ?: break

                        acceptedSockets.send(
                            accepted
                        )
                    }

                } catch (e: Exception) {

                    if (isActive) {
                        listener?.onBridgeFailure(this@BluetoothBridge, getString(R.string.log_bt_insecure_listener_failed, e.message ?: e.javaClass.simpleName))
                        appendLog(
                            getString(
                                R.string.log_bt_error,
                                e.message
                            ),
                            LogLevel.DEBUG
                        )
                    }
                }
            }
    }

    override fun stop() {

        secureAcceptJob?.cancel()
        insecureAcceptJob?.cancel()

        try {

            bt_input?.close()
            bt_input = null

            bt_output?.close()
            bt_output = null

            socket?.close()
            socket = null

            secureServer?.close()
            secureServer = null

            insecureServer?.close()
            insecureServer = null

        } catch (_: Exception) {
        }

        secureAcceptJob?.cancel()
        secureAcceptJob = null

        insecureAcceptJob?.cancel()
        insecureAcceptJob = null

        /*
         * Stop all Bluetooth-specific coroutines.
         *
         * This does NOT cancel BridgeOrchestrator.scope.
         */
        bluetoothScope.coroutineContext.cancelChildren()
    }
}
