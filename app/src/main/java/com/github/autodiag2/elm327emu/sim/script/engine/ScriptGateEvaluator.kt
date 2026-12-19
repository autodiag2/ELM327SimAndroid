package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.sim.script.block.BlockController.State
import com.github.autodiag2.elm327emu.sim.script.block.BlockController.Type

/** Returns null while any input is still running or has not been evaluated. */
internal object ScriptGateEvaluator {
    fun evaluate(type: Type, inputs: List<State>): State? {
        if (inputs.any { it != State.SUCCESS && it != State.FAILED }) return null
        val successes = inputs.count { it == State.SUCCESS }
        val failed = inputs.size - successes
        return when (type) {
            Type.AND -> if (failed == 0) State.SUCCESS else State.FAILED
            Type.OR -> if (successes > 0) State.SUCCESS else State.FAILED
            Type.XOR -> if (successes == 1) State.SUCCESS else State.FAILED
            Type.NOT -> if (inputs.isNotEmpty() && successes == 0) State.SUCCESS else State.FAILED
            Type.SIGNAL_MULTIPLEXER -> if (inputs.isNotEmpty() && failed == 0) State.SUCCESS else State.FAILED
            Type.JOIN -> State.SUCCESS
            else -> null
        }
    }
}
