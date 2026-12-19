package com.github.autodiag2.elm327emu.sim.script.replay

import android.util.Log
import android.widget.Toast
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.EmulatorForegroundService
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogEntry
import com.github.autodiag2.elm327emu.log.LogEntryType
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.engine.ScriptEngine
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Schedules inputs against recorded time. Recorded outputs never delay dispatch. */
class LogReplayController(
    private val service: EmulatorForegroundService,
    private val scope: CoroutineScope,
    private val executionOutput: ScriptEngine.ExecutionOutput,
    private val prepareScript: suspend () -> JSONObject,
    private val onBlockStatesChanged: () -> Unit = {}
) {
    var logEntriesProvider: (suspend () -> List<LogEntry>)? = null
    private var timeline: ReplayTimelineView? = null
    // Accessed on the main thread along with the timeline view.
    private var timelineEntries: List<LogEntry> = emptyList()
    private var timelinePosition: (() -> Long)? = null
    private var timelinePlayed = 0
    private val clock = ReplayClock()
    private val blockStates = ReplayBlockStates()
    @Volatile private var job: Job? = null
    @Volatile private var running = false
    @Volatile var skipGaps = true

    fun setReplayTimelineView(view: ReplayTimelineView?) {
        timeline?.stopPlayback()
        timeline = view
        if (view != null && timelineEntries.isNotEmpty()) {
            view.setEntries(timelineEntries)
            val position = timelinePosition
            if (position != null) view.startPlayback(position, isPaused()) else view.setPlayedEntries(timelinePlayed)
        }
    }

    fun setSpeed(speed: Double) = clock.setSpeed(speed)

    fun isRunning(): Boolean = running
    fun isPaused(): Boolean = running && clock.isPaused
    fun isPlaying(): Boolean = running && !clock.isPaused

    fun pause() {
        if (!isPlaying()) return
        clock.pause()
        timeline?.stopPlayback()
        onBlockStatesChanged()
    }

    fun resume() {
        if (!isPaused()) return
        clock.resume()
        timelinePosition?.let { timeline?.startPlayback(it) }
        onBlockStatesChanged()
    }

    internal fun blockState(id: Int): BlockController.State? = blockStates.stateFor(id)

    internal fun clearBlockStates() = blockStates.clear()

    private fun onReplayBlockStateChanged(id: Int, state: BlockController.State) {
        if (blockStates.update(id, state)) onBlockStatesChanged()
    }

    fun start(overlay: Boolean, onFinished: () -> Unit, onError: (Throwable) -> Unit) {
        if (running) return
        clock.reset()
        running = true
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var session: ReplaySession? = null
            val played = AtomicInteger(0)
            try {
                withContext(Dispatchers.IO) {
                    val entries = logEntriesProvider?.invoke().orEmpty()
                        .filter { it.type != LogEntryType.NONE }
                    if (entries.isEmpty()) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(service, R.string.custom_serial_replay_no_log, Toast.LENGTH_SHORT).show()
                        }
                        return@withContext
                    }
                    val script = prepareScript()
                    val offsets = replayOffsets(entries.map { it.ts })
                    withContext(Dispatchers.Main) {
                        blockStates.start()
                        onBlockStatesChanged()
                        timeline?.setEntries(entries)
                    }
                    session = ReplaySession.create(
                        service, script, overlay, clock, executionOutput, ::onReplayBlockStateChanged
                    )
                    val output = ReplayOutput()
                    val drained = AtomicBoolean(false)
                    clock.start()
                    withContext(Dispatchers.Main) {
                        timelineEntries = entries
                        val position = {
                            val next = played.get().coerceAtMost(offsets.lastIndex)
                            val limit = if (played.get() >= offsets.size && !drained.get()) {
                                (offsets.last() - 1L).coerceAtLeast(0L)
                            } else offsets[next]
                            clock.positionMs().coerceAtMost(limit)
                        }
                        timelinePosition = position
                        timeline?.startPlayback(position, isPaused())
                    }

                    playReplayTimeline(offsets, clock, { skipGaps }) { index ->
                        val entry = entries[index]
                        when (entry.type) {
                            LogEntryType.RECV -> session!!.emu.submit(
                                entry.serial, entry.serial.size, 2000L, output::append
                            )
                            LogEntryType.SENT -> {
                                val actual = output.take(entry.serial.size)
                                if (actual != null && !actual.contentEquals(entry.serial) && BuildConfig.DEBUG) {
                                    Log.d("serial.LogReplay", "Replay output differs from recorded output")
                                }
                            }
                            LogEntryType.NONE -> Unit
                        }
                        played.set(index + 1)
                    }
                    session!!.awaitDrained()
                    clock.awaitPlaying()
                    clock.finishAt(offsets.last())
                    drained.set(true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                withContext(Dispatchers.Main) { onError(error) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        session?.close()
                    } finally {
                        clock.stop()
                        withContext(Dispatchers.Main) {
                            blockStates.stop()
                            onBlockStatesChanged()
                            timeline?.stopPlayback()
                            timeline?.setPlayedEntries(played.get())
                            timelinePlayed = played.get()
                            timelinePosition = null
                            running = false
                            job = null
                            onFinished()
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    suspend fun stopAndWait() {
        job?.cancelAndJoin()
    }
}

/** Responses are compared when already available, without stalling the replay clock. */
private class ReplayOutput {
    private val bytes = ByteArrayOutputStream()

    @Synchronized
    fun append(data: ByteArray) {
        if (bytes.size() + data.size > 1_048_576) bytes.reset()
        bytes.write(data)
    }

    @Synchronized
    fun take(count: Int): ByteArray? {
        if (bytes.size() < count) return null
        val all = bytes.toByteArray()
        bytes.reset()
        bytes.write(all, count, all.size - count)
        return all.copyOf(count)
    }
}
