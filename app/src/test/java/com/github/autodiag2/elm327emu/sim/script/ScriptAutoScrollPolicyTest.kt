package com.github.autodiag2.elm327emu.sim.script

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptAutoScrollPolicyTest {
    @Test
    fun scrollsTowardEdgesAndStopsInTheMiddle() {
        assertFalse(ScriptAutoScrollPolicy.isNearEdge(500f, 400f, 1000, 800))
        assertTrue(ScriptAutoScrollPolicy.isNearEdge(10f, 400f, 1000, 800))
        assertEquals(0f, ScriptAutoScrollPolicy.axisDelta(500f, 1000, 0.05f), 0.001f)
        assertEquals(45f, ScriptAutoScrollPolicy.axisDelta(0f, 1000, 0.05f), 0.001f)
        assertEquals(-45f, ScriptAutoScrollPolicy.axisDelta(1000f, 1000, 0.05f), 0.001f)
    }

    @Test
    fun clampsSpeedOutsideTheViewAndHandlesZeroSize() {
        assertEquals(45f, ScriptAutoScrollPolicy.axisDelta(-200f, 1000, 0.05f), 0.001f)
        assertEquals(-45f, ScriptAutoScrollPolicy.axisDelta(1200f, 1000, 0.05f), 0.001f)
        assertEquals(0f, ScriptAutoScrollPolicy.axisDelta(0f, 0, 0.05f), 0.001f)
        assertEquals(0f, ScriptAutoScrollPolicy.axisDelta(50f, 100, 0.05f), 0.001f)
    }
}
