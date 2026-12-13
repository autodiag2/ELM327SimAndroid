package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertFalse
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
    fun rootStartBlocksAreTheOnlyStartBlocksWithoutIncomingPorts() {
        val root = StartBlockController(id = 1)
        val containerChild = StartBlockController(id = 2)
        val container = ContainerBlockController(children = mutableListOf(containerChild.id), id = 3)
        val ecuChild = StartBlockController(id = 4)
        val ecu = EcuContainerBlockController(children = mutableListOf(ecuChild.id), id = 5)

        assertTrue(root.isRootStartBlock(listOf(root, container, ecu)))
        assertFalse(containerChild.isRootStartBlock(listOf(root, containerChild, container)))
        assertFalse(ecuChild.isRootStartBlock(listOf(root, ecuChild, ecu)))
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
