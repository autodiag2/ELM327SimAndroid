package com.github.autodiag2.elm327emu.sim.serial.block.network.send

import com.github.autodiag2.elm327emu.sim.serial.block.BlockController
import com.github.autodiag2.elm327emu.sim.serial.block.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.block.validateObdHexAscii
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalSendBlockControllerTest {
    @Test
    fun obdHexAsciiAcceptsBytePairsAndSeparators() {
        assertEquals(null, validateObdHexAscii("0x41 0C, 0A"))
    }

    @Test
    fun obdHexAsciiDefersValidationForVariableExpressionsInEditor() {
        assertEquals(null, validateObdHexAscii("41 0C " + 36.toChar() + "proto", allowExpressions = true))
    }

    @Test
    fun escapedDollarIsNotTreatedAsVariableExpression() {
        assertEquals(
            HexAsciiValidationError.INVALID_CHARACTERS,
            validateObdHexAscii("41 " + 36.toChar() + 36.toChar() + "proto", allowExpressions = true)
        )
    }

    @Test
    fun obdHexAsciiRejectsOddNumberOfDigits() {
        assertEquals(HexAsciiValidationError.ODD_LENGTH, validateObdHexAscii("410"))
    }

    @Test
    fun obdHexAsciiRejectsNonHexCharacters() {
        assertEquals(HexAsciiValidationError.INVALID_CHARACTERS, validateObdHexAscii("41G0"))
    }

    @Test
    fun obdHexAsciiRejectsEmptyInput() {
        assertEquals(HexAsciiValidationError.EMPTY, validateObdHexAscii("  , "))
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
        val restoredSignal = restored as SignalSendBlockController

        assertEquals(500.0, restoredSignal.signalMinOverride!!, 0.0)
        assertEquals(2500.0, restoredSignal.signalMaxOverride!!, 0.0)
    }

    @Test
    fun obdResponseBlockBuildsPayloadBeforeProtocolFormatting() {
        val block = VehicleCommandSendBlockController(text = "41 0C 0F A0")

        val payload = block.buildResponsePayload({ it }, emptyList())

        assertArrayEquals(
            byteArrayOf(0x41, 0x0C, 0x0F, 0xA0.toByte()),
            payload
        )
    }
}
