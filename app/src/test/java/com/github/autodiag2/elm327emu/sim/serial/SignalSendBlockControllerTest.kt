package com.github.autodiag2.elm327emu.sim.serial

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalSendBlockControllerTest {
    @Test
    fun signalSendIsAnObdResponseBlock() {
        val json = JSONObject()
            .put("id", 1)
            .put("type", "send_signal")
            .put(
                "content",
                JSONObject()
                    .put("name", "Engine speed")
                    .put("signalPath", "SAEJ1979.engine_speed")
                    .put("signalValue", 1000.0)
            )

        val block = BlockController.fromJson(json, 1, null)

        assertTrue(block is SignalSendBlockController)
        assertTrue(block is ObdResponseBlockController)
        assertEquals("SAEJ1979.engine_speed", block?.signalPath)
        assertEquals(1000.0, block?.signalValue ?: 0.0, 0.0)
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

    @Test
    fun obdSendRestoresAsAnObdResponseBlock() {
        val json = JSONObject()
            .put("id", 2)
            .put("type", "send_obd")
            .put(
                "content",
                JSONObject()
                    .put("name", "OBD response")
                    .put("text", "410C0FA0")
            )

        val block = BlockController.fromJson(json, 2, null)

        assertTrue(block is ObdResponseBlockController)
        assertEquals("410C0FA0", block?.text)
    }
}
