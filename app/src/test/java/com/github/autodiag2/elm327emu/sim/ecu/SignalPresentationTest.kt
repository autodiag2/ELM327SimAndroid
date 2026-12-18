package com.github.autodiag2.elm327emu.sim.ecu

import com.github.autodiag2.elm327emu.SimSignal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalPresentationTest {
    private fun signal(unit: String?, max: Double, step: Double = 1.0) =
        SimSignal("test", "Test", unit, 0.0, max, step, null)

    @Test
    fun hidesUnitsForSwitches() {
        val boolean = signal("BOOL", 10.0)
        assertTrue(boolean.isBooleanSignal)
        assertNull(boolean.displayUnit)

        val binary = signal("status", 1.0)
        assertTrue(binary.isBooleanSignal)
        assertNull(binary.displayUnit)
    }

    @Test
    fun keepsUnitsForNumericSignals() {
        val numeric = signal("V", 12.0)
        assertFalse(numeric.isBooleanSignal)
        assertEquals("V", numeric.displayUnit)
        assertNull(signal(" ", 12.0).displayUnit)
    }
}
