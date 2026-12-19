package com.github.autodiag2.elm327emu.sim.script.block

import com.github.autodiag2.elm327emu.sim.script.block.DelayBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.JoinBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.EcuContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SendBlockController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockControllerTest {
    @Test
    fun blocksDoNotOpenConfigurationWhenAddedByDefault() {
        assertFalse(StartBlockController().shouldOpenConfigurationOnAdd)
        assertFalse(JoinBlockController().shouldOpenConfigurationOnAdd)
        assertFalse(DelayBlockController().shouldOpenConfigurationOnAdd)
        assertFalse(LogBlockController().shouldOpenConfigurationOnAdd)
    }

    @Test
    fun blockCanOptInToOpeningConfigurationWhenAdded() {
        val block = object : BlockController() {
            override val shouldOpenConfigurationOnAdd = true
        }

        assertTrue(block.shouldOpenConfigurationOnAdd)
    }

    @Test
    fun resettingBlockStateClearsFailureReason() {
        val block = DelayBlockController().apply {
            state = BlockController.State.FAILED
            failureReason = "Timed out after 500 ms."
        }

        block.resetState()

        assertEquals(BlockController.State.IDLE, block.state)
        assertNull(block.failureReason)
    }

    @Test
    fun startBlocksOnlyExposeOutgoingPortsInsideAndOutsideContainers() {
        val root = StartBlockController(id = 1)
        val container = ContainerBlockController(id = 3)
        val containerChild = StartBlockController(id = 2, parent = container)
        container.children.add(containerChild.id)
        val ecu = EcuContainerBlockController(id = 5)
        val ecuChild = StartBlockController(id = 4, parent = ecu)
        ecu.children.add(ecuChild.id)

        assertFalse(root.hasIncomingPort())
        assertFalse(containerChild.hasIncomingPort())
        assertFalse(ecuChild.hasIncomingPort())
        assertTrue(container.hasIncomingPort())
        assertTrue(ecu.hasIncomingPort())
        assertTrue(DelayBlockController().hasIncomingPort())
    }

    @Test
    fun advancedModeIsInheritedAndPersistedByBlocks() {
        val block = SendBlockController().apply {
            advancedModeEnabled = true
        }

        val restored = BlockController.fromJson(block.toJson(), block.id, null)!!

        assertTrue(block.hasAdvancedSettings)
        assertTrue(restored.hasAdvancedSettings)
        assertTrue(restored.advancedModeEnabled)
        assertFalse(StartBlockController().hasAdvancedSettings)
    }
}
