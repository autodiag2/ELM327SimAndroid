package com.github.autodiag2.elm327emu.sim.script.replay

import com.github.autodiag2.elm327emu.EmulatorForegroundService
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.sim.EmuInterface
import com.github.autodiag2.elm327emu.sim.script.ScriptController
import com.github.autodiag2.elm327emu.sim.script.ScriptOverlayEmu
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.engine.ScriptEngine
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** An in-process native simulator with no bridge, socket or persistent memory. */
internal class ReplayNativeEmu(private val clock: ReplayClock) : EmuInterface("sim.script.ReplayNative") {
    private var handle = libautodiag.createReplayEmu().also { check(it != 0L) }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private data class Request(
        val bytes: ByteArray,
        val output: (ByteArray) -> Unit,
        val barrier: CompletableDeferred<Unit>? = null
    )
    private val requests = Channel<Request>(Channel.UNLIMITED)
    private val received = LinkedBlockingQueue<ByteArray>()
    private val receiveLock = Any()
    private var remaining = ByteArray(0)
    private var offset = 0
    @Volatile private var failure: Throwable? = null
    private val worker = scope.launch {
        try {
            for (request in requests) {
                clock.awaitPlaying()
                if (request.barrier != null) {
                    request.barrier.complete(Unit)
                    continue
                }
                val response = exchange(request.bytes)
                if (response.isNotEmpty()) request.output(response)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            failure = error
            requests.close(error)
        }
    }

    @Synchronized
    private fun exchange(request: ByteArray): ByteArray {
        check(handle != 0L) { "Replay simulator is closed" }
        return libautodiag.exchangeReplayEmu(handle, request)
            ?: error("The replay simulator could not process the request")
    }

    @Synchronized
    fun state(): String? = if (handle == 0L) null else libautodiag.replayEmuState(handle)

    override fun submit(buffer: ByteArray, size: Int, timeoutMs: Long, onOutput: (ByteArray) -> Unit) {
        require(size in 0..buffer.size)
        if (size == 0) return
        check(requests.trySend(Request(buffer.copyOf(size), onOutput)).isSuccess)
    }

    override fun send(buffer: ByteArray, size: Int, timeoutMs: Long) =
        submit(buffer, size, timeoutMs) { received.offer(it) }

    override fun recv(buffer: ByteArray, timeoutMs: Long): Int = synchronized(receiveLock) {
        if (buffer.isEmpty()) return@synchronized 0
        if (offset >= remaining.size) {
            remaining = received.poll(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
                ?: return@synchronized 0
            offset = 0
        }
        val count = minOf(buffer.size, remaining.size - offset)
        remaining.copyInto(buffer, 0, offset, offset + count)
        offset += count
        count
    }

    suspend fun close() {
        requests.cancel()
        worker.cancelAndJoin()
        scope.cancel()
        synchronized(this) {
            if (handle != 0L) {
                libautodiag.destroyReplayEmu(handle)
                handle = 0L
            }
        }
    }

    suspend fun awaitDrained() {
        val barrier = CompletableDeferred<Unit>()
        requests.send(Request(ByteArray(0), {}, barrier))
        select<Unit> {
            barrier.onAwait { }
            worker.onJoin { throw IllegalStateException("Replay simulator stopped", failure) }
        }
    }
}

/** Owns a private script model and, when enabled, its native overlay. */
internal class ReplaySession private constructor(
    private val controller: ScriptController,
    private val native: ReplayNativeEmu?
) {
    val emu: EmuInterface = if (native != null)
        ScriptOverlayEmu(controller.scriptEngine, native) else controller.scriptEngine

    suspend fun awaitDrained() {
        controller.scriptEngine.awaitInputsDrained()
        native?.awaitDrained()
    }

    suspend fun close() {
        try {
            controller.closeReplay()
        } finally {
            native?.close()
        }
    }

    companion object {
        suspend fun create(
            service: EmulatorForegroundService, script: JSONObject, overlay: Boolean, clock: ReplayClock,
            executionOutput: ScriptEngine.ExecutionOutput,
            onBlockStateChanged: (Int, BlockController.State) -> Unit
        ): ReplaySession {
            val native = if (overlay) ReplayNativeEmu(clock) else null
            val controller = try {
                ScriptController(
                    service,
                    replayStateProvider = {
                        native?.state() ?: JSONObject().put("content", JSONObject()
                            .put("elm327", JSONObject().put("protocol", 6).put("eol", "\r\n"))).toString()
                    },
                    replayClock = clock,
                    replayOutput = executionOutput,
                    replayBlockStateListener = onBlockStateChanged
                )
            } catch (error: Throwable) {
                withContext(NonCancellable) { native?.close() }
                throw error
            }
            try {
                controller.fromJson(script) { throw IllegalArgumentException(it) }
                if (!overlay || controller.scriptEngine.containerGetRootBlocks().isNotEmpty()) {
                    controller.scriptEngine.startAndWait()
                }
                return ReplaySession(controller, native)
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    try {
                        controller.closeReplay()
                    } finally {
                        native?.close()
                    }
                }
                throw error
            }
        }
    }
}
