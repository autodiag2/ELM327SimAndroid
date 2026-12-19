package com.github.autodiag2.elm327emu.sim.serial.engine

import android.util.Log
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.EmuInterface
import com.github.autodiag2.elm327emu.sim.serial.ScriptController.*
import com.github.autodiag2.elm327emu.sim.serial.block.BlockController
import com.github.autodiag2.elm327emu.sim.serial.block.DelayBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.TimedBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.JoinBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableControllerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableDrive
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableDrivePreview
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableWriteBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.AndBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.GateBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.NotBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.OrBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.XorBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.evaluateVariableDrivePreviews
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressParser
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressValidationIssue
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuRequestAddressContext
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuRequestAddressing
import com.github.autodiag2.elm327emu.sim.serial.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.ClientConnectedBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.ClientDisconnectedBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.ReceiveBlockBaseController
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.VehicleCommandQueryParser
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.VehicleCommandReceiveTrigger
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.CustomSignalBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SendBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalMergeException
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalMergeIssue
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalMultiplexerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalSendBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.VehicleCommandPayload
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.VehicleCommandResponseFramer
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.VehicleCommandSendBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.evaluateSignalValueExpression
import com.github.autodiag2.elm327emu.sim.serial.link.LinkController
import com.github.autodiag2.elm327emu.sim.serial.replay.ReplayClock
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select
import org.json.JSONArray
import org.json.JSONObject

internal const val MAX_BLOCK_EXECUTIONS_PER_SECOND = 500

class ScriptEngine(
    private val controller: Host,
    private val listener: Listener? = null,
    LOG_TAG: String = "sim.serial.ScriptEngine",
    private val maxBlockExecutionsPerSecond: Int = MAX_BLOCK_EXECUTIONS_PER_SECOND,
    private val simulatorStateProvider: () -> String? = { libautodiag.simToJson() },
    private val replayClock: ReplayClock? = null,
    private val executionOutput: ExecutionOutput = controller
) : EmuInterface(LOG_TAG = LOG_TAG), EmuInterface.Provider {

    private fun executionTimeNanos() = replayClock?.positionNanos() ?: System.nanoTime()

    /** Replay has its own script model but reports messages to the visible editor. */
    interface ExecutionOutput {
        fun onExecutionStarted() {}
        fun onExecutionLog(text: String, level: LogLevel = LogLevel.INFO)
        fun onExecutionStatus(title: String, message: String, details: String?, level: LogLevel) {
            onExecutionLog(message, level)
        }
    }

    interface Host : ExecutionOutput {
        val blocks: MutableList<BlockController>
        val links: MutableList<LinkController>

        fun getString(resId: Int, vararg formatArgs: Any?): String
        fun getEol(): String
        fun appendLog(text: String, level: LogLevel = LogLevel.DEBUG)
        fun appendLogUnfiltered(text: String, level: LogLevel = LogLevel.DEBUG) {
            appendLog(text, level)
        }
        fun resetBlockStates()
        fun showNoExecutionEntryError()
        fun onPathRouterTargetsChanged() {}
    }

    internal data class RouterPathEdge(val routerId: Int, val targetId: Int)
    internal data class RouteAncestry(
        val edges: Set<RouterPathEdge>,
        val visitedBlockIds: Set<Int>
    )

    enum class State {
        READY,
        WAIT,
        FINISHED
    }

    internal data class Path(
        val id: Int,
        var origin: BlockController,
        var block: BlockController,
        var state: State = State.READY,
        val receiveGeneration: Long = 0L,
        var waitGeneration: Long = 0L,
        var wakeTime: Long = 0L,
        var outputHandler: ((ByteArray) -> Unit)? = null,
        var requestAddressContext: EcuRequestAddressContext? = null,
        var waitingForEcuProtocol: Boolean = false,
        var vehicleCommandRequests: List<String>? = null,
        var waitTimeoutMs: Int? = null,
        var waitHasIncomingLink: Boolean? = null,
        var routeAncestries: MutableSet<RouteAncestry> = mutableSetOf(RouteAncestry(emptySet(), emptySet()))
    )

    private data class RouterExecutionContext(
        val origin: BlockController,
        val routeAncestries: Set<RouteAncestry>,
        val outputHandler: ((ByteArray) -> Unit)?,
        val requestAddressContext: EcuRequestAddressContext?,
        val vehicleCommandRequests: List<String>?,
        val receiveGeneration: Long
    )

    private data class VehicleCommandReceiveMatch(
        val triggers: List<Pair<Int, VehicleCommandReceiveTrigger>>,
        val requests: List<String>
    )

    private sealed class Event {
        data class Start(
            val receiveGeneration: Long,
            val completion: CompletableDeferred<Boolean>? = null
        ) : Event()
        data class Stop(
            val executionGeneration: Long? = null,
            val receiveGeneration: Long? = null
        ) : Event()
        data class StopAndWait(
            val completion: CompletableDeferred<Unit>,
            val receiveGeneration: Long
        ) : Event()
        data class ModelChanged(val receiveGeneration: Long) : Event()
        data class TogglePathRouterTarget(val routerId: Int, val targetId: Int) : Event()
        data class Receive(
            val bytes: ByteArray,
            val onOutput: ((ByteArray) -> Unit)?,
            val executionGeneration: Long,
            val receiveGeneration: Long
        ) : Event()
        data class InputBarrier(val completion: CompletableDeferred<Unit>) : Event()
        data class Timeout(
            val pathId: Int,
            val blockId: Int,
            val waitGeneration: Long,
            val receiveGeneration: Long
        ) : Event()
        data class Tick(
            val executionGeneration: Long,
            val receiveGeneration: Long
        ) : Event()
        data class ClientConnection(
            val event: ClientEvent,
            val executionGeneration: Long,
            val receiveGeneration: Long
        ) : Event()
    }

    interface Listener {
        fun onBlockStateChanged(
            block: BlockController,
            state: BlockController.State
        )
        fun onRunStateChanged(newState: Boolean)
        fun onExecutionFailure(block: BlockController) {}
    }

    private val scope =
        CoroutineScope(
            Dispatchers.IO +
                SupervisorJob()
        )

    private val events =
        Channel<Event>(Channel.UNLIMITED)

    private val paths =
        mutableListOf<Path>()

    private val lastRouterExecutionContexts = mutableMapOf<Int, RouterExecutionContext>()

    private val startedRootIds = mutableSetOf<Int>()
    private val blockExecutionTimes = mutableMapOf<Int, ArrayDeque<Long>>()

    private val variables = mutableMapOf<String, Any?>()
    private val simulatorStateLock = Any()
    private val simulatorVariableNames = mutableSetOf<String>()
    private val expressionEngine = ScriptExpressionEngine(variables, controller::getEol)

    @Volatile
    private var receiveMatchers: List<ReceiveBlockBaseController> = emptyList()

    private var stateJob: Job? = null
    private var inputJob: Job? = null
    private var tickJob: Job? = null
    private val tickPendingGeneration = AtomicLong(-1L)

    private enum class ClientEvent {
        CONNECTED,
        DISCONNECTED
    }

    private val clientEventQueue = ArrayDeque<ClientEvent>()
    /*
     * Data received from a bridge through EmuInterface.send().
     *
     * Bridge -> ScriptEngine
     */
    private data class InputPacket(
        val bytes: ByteArray,
        val onOutput: ((ByteArray) -> Unit)?,
        val barrier: CompletableDeferred<Unit>? = null
    )

    private val sendQueue =
        Channel<InputPacket>(Channel.UNLIMITED)

    private val inputLock = Any()

    /*
     * Data generated by SEND blocks and returned to a bridge
     * through EmuInterface.recv().
     *
     * ScriptEngine -> Bridge
     */
    private data class OutputPacket(
        val generation: Long,
        val bytes: ByteArray
    )

    private val recvQueue =
        LinkedBlockingDeque<OutputPacket>()

    private val recvLock = Any()

    @Volatile
    private var recvGeneration = 0L

    @Volatile
    private var receiveEnabled = false

    @Volatile
    private var activeReceiveGeneration = 0L

    /*
     * Current reply being consumed by recv().
     *
     * A bridge may provide a buffer smaller than the reply generated
     * by a SEND block, so the remaining bytes must be preserved.
     */
    private var recvCurrent: ByteArray? = null
    private var recvCurrentOffset = 0

    // Keep path IDs unique across runs so queued events cannot target a new path.
    private var nextPathId = 1

    @Volatile
    private var running = false

    @Volatile
    private var executionGeneration = 0L

    fun canHandle(buffer: ByteArray, size: Int): Boolean {
        if (!running || !receiveEnabled || size <= 0 || size > buffer.size) {
            return false
        }

        refreshEmulatorStateVariables(requireRunning = true)
        if (!running || !receiveEnabled) {
            return false
        }
        val matchers = receiveMatchers
        var hasInvalidMatcher = false
        var index = 0
        var start = 0

        while (index < size) {
            if (buffer[index] != '\r'.code.toByte()) {
                index++
                continue
            }

            var end = index + 1
            if (end < size && buffer[end] == '\n'.code.toByte()) {
                end++
            }

            val message = buffer.copyOfRange(start, end)
            val requestContext = currentAtshAddressContext()
            if (matchers.any { matcher ->
                    try {
                        when (matcher) {
                            is VehicleCommandsReceiveBlockController ->
                                matchesConfiguredEcuRequest(matcher, requestContext) &&
                                    matchVehicleCommandReceiveTriggers(matcher, message, requireRunning = true).triggers.isNotEmpty()
                            else ->
                                receiveMatches(
                                    matcher,
                                    message,
                                    expressionEngine.interpolate(matcher.text)
                                )
                        }
                    } catch (error: Exception) {
                        logDebug("Cannot evaluate receive matcher ${matcher.id}: ${error.message}")
                        hasInvalidMatcher = true
                        false
                    }
                }) {
                return running
            }

            start = end
            index = end
        }

        return hasInvalidMatcher && running
    }

    private fun receiveMatches(
        receive: ReceiveBlockBaseController,
        bytes: ByteArray,
        expectedText: String
    ): Boolean {
        if (receive.recvMatches(bytes, expectedText)) {
            return true
        }

        return bytes.size >= 2 &&
            bytes[bytes.lastIndex] == '\n'.code.toByte() &&
            bytes[bytes.lastIndex - 1] == '\r'.code.toByte() &&
            receive.recvMatches(bytes.copyOf(bytes.size - 1), expectedText)
    }

    private fun refreshReceiveMatchers() {
        receiveMatchers = if (running) {
            paths
                .filter { it.state == State.WAIT }
                .mapNotNull { it.block as? ReceiveBlockBaseController }
        } else {
            emptyList()
        }
    }

    init {
        require(maxBlockExecutionsPerSecond > 0)
        stateJob =
            scope.launch {
                stateLoop()
            }
    }

    override fun getEmu(): EmuInterface {
        return this
    }

    override fun setEmu(emu: EmuInterface) {
        throw IllegalArgumentException("not implemented")
    }

    override fun resetEmu() {
    }

    fun onClientConnected(clientIdentifier: String) {
        synchronized(inputLock) {
            if (running && receiveEnabled) {
                events.trySend(
                    Event.ClientConnection(
                        ClientEvent.CONNECTED,
                        executionGeneration,
                        activeReceiveGeneration
                    )
                )
            }
        }
    }

    fun onClientDisconnected(clientIdentifier: String) {
        synchronized(inputLock) {
            if (running && receiveEnabled) {
                events.trySend(
                    Event.ClientConnection(
                        ClientEvent.DISCONNECTED,
                        executionGeneration,
                        activeReceiveGeneration
                    )
                )
            }
        }
    }
    private fun findPath(blockAny: Any): Path? {
        var blockId = -1
        if ( blockAny is Int ) {
            blockId = blockAny
        } else if ( blockAny is BlockController ) {
            blockId = blockAny.id
        }
        return paths.find {
            it.state != State.FINISHED && it.block.id == blockId
        }
    }
    private fun mergePathAt(block: BlockController, incoming: Path): Path {
        val existing = paths.find { it.block.id == block.id }

        if (existing != null) {
            logDebug(
                "MERGE PATH ${incoming.id} INTO PATH ${existing.id} " +
                "AT BLOCK ${block.id}"
            )

            paths.remove(incoming)
            return existing
        }

        return incoming
    }
    private fun setBlockStateBackPropagate(
        block: BlockController
    ) {
        if (block is ContainerBlockController) {
            val container = block
            val result =
                run {
                    var atLeastOneInProgress = false
                    var hasExecutableChild = false
                    var hasCompletedChild = false

                    for (childId in container.children) {
                        val child = resolveBlock(childId)
                        if (child is ShadowBlockController) continue
                        hasExecutableChild = true

                        if (
                            child.state ==
                            BlockController.State.IN_PROGRESS
                        ) {
                            atLeastOneInProgress = true
                        }

                        if (
                            child.state == BlockController.State.SUCCESS ||
                            child.state == BlockController.State.FAILED
                        ) {
                            hasCompletedChild = true
                        }
                    }

                    val hasActiveChildSuccessor =
                        paths.any { path ->
                            path.state != State.FINISHED &&
                                path.block.parent == block &&
                                controller.links.any { link ->
                                    link.from == path.block.id &&
                                        controller.blocks.any { target ->
                                            target.id == link.to &&
                                                target.parent == block
                                        }
                                }
                        }

                    val hasActiveChildPath =
                        paths.any { path ->
                            path.state != State.FINISHED &&
                                path.block.parent == block &&
                                path.block.state != BlockController.State.SUCCESS &&
                                path.block.state != BlockController.State.FAILED
                        }

                    when {
                        (!hasExecutableChild || hasCompletedChild) &&
                            !hasActiveChildSuccessor &&
                            !hasActiveChildPath ->
                            BlockController.State.SUCCESS

                        atLeastOneInProgress || hasActiveChildSuccessor || hasActiveChildPath ->
                            BlockController.State.IN_PROGRESS

                        else ->
                            null
                    }
                }

            if (result != null) {
                val previousState = block.state
                val previousFailureReason = block.failureReason
                block.state = result
                block.failureReason = null

                if (
                    previousState != block.state ||
                    previousFailureReason != block.failureReason
                ) {
                    listener?.onBlockStateChanged(block, block.state)
                }

                val path =
                    paths.find {
                        it.state != State.FINISHED && it.block == block
                    }

                if (
                    result ==
                    BlockController.State.SUCCESS ||
                    result ==
                    BlockController.State.FAILED
                ) {
                    if (path != null) {
                        advance(path)
                    }
                }
            } else {
                val stateChanged = block.state != BlockController.State.IN_PROGRESS ||
                    block.failureReason != null
                block.state = BlockController.State.IN_PROGRESS
                block.failureReason = null
                if (stateChanged) {
                    listener?.onBlockStateChanged(block, block.state)
                }
            }
        }

        val parent =
            block.parent

        if (parent != null) {
            setBlockStateBackPropagate(parent)
        }
    }

    private fun resetContainerChildren(block: BlockController) {
        val container = block as? ContainerBlockController ?: return
        for (childId in container.children) {
            val child = resolveBlock(childId)
            if (child is ShadowBlockController) continue

            if (child is EcuContainerBlockController && child.hasEcuAncestor()) {
                val reason = getString(R.string.sim_custom_serial_script_failure_reason_ecu_nested)
                child.markNestingViolation(reason)
                listener?.onBlockStateChanged(
                    child,
                    BlockController.State.FAILED
                )
            } else if (child.state != BlockController.State.IDLE || child.failureReason != null) {
                child.resetState()
                listener?.onBlockStateChanged(
                    child,
                    BlockController.State.IDLE
                )
            }

            if (child is ContainerBlockController) {
                resetContainerChildren(child)
            }
        }
    }

    private fun setBlockState(
        block: BlockController,
        state: BlockController.State,
        failureReason: String? = null
    ) {
        block.state = state
        block.failureReason = if (state == BlockController.State.FAILED) {
            failureReason?.takeIf { it.isNotBlank() }
                ?: block.failureReason?.takeIf { it.isNotBlank() }
                ?: getString(R.string.sim_custom_serial_script_failure_reason_missing)
        } else {
            null
        }
        setBlockStateBackPropagate(block)
        listener?.onBlockStateChanged(
            block,
            state
        )
    }

    private fun setBlockFailed(block: BlockController, reason: String) {
        block.state = BlockController.State.FAILED
        block.failureReason = reason.takeIf { it.isNotBlank() }
            ?: getString(R.string.sim_custom_serial_script_failure_reason_missing)
        block.parent?.let(::setBlockStateBackPropagate)
        listener?.onBlockStateChanged(block, BlockController.State.FAILED)
    }

    /**
     * Called by a bridge when data is received from the client.
     *
     * Bridge -> ScriptEngine.
     */
    override fun send(
        buffer: ByteArray,
        size: Int,
        timeoutMs: Long
    ) {
        if (size <= 0) {
            return
        }

        if (size > buffer.size) {
            throw IndexOutOfBoundsException(
                "size=$size buffer.size=${buffer.size}"
            )
        }

        val data =
            buffer.copyOf(size)

        logDebug(
            "send ${size} bytes: " +
                data.toDebugString()
        )

        synchronized(inputLock) {
            if (running && receiveEnabled) {
                sendQueue.trySend(InputPacket(data, null))
            }
        }
    }

    override fun submit(
        buffer: ByteArray,
        size: Int,
        timeoutMs: Long,
        onOutput: (ByteArray) -> Unit
    ) {
        if (size <= 0) {
            return
        }

        require(size <= buffer.size)

        val data = buffer.copyOf(size)

        logDebug(
            "submit ${size} bytes: " +
                data.toDebugString()
        )

        synchronized(inputLock) {
            if (running && receiveEnabled) {
                sendQueue.trySend(InputPacket(data, onOutput))
            }
        }
    }

    /**
     * Called by a bridge to obtain data generated by a SEND block.
     *
     * ScriptEngine -> Bridge.
     */
    @Synchronized
    override fun recv(
        buffer: ByteArray,
        timeoutMs: Long
    ): Int {
        if (buffer.isEmpty()) {
            return 0
        }

        val generation = synchronized(recvLock) {
            recvGeneration
        }
        val startedAt = System.nanoTime()
        val timeoutNanos = if (timeoutMs > 0L) {
            TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        } else {
            Long.MAX_VALUE
        }

        while (true) {
            val count = synchronized(recvLock) {
                if (generation != recvGeneration) {
                    return 0
                }

                val current = recvCurrent
                if (current != null && recvCurrentOffset < current.size) {
                    val size = minOf(buffer.size, current.size - recvCurrentOffset)
                    System.arraycopy(current, recvCurrentOffset, buffer, 0, size)
                    recvCurrentOffset += size
                    if (recvCurrentOffset >= current.size) {
                        recvCurrent = null
                        recvCurrentOffset = 0
                    }
                    size
                } else {
                    recvCurrent = null
                    recvCurrentOffset = 0
                    if (!receiveEnabled && recvQueue.isEmpty()) -1 else 0
                }
            }

            if (count == -1) {
                return 0
            }

            if (count > 0) {
                logDebug(
                    "recv $count bytes: " +
                        buffer.copyOf(count).toDebugString()
                )
                return count
            }

            val waitMs = if (timeoutMs <= 0L) {
                50L
            } else {
                val remainingNanos = timeoutNanos - (System.nanoTime() - startedAt)
                if (remainingNanos <= 0L) {
                    return 0
                }
                minOf(
                    50L,
                    TimeUnit.NANOSECONDS.toMillis(remainingNanos).coerceAtLeast(1L)
                )
            }

            val packet = try {
                recvQueue.pollFirst(waitMs, TimeUnit.MILLISECONDS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Receive interrupted", error)
            }

            if (packet == null) {
                continue
            }

            val packetResult = synchronized(recvLock) {
                when {
                    generation != recvGeneration -> {
                        if (packet.generation == recvGeneration) {
                            recvQueue.offerFirst(packet)
                        }
                        0
                    }
                    packet.generation != generation -> {
                        if (packet.generation > generation) {
                            recvQueue.offerFirst(packet)
                            0
                        } else {
                            1
                        }
                    }
                    packet.bytes.isEmpty() -> -1
                    else -> {
                        recvCurrent = packet.bytes
                        recvCurrentOffset = 0
                        2
                    }
                }
            }

            when (packetResult) {
                0 -> return 0
                1 -> continue
                -1 -> return -1
            }
        }
    }

    private suspend fun startInputReader(generation: Long, receiveGeneration: Long) {
        inputJob?.cancelAndJoin()

        inputJob =
            scope.launch {
                try {
                    val pending =
                        ByteArrayOutputStream()

                    var pendingOutput: ((ByteArray) -> Unit)? = null
                    var skipLeadingLineFeed = false

                    while (
                        isActive &&
                        running &&
                        isCurrentReceiveGenerationEnabled(receiveGeneration)
                    ) {

                        val chunk = sendQueue.receiveCatching().getOrNull() ?: break
                        if (!running) break
                        if (chunk.barrier != null) {
                            events.send(Event.InputBarrier(chunk.barrier))
                            continue
                        }

                        var chunkBytes = chunk.bytes
                        if (skipLeadingLineFeed) {
                            skipLeadingLineFeed = false
                            if (chunkBytes.firstOrNull() == '\n'.code.toByte()) {
                                chunkBytes = chunkBytes.copyOfRange(1, chunkBytes.size)
                            }
                        }

                        if (chunkBytes.isEmpty()) {
                            continue
                        }

                        logDebug(
                            "received ${chunkBytes.size} bytes: " +
                                chunkBytes.toDebugString()
                        )

                        if (pending.size() == 0) {
                            pendingOutput = chunk.onOutput
                        }

                        pending.write(chunkBytes)

                        while (true) {
                            val data =
                                pending.toByteArray()

                            val end =
                                findReceiveDelimiter(
                                    data
                                )

                            if (end < 0) {
                                break
                            }

                            val message =
                                data.copyOfRange(
                                    0,
                                    end
                                )

                            logDebug(
                                "Input message: " +
                                    message.toDebugString()
                            )

                            events.send(
                                Event.Receive(
                                    message,
                                    pendingOutput,
                                    generation,
                                    receiveGeneration
                                )
                            )

                            pending.reset()

                            if (end < data.size) {
                                pending.write(
                                    data,
                                    end,
                                    data.size - end
                                )
                                pendingOutput = chunk.onOutput
                            } else {
                                pendingOutput = null
                                skipLeadingLineFeed =
                                    data[end - 1] == '\r'.code.toByte()
                            }
                        }
                    }

                } catch (_: CancellationException) {
                    // Normal shutdown.
                } catch (e: Exception) {
                    appendLog(
                        getString(R.string.log_sim_custom_serial_script_input_reader_error, e.message),
                        LogLevel.ERROR
                    )

                    advanceReceiveGeneration(receiveGeneration, enabled = false, stopRunning = true)
                    events.trySend(
                        Event.Stop(generation)
                    )
                }
            }
    }
    private fun findReceiveDelimiter(
        data: ByteArray
    ): Int {
        for (i in data.indices) {
            if (
                data[i] !=
                '\r'.code.toByte()
            ) {
                continue
            }

            if (
                i + 1 < data.size &&
                data[i + 1] ==
                '\n'.code.toByte()
            ) {
                return i + 2
            }

            return i + 1
        }

        return -1
    }

    fun getString(
        resId: Int,
        vararg formatArgs: Any?
    ): String {
        return controller.getString(
            resId,
            *formatArgs.map {
                it ?: ""
            }.toTypedArray()
        )
    }

    fun appendLog(
        text: String,
        level: LogLevel = LogLevel.DEBUG
    ) {
        controller.appendLog(text, level)
        val title = text.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() } ?: text
        executionOutput.onExecutionStatus(title, text, null, level)
    }

    fun start() {
        val generation = advanceReceiveGeneration(enabled = true, stopRunning = true)
        events.trySend(Event.Start(generation))
    }

    suspend fun startAndWait() {
        val generation = advanceReceiveGeneration(enabled = true, stopRunning = true)
        val completion = CompletableDeferred<Boolean>()
        events.send(Event.Start(generation, completion))
        check(completion.await()) { "The script could not be started" }
    }

    suspend fun close() {
        try {
            stopAndWait()
        } finally {
            scope.cancel()
        }
    }

    suspend fun awaitInputsDrained() {
        val reader = inputJob ?: return
        val completion = CompletableDeferred<Unit>()
        sendQueue.send(InputPacket(ByteArray(0), null, completion))
        select<Unit> {
            completion.onAwait { }
            reader.onJoin { }
            stateJob?.onJoin { error("The replay script engine stopped") }
        }
    }

    fun stop() {
        logDebug("STOPPING")
        val receiveGeneration = advanceReceiveGeneration(enabled = false, stopRunning = true)

        events.trySend(
            Event.Stop(receiveGeneration = receiveGeneration)
        )
    }

    suspend fun stopAndWait() {
        val receiveGeneration = advanceReceiveGeneration(enabled = false, stopRunning = true)
        replayClock?.stop()
        val completion = CompletableDeferred<Unit>()
        events.send(Event.StopAndWait(completion, receiveGeneration))
        completion.await()
    }

    private fun advanceReceiveGeneration(
        expectedGeneration: Long? = null,
        enabled: Boolean,
        stopRunning: Boolean = false
    ): Long = synchronized(recvLock) {
        if (expectedGeneration == null || recvGeneration == expectedGeneration) {
            receiveEnabled = false
            recvGeneration++
            recvQueue.clear()
            recvCurrent = null
            recvCurrentOffset = 0
            if (stopRunning) {
                synchronized(inputLock) {
                    running = false
                }
            }
            receiveEnabled = enabled
        }
        recvGeneration
    }

    private fun isCurrentReceiveGenerationEnabled(generation: Long): Boolean =
        synchronized(recvLock) {
            receiveEnabled && recvGeneration == generation
        }

    private fun clearReceiveQueue() {
        synchronized(recvLock) {
            recvQueue.clear()
            recvCurrent = null
            recvCurrentOffset = 0
        }
    }

    private fun stopReceiveAfterDrain(expectedGeneration: Long = activeReceiveGeneration) {
        synchronized(recvLock) {
            if (recvGeneration == expectedGeneration) {
                receiveEnabled = false
            }
        }
    }

    private fun clearPendingInput() {
        while (sendQueue.tryReceive().isSuccess) {
        }
    }

    private suspend fun stopExecutionWorkers() {
        synchronized(inputLock) {
            running = false
            executionGeneration++
            tickPendingGeneration.set(-1L)
        }
        tickJob?.cancelAndJoin()
        tickJob = null
        inputJob?.cancelAndJoin()
        inputJob = null
        synchronized(inputLock) {
            clearPendingInput()
        }
    }

    private fun startTickJob(generation: Long, receiveGeneration: Long) {
        if (tickJob?.isActive == true) {
            return
        }

        tickJob = scope.launch {
            while (
                isActive &&
                running &&
                generation == executionGeneration &&
                isCurrentReceiveGenerationEnabled(receiveGeneration)
            ) {
                replayClock?.awaitPlaying()
                val tickMs = replayClock?.let { (10.0 / it.speed()).toLong().coerceIn(1L, 10L) } ?: 10L
                delay(tickMs)
                if (
                    running &&
                    generation == executionGeneration &&
                    isCurrentReceiveGenerationEnabled(receiveGeneration) &&
                    tickPendingGeneration.compareAndSet(-1L, generation)
                ) {
                    if (events.trySend(Event.Tick(generation, receiveGeneration)).isFailure) {
                        tickPendingGeneration.compareAndSet(generation, -1L)
                    }
                }
            }
        }
    }

    fun customModelChanged() {
        if (receiveEnabled) {
            events.trySend(Event.ModelChanged(recvGeneration))
        }
    }

    fun togglePathRouterTarget(routerId: Int, targetId: Int): Boolean =
        events.trySend(Event.TogglePathRouterTarget(routerId, targetId)).isSuccess

    private fun processClientConnectionEvents() {
        val iterator = clientEventQueue.iterator()

        while (iterator.hasNext()) {
            val event = iterator.next()
            val waitingPaths = paths.filter {
                it.state == State.WAIT &&
                    when (event) {
                        ClientEvent.CONNECTED -> it.block is ClientConnectedBlockController
                        ClientEvent.DISCONNECTED -> it.block is ClientDisconnectedBlockController
                    }
            }

            if (waitingPaths.isEmpty()) continue
            iterator.remove()

            for (path in waitingPaths) {
                if (path !in paths || path.state != State.WAIT) continue

                logDebug(
                    "EXEC $event MATCH " +
                        "block=${path.block.id} path=${path.id}"
                )

                path.state = State.READY

                setBlockState(
                    path.block,
                    BlockController.State.SUCCESS
                )

                advance(path)
            }
        }

        paths.removeAll {
            it.state == State.FINISHED
        }
    }

    private suspend fun stateLoop() {
        for (event in events) {
            // Freeze queued inputs and ready blocks as well as time-based waits.
            if (event !is Event.Stop && event !is Event.StopAndWait) replayClock?.awaitPlaying()
            val receiveGenerationAtEvent = recvGeneration
            try {
                when (event) {
                    is Event.ClientConnection -> {
                        if (
                            running &&
                            event.executionGeneration == executionGeneration &&
                            event.receiveGeneration == recvGeneration
                        ) {
                            clientEventQueue.addLast(event.event)
                            processClientConnectionEvents()
                            handleTick()
                        }
                    }
                    is Event.Start -> {
                        if (isCurrentReceiveGenerationEnabled(event.receiveGeneration)) {
                            handleStart(event.receiveGeneration)
                        }
                        event.completion?.complete(running && activeReceiveGeneration == event.receiveGeneration)
                    }

                    is Event.Stop -> {
                        if (
                            (event.executionGeneration == null || event.executionGeneration == executionGeneration) &&
                            (event.receiveGeneration == null || event.receiveGeneration == recvGeneration)
                        ) {
                            handleStop()
                        }
                    }

                    is Event.StopAndWait -> {
                        when {
                            event.receiveGeneration == recvGeneration -> handleStop()
                            !receiveEnabled -> handleStop(listenerEvent = false)
                        }
                        event.completion.complete(Unit)
                    }

                    is Event.ModelChanged -> {
                        if (running && event.receiveGeneration == recvGeneration) {
                            handleModelChanged()
                        }
                    }

                    is Event.TogglePathRouterTarget -> {
                        handlePathRouterTargetToggle(event.routerId, event.targetId)
                    }

                    is Event.Receive -> {
                        if (
                            running &&
                            event.executionGeneration == executionGeneration &&
                            event.receiveGeneration == recvGeneration
                        ) {
                            handleReceive(
                                event.bytes,
                                event.onOutput
                            )
                        }
                    }

                    is Event.InputBarrier -> event.completion.complete(Unit)

                    is Event.Timeout -> {
                        if (running && event.receiveGeneration == recvGeneration) {
                            handleTimeout(
                                event.pathId,
                                event.blockId,
                                event.waitGeneration
                            )
                        }
                    }

                    is Event.Tick -> {
                        tickPendingGeneration.compareAndSet(event.executionGeneration, -1L)
                        if (
                            running &&
                            event.executionGeneration == executionGeneration &&
                            event.receiveGeneration == recvGeneration
                        ) {
                            handleTick()
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val failedGeneration = if (event is Event.Start) {
                    event.receiveGeneration
                } else {
                    receiveGenerationAtEvent
                }
                advanceReceiveGeneration(failedGeneration, enabled = false, stopRunning = true)
                val message = "Script engine event ${event.javaClass.simpleName} failed: ${error.message ?: error.javaClass.simpleName}"
                runCatching { appendLog(message, LogLevel.ERROR) }

                try {
                    handleStop()
                } catch (stopError: CancellationException) {
                    throw stopError
                } catch (stopError: Exception) {
                    runCatching {
                        appendLog(
                            "Script engine cleanup failed: ${stopError.message ?: stopError.javaClass.simpleName}",
                            LogLevel.ERROR
                        )
                    }
                }

                if (event is Event.StopAndWait) {
                    event.completion.completeExceptionally(error)
                }
                if (event is Event.Start) {
                    event.completion?.completeExceptionally(error)
                }
            }
        }
    }

    fun containerGetRootBlocks(
        container: BlockController? = null
    ): List<BlockController> {
        val scopedBlocks =
            controller.blocks.filter {
                it.parent == container &&
                    it !is ShadowBlockController
            }

        val scopedBlockIds =
            scopedBlocks.map {
                it.id
            }.toSet()

        val linkedBlockIds =
            controller.links
                .filter {
                    it.from in scopedBlockIds &&
                        it.to in scopedBlockIds
                }
                .map {
                    it.to
                }
                .toSet()

        return scopedBlocks.filter {
            it is StartBlockController || it.id !in linkedBlockIds
        }
    }

    private fun hasIncomingLink(block: BlockController): Boolean {
        val siblingBlockIds =
            controller.blocks
                .filter {
                    it.parent == block.parent &&
                        it !is ShadowBlockController
                }
                .map {
                    it.id
                }
                .toSet()

        return controller.links.any {
            it.to == block.id &&
                it.from in siblingBlockIds
        }
    }

    private suspend fun handleStart(startReceiveGeneration: Long) {
        if (!isCurrentReceiveGenerationEnabled(startReceiveGeneration)) {
            return
        }
        handleStop(listenerEvent = false)
        executionOutput.onExecutionStarted()

        controller.resetBlockStates()

        refreshEmulatorStateVariables()
        val initialBlocks = containerGetRootBlocks()

        logDebug(
            "Execution roots: " +
                initialBlocks.joinToString(", ") {
                    it.id.toString()
                }
        )

        if (initialBlocks.isEmpty()) {
            controller.showNoExecutionEntryError()
            advanceReceiveGeneration(startReceiveGeneration, enabled = false)
            listener?.onRunStateChanged(false)
            return
        }

        val generation = synchronized(inputLock) {
            if (!receiveEnabled || recvGeneration != startReceiveGeneration) {
                return
            }
            activeReceiveGeneration = startReceiveGeneration
            running = true
            executionGeneration
        }

        for (block in initialBlocks) {
            startedRootIds.add(block.id)
            createPath(block)
        }

        if (running) {
            startInputReader(generation, startReceiveGeneration)
            startTickJob(generation, startReceiveGeneration)
            listener?.onRunStateChanged(true)
            handleTick()
        }
    }

    private suspend fun handleStop(listenerEvent: Boolean = true) {
        stopExecutionWorkers()

        paths.clear()
        lastRouterExecutionContexts.clear()
        startedRootIds.clear()
        blockExecutionTimes.clear()
        clientEventQueue.clear()
        refreshReceiveMatchers()

        clearReceiveQueue()
        synchronized(simulatorStateLock) {
            simulatorVariableNames.clear()
            expressionEngine.clearVariables()
        }

        logDebug("STOPPED")
        if ( listenerEvent ) {
            listener?.onRunStateChanged(false)
        }
    }

    private suspend fun handlePathRouterTargetToggle(routerId: Int, targetId: Int) {
        val router = controller.blocks.find { it.id == routerId } as? PathRouterBlockController
            ?: return
        if (controller.links.none { it.from == routerId && it.to == targetId }) return

        val edge = RouterPathEdge(routerId, targetId)
        val disabling = if (targetId in router.disabledPathTargets) {
            router.disabledPathTargets.remove(targetId)
            false
        } else {
            router.disabledPathTargets.add(targetId)
            true
        }

        if (running && disabling) {
            val pathsToStop = mutableListOf<Path>()
            val disabledVisitedBlocks = mutableSetOf<Int>()
            for (path in paths) {
                val disabledAncestries = path.routeAncestries.filter { edge in it.edges }
                disabledAncestries.forEach { disabledVisitedBlocks.addAll(it.visitedBlockIds) }
                val remainingAncestries = path.routeAncestries.filterNot { edge in it.edges }
                if (remainingAncestries.size != path.routeAncestries.size) {
                    if (remainingAncestries.isEmpty()) {
                        pathsToStop.add(path)
                    } else {
                        path.routeAncestries = remainingAncestries.toMutableSet()
                    }
                }
            }

            val resetRoots = pathsToStop.map { it.block.id }.toSet() + targetId
            pathsToStop.forEach { path ->
                path.state = State.FINISHED
                finishPath(path)
            }
            paths.removeAll { it.state == State.FINISHED }
            refreshReceiveMatchers()

            val protectedVisitedBlocks = paths.flatMap { path ->
                path.routeAncestries.flatMap { it.visitedBlockIds } + path.block.id
            }.toSet()
            val protectedBlocks = protectedVisitedBlocks + reachableBlockIds(paths.map { it.block.id })
            val routeDescendants = reachableBlockIds(resetRoots)
            for (blockId in (routeDescendants + disabledVisitedBlocks) - protectedBlocks) {
                val block = controller.blocks.find { it.id == blockId } ?: continue
                if (block !is ShadowBlockController && block.state != BlockController.State.IDLE) {
                    setBlockState(block, BlockController.State.IDLE)
                }
            }
            pathsToStop.mapNotNull { it.block.parent }.distinct().forEach(::setBlockStateBackPropagate)
        } else if (running && !disabling && router.state == BlockController.State.SUCCESS) {
            val context = lastRouterExecutionContexts[routerId]
            val target = controller.blocks.find { it.id == targetId && it !is ShadowBlockController }
            if (context != null && target != null && context.receiveGeneration == activeReceiveGeneration) {
                val routeAncestries = context.routeAncestries.mapTo(mutableSetOf()) {
                    it.copy(
                        edges = it.edges + edge,
                        visitedBlockIds = it.visitedBlockIds + targetId
                    )
                }
                val existingPath = paths.find { it.state != State.FINISHED && it.block.id == targetId }
                if (existingPath != null) {
                    existingPath.routeAncestries.addAll(routeAncestries)
                } else {
                    createPath(
                        target,
                        context.outputHandler,
                        context.requestAddressContext,
                        context.vehicleCommandRequests,
                        routeAncestries,
                        context.origin
                    )
                }
                handleTick()
            }
        }

        controller.onPathRouterTargetsChanged()
    }

    private fun reachableBlockIds(seedIds: Iterable<Int>): Set<Int> {
        val reached = mutableSetOf<Int>()
        val pending = ArrayDeque<Int>()
        seedIds.forEach(pending::addLast)
        while (pending.isNotEmpty()) {
            val currentId = pending.removeFirst()
            if (!reached.add(currentId)) continue
            val current = controller.blocks.find { it.id == currentId } ?: continue
            controller.links.asSequence()
                .filter { it.from == currentId }
                .filterNot { link ->
                    (current as? PathRouterBlockController)?.disabledPathTargets?.contains(link.to) == true
                }
                .map { it.to }
                .filter { targetId -> controller.blocks.any { it.id == targetId && it !is ShadowBlockController } }
                .forEach(pending::addLast)
        }
        return reached
    }

    /**
     * Synchronize the running script engine with the current
     * ScriptController model.
     *
     * This method is called only from stateLoop(), therefore
     * paths cannot be modified concurrently with execution.
     */
    private suspend fun handleModelChanged() {
        if (!running) {
            return
        }

        logDebug(
            "Custom model changed"
        )

        val currentBlocks =
            controller.blocks
                .associateBy {
                    it.id
                }

        /*
         * Remove paths whose current block no longer exists.
         */
        val removedPaths =
            paths.filter {
                !currentBlocks.containsKey(it.block.id) ||
                    it.block is ShadowBlockController
            }

        for (path in removedPaths) {
            logDebug(
                "Removing path=${path.id}: " +
                    "block=${path.block.id} was deleted"
            )

            setBlockState(
                path.block,
                BlockController.State.IDLE
            )

            finishPath(path)
        }

        paths.removeAll {
            it.state == State.FINISHED
        }

        /*
         * Keep only one active path per current block.
         *
         * This prevents repeated model changes from creating
         * duplicate paths for the same execution root.
         */
        val duplicatePaths =
            mutableSetOf<Int>()

        val duplicatePathObjects =
            paths.filter { path ->
                !duplicatePaths.add(
                    path.block.id
                )
            }

        for (path in duplicatePathObjects) {
            paths.firstOrNull { it !== path && it.block.id == path.block.id }
                ?.routeAncestries?.addAll(path.routeAncestries)
            logDebug(
                "Removing duplicate path=${path.id}: " +
                    "block=${path.block.id}"
            )

            finishPath(path)
        }

        paths.removeAll {
            it.state == State.FINISHED
        }

        /*
         * Recalculate execution roots.
         *
         * A root is a block with no incoming execution link.
         */
        startedRootIds.retainAll(currentBlocks.keys)

        val rootBlocks = containerGetRootBlocks()

        /*
         * Start each execution root at most once per run. An active
         * path moves away from its root block, so checking whether
         * the root itself currently has a path would restart it on
         * every model change.
         */
        for (root in rootBlocks) {
            if (startedRootIds.add(root.id)) {
                val alreadyActive = paths.any {
                    it.state != State.FINISHED && it.block.id == root.id
                }
                logDebug(
                    "Model change added execution root: " +
                        "block=${root.id} alreadyActive=$alreadyActive"
                )

                if (!alreadyActive) {
                    createPath(root)
                }
            }
        }

        for (containerPath in paths.toList()) {
            val container = containerPath.block as? ContainerBlockController ?: continue
            if (containerPath.state != State.WAIT) continue

            for (childRoot in containerGetRootBlocks(container)) {
                if (startedRootIds.add(childRoot.id)) {
                    logDebug(
                        "Model change added container execution root: " +
                            "container=${container.id} block=${childRoot.id}"
                    )
                    createPath(
                        childRoot,
                        containerPath.outputHandler,
                        containerPath.requestAddressContext,
                        containerPath.vehicleCommandRequests,
                        containerPath.routeAncestries
                    )
                }
            }
        }

        /*
         * Update paths whose current block changed while the
         * model was being edited.
         *
         * DELAY:
         * restart the delay using the new timeout.
         *
         * RECV:
         * root receives remain infinite;
         * non-root receives get a new timeout.
         *
         * SEND and CONTAINER:
         * their changed parameters are used the next time
         * the block executes, so no state change is necessary.
         */
        val now =
            executionTimeNanos()

        for (path in paths.toList()) {
            if (
                !currentBlocks.containsKey(
                    path.block.id
                )
            ) {
                continue
            }

            val block =
                currentBlocks[
                    path.block.id
                ] ?: continue

            when (path.state) {
                State.WAIT -> {
                    when (block) {
                        is DelayBlockController -> {
                            if (path.waitTimeoutMs != block.timeoutMs) {
                                refreshWaitDeadline(path, deadlineAfter(block.timeoutMs))
                            }
                        }
                        is ReceiveBlockBaseController -> {
                            val hasIncoming = hasIncomingLink(block)
                            if (
                                path.waitTimeoutMs != block.timeoutMs ||
                                path.waitHasIncomingLink != hasIncoming
                            ) {
                                refreshWaitDeadline(
                                    path,
                                    if (hasIncoming) {
                                        deadlineAfter(block.timeoutMs)
                                    } else {
                                        Long.MAX_VALUE
                                    }
                                )
                            }
                        }
                        is EcuContainerBlockController -> {
                            if (path.waitingForEcuProtocol) {
                                path.state = State.READY
                                path.waitingForEcuProtocol = false
                                path.wakeTime = 0L
                                setBlockState(block, BlockController.State.IDLE)
                            }
                        }
                        is ContainerBlockController -> {
                            // Keep the parent waiting while its child paths continue.
                        }
                        else -> {
                            path.state = State.READY
                            path.wakeTime = 0L

                            setBlockState(
                                block,
                                BlockController.State.IDLE
                            )
                        }
                    }
                }

                State.READY,
                State.FINISHED -> {
                    // Nothing to update.
                }
            }
        }

        /*
         * If there are no paths left, stop execution.
         */
        if (paths.isEmpty()) {
            logDebug(
                "No execution paths remain after model change"
            )

            stopExecutionWorkers()
            stopReceiveAfterDrain()
            listener?.onRunStateChanged(running)

            return
        }

        /*
         * Make sure the execution loop continues after a model
         * change, including when a new root was added.
         */
        handleTick()
    }

    private suspend fun handleTick() {
        if (!running) {
            return
        }

        val now =
            executionTimeNanos()

        for (path in paths.toList()) {
            if (!running) break
            val block = path.block
            val isTimeout =
                block is DelayBlockController ||
                    ((block as? TimedBlockController)?.timeoutMs ?: 0) > 0
            when (path.state) {
                State.READY -> {
                    execute(path)
                }
                
                State.WAIT -> {
                    if (path.waitingForEcuProtocol && block is EcuContainerBlockController) {
                        val currentProtocol = currentDiagnosticProtocol()
                        if (block.protocols.isEmpty() || currentProtocol in block.protocols) {
                            path.waitingForEcuProtocol = false
                            path.state = State.READY
                            logDebug("ECU PROTOCOL MATCH ${block.id}: proto=$currentProtocol")
                        }
                    } else if (isTimeout && now >= path.wakeTime) {
                        when ( block ) {
                            is DelayBlockController -> {
                                path.state =
                                    State.READY
                                
                                setBlockState(
                                    path.block,
                                    BlockController.State.SUCCESS
                                )
        
                                advance(path)
                            }
                            is ClientDisconnectedBlockController,
                            is ClientConnectedBlockController,
                            is SendBlockController,
                            is ReceiveBlockBaseController -> {
                                events.trySend(
                                    Event.Timeout(
                                        path.id,
                                        block.id,
                                        path.waitGeneration,
                                        path.receiveGeneration
                                    )
                                )
                            }
                            else -> {
                            
                            }
                        }
                    }
                }

                State.FINISHED -> {
                    paths.remove(path)
                }
            }
        }

        paths.removeAll {
            it.state ==
                State.FINISHED
        }

        refreshReceiveMatchers()

        if (paths.isEmpty()) {
            stopExecutionWorkers()
            stopReceiveAfterDrain()
            refreshReceiveMatchers()
            listener?.onRunStateChanged(running)

            return
        }
    }

    private fun isGate(block: BlockController): Boolean =
        block is GateBlockController || block is SignalMultiplexerBlockController

        private fun gateInputs(gate: BlockController): List<BlockController> {
        val inputs = controller.links
            .filter { it.to == gate.id && it.from != gate.id }
            .mapNotNull { link ->
                controller.blocks.find {
                    it.id == link.from && it !is ShadowBlockController
                }
            }

        return inputs.filterNot { input ->
            controller.blocks.filterIsInstance<PathRouterBlockController>().any { router ->
                val isRouterTarget = controller.links.any { it.from == router.id && it.to == input.id }
                isRouterTarget && input.id in router.disabledPathTargets
            }
        }
    }

    private fun failedPathCanReachGate(block: BlockController, gate: BlockController): Boolean {
        val visited = mutableSetOf<Int>()
        val pending = ArrayDeque<Int>()
        pending.add(block.id)

        while (pending.isNotEmpty()) {
            val currentId = pending.removeFirst()
            if (currentId == gate.id) return true
            if (!visited.add(currentId)) continue

            val current = controller.blocks.find { it.id == currentId } ?: continue
            controller.links
                .filter { it.from == currentId }
                .filterNot { link ->
                    (current as? PathRouterBlockController)
                        ?.disabledPathTargets
                        ?.contains(link.to) == true
                }
                .forEach { pending.add(it.to) }
        }

        return false
    }

    private fun propagateFailureToGates(path: Path) {
        val failedBlock = path.block
        val gate = controller.blocks
            .filter { isGate(it) && failedPathCanReachGate(failedBlock, it) }
            .minByOrNull { candidate -> shortestPathDistance(failedBlock.id, candidate.id) }

        if (gate == null) {
            finishPath(path)
            return
        }

        path.block = gate
        path.state = State.READY
        path.waitingForEcuProtocol = false
        refreshReceiveMatchers()
    }

    private fun shortestPathDistance(fromId: Int, targetId: Int): Int {
        val distances = mutableMapOf(fromId to 0)
        val pending = ArrayDeque<Int>()
        pending.add(fromId)

        while (pending.isNotEmpty()) {
            val currentId = pending.removeFirst()
            if (currentId == targetId) return distances.getValue(currentId)
            val current = controller.blocks.find { it.id == currentId } ?: continue
            controller.links
                .filter { it.from == currentId }
                .filterNot { link ->
                    (current as? PathRouterBlockController)
                        ?.disabledPathTargets
                        ?.contains(link.to) == true
                }
                .forEach { link ->
                    if (link.to !in distances) {
                        distances[link.to] = distances.getValue(currentId) + 1
                        pending.add(link.to)
                    }
                }
        }

        return Int.MAX_VALUE
    }

    private fun evaluateSignalMultiplexerPath(path: Path) {
        when (evaluateGate(path.block)) {
            BlockController.State.SUCCESS -> {
                path.state = State.READY
                logDebug("SIGNAL MULTIPLEXER READY ${path.block.id}")
            }
            BlockController.State.FAILED -> {
                setBlockFailed(path.block, gateFailureReason(path.block))
                advance(path)
            }
            null -> {
                enterWait(path)
                setBlockState(path.block, BlockController.State.IN_PROGRESS)
                logDebug("SIGNAL MULTIPLEXER WAIT ${path.block.id}")
            }
            else -> {}
        }
    }

    private fun evaluateGatePath(path: Path) {
        val result = evaluateGate(path.block)

        when (result) {
            BlockController.State.SUCCESS -> {
                setBlockState(
                    path.block,
                    BlockController.State.SUCCESS
                )

                advance(path)
            }

            BlockController.State.FAILED -> {
                setBlockFailed(path.block, gateFailureReason(path.block))
                advance(path)
            }

            null -> {
                enterWait(path)

                setBlockState(
                    path.block,
                    BlockController.State.IN_PROGRESS
                )

                logDebug(
                    "GATE WAIT ${path.block.id}"
                )
            }

            else -> {
            }
        }
    }

    private fun evaluateGate(
        block: BlockController
    ): BlockController.State? {

        val inputs = gateInputs(block)

        val successCount =
            inputs.count {
                it.state == BlockController.State.SUCCESS
            }

        val failedCount =
            inputs.count {
                it.state == BlockController.State.FAILED
            }

        val finishedCount = successCount + failedCount
        if ( finishedCount != inputs.size )  {
            return null
        }

        return when (block) {

            is AndBlockController -> {
                when {
                    failedCount > 0 ->
                        BlockController.State.FAILED

                    successCount == inputs.size ->
                        BlockController.State.SUCCESS

                    else ->
                        null
                }
            }

            is OrBlockController -> {
                when {
                    successCount > 0 ->
                        BlockController.State.SUCCESS

                    finishedCount == inputs.size ->
                        BlockController.State.FAILED

                    else ->
                        null
                }
            }

            is XorBlockController -> {
                when {
                    successCount > 1 ->
                        BlockController.State.FAILED

                    successCount == 1 ->
                        BlockController.State.SUCCESS

                    finishedCount == inputs.size ->
                        BlockController.State.FAILED

                    else ->
                        null
                }
            }

            is NotBlockController -> {
                when {
                    inputs.isEmpty() ->
                        BlockController.State.FAILED

                    successCount > 0 ->
                        BlockController.State.FAILED

                    failedCount > 0 ->
                        BlockController.State.SUCCESS

                    else ->
                        null
                }
            }

            is SignalMultiplexerBlockController -> {
                when {
                    inputs.isEmpty() || failedCount > 0 ->
                        BlockController.State.FAILED

                    successCount == inputs.size ->
                        BlockController.State.SUCCESS

                    else ->
                        null
                }
            }

            is JoinBlockController ->
                BlockController.State.SUCCESS

            else ->
                null
        }
    }

    private fun formatFailureBlocks(blocks: List<BlockController>): String {
        if (blocks.isEmpty()) {
            return getString(R.string.sim_custom_serial_script_failure_reason_gate_no_inputs)
        }
        return blocks.joinToString("\n") { block ->
            getString(
                R.string.sim_custom_serial_script_failure_reason_child_block,
                block.id,
                block.failureReason ?: getString(R.string.sim_custom_serial_script_failure_reason_missing)
            )
        }
    }

    private fun gateFailureReason(block: BlockController): String {
        val inputs = gateInputs(block)
        if (inputs.isEmpty()) {
            return getString(R.string.sim_custom_serial_script_failure_reason_gate_no_inputs)
        }
        val failedInputs = inputs.filter { it.state == BlockController.State.FAILED }
        val successfulInputs = inputs.filter { it.state == BlockController.State.SUCCESS }
        return when (block) {
            is AndBlockController -> getString(
                R.string.sim_custom_serial_script_failure_reason_gate_and,
                formatFailureBlocks(failedInputs)
            )
            is OrBlockController -> getString(
                R.string.sim_custom_serial_script_failure_reason_gate_or,
                formatFailureBlocks(failedInputs)
            )
            is XorBlockController -> if (successfulInputs.size > 1) {
                getString(
                    R.string.sim_custom_serial_script_failure_reason_gate_xor_multiple,
                    successfulInputs.joinToString { "#${it.id}" }
                )
            } else {
                getString(
                    R.string.sim_custom_serial_script_failure_reason_gate_xor_none,
                    formatFailureBlocks(failedInputs)
                )
            }
            is NotBlockController -> getString(
                R.string.sim_custom_serial_script_failure_reason_gate_not,
                successfulInputs.joinToString { "#${it.id}" }
            )
            is SignalMultiplexerBlockController -> getString(
                R.string.sim_custom_serial_script_failure_reason_gate_multiplexer,
                formatFailureBlocks(failedInputs)
            )
            else -> getString(R.string.sim_custom_serial_script_failure_reason_missing)
        }
    }

    private fun hasGateAfter(block: BlockController): Boolean =
        controller.links
            .filter { it.from == block.id }
            .mapNotNull { link ->
                controller.blocks.find {
                    it.id == link.to && it !is ShadowBlockController
                }
            }
            .any { isGate(it) }

    private fun failBlock(path: Path, reason: String) {
        val failedBlock = path.block
        setBlockFailed(failedBlock, reason)

        if (hasGateAfter(failedBlock)) {
            advance(path)
            logDebug("ADVANCE to gate after failed block ${failedBlock.id} path=${path.id}")
        } else {
            propagateFailureToGates(path)
            logDebug("PROPAGATE FAILURE from block ${failedBlock.id} toward gate path=${path.id}")
        }
    }

    private fun deadlineAfter(timeoutMs: Int): Long =
        executionTimeNanos() + TimeUnit.MILLISECONDS.toNanos(timeoutMs.toLong())

    private fun enterWait(path: Path, wakeTime: Long = 0L) {
        path.waitGeneration++
        path.wakeTime = wakeTime
        path.state = State.WAIT
        path.waitTimeoutMs = (path.block as? TimedBlockController)?.timeoutMs
        path.waitHasIncomingLink = (path.block as? ReceiveBlockBaseController)?.let(::hasIncomingLink)
        if (path.block is ReceiveBlockBaseController) {
            refreshReceiveMatchers()
        }
    }

    private fun refreshWaitDeadline(path: Path, wakeTime: Long) {
        path.waitGeneration++
        path.wakeTime = wakeTime
        path.waitTimeoutMs = (path.block as? TimedBlockController)?.timeoutMs
        path.waitHasIncomingLink = (path.block as? ReceiveBlockBaseController)?.let(::hasIncomingLink)
    }

    fun appendLogToPanel(text: String, level: LogLevel) {
        controller.appendLogUnfiltered(text, level)
        val title = text.lineSequence().firstOrNull()?.takeIf { it.isNotBlank() } ?: text
        executionOutput.onExecutionStatus(title, text, null, level)
    }

    private fun recordBlockExecution(block: BlockController): Int? {
        val now = System.nanoTime() / 1_000_000L
        val history = blockExecutionTimes.getOrPut(block.id) { ArrayDeque() }
        while (history.isNotEmpty() && now - history.first() >= 1_000L) {
            history.removeFirst()
        }
        val observed = history.size + 1
        if (history.size >= maxBlockExecutionsPerSecond) return observed
        history.addLast(now)
        return null
    }

    private suspend fun failExecutionRate(block: BlockController, observed: Int) {
        val name = block.name.ifBlank { block.type.name }
        val title = getString(R.string.sim_custom_serial_script_execution_rate_error_title)
        val message = getString(
            R.string.sim_custom_serial_script_execution_rate_error_message,
            name,
            block.id,
            maxBlockExecutionsPerSecond,
            observed
        )
        val details = getString(
            R.string.sim_custom_serial_script_execution_rate_error_details,
            name,
            block.type.name,
            block.id,
            observed,
            maxBlockExecutionsPerSecond
        )
        setBlockFailed(block, details)
        stopExecutionWorkers()
        stopReceiveAfterDrain()
        paths.clear()
        refreshReceiveMatchers()
        block.parent?.let(::setBlockStateBackPropagate)
        controller.appendLog(message, LogLevel.ERROR)
        executionOutput.onExecutionStatus(title, message, details, LogLevel.ERROR)
        listener?.onExecutionFailure(block)
        logDebug("Execution rate exceeded for block ${block.id}: $observed/$maxBlockExecutionsPerSecond per second")
    }

    private fun storeJsonVariables(
        prefix: String,
        value: JSONObject,
        destination: MutableMap<String, Any?>
    ) {
        val keys = value.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val variable = (prefix + "_" + key)
                .replace(Regex("[^A-Za-z0-9_]"), "_")
            when (val item = value.opt(key)) {
                is JSONObject -> {
                    destination[variable] = item.toString()
                    storeJsonVariables(variable, item, destination)
                }
                is JSONArray -> {
                    destination[variable] = item.toString()
                    for (index in 0 until item.length()) {
                        when (val entry = item.opt(index)) {
                            is JSONObject -> storeJsonVariables("${variable}_${index}", entry, destination)
                            is JSONArray -> destination["${variable}_${index}"] = entry.toString()
                            JSONObject.NULL -> destination["${variable}_${index}"] = null
                            else -> destination["${variable}_${index}"] = entry
                        }
                    }
                }
                JSONObject.NULL -> destination[variable] = null
                else -> destination[variable] = item
            }
        }
    }

    private fun refreshEmulatorStateVariables(requireRunning: Boolean = false) {
        synchronized(simulatorStateLock) {
            if (requireRunning && !running) {
                return
            }

            val snapshot = try {
                simulatorStateProvider()?.let { JSONObject(it) }
            } catch (_: Throwable) {
                null
            }
            val content = snapshot?.optJSONObject("content")
            val elm = content?.optJSONObject("elm327")
            val protocol = elm?.optInt("protocol", -1)?.takeIf { it >= 0 } ?: run {
                try {
                    libautodiag.getProtocol().takeIf { it >= 0 } ?: 6
                } catch (_: Throwable) {
                    6
                }
            }
            val spaces = elm?.optBoolean("spaces", true) ?: true
            val headers = elm?.optBoolean("headers", false) ?: false
            val protocolName = try {
                libautodiag.getProtocolString(protocol)?.takeIf { it.isNotBlank() }
                    ?: elm?.optString("protocolName", "")
                    ?: ""
            } catch (_: Throwable) {
                elm?.optString("protocolName", "") ?: ""
            }

            val nextVariables = mutableMapOf<String, Any?>(
                "sim" to (snapshot?.toString() ?: "{}"),
                "sim_json" to (snapshot?.toString() ?: "{}"),
                "sim_schema" to (snapshot?.optString("schema", "autodiag/sim/any") ?: "autodiag/sim/any"),
                "sim_version" to (snapshot?.optDouble("version", 1.0) ?: 1.0),
                "sim_ignition" to (content?.optBoolean("ignition", false) ?: false),
                "sim_elm327" to (elm?.toString() ?: "{}")
            )
            if (content != null) {
                storeJsonVariables("sim", content, nextVariables)
            }

            synchronized(variables) {
                simulatorVariableNames.forEach(variables::remove)
                variables.putAll(nextVariables)
                simulatorVariableNames.clear()
                simulatorVariableNames.addAll(nextVariables.keys)
            }

            expressionEngine.setManagedVariable("proto", protocol)
            expressionEngine.setManagedVariable("spaces", spaces)
            expressionEngine.setManagedVariable("headers", headers)
            expressionEngine.setManagedVariable("protostr", protocolName)
        }
    }
    private fun ByteArray.toHexString(spaces: Boolean): String {
        val separator = if (spaces) " " else ""
        return joinToString(separator) { "%02X".format(it.toInt() and 0xFF) }
    }

    private fun j1850Checksum(bytes: ByteArray): Byte {
        var crc = 0xFF
        for (byte in bytes) {
            crc = crc xor (byte.toInt() and 0xFF)
            repeat(8) {
                crc = if ((crc and 0x80) != 0) {
                    ((crc shl 1) xor 0x1D) and 0xFF
                } else {
                    (crc shl 1) and 0xFF
                }
            }
        }
        return (crc xor 0xFF).toByte()
    }

    private fun findEcuContainer(block: BlockController): EcuContainerBlockController? {
        var current: BlockController? = block
        while (current != null) {
            if (current is EcuContainerBlockController) return current
            current = current.parent
        }
        return null
    }

    private fun responseEndpoint(
        block: BlockController,
        requestContext: EcuRequestAddressContext
    ): String {
        val ecu = findEcuContainer(block) ?: return "receive:${block.id}"
        val endpoint = EcuAddressParser.expectedKindForProtocol(requestContext.protocol)?.let { kind ->
            val address = EcuAddressParser.selectResponseAddress(
                ecu.queryAddresses,
                ecu.responseAddress,
                requestContext.queryAddress,
                kind,
                requestContext.protocol
            )
            address?.let { "${kind.name}:$it" }
        }
        return endpoint ?: "ecu:${ecu.id}"
    }

    private fun currentAtshAddressContext(): EcuRequestAddressContext {
        val variableSnapshot = getVariablesSnapshot()
        val state = try {
            JSONObject(variableSnapshot["sim_elm327"] as? String ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val selectedProtocol = state.optInt("protocol", (variableSnapshot["proto"] as? Number)?.toInt() ?: 6)
        val effectiveProtocol = if (selectedProtocol == 0) {
            state.optInt("defaultProtocol", 6).takeIf { it > 0 } ?: 6
        } else {
            selectedProtocol
        }
        val can = state.optJSONObject("can") ?: JSONObject()
        return EcuRequestAddressing.fromElmState(
            effectiveProtocol,
            state.optString("customHeader", ""),
            state.optInt("testerAddress", 0xF1) and 0xFF,
            state.optInt("ecuAddress", 0xE8) and 0xFF,
            can.optInt("priority29Bits", 0x18) and 0xFF
        )
    }

    private fun matchesConfiguredEcuRequest(
        block: BlockController,
        requestContext: EcuRequestAddressContext
    ): Boolean {
        val ecu = findEcuContainer(block) ?: return true
        if (ecu.protocols.isNotEmpty() && requestContext.protocol !in ecu.protocols) return false
        return EcuAddressParser.matchesConfiguredAddresses(
            ecu.queryAddresses,
            ecu.responseAddress,
            requestContext.queryAddress,
            requestContext.ecuAddress,
            requestContext.addressKind,
            requestContext.protocol
        )
    }

    private fun currentDiagnosticProtocol(): Int {
        refreshEmulatorStateVariables()
        val variableSnapshot = getVariablesSnapshot()
        val selected = (variableSnapshot["proto"] as? Number)?.toInt() ?: 6
        if (selected != 0) return selected
        val state = try {
            JSONObject(variableSnapshot["sim_elm327"] as? String ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        return state.optInt("defaultProtocol", 6).takeIf { it > 0 } ?: 6
    }

    private fun executeVehicleCommandSend(
        block: VehicleCommandPayload,
        onOutput: ((ByteArray) -> Unit)?,
        signalSources: List<BlockController> = emptyList(),
        sourceBlock: BlockController? = null,
        requestAddressContext: EcuRequestAddressContext? = null,
        requestedObdCommands: List<String>? = null
    ) {
        refreshEmulatorStateVariables()
        val variableSnapshot = getVariablesSnapshot()
        val payload = block.buildResponsePayload(
            expressionEngine::interpolate,
            signalSources,
            expressionEngine::evaluateDoubleWithInput,
            requestedObdCommands
        )
        val protocol = (variableSnapshot["proto"] as? Number)?.toInt() ?: 6
        val spaces = variableSnapshot["spaces"] as? Boolean ?: true
        val headers = variableSnapshot["headers"] as? Boolean ?: false
        val eol = expressionEngine.getEol().ifEmpty { "\r\n" }
        val state = try {
            JSONObject(variableSnapshot["sim_elm327"] as? String ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val effectiveProtocol = if (protocol == 0) {
            state.optInt("defaultProtocol", 6).takeIf { it != 0 } ?: 6
        } else {
            protocol
        }
        val ecuAddress = state.optInt("ecuAddress", 0xE8) and 0xFF
        val testerAddress = state.optInt("testerAddress", 0xF1) and 0xFF
        val can11Bits = if (protocol == 0) {
            effectiveProtocol == 6 || effectiveProtocol == 8 || effectiveProtocol == 11 || effectiveProtocol == 12
        } else {
            state.optBoolean("isCan11Bits", effectiveProtocol == 6 || effectiveProtocol == 8 || effectiveProtocol == 11 || effectiveProtocol == 12)
        }
        val can29Bits = if (protocol == 0) {
            effectiveProtocol == 7 || effectiveProtocol == 9 || effectiveProtocol == 10
        } else {
            state.optBoolean("isCan29Bits", effectiveProtocol == 7 || effectiveProtocol == 9 || effectiveProtocol == 10)
        }
        val can = state.optJSONObject("can") ?: JSONObject()
        val autoFormat = can.optBoolean("autoFormat", true)
        val extendedAddressing = can.optBoolean("extendedAddressing", false)
        val extendedTarget = can.optInt("extendedAddressingTargetAddress", 0) and 0xFF
        val priority = can.optInt("priority29Bits", 0x18) and 0xFF

        val canProtocol = can11Bits || can29Bits
        if (block is SignalMultiplexerBlockController && block.optimizeMultipleObdPids && !canProtocol) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_multiplexer_optimized_requires_can)
            )
        }
        val frameData = VehicleCommandResponseFramer.split(payload, canProtocol)

        val ecuContainer = sourceBlock?.let(::findEcuContainer)
        if (ecuContainer != null && ecuContainer.protocols.isNotEmpty() &&
            effectiveProtocol !in ecuContainer.protocols
        ) {
            logDebug("SKIP VEHICLE COMMAND: proto=$effectiveProtocol not enabled in ECU ${ecuContainer.id}")
            return
        }

        val pathRequestAddressContext = requestAddressContext
            ?.takeIf { it.protocol == effectiveProtocol }
            ?: currentAtshAddressContext()
        val expectedAddressKind = EcuAddressParser.expectedKindForProtocol(effectiveProtocol)
        val responseAddressOverride = if (ecuContainer != null && expectedAddressKind != null) {
            EcuAddressParser.selectResponseAddress(
                ecuContainer.queryAddresses,
                ecuContainer.responseAddress,
                pathRequestAddressContext.queryAddress,
                expectedAddressKind,
                effectiveProtocol
            )
        } else {
            null
        }
        val headerBytes = when {
            can11Bits && responseAddressOverride != null -> byteArrayOf(
                ((responseAddressOverride shr 8) and 0x07).toByte(),
                responseAddressOverride.toByte()
            )
            can29Bits && responseAddressOverride != null -> byteArrayOf(
                ((responseAddressOverride ushr 24) and 0xFF).toByte(),
                ((responseAddressOverride ushr 16) and 0xFF).toByte(),
                ((responseAddressOverride ushr 8) and 0xFF).toByte(),
                (responseAddressOverride and 0xFF).toByte()
            )
            !canProtocol -> EcuRequestAddressing.responseHeader(
                pathRequestAddressContext,
                (responseAddressOverride ?: pathRequestAddressContext.ecuAddress ?: ecuAddress.toLong()).toInt()
            )
            can11Bits -> byteArrayOf(0x07, ecuAddress.toByte())
            else -> byteArrayOf(priority.toByte(), 0xDA.toByte(), testerAddress.toByte(), ecuAddress.toByte())
        } + if (extendedAddressing && (can11Bits || can29Bits)) byteArrayOf(extendedTarget.toByte()) else byteArrayOf()

        val lines = mutableListOf<String>()
        if (!headers && frameData.size > 1) {
            lines.add("%03d".format(payload.size))
        }

        frameData.forEachIndexed { index, originalFrame ->
            var frame = originalFrame
            if (canProtocol && !headers && autoFormat) {
                frame = VehicleCommandResponseFramer.removeProtocolControlInformation(frame)
            }
            if (!canProtocol && headers) {
                val dataWithChecksum = headerBytes + frame
                val checksum = if (effectiveProtocol in 1..2) {
                    byteArrayOf(j1850Checksum(dataWithChecksum))
                } else {
                    byteArrayOf(dataWithChecksum.fold(0) { total, byte ->
                        (total + (byte.toInt() and 0xFF)) and 0xFF
                    }.toByte())
                }
                frame = frame + checksum
            }
            val framePrefix = if (!headers && frameData.size > 1 && canProtocol) "$index:" else ""
            val header = if (headers) {
                val formatted = headerBytes.toHexString(spaces)
                if (can11Bits) formatted.removePrefix("0").replaceFirst(" ", "") else formatted
            } else {
                ""
            }
            val data = frame.toHexString(spaces)
            lines.add(framePrefix + header + (if (headers && spaces) " " else "") + data)
        }

        val output = (lines.joinToString(eol) + eol + ">").toByteArray(Charsets.ISO_8859_1)
        if (onOutput != null) {
            onOutput(output.copyOf())
        } else {
            synchronized(recvLock) {
                if (receiveEnabled && activeReceiveGeneration == recvGeneration) {
                    recvQueue.offerLast(OutputPacket(activeReceiveGeneration, output.copyOf()))
                }
            }
        }
        logDebug("EXEC VEHICLE COMMAND bytes=" + output.toDebugString())
    }

    private suspend fun execute(
        path: Path
    ) {
        val block =
            path.block

        val blockId =
            block.id

        val blockType =
            block.type

        logDebug("EXEC $blockType($blockId) path=${path.id}")

        if (block is EcuContainerBlockController && block.hasEcuAncestor()) {
            val reason = getString(R.string.sim_custom_serial_script_failure_reason_ecu_nested)
            block.markNestingViolation(reason)
            setBlockFailed(block, reason)
            advance(path, continueAfterFailure = true)
            return
        }

        val observedExecutions = recordBlockExecution(block)
        if (observedExecutions != null) {
            failExecutionRate(block, observedExecutions)
            return
        }

        try {
            block.applyConfigurationExpressions(expressionEngine)

            if (block is ContainerBlockController) {
                resetContainerChildren(block)
            }

            if (block is EcuContainerBlockController) {
                val currentProtocol = currentDiagnosticProtocol()
                if (block.protocols.isNotEmpty() && currentProtocol !in block.protocols) {
                    logDebug("SKIP ECU ${block.id}: proto=$currentProtocol allowed=${block.protocols}")
                    if (block.waitForProtocol) {
                        path.waitingForEcuProtocol = true
                        setBlockState(block, BlockController.State.IN_PROGRESS)
                        enterWait(path)
                        logDebug("WAIT ECU ${block.id}: proto=$currentProtocol allowed=${block.protocols}")
                    } else {
                        setBlockFailed(
                            block,
                            getString(
                                R.string.sim_custom_serial_script_failure_reason_ecu_protocol,
                                currentProtocol,
                                block.protocols.joinToString()
                            )
                        )
                        advance(path, continueAfterFailure = true)
                    }
                    return
                }
                val addressIssue = EcuAddressParser.validationIssue(
                    block.queryAddresses,
                    block.responseAddress,
                    listOf(currentProtocol)
                )
                if (addressIssue != null) {
                    val reasonResource = when (addressIssue) {
                        EcuAddressValidationIssue.INVALID_QUERY_ADDRESS ->
                            R.string.sim_custom_serial_script_ecu_invalid_request_address
                        EcuAddressValidationIssue.INVALID_RESPONSE_ADDRESS ->
                            R.string.sim_custom_serial_script_ecu_invalid_response_address
                        EcuAddressValidationIssue.MISSING_QUERY_ADDRESS ->
                            R.string.sim_custom_serial_script_ecu_missing_query_address
                        EcuAddressValidationIssue.MISSING_RESPONSE_ADDRESS ->
                            R.string.sim_custom_serial_script_ecu_missing_response_address
                        EcuAddressValidationIssue.QUERY_PROTOCOL_MISMATCH ->
                            R.string.sim_custom_serial_script_ecu_request_protocol_mismatch
                        EcuAddressValidationIssue.RESPONSE_PROTOCOL_MISMATCH ->
                            R.string.sim_custom_serial_script_ecu_response_protocol_mismatch
                    }
                    setBlockFailed(block, getString(reasonResource))
                    advance(path, continueAfterFailure = true)
                    return
                }
            }

            setBlockState(
                block,
                BlockController.State.IN_PROGRESS
            )

            when (block) {
                is StartBlockController -> {
                    setBlockState(
                        block,
                        BlockController.State.SUCCESS
                    )

                    advance(path)
                }
                is PathRouterBlockController -> {
                    lastRouterExecutionContexts[block.id] = RouterExecutionContext(
                        origin = path.origin,
                        routeAncestries = path.routeAncestries.mapTo(mutableSetOf()) { it.copy() },
                        outputHandler = path.outputHandler,
                        requestAddressContext = path.requestAddressContext,
                        vehicleCommandRequests = path.vehicleCommandRequests,
                        receiveGeneration = path.receiveGeneration
                    )
                    setBlockState(
                        block,
                        BlockController.State.SUCCESS
                    )

                    advance(path)
                }
                is LogBlockController -> {
                    appendLogToPanel(expressionEngine.interpolate(block.text), block.logLevel)

                    setBlockState(
                        block,
                        BlockController.State.SUCCESS
                    )

                    advance(path)
                }
                is VariableControllerBlockController -> {
                    synchronized(variables) {
                        block.evaluateDrives(expressionEngine)
                    }
                    setBlockState(block, BlockController.State.SUCCESS)
                    advance(path)
                    refreshReceiveMatchers()
                }
                is VariableWriteBlockController -> {
                    expressionEngine.setVariable(
                        block.variableName,
                        expressionEngine.evaluate(block.valueExpression)
                    )

                    setBlockState(
                        block,
                        BlockController.State.SUCCESS
                    )

                    advance(path)
                    refreshReceiveMatchers()
                }
                is ClientConnectedBlockController,
                is ClientDisconnectedBlockController -> {
                    val expectedEvent =
                        if (block is ClientConnectedBlockController) {
                            ClientEvent.CONNECTED
                        } else {
                            ClientEvent.DISCONNECTED
                        }

                    val eventIndex = clientEventQueue.indexOf(expectedEvent)

                    if (eventIndex >= 0) {
                        clientEventQueue.removeAt(eventIndex)

                        setBlockState(
                            block,
                            BlockController.State.SUCCESS
                        )

                        advance(path)
                    } else {
                        enterWait(
                            path,
                            deadlineAfter(block.timeoutMs)
                        )
                    }
                }
                is DelayBlockController -> {
                    enterWait(
                        path,
                        deadlineAfter(block.timeoutMs)
                    )
                }

                is SendBlockController -> {
                    executeSend(block, outputHandlerFor(path))

                    setBlockState(
                        block,
                        BlockController.State.SUCCESS
                    )

                    advance(path)
                }

                is VehicleCommandSendBlockController -> {
                    val isSignalSource = block is SignalSendBlockController ||
                        block is CustomSignalBlockController || block.customSignal != null
                    val isConsumedByMultiplexer = isSignalSource && controller.links.any { link ->
                        link.from == block.id && controller.blocks.any { target ->
                            target.id == link.to && target is SignalMultiplexerBlockController
                        }
                    }
                    if (!isConsumedByMultiplexer) {
                        executeVehicleCommandSend(
                            block,
                            outputHandlerFor(path),
                            sourceBlock = block,
                            requestAddressContext = path.requestAddressContext
                        )
                    }

                    setBlockState(
                        block,
                        BlockController.State.SUCCESS
                    )

                    advance(path)
                }

                is SignalMultiplexerBlockController -> {
                    when (evaluateGate(block)) {
                        BlockController.State.SUCCESS -> {
                            val sources = gateInputs(block)
                            executeVehicleCommandSend(
                                block,
                                outputHandlerFor(path),
                                sources,
                                sourceBlock = block,
                                requestAddressContext = path.requestAddressContext,
                                requestedObdCommands = path.vehicleCommandRequests
                            )
                            setBlockState(block, BlockController.State.SUCCESS)
                            advance(path)
                        }
                        BlockController.State.FAILED -> {
                            setBlockFailed(block, gateFailureReason(block))
                            advance(path)
                        }
                        null -> {
                            enterWait(path)
                            setBlockState(block, BlockController.State.IN_PROGRESS)
                        }
                        else -> {}
                    }
                }

                is ReceiveBlockBaseController -> {
                    path.requestAddressContext = null
                    path.vehicleCommandRequests = null
                    val isRoot = !hasIncomingLink(block)

                    val wakeTime = if (isRoot) {
                        Long.MAX_VALUE
                    } else {
                        deadlineAfter(block.timeoutMs)
                    }
                    enterWait(path, wakeTime)
                }

                is ContainerBlockController -> {
                    setBlockState(
                        block,
                        BlockController.State.IN_PROGRESS
                    )

                    val childBlocks =
                        controller.blocks.filter {
                            it.parent == block &&
                                it !is ShadowBlockController
                        }

                    val childRoots = containerGetRootBlocks(block)

                    when {
                        childBlocks.isEmpty() -> {
                            setBlockState(
                                block,
                                BlockController.State.SUCCESS
                            )
                        }
                        childRoots.isEmpty() -> {
                            controller.showNoExecutionEntryError()
                            failBlock(
                                path,
                                getString(R.string.sim_custom_serial_script_failure_reason_container_entry)
                            )
                        }
                        else -> {
                            for (child in childRoots) {
                                startedRootIds.add(child.id)
                                createPath(
                                    child,
                                    path.outputHandler,
                                    path.requestAddressContext,
                                    path.vehicleCommandRequests,
                                    path.routeAncestries
                                )
                            }
                            enterWait(path)
                        }
                    }
                }
                is GateBlockController -> {
                    evaluateGatePath(path)
                }
                is ShadowBlockController -> {
                    finishPath(path)
                }
            }
        } catch (
            e: TimeoutCancellationException
        ) {
            logDebug("EXEC $blockType($blockId) TIMEOUT(${(block as? TimedBlockController)?.timeoutMs ?: 0}ms)")

            failBlock(
                path,
                getString(
                    R.string.sim_custom_serial_script_failure_reason_execution_timeout,
                    blockType.name,
                    blockId
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logDebug("EXEC $blockType($blockId) EXCEPTION(${e.message})")
            val reason = (e as? SignalMergeException)?.issue?.let {
                controller.getString(it.messageResId, *it.formatArgs.toTypedArray())
            } ?: e.toString()
            failBlock(path, reason)
        }

        logDebug("EXEC END $blockType($blockId) path=${path.id}")
    }

    private fun isDescendant(
        block: BlockController,
        container: BlockController
    ): Boolean {
        var current = block.parent

        while (current != null) {
            if (current === container) {
                return true
            }

            current = current.parent
        }

        return false
    }

    private fun sendPathOutput(
        path: Path,
        onOutput: ((ByteArray) -> Unit)?,
        response: ByteArray
    ) {
        synchronized(recvLock) {
            if (!receiveEnabled || path.receiveGeneration != recvGeneration) {
                logDebug(
                    "DROP STALE OUTPUT path=${path.id} block=${path.block.id} " +
                        "pathGeneration=${path.receiveGeneration} currentGeneration=$recvGeneration"
                )
                return
            }

            val data = response.copyOf()
            if (onOutput != null) {
                onOutput(data)
            } else {
                recvQueue.offerLast(OutputPacket(path.receiveGeneration, data))
            }
        }
    }

    private fun outputHandlerFor(path: Path): (ByteArray) -> Unit {
        val onOutput = path.outputHandler
        return { response -> sendPathOutput(path, onOutput, response) }
    }

    private suspend fun executeSend(
        block: SendBlockController,
        onOutput: ((ByteArray) -> Unit)?
    ) {
        val text = expressionEngine.interpolate(block.text)

        val bytes =
            if (block.interpretEscapes) {
                BlockController.parseEscapedBytes(
                    text
                )
            } else {
                text.toByteArray(
                    Charsets.ISO_8859_1
                )
            }

        logDebug("EXEC SEND bytes=" + bytes.toDebugString())

        if (onOutput != null) {
            onOutput(bytes.copyOf())
        } else {
            synchronized(recvLock) {
                if (receiveEnabled && activeReceiveGeneration == recvGeneration) {
                    recvQueue.offerLast(OutputPacket(activeReceiveGeneration, bytes.copyOf()))
                }
            }
        }

        logDebug("EXEC SEND QUEUE -> ")
    }

    private fun ByteArray.toDebugString(): String {
        return buildString {
            for (
                byte in this@toDebugString
            ) {
                val value =
                    byte.toInt() and 0xFF

                when (value) {
                    0x0D ->
                        append("\\r")

                    0x0A ->
                        append("\\n")

                    0x09 ->
                        append("\\t")

                    0x00 ->
                        append("\\0")

                    0x5C ->
                        append("\\\\")

                    else -> {
                        if (
                            value in
                            0x20..0x7E
                        ) {
                            append(
                                value.toChar()
                            )
                        } else {
                            append(
                                "\\x%02X".format(
                                    value
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    private fun matchVehicleCommandReceiveTriggers(
        block: VehicleCommandsReceiveBlockController,
        bytes: ByteArray,
        requireRunning: Boolean = false
    ): VehicleCommandReceiveMatch {
        refreshEmulatorStateVariables(requireRunning)
        val variableSnapshot = getVariablesSnapshot()
        val elm = try {
            JSONObject(variableSnapshot["sim_elm327"] as? String ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
        val spaces = elm.optBoolean("spaces", variableSnapshot["spaces"] as? Boolean ?: true)
        val lineEnding = expressionEngine.getEol()
        val rawInput = bytes.toString(Charsets.ISO_8859_1).trim()
        val protocol = elm.optInt("protocol", -1).takeIf { it >= 0 } ?: currentDiagnosticProtocol()
        val effectiveProtocol = if (protocol == 0) {
            elm.optInt("defaultProtocol", currentDiagnosticProtocol()).takeIf { it > 0 } ?: currentDiagnosticProtocol()
        } else {
            protocol
        }
        val commandInput = rawInput
        val isCan11Bits = elm.optBoolean(
            "isCan11Bits",
            effectiveProtocol == 6 || effectiveProtocol == 8 || effectiveProtocol == 11 || effectiveProtocol == 12
        )
        val isCan29Bits = elm.optBoolean(
            "isCan29Bits",
            effectiveProtocol == 7 || effectiveProtocol == 9 || effectiveProtocol == 10
        )
        val canProtocol = VehicleCommandQueryParser.isCanProtocol(
            protocol,
            isCan11Bits,
            isCan29Bits
        )
        val can = elm.optJSONObject("can") ?: JSONObject()
        val autoFormat = can.optBoolean("autoFormat", true)
        logDebug(
            "protocol=$protocol isCan11Bits=$isCan11Bits isCan29Bits=$isCan29Bits " +
                "canProtocol=$canProtocol autoFormat=$autoFormat rawInput=$rawInput"
        )
        val query = VehicleCommandQueryParser.normalizeForMatching(
            commandInput,
            canProtocol,
            autoFormat,
            can.optBoolean("extendedAddressing", false)
        ) ?: return VehicleCommandReceiveMatch(emptyList(), emptyList())
        logDebug("query=$query")
        val requests = VehicleCommandQueryParser.parse(query, lineEnding)
        if (requests.isEmpty()) return VehicleCommandReceiveMatch(emptyList(), emptyList())

        val candidates = requests.flatMap { request ->
            val formatted = VehicleCommandQueryParser.format(request, spaces)
            val alternate = VehicleCommandQueryParser.format(request, !spaces)
            listOf(
                request,
                formatted,
                alternate,
                request + lineEnding,
                formatted + lineEnding,
                alternate + lineEnding,
                request + "\r",
                request + "\r\n",
                formatted + "\r",
                formatted + "\r\n",
                alternate + "\r",
                alternate + "\r\n"
            )
        }.distinct()

        val matchedTriggers = block.commands.mapIndexedNotNull { index, trigger ->
            if (!trigger.enabled) return@mapIndexedNotNull null
            val expected = expressionEngine.interpolate(trigger.command)
            if (candidates.any { candidate ->
                    block.recvMatches(
                        candidate.toByteArray(Charsets.ISO_8859_1),
                        expected
                    )
                }
            ) {
                index to trigger
            } else {
                null
            }
        }
        return VehicleCommandReceiveMatch(matchedTriggers, requests)
    }

    private fun advanceVehicleCommandsReceive(
        path: Path,
        matched: List<Pair<Int, VehicleCommandReceiveTrigger>>
    ) {
        val receive = path.block as? VehicleCommandsReceiveBlockController ?: return
        val targetIds = matched.mapNotNull { (_, trigger) ->
            trigger.targetId
        }.distinct()

        if (receive.commands.size <= 1) {
            advance(path)
            return
        }

        if (targetIds.isEmpty()) {
            failBlock(
                path,
                getString(R.string.sim_custom_serial_script_failure_reason_vehicle_command_no_targets)
            )
            return
        }

        val receiveBlock = path.block
        val origin = path.origin
        val outputHandler = path.outputHandler
        targetIds.forEachIndexed { index, targetId ->
            val branch = if (index == 0) {
                path
            } else {
                Path(
                    id = nextPathId++,
                    origin = origin,
                    block = receiveBlock,
                    state = State.READY,
                    outputHandler = outputHandler,
                    requestAddressContext = path.requestAddressContext,
                    vehicleCommandRequests = path.vehicleCommandRequests,
                    receiveGeneration = path.receiveGeneration,
                    routeAncestries = path.routeAncestries.mapTo(mutableSetOf()) { it.copy() }
                ).also(paths::add)
            }
            advance(branch, selectedTargetIds = setOf(targetId))
        }
    }

    private fun receiveMismatchReason(receive: ReceiveBlockBaseController, bytes: ByteArray): String {
        val received = bytes.toDebugString()
        return if (receive is VehicleCommandsReceiveBlockController) {
            val expected = receive.commands
                .filter { it.enabled }
                .joinToString(", ") {
                    runCatching { expressionEngine.interpolate(it.command) }.getOrDefault(it.command)
                }
                .ifBlank { getString(R.string.sim_custom_serial_script_failure_reason_no_enabled_commands) }
            getString(
                R.string.sim_custom_serial_script_failure_reason_vehicle_command_mismatch,
                expected,
                received
            )
        } else {
            getString(
                R.string.sim_custom_serial_script_failure_reason_receive_mismatch,
                runCatching { expressionEngine.interpolate(receive.text) }.getOrDefault(receive.text),
                received
            )
        }
    }

    private suspend fun handleReceive(
        bytes: ByteArray,
        onOutput: ((ByteArray) -> Unit)?
    ) {
        if (!running) {
            return
        }

        logDebug("EXEC RECV ${bytes.size} bytes: " + bytes.toDebugString())
        refreshEmulatorStateVariables()
        val requestContext = currentAtshAddressContext()
        val emittedResponses = mutableSetOf<Pair<String, List<Byte>>>()

        fun outputHandlerFor(path: Path): (ByteArray) -> Unit {
            val endpoint = responseEndpoint(path.block, requestContext)
            return { response ->
                val key = endpoint to response.toList()
                if (emittedResponses.add(key)) {
                    sendPathOutput(path, onOutput, response)
                } else {
                    logDebug("EXEC RECV SUPPRESS DUPLICATE RESPONSE endpoint=$endpoint")
                }
            }
        }

        val waitingPaths =
            paths
                .filter {
                    it.state == State.WAIT &&
                        it.block is ReceiveBlockBaseController
                }
                .toList()

        for (path in waitingPaths) {
            if (!running) break
            if (path !in paths || path.state != State.WAIT) continue
            val receive = path.block as ReceiveBlockBaseController
            val vehicleCommandBlock = receive as? VehicleCommandsReceiveBlockController
            if (vehicleCommandBlock != null && !matchesConfiguredEcuRequest(vehicleCommandBlock, requestContext)) {
                logDebug(
                    "EXEC RECV SKIP ${vehicleCommandBlock.id}: query address " +
                        requestContext.queryAddress.toString(16).uppercase() +
                        " ECU address " + requestContext.ecuAddress?.toString(16)?.uppercase().orEmpty()
                )
                continue
            }
            val vehicleCommandMatch = if (vehicleCommandBlock != null) {
                try {
                    matchVehicleCommandReceiveTriggers(vehicleCommandBlock, bytes)
                } catch (e: Exception) {
                    logDebug("Cannot evaluate vehicle command pattern in block ${path.block.id}: ${e.message}")
                    failBlock(path, e.toString())
                    continue
                }
            } else {
                null
            }
            val matchedVehicleCommands = vehicleCommandMatch?.triggers
            val matched = if (vehicleCommandBlock != null) {
                matchedVehicleCommands.orEmpty().isNotEmpty()
            } else {
                try {
                    receiveMatches(
                        receive,
                        bytes,
                        expressionEngine.interpolate(receive.text)
                    )
                } catch (e: Exception) {
                    logDebug("Cannot evaluate receive expression for block " + path.block.id + ": " + e.message)
                    failBlock(path, e.toString())
                    continue
                }
            }

            if (matched) {
                if (vehicleCommandBlock != null) {
                    path.requestAddressContext = requestContext
                    path.vehicleCommandRequests = vehicleCommandMatch?.requests
                }
                path.outputHandler = outputHandlerFor(path)
                logDebug("EXEC RECV MATCH ${path.block.type}(${path.block.id}) path=${path.id}")
                setBlockState(path.block, BlockController.State.SUCCESS)
                if (vehicleCommandBlock != null) {
                    advanceVehicleCommandsReceive(path, matchedVehicleCommands.orEmpty())
                } else {
                    advance(path)
                }
            } else if (receive.restartOnUnmatch) {
                if (restartReceivePath(path)) {
                    if (hasGateAfter(path.block)) {
                        failBlock(path, receiveMismatchReason(receive, bytes))
                    } else {
                        path.state = State.FINISHED
                        setBlockState(path.block, BlockController.State.IN_PROGRESS)
                    }
                }
            } else {
                val isRoot = !hasIncomingLink(path.block)
                if (isRoot) {
                    setBlockState(path.block, BlockController.State.IN_PROGRESS)
                    logDebug("EXEC RECV ${path.block.type}(${path.block.id}) path=${path.id} keeping WAIT_RECV")
                } else {
                    failBlock(path, receiveMismatchReason(receive, bytes))
                }
            }
        }

        paths.removeAll {
            it.state == State.FINISHED
        }

        refreshReceiveMatchers()

        if (paths.isEmpty()) {
            stopExecutionWorkers()
            stopReceiveAfterDrain()
            refreshReceiveMatchers()
            listener?.onRunStateChanged(running)
            return
        }

        handleTick()
    }

    internal fun isCurrentTimeout(path: Path, blockId: Int, waitGeneration: Long): Boolean =
        path.state == State.WAIT &&
            path.block.id == blockId &&
            path.waitGeneration == waitGeneration

    private suspend fun handleTimeout(
        pathId: Int,
        blockId: Int,
        waitGeneration: Long
    ) {
        if (!running) {
            return
        }

        val path =
            paths.find {
                it.id == pathId
            } ?: return

        if (!isCurrentTimeout(path, blockId, waitGeneration)) {
            return
        }

        appendLog(
            getString(
                R.string.log_sim_custom_serial_script_timeout,
                path.block.type,
                path.block.id
            ),
            LogLevel.ERROR
        )

        logDebug(
            "${path.block.type} TIMEOUT " +
                "path=${path.id} " +
                "block=${path.block.id} " +
                "timeout=${(path.block as? TimedBlockController)?.timeoutMs ?: 0}ms"
        )

        failBlock(
            path,
            getString(
                R.string.sim_custom_serial_script_failure_reason_timeout,
                (path.block as? TimedBlockController)?.timeoutMs ?: 0
            )
        )

        paths.removeAll {
            it.state == State.FINISHED
        }

        refreshReceiveMatchers()

        if (paths.isEmpty()) {
            stopExecutionWorkers()
            stopReceiveAfterDrain()
            refreshReceiveMatchers()
            listener?.onRunStateChanged(running)
        }
    }

    private suspend fun restartReceivePath(path: Path): Boolean {
        val receive = path.block as? ReceiveBlockBaseController ?: return false
        val observedExecutions = recordBlockExecution(receive)
        if (observedExecutions != null) {
            failExecutionRate(receive, observedExecutions)
            return false
        }

        val wakeTime = if (hasIncomingLink(receive) && receive.timeoutMs > 0) {
            deadlineAfter(receive.timeoutMs)
        } else {
            Long.MAX_VALUE
        }

        paths.add(
            Path(
                id = nextPathId++,
                origin = path.origin,
                block = receive,
                state = State.WAIT,
                receiveGeneration = path.receiveGeneration,
                waitGeneration = 1L,
                wakeTime = wakeTime,
                outputHandler = path.outputHandler,
                requestAddressContext = null,
                waitTimeoutMs = receive.timeoutMs,
                waitHasIncomingLink = hasIncomingLink(receive),
                routeAncestries = path.routeAncestries.mapTo(mutableSetOf()) { it.copy() }
            )
        )
        logDebug("RESTART RECV ${receive.id} after unmatch/timeout")
        return true
    }

    private fun advance(
        path: Path,
        continueAfterFailure: Boolean = false,
        selectedTargetIds: Set<Int>? = null
    ) {
        logDebug(
            "ADVANCE ${path.block.type}(${path.block.id}) path=${path.id}"
        )

        val fromId = path.block.id
        val currentBlockFailed =
            path.block.state == BlockController.State.FAILED

        val nextBlocks =
            controller.links
                .filter {
                    it.from == fromId &&
                        (selectedTargetIds == null || it.to in selectedTargetIds) &&
                        (
                            (path.block as? PathRouterBlockController)?.let { router ->
                                it.to !in router.disabledPathTargets
                            } ?: true
                            )
                }
                .mapNotNull { link ->
                    controller.blocks.find {
                        it.id == link.to && it !is ShadowBlockController
                    }
                }

        if (nextBlocks.isEmpty()) {
            onPathEnded(path)
            return
        }

        val eligibleBlocks = nextBlocks

        if (eligibleBlocks.isEmpty()) {
            finishPath(path)
            logDebug(
                "PATH FINISHED after failed block $fromId path=${path.id}"
            )
            return
        }

        val routeAncestriesByTarget = eligibleBlocks.associate { block ->
            block.id to routeAncestriesForTarget(path, block.id)
        }
        val firstBlock = eligibleBlocks.first()
        val firstRouteAncestries = routeAncestriesByTarget.getValue(firstBlock.id)

        if (isGate(firstBlock)) {
            val existingPath =
                findPath(firstBlock)

            if (existingPath != null &&
                existingPath !== path
            ) {
                existingPath.routeAncestries.addAll(firstRouteAncestries)
                logDebug(
                    "MERGE PATH ${path.id} INTO GATE " +
                        "${existingPath.id} " +
                        "BLOCK ${firstBlock.id}"
                )

                finishPath(path)
                if (firstBlock is SignalMultiplexerBlockController) {
                    evaluateSignalMultiplexerPath(existingPath)
                } else {
                    evaluateGatePath(existingPath)
                }
                return
            }
        }

        path.routeAncestries = firstRouteAncestries
        path.block = firstBlock
        path.waitingForEcuProtocol = false
        path.state = State.READY
        refreshReceiveMatchers()

        for (block in eligibleBlocks.drop(1)) {
            if (isGate(block)) {
                val existingPath =
                    findPath(block)

                if (existingPath != null) {
                    existingPath.routeAncestries.addAll(routeAncestriesByTarget.getValue(block.id))
                    logDebug(
                        "MERGE NEW BRANCH INTO GATE " +
                            "${existingPath.id} " +
                            "BLOCK ${block.id}"
                    )

                    if (block is SignalMultiplexerBlockController) {
                        evaluateSignalMultiplexerPath(existingPath)
                    } else {
                        evaluateGatePath(existingPath)
                    }
                } else {
                    createPath(
                        block,
                        path.outputHandler,
                        path.requestAddressContext,
                        path.vehicleCommandRequests,
                        routeAncestriesByTarget.getValue(block.id)
                    )
                }
            } else {
                createPath(
                    block,
                    path.outputHandler,
                    path.requestAddressContext,
                    path.vehicleCommandRequests,
                    routeAncestriesByTarget.getValue(block.id)
                )
            }
        }
    }

    private fun routeAncestriesForTarget(path: Path, targetId: Int): MutableSet<RouteAncestry> {
        val router = path.block as? PathRouterBlockController
        val edge = router?.let { RouterPathEdge(it.id, targetId) }
        return path.routeAncestries.mapTo(mutableSetOf()) { ancestry ->
            ancestry.copy(
                edges = if (edge == null) ancestry.edges else ancestry.edges + edge,
                visitedBlockIds = ancestry.visitedBlockIds + targetId
            )
        }
    }

    private fun finishPath(path: Path) {
        path.state = State.FINISHED
        refreshReceiveMatchers()
        path.block.parent?.let(::setBlockStateBackPropagate)
        logDebug("PATH FINISHED ${path.id}")
    }

    private fun onPathEnded(path: Path) {
        finishPath(path)
    }

    private fun resolveBlockId(
        id: Int
    ): BlockController? {
        return controller.blocks.find {
            it.id == id
        }
    }

    private fun resolveBlock(blockAny: Any): BlockController {
        return when (blockAny) {
            is Int ->
                resolveBlockId(blockAny)
                    ?: throw IllegalArgumentException(
                        "Block not found: id=$blockAny"
                    )

            is BlockController ->
                blockAny

            else ->
                throw IllegalArgumentException(
                    "Invalid block type: " +
                        "${blockAny::class.java.name}"
                )
        }
    }

    private fun createPath(
        blockAny: Any,
        outputHandler: ((ByteArray) -> Unit)? = null,
        requestAddressContext: EcuRequestAddressContext? = null,
        vehicleCommandRequests: List<String>? = null,
        routeAncestries: Set<RouteAncestry> = setOf(RouteAncestry(emptySet(), emptySet())),
        origin: BlockController? = null
    ) {
        val block = resolveBlock(blockAny)
        if (block is ShadowBlockController) return
        val path =
            Path(
                id = nextPathId++,
                block = block,
                origin = origin ?: block,
                outputHandler = outputHandler,
                requestAddressContext = requestAddressContext,
                vehicleCommandRequests = vehicleCommandRequests,
                receiveGeneration = activeReceiveGeneration,
                routeAncestries = routeAncestries.mapTo(mutableSetOf()) {
                    it.copy(visitedBlockIds = it.visitedBlockIds + block.id)
                }
            )

        paths.add(path)

        logDebug("CREATE PATH ${block.type}(${block.id}) path=${path.id}")
    }

    fun isRunning(): Boolean {
        return running
    }

    fun getVariablesSnapshot(): Map<String, Any?> {
        return synchronized(variables) {
            variables.toSortedMap()
        }
    }

    fun previewVariableDrives(
        inputValue: Double,
        drives: List<VariableDrive>
    ): Map<String, VariableDrivePreview> =
        evaluateVariableDrivePreviews(
            drives,
            inputValue,
            getVariablesSnapshot(),
            controller::getEol
        )

    fun evaluateNumericExpression(expression: String): Double? {
        val value = runCatching { expressionEngine.evaluate(expression) }.getOrNull()
        return when (value) {
            is Number -> value.toDouble().takeIf { it.isFinite() }
            is String -> value.trim().toDoubleOrNull()?.takeIf { it.isFinite() }
            else -> null
        }
    }

    fun evaluateDisplayExpression(expression: String): String {
        if (expression.isBlank()) return ""
        val evaluated = runCatching {
            expressionEngine.toText(expressionEngine.evaluate(expression))
        }.getOrNull()
        return evaluated ?: runCatching {
            expressionEngine.interpolate(expression)
        }.getOrDefault(expression)
    }

    fun evaluateSignalValueExpression(expression: String, input: Double): Double =
        expressionEngine.evaluateDoubleWithInput(expression, input)

    fun updateVariableController(block: VariableControllerBlockController) {
        synchronized(variables) {
            block.evaluateDrives(expressionEngine, advanceDiscreteDrives = false)
        }
    }

    fun formatVariableValue(value: Any?): String {
        return expressionEngine.toText(value)
    }

    private fun String.escape(): String {
        return this
            .replace(
                "\\",
                "\\\\"
            )
            .replace(
                "\r",
                "\\r"
            )
            .replace(
                "\n",
                "\\n"
            )
            .replace(
                "\t",
                "\\t"
            )
    }

    fun destroy() {
        advanceReceiveGeneration(enabled = false, stopRunning = true)
        listener?.onRunStateChanged(running)

        inputJob?.cancel()
        inputJob = null
        tickJob?.cancel()
        tickJob = null
        tickPendingGeneration.set(-1L)
        sendQueue.close()
        stateJob?.cancel()
        stateJob = null

        events.close()
        scope.cancel()
    }
}
