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
}
