package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.R
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomSignalBlockControllerTest {
    @Test
    fun buildsAnObdSignalFromItsExampleResponse() {
        val block = CustomSignalBlockController(
            text = "410000",
            signalValue = 10.0,
            customSignal = CustomSignalConfig(
                name = "Example",
                min = 0.0,
                max = 15.0,
                step = 1.0,
                byteOffset = 2,
                bitOffset = 0,
                bitLength = 4
            )
        )

        assertArrayEquals(
            byteArrayOf(0x41, 0x00, 0x0A),
            block.buildResponsePayload({ it })
        )
    }

    @Test
    fun buildsACanPayloadWithoutObdServiceAndPidRestrictions() {
        val block = CustomSignalBlockController(
            text = "A055",
            signalValue = 5.0,
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 15.0,
                byteOffset = 0,
                bitOffset = 0,
                bitLength = 4,
                messageType = "CAN"
            )
        )

        assertArrayEquals(
            byteArrayOf(0xA5.toByte(), 0x55),
            block.buildResponsePayload({ it })
        )
    }

    @Test
    fun customSignalConfigurationRoundTrips() {
        val block = CustomSignalBlockController(
            name = "Engine speed",
            text = "410C0000",
            signalValue = 1200.0,
            customSignal = CustomSignalConfig(
                name = "RPM",
                unit = "rpm",
                min = 0.0,
                max = 4000.0,
                step = 10.0,
                byteOffset = 2,
                bitOffset = 0,
                bitLength = 16,
                messageType = "OBD"
            )
        )

        val json = block.toJson()
        assertEquals("custom_signal", json.getString("type"))
        val restored = BlockController.fromJson(json, block.id, null)
        assertTrue(restored is CustomSignalBlockController)
        val restoredSignal = restored as CustomSignalBlockController

        assertEquals("410C0000", restoredSignal.text)
        assertEquals(1200.0, restoredSignal.signalValue, 0.0)
        assertEquals("OBD", restoredSignal.customSignal!!.messageType)
        assertEquals("RPM", restoredSignal.customSignal!!.name)
    }

    @Test
    fun legacyDefineSignalJsonRemainsReadable() {
        val block = CustomSignalBlockController(
            text = "410000",
            customSignal = CustomSignalConfig()
        )
        val legacyJson = block.toJson().apply {
            put("type", "define_signal")
        }

        val restored = BlockController.fromJson(legacyJson, block.id, null)

        assertTrue(restored is CustomSignalBlockController)
    }

    @Test
    fun rejectsValueOutsideConfiguredBitSpan() {
        val block = CustomSignalBlockController(
            text = "410000",
            signalValue = 16.0,
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 16.0,
                byteOffset = 2,
                bitLength = 4
            )
        )

        val error = runCatching {
            block.buildResponsePayload({ it })
        }.exceptionOrNull()

        assertTrue(error is SignalMergeException)
        assertEquals(
            R.string.sim_custom_serial_script_signal_merge_value_outside_range,
            (error as SignalMergeException).issue.messageResId
        )
    }
}
