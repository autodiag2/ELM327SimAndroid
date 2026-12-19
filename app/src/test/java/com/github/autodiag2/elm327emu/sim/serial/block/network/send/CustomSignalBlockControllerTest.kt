package com.github.autodiag2.elm327emu.sim.serial.block.network.send

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.serial.block.BlockController
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
                bitOffset = 4,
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
                bitOffset = 4,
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
    fun allowsVehicleCommandSignalToTargetFirstByte() {
        val block = CustomSignalBlockController(
            text = "A055",
            signalValue = 165.0,
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 255.0,
                byteOffset = 0,
                bitOffset = 0,
                bitLength = 8
            )
        )
        assertArrayEquals(byteArrayOf(0xA5.toByte(), 0x55), block.buildResponsePayload({ it }))
    }

    @Test
    fun recognizesObdServiceAndPidHeaderForUiWarning() {
        assertTrue(isObdServiceResponse(byteArrayOf(0x41, 0x0C, 0x00)))
        assertFalse(isObdServiceResponse(byteArrayOf(0xA0.toByte(), 0x55)))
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
                messageType = "OBD",
                valueRangeManual = true,
                valueStepManual = true
            ),
            signalValueExpression = "\$input / 2"
        )

        val json = block.toJson()
        assertEquals("custom_signal", json.getString("type"))
        val restored = BlockController.fromJson(json, block.id, null)
        assertTrue(restored is CustomSignalBlockController)
        val restoredSignal = restored as CustomSignalBlockController

        assertEquals("410C0000", restoredSignal.text)
        assertEquals(1200.0, restoredSignal.signalValue, 0.0)
        assertEquals("VEHICLE_COMMAND", restoredSignal.customSignal!!.messageType)
        assertEquals("RPM", restoredSignal.customSignal!!.name)
        assertTrue(restoredSignal.customSignal!!.valueRangeManual)
        assertTrue(restoredSignal.customSignal!!.valueStepManual)
        assertEquals("\$input / 2", restoredSignal.signalValueExpression)
    }

    @Test
    fun vehicleCommandAcceptsGenericPayloadAndLegacyObdBlockType() {
        val block = VehicleCommandSendBlockController(
            name = "Vehicle command",
            text = "2EF19001"
        )

        assertArrayEquals(
            byteArrayOf(0x2E, 0xF1.toByte(), 0x90.toByte(), 0x01),
            block.buildResponsePayload({ it })
        )

        val json = block.toJson()
        assertEquals("vehicle_command", json.getString("type"))
        json.put("type", "send_obd")
        assertTrue(BlockController.fromJson(json, block.id, null) is VehicleCommandSendBlockController)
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
    fun encodesMultiByteSignalsUsingBigEndianMsbZeroConvention() {
        val block = CustomSignalBlockController(
            text = "410C0000",
            signalValue = 0x1234.toDouble(),
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 65535.0,
                byteOffset = 2,
                bitOffset = 0,
                bitLength = 16
            )
        )

        assertArrayEquals(
            byteArrayOf(0x41, 0x0C, 0x12, 0x34),
            block.buildResponsePayload({ it })
        )
    }

    @Test
    fun supportsLittleEndianLsbZeroConvention() {
        val block = CustomSignalBlockController(
            text = "410C0000",
            signalValue = 0x1234.toDouble(),
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 65535.0,
                byteOffset = 2,
                bitOffset = 0,
                bitLength = 16,
                byteOrder = SignalByteOrder.LITTLE_ENDIAN,
                bitOrder = SignalBitOrder.LSB0
            )
        )

        assertArrayEquals(
            byteArrayOf(0x41, 0x0C, 0x34, 0x12),
            block.buildResponsePayload({ it })
        )
    }

    @Test
    fun appliesValueExpressionWithInputVariable() {
        val block = CustomSignalBlockController(
            text = "410000",
            signalValue = 100.0,
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 255.0,
                byteOffset = 2,
                bitLength = 8
            ),
            signalValueExpression = "\$input / 4"
        )

        assertArrayEquals(
            byteArrayOf(0x41, 0x00, 0x19),
            block.buildResponsePayload({ it })
        )
    }

    @Test
    fun migratesLegacyFactorAndOffsetToValueExpression() {
        val block = CustomSignalBlockController(
            text = "41000000",
            signalValue = 20.0,
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 65535.0,
                byteOffset = 2,
                bitLength = 16
            )
        )
        val legacyJson = block.toJson().apply {
            getJSONObject("content").remove("signalValueExpression")
            getJSONObject("content").getJSONObject("customSignal").apply {
                remove("byteOrder")
                remove("bitOrder")
                put("factor", 0.5)
                put("offset", 10.0)
            }
        }

        val restored = BlockController.fromJson(legacyJson, block.id, null) as CustomSignalBlockController

        assertEquals("(\$input - 10.0) / 0.5", restored.signalValueExpression)
        assertEquals(SignalByteOrder.LITTLE_ENDIAN, restored.customSignal!!.byteOrder)
        assertEquals(SignalBitOrder.LSB0, restored.customSignal!!.bitOrder)
        assertArrayEquals(
            byteArrayOf(0x41, 0x00, 0x14, 0x00),
            restored.buildResponsePayload({ it })
        )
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

    @Test
    fun expandsScaledInputBeforeEncodingTwoByteSignal() {
        val block = CustomSignalBlockController(
            text = "AABB0000",
            signalValue = 0.5,
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 65535.0 / 256.0,
                step = 1.0 / 256.0,
                byteOffset = 2,
                bitLength = 16
            ),
            signalValueExpression = "\$input * 256"
        )

        assertArrayEquals(
            byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0x00, 0x80.toByte()),
            block.buildResponsePayload({ it })
        )
    }

}
