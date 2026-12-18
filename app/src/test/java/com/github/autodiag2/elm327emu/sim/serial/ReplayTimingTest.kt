package com.github.autodiag2.elm327emu.sim.serial

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayTimingTest {
    private class Time {
        var nanos = 0L
        fun advance(ms: Long) { nanos += ms * 1_000_000L }
        fun ms() = nanos / 1_000_000L
    }

    @Test fun normalizesTimestampsWithoutReversingExchanges() {
        assertArrayEquals(longArrayOf(0, 20, 20, 50), replayOffsets(listOf(100, 120, 110, 150)))
        assertArrayEquals(longArrayOf(), replayOffsets(emptyList()))
    }

    @Test fun speedChangesPreserveElapsedTime() {
        val time = Time()
        val clock = ReplayClock { time.nanos }
        clock.start()
        time.advance(100)
        clock.setSpeed(4.0)
        time.advance(25)
        assertEquals(200L, clock.positionMs())
        assertEquals(200_000_000L, clock.positionNanos())
        clock.setSpeed(Double.NaN)
        time.advance(10)
        assertEquals(210L, clock.positionMs())
        clock.finishAt(210)
        time.advance(100)
        assertEquals(210L, clock.positionMs())
        clock.reset()
        assertEquals(0L, clock.positionNanos())
        time.advance(100)
        assertEquals(0L, clock.positionMs())
    }

    @Test fun gapThresholdIsStrictAndCanBeDisabled() {
        assertFalse(shouldSkipReplayGap(0, 1000, true))
        assertTrue(shouldSkipReplayGap(0, 1001, true))
        assertFalse(shouldSkipReplayGap(0, 5000, false))
    }

    @Test fun dispatchUsesSpeedAndCountsProcessingTime() = runBlocking {
        val time = Time()
        val clock = ReplayClock { time.nanos }
        clock.setSpeed(4.0)
        clock.start()
        val dispatched = mutableListOf<Long>()
        playReplayTimeline(
            longArrayOf(0, 400, 800), clock, { false },
            wait = { time.advance(it) }
        ) { index ->
            dispatched.add(time.ms())
            if (index == 0) time.advance(50)
        }
        assertEquals(listOf(0L, 100L, 200L), dispatched)
    }

    @Test fun skippingJumpsBothClockAndDispatch() = runBlocking {
        val time = Time()
        val clock = ReplayClock { time.nanos }
        clock.start()
        val positions = mutableListOf<Long>()
        val wallTimes = mutableListOf<Long>()
        playReplayTimeline(
            longArrayOf(0, 500, 5000, 5100), clock, { true },
            wait = { time.advance(it) }
        ) {
            positions.add(clock.positionMs())
            wallTimes.add(time.ms())
        }
        assertEquals(listOf(0L, 500L, 5000L, 5100L), positions)
        assertEquals(listOf(0L, 500L, 500L, 600L), wallTimes)
    }

    @Test fun disabledSkippingPreservesLongPauses() = runBlocking {
        val time = Time()
        val clock = ReplayClock { time.nanos }
        clock.start()
        playReplayTimeline(longArrayOf(0, 2000), clock, { false }, wait = { time.advance(it) }) { }
        assertEquals(2000L, time.ms())
    }
}
