package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.sim.script.block.BlockController.State
import com.github.autodiag2.elm327emu.sim.script.block.BlockController.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScriptGateEvaluatorTest {
    @Test
    fun waitsForEveryInputBeforeEvaluating() {
        for (type in listOf(Type.AND, Type.OR, Type.XOR, Type.NOT, Type.JOIN, Type.SIGNAL_MULTIPLEXER)) {
            assertNull(ScriptGateEvaluator.evaluate(type, listOf(State.SUCCESS, State.IN_PROGRESS)))
            assertNull(ScriptGateEvaluator.evaluate(type, listOf(State.IDLE)))
        }
    }

    @Test
    fun evaluatesCompletedAndEmptyInputs() {
        val mixed = listOf(State.SUCCESS, State.FAILED)
        assertEquals(State.FAILED, ScriptGateEvaluator.evaluate(Type.AND, mixed))
        assertEquals(State.SUCCESS, ScriptGateEvaluator.evaluate(Type.OR, mixed))
        assertEquals(State.SUCCESS, ScriptGateEvaluator.evaluate(Type.XOR, mixed))
        assertEquals(State.FAILED, ScriptGateEvaluator.evaluate(Type.XOR, listOf(State.SUCCESS, State.SUCCESS)))
        assertEquals(State.FAILED, ScriptGateEvaluator.evaluate(Type.NOT, mixed))
        assertEquals(State.SUCCESS, ScriptGateEvaluator.evaluate(Type.NOT, listOf(State.FAILED)))
        assertEquals(State.FAILED, ScriptGateEvaluator.evaluate(Type.SIGNAL_MULTIPLEXER, mixed))
        assertEquals(State.SUCCESS, ScriptGateEvaluator.evaluate(Type.SIGNAL_MULTIPLEXER, listOf(State.SUCCESS)))
        assertEquals(State.SUCCESS, ScriptGateEvaluator.evaluate(Type.JOIN, emptyList()))
        assertEquals(State.SUCCESS, ScriptGateEvaluator.evaluate(Type.AND, emptyList()))
        for (type in listOf(Type.OR, Type.XOR, Type.NOT, Type.SIGNAL_MULTIPLEXER)) {
            assertEquals(State.FAILED, ScriptGateEvaluator.evaluate(type, emptyList()))
        }
    }
}
