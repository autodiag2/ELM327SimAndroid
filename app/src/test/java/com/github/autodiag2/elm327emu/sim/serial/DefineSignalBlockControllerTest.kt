package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DefineSignalBlockControllerTest {
    @Test
    fun buildsAnObdSignalFromItsExampleResponse() {
        val block = DefineSignalBlockController(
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
        val block = DefineSignalBlockController(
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
    fun defineSignalConfigurationRoundTrips() {
        val block = DefineSignalBlockController(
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

        val restored = BlockController.fromJson(block.toJson(), block.id, null)

        assertTrue(restored is DefineSignalBlockController)
        assertEquals("410C0000", restored!!.text)
        assertEquals(1200.0, restored.signalValue, 0.0)
        assertEquals("OBD", restored.customSignal!!.messageType)
        assertEquals("RPM", restored.customSignal!!.name)
    }

    @Test
    fun rejectsValueOutsideConfiguredBitSpan() {
        val block = DefineSignalBlockController(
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

        assertTrue(error?.message.orEmpty().contains("cannot be represented"))
    }
}
