package com.github.autodiag2.elm327emu.com

import kotlinx.coroutines.*
import java.io.*
import java.net.Socket
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.R
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import kotlinx.coroutines.channels.Channel
import com.github.autodiag2.elm327emu.sim.EmuInterface
import com.github.autodiag2.elm327emu.EmulatorForegroundService

class NetworkBridge(
    emuProvider: EmuInterface.Provider,
    scope: CoroutineScope,
    service: EmulatorForegroundService,
    private val basePort: Int = 35000,
    listener: Bridge.Listener? = null
): Bridge(emuProvider = emuProvider, scope = scope, service = service, LOG_TAG = "NT", listener = listener) {

    private var serverSocket: ServerSocket? = null
    private var clientSocket: Socket? = null
    private var netInput: InputStream? = null
    private var netOutput: OutputStream? = null

    override suspend fun accept() {
        var clientIdentifier = ""
        var activeConnectionScope: CoroutineScope? = null

        try {
            clientSocket = serverSocket!!.accept()
            val connection = clientSocket!!

            appendLog(
                getString(
                    R.string.log_network_client_connected,
                    connection.inetAddress.hostAddress,
                    connection.port
                ),
                LogLevel.INFO
            )

            clientIdentifier = "${connection.inetAddress.hostAddress}:${connection.port}"
            listener?.onClientConnect(clientIdentifier, this)

            val input = connection.getInputStream()
            val output = connection.getOutputStream()

            netInput = input
            netOutput = output

            val requestQueue = Channel<ByteArray>(Channel.UNLIMITED)
            val responseQueue = Channel<ByteArray>(Channel.UNLIMITED)
            val connectionScope =
                CoroutineScope(Dispatchers.IO + SupervisorJob())
            activeConnectionScope = connectionScope

            val reader = connectionScope.launch {
                try {
                    val buffer = ByteArray(1024)

                    while (isActive) {
                        val count = input.read(buffer)

                        if (count <= 0) {
                            break
                        }

                        requestQueue.send(buffer.copyOf(count))
                    }
                } catch (e: Exception) {
                    if (isActive) {
                        appendLog(
                            getString(
                                R.string.log_network_netToLoop_failed,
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
                            R.string.log_network_loopToNet_failed,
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
                            R.string.log_network_loopToNet_failed,
                            e.message
                        ),
                        LogLevel.DEBUG
                    )
                    try {
                        connection.close()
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

        } catch (e: CancellationException) {
            appendLog(
                getString(R.string.log_network_cancelled),
                LogLevel.DEBUG
            )
            throw e
        } catch (e: Exception) {
            if (clientIdentifier.isEmpty()) throw e
            appendLog(
                getString(R.string.log_network_error, e.message),
                LogLevel.DEBUG
            )
        } finally {
            activeConnectionScope?.cancel()
            activeConnectionScope = null

            listener?.onClientDisconnect(clientIdentifier, this)

            netInput?.close()
            netOutput?.close()
            clientSocket?.close()

            netInput = null
            netOutput = null
            clientSocket = null

            appendLog(
                getString(R.string.log_network_connection_closed),
                LogLevel.INFO
            )
        }
    }

    override suspend fun start() {
        serverSocket = openServer()
        
    }

    override fun stop() {
        try {
            netInput?.close()
            netOutput?.close()
            clientSocket?.close()
            serverSocket?.close()
        } catch (_: Exception) {
        }

        netInput = null
        netOutput = null
        clientSocket = null
        serverSocket = null
    }

    private fun openServer(): ServerSocket {
        var port = basePort
        while (port <= 65535) {
            try {
                return ServerSocket(port).also {
                    appendLog(getString(R.string.log_network_server_listening, port), LogLevel.INFO)
                }
            } catch (e: java.net.BindException) {
                val message = e.message.orEmpty()
                if (!message.contains("EADDRINUSE", ignoreCase = true) &&
                    !message.contains("address already in use", ignoreCase = true)
                ) throw e
                port++
            }
        }
        throw IOException("No available network port starting at $basePort")
    }

}
