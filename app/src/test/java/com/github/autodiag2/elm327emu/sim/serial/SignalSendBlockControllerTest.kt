package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalSendBlockControllerTest {
    @Test
    fun signalSendInheritsObdResponseBlock() {
        val block = SignalSendBlockController(
            signalPath = "SAEJ1979.engine_speed",
            signalValue = 1000.0
        )

        assertTrue(block is ObdResponseBlockController)
    }

    @Test
    fun customSliderRangeSurvivesJsonRoundTrip() {
        val block = SignalSendBlockController(
            signalPath = "SAEJ1979.engine_speed",
            signalValue = 1200.0,
            signalMinOverride = 500.0,
            signalMaxOverride = 2500.0
        )

        val restored = BlockController.fromJson(block.toJson(), block.id, null)

        assertTrue(restored is SignalSendBlockController)
        assertEquals(500.0, restored!!.signalMinOverride!!, 0.0)
        assertEquals(2500.0, restored.signalMaxOverride!!, 0.0)
    }

    @Test
    fun obdResponseBlockBuildsPayloadBeforeProtocolFormatting() {
        val block = ObdResponseBlockController(text = "41 0C 0F A0")

        val payload = block.buildResponsePayload { it }

        assertArrayEquals(
            byteArrayOf(0x41, 0x0C, 0x0F, 0xA0.toByte()),
            payload
        )
    }
}
