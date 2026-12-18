package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.sim.serial.BlockController.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayBlockStatesTest {
    @Test fun replayDisplaysTransitionsAndRestoresLiveState() {
        val states = ReplayBlockStates()
        assertNull(states.stateFor(1))
        assertFalse(states.update(1, State.FAILED))

        states.start()
        assertEquals(State.IDLE, states.stateFor(1))
        assertTrue(states.update(1, State.IN_PROGRESS))
        assertFalse(states.update(1, State.IN_PROGRESS))
        assertEquals(State.IN_PROGRESS, states.stateFor(1))
        assertEquals(State.IDLE, states.stateFor(2))
        assertTrue(states.update(1, State.SUCCESS))
        assertTrue(states.update(2, State.FAILED))
        assertTrue(states.update(1, State.IDLE))
        states.stop()
        assertNull(states.stateFor(1))

        states.start()
        assertEquals(State.IDLE, states.stateFor(2))
    }
}
