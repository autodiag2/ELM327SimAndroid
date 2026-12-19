package com.github.autodiag2.elm327emu.sim.script

import com.github.autodiag2.elm327emu.sim.EmuInterface
import com.github.autodiag2.elm327emu.sim.script.engine.ScriptEngine
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns the live script's connection to the bridges. Replay uses a separate machine. */
internal class LiveScript(
    private val machine: ScriptEngine,
    private val provider: EmuInterface.Provider,
    private val stopReplayAndWait: suspend () -> Unit
) {
    private val transition = Mutex()
    private var managedEmu: EmuInterface? = null

    suspend fun start(overlay: Boolean) {
        // Replay preparation may itself be waiting for this lock to stop the live script.
        stopReplayAndWait()
        transition.withLock {
            if (managedEmu == null) managedEmu = provider.getEmu()
            updateOverlay(overlay)
            machine.start()
        }
    }

    fun updateOverlay(enabled: Boolean) {
        val managed = managedEmu ?: return
        provider.setEmu(if (enabled) ScriptOverlayEmu(machine, managed) else machine)
    }

    suspend fun stopAndWait() = transition.withLock {
        // The bridge may already be attached while the machine's Start event is queued.
        if (managedEmu == null && !machine.isRunning()) return@withLock
        managedEmu = null
        // A second tap can cancel replay while the live workers are shutting down.
        withContext(NonCancellable) {
            try {
                machine.stopAndWait()
            } finally {
                provider.resetEmu()
            }
        }
    }
}
