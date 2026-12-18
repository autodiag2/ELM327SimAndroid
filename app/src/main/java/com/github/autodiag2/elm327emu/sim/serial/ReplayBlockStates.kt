package com.github.autodiag2.elm327emu.sim.serial

/** Keeps replay visualization separate from the live script's execution state. */
internal class ReplayBlockStates {
    private val states = mutableMapOf<Int, BlockController.State>()
    private var active = false

    @Synchronized
    fun start() {
        states.clear()
        active = true
    }

    @Synchronized
    fun update(id: Int, state: BlockController.State): Boolean {
        if (!active) return false
        val previous = states.put(id, state) ?: BlockController.State.IDLE
        return previous != state
    }

    @Synchronized
    fun stateFor(id: Int): BlockController.State? =
        if (active) states[id] ?: BlockController.State.IDLE else null

    @Synchronized
    fun stop() {
        active = false
        states.clear()
    }
}
