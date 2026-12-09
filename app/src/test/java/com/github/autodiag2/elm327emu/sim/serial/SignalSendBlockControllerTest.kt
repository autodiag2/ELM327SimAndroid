package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertArrayEquals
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
    fun obdResponseBlockBuildsPayloadBeforeProtocolFormatting() {
        val block = ObdResponseBlockController(text = "41 0C 0F A0")

        val payload = block.buildResponsePayload { it }

        assertArrayEquals(
            byteArrayOf(0x41, 0x0C, 0x0F, 0xA0.toByte()),
            payload
        )
    }
}
