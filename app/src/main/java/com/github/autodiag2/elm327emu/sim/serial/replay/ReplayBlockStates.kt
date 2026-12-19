package com.github.autodiag2.elm327emu.sim.serial.replay

import com.github.autodiag2.elm327emu.sim.serial.block.BlockController

/** Keeps replay visualization separate from the live script's execution state. */
internal class ReplayBlockStates {
    // Null means the editor should display the live model's states.
    private var states: MutableMap<Int, BlockController.State>? = null
    private var active = false

    @Synchronized
    fun start() {
        states = mutableMapOf()
        active = true
    }

    @Synchronized
    fun update(id: Int, state: BlockController.State): Boolean {
        if (!active) return false
        val previous = states?.put(id, state) ?: BlockController.State.IDLE
        return previous != state
    }

    @Synchronized
    fun stateFor(id: Int): BlockController.State? =
        states?.let { it[id] ?: BlockController.State.IDLE }

    @Synchronized
    fun stop() {
        active = false
    }

    @Synchronized
    fun clear() {
        active = false
        states = null
    }
}
