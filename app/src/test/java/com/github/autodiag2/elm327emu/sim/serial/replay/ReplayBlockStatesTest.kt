package com.github.autodiag2.elm327emu.sim.serial.replay

import com.github.autodiag2.elm327emu.sim.serial.block.BlockController.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayBlockStatesTest {
    @Test fun stopPreservesLastStatesAndIgnoresLateUpdatesUntilReplayRestarts() {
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
        assertTrue(states.update(3, State.IN_PROGRESS))
        states.stop()
        assertFalse(states.update(1, State.IDLE))
        assertEquals(State.SUCCESS, states.stateFor(1))
        assertEquals(State.FAILED, states.stateFor(2))
        assertEquals(State.IN_PROGRESS, states.stateFor(3))
        assertEquals(State.IDLE, states.stateFor(4))

        states.start()
        assertEquals(State.IDLE, states.stateFor(1))
        assertEquals(State.IDLE, states.stateFor(2))
        assertEquals(State.IDLE, states.stateFor(3))
    }

    @Test fun clearingForLiveScriptRestoresTheLiveModel() {
        val states = ReplayBlockStates()
        states.start()
        states.update(1, State.SUCCESS)
        states.stop()
        states.clear()
        assertNull(states.stateFor(1))
        assertNull(states.stateFor(2))
        assertFalse(states.update(1, State.FAILED))
    }
}
