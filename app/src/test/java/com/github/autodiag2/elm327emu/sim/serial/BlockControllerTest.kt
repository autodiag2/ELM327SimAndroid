package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockControllerTest {
    @Test
    fun startBlockDoesNotOpenConfigurationWhenAdded() {
        assertFalse(StartBlockController().shouldOpenConfigurationOnAdd)
    }

    @Test
    fun gateBlocksDoNotOpenConfigurationWhenAdded() {
        assertFalse(JoinBlockController().shouldOpenConfigurationOnAdd)
    }

    @Test
    fun configurableBlocksOpenConfigurationWhenAdded() {
        assertTrue(DelayBlockController().shouldOpenConfigurationOnAdd)
    }
}
