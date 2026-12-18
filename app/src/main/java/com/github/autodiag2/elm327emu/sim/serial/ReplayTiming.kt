package com.github.autodiag2.elm327emu.sim.serial

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.math.ceil

/** Recorded time measured from the first exchange, with clock changes kept monotonic. */
internal fun replayOffsets(timestamps: List<Long>): LongArray {
    if (timestamps.isEmpty()) return LongArray(0)
    val first = timestamps.first()
    var previous = 0L
    return LongArray(timestamps.size) { index ->
        val offset = (timestamps[index] - first).coerceAtLeast(previous)
        previous = offset
        offset
    }
}

internal fun shouldSkipReplayGap(previous: Long, next: Long, enabled: Boolean): Boolean =
    enabled && next - previous > REPLAY_GAP_THRESHOLD_MS

internal const val REPLAY_GAP_THRESHOLD_MS = 1_000L

/** Dispatch at recorded deadlines, accounting for time already spent processing. */
internal suspend fun playReplayTimeline(
    offsets: LongArray,
    clock: ReplayClock,
    skipGaps: () -> Boolean,
    wait: suspend (Long) -> Unit = { delay(it) },
    dispatch: (Int) -> Unit
) {
    for (index in offsets.indices) {
        currentCoroutineContext().ensureActive()
        val target = offsets[index]
        if (index > 0) {
            while (true) {
                if (shouldSkipReplayGap(offsets[index - 1], target, skipGaps())) {
                    clock.skipTo(target)
                    break
                }
                val remaining = target - clock.positionMs()
                if (remaining <= 0L) break
                wait(ceil(remaining / clock.speed()).toLong().coerceIn(1L, 16L))
                currentCoroutineContext().ensureActive()
            }
        }
        dispatch(index)
    }
}

/**
 * One monotonic clock drives both dispatch and the timeline. Time spent processing
 * an exchange counts towards the next deadline.
 */
internal class ReplayClock(private val nowNanos: () -> Long = System::nanoTime) {
    private var lastNanos = nowNanos()
    private var position = 0.0
    private var speed = 1.0
    private var running = false

    @Synchronized
    fun reset() {
        position = 0.0
        running = false
        lastNanos = nowNanos()
    }

    @Synchronized
    fun start() {
        position = 0.0
        lastNanos = nowNanos()
        running = true
    }

    private fun advance() {
        val now = nowNanos()
        if (running) position += (now - lastNanos).coerceAtLeast(0L) / 1_000_000.0 * speed
        lastNanos = now
    }

    @Synchronized
    fun setSpeed(value: Double) {
        advance()
        speed = if (value.isFinite() && value > 0) value else 1.0
    }

    @Synchronized
    fun positionMs(): Long {
        advance()
        return position.toLong()
    }

    @Synchronized
    fun positionNanos(): Long {
        advance()
        return (position * 1_000_000.0).toLong()
    }

    @Synchronized
    fun speed(): Double = speed

    @Synchronized
    fun skipTo(offset: Long) {
        advance()
        position = maxOf(position, offset.toDouble())
    }

    @Synchronized
    fun finishAt(offset: Long) {
        position = offset.toDouble()
        running = false
        lastNanos = nowNanos()
    }
}
