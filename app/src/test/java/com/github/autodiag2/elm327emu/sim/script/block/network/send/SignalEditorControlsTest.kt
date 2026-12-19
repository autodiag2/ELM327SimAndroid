package com.github.autodiag2.elm327emu.sim.script.block.network.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalEditorControlsTest {
    @Test
    fun parsesFiniteNumbersAndUsesFallbackForExpressions() {
        assertEquals(-2.5, parseSignalNumber(" -2.5 ", 0.0)!!, 0.0)
        assertEquals(12.0, parseSignalNumber("\$speed", 12.0)!!, 0.0)
        assertNull(parseSignalNumber("", 1.0))
        assertNull(parseSignalNumber("NaN", 1.0))
        assertNull(parseSignalNumber("Infinity", 1.0))
        assertNull(parseSignalNumber("\$speed", Double.NaN))
        assertFalse(SignalRangeInput(5.0, 4.0).isOrdered)
        assertFalse(SignalRangeInput(null, 4.0).isOrdered)
        assertTrue(SignalRangeInput(4.0, 4.0).isOrdered)
    }

    @Test
    fun mapsSliderPositionsWithinRange() {
        val range = SignalSliderRange(-2.0, 2.5, 1.0)
        assertEquals(5, range.steps)
        assertEquals(2, range.progressFor(0.1))
        assertEquals(-2.0, range.valueAt(-1), 0.0)
        assertEquals(2.5, range.valueAt(5), 0.0)
        assertEquals(2.5, range.valueAt(100), 0.0)
        assertEquals(100000, SignalSliderRange(0.0, 1e9, 0.01).steps)
        assertEquals(0, SignalSliderRange(1.0, 1.0, 0.1).steps)
    }

    @Test
    fun rejectsInvalidSliderRanges() {
        assertThrows(IllegalArgumentException::class.java) { SignalSliderRange(2.0, 1.0, 1.0) }
        assertThrows(IllegalArgumentException::class.java) { SignalSliderRange(0.0, 1.0, 0.0) }
        assertThrows(IllegalArgumentException::class.java) { SignalSliderRange(0.0, Double.NaN, 1.0) }
    }
}
