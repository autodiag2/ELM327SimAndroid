package com.github.autodiag2.elm327emu.sim.serial.block.network.receive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VehicleCommandQueryParserTest {
    @Test
    fun splitsOptimizedObdRequestsIntoIndividualPids() {
        assertEquals(
            listOf("010C", "010D"),
            VehicleCommandQueryParser.parse("010C0D\r", "\r")
        )
    }

    @Test
    fun ignoresResponseLineCountWithSpaces() {
        assertEquals(
            listOf("010C"),
            VehicleCommandQueryParser.parse("01 0C 4\r", "\r")
        )
        assertEquals(
            listOf("010C"),
            VehicleCommandQueryParser.parse("010C 4\r", "\r")
        )
    }

    @Test
    fun ignoresResponseLineCountWithoutSpaces() {
        assertEquals(
            listOf("010C"),
            VehicleCommandQueryParser.parse("010C4\r", "\r")
        )
    }

    @Test
    fun ignoresResponseLineCountAfterOptimizedPidList() {
        assertEquals(
            listOf("010C", "010D"),
            VehicleCommandQueryParser.parse("010C0D4\r", "\r")
        )
    }

    @Test
    fun ignoresResponseLineCountForOtherObdServices() {
        assertEquals(
            listOf("03"),
            VehicleCommandQueryParser.parse("034\r", "\r")
        )
    }

    @Test
    fun ignoresResponseLineCountForVehicleSpecificCommands() {
        assertEquals(
            listOf("2EF190AA"),
            VehicleCommandQueryParser.parse("2EF190AA4\r", "\r")
        )
    }

    @Test
    fun keepsFreezeFramePidAndFrameNumberTogether() {
        assertEquals(
            listOf("020C01", "020D01"),
            VehicleCommandQueryParser.parse("020C010D01\r", "\r")
        )
    }

    @Test
    fun splitsVehicleSpecificReadDataIdentifiers() {
        assertEquals(
            listOf("22F190", "22F191"),
            VehicleCommandQueryParser.parse("22F190F191\r", "\r")
        )
    }

    @Test
    fun keepsSingleVehicleSpecificIdentifierTogether() {
        assertEquals(
            listOf("22F190"),
            VehicleCommandQueryParser.parse("22F190\r", "\r")
        )
    }

    @Test
    fun formatsCommandsUsingElm327SpacingSetting() {
        assertEquals("01 0C", VehicleCommandQueryParser.format("010C", true))
        assertEquals("010C", VehicleCommandQueryParser.format("010C", false))
    }

    @Test
    fun rejectsNonHexadecimalRequests() {
        assertEquals(emptyList<String>(), VehicleCommandQueryParser.parse("ATZ\r", "\r"))
    }

    @Test
    fun canProtocolFlagsTakePrecedenceOverScriptManagedProtocolVariable() {
        assertTrue(VehicleCommandQueryParser.isCanProtocol(5, true, false))
        assertTrue(VehicleCommandQueryParser.isCanProtocol(5, false, true))
        assertTrue(VehicleCommandQueryParser.isCanProtocol(6, false, false))
        assertFalse(VehicleCommandQueryParser.isCanProtocol(5, false, false))
    }

    @Test
    fun canAutoFormatOffMatchesPciAndObdDataWithoutRequiringCanIdWhenHeadersAreEnabled() {
        val rawRequest = "02010C"

        val normalized = VehicleCommandQueryParser.normalizeForMatching(
            rawRequest,
            canProtocol = true,
            autoFormat = false,
            extendedAddressing = false
        )

        assertEquals("010C", normalized)
        assertEquals(
            listOf("010C"),
            VehicleCommandQueryParser.parse(normalized!!, "\r")
        )
    }

    @Test
    fun canAutoFormatOnMatchesUnframedObdCommand() {
        assertEquals(
            "010C",
            VehicleCommandQueryParser.normalizeForMatching(
                "010C",
                canProtocol = true,
                autoFormat = true,
                extendedAddressing = false
            )
        )
    }

    @Test
    fun canIsoTpSingleFrameParserExtractsVehiclePayloadAndIgnoresCanSpecificBytes() {
        assertEquals("010C", VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("02010C0000000000"))
        assertEquals("010C", VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("F102010C00000000", true))
        assertEquals("010C", VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("7E8 02 01 0C 00 00 00 00", canHeaderLength = 3))
        assertEquals("010C", VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("7E802010C00000000", canHeaderLength = 3))
        assertEquals("010C", VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("18DAF110 02 01 0C 00 00 00 00", canHeaderLength = 8))
        assertEquals("010C", VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("18 DA F1 10 02 01 0C 00 00 00 00", canHeaderLength = 8))
        assertEquals("010C", VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("F1 02 01 0C 00 00 00 00", extendedAddressing = true))
        assertEquals(null, VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("1008010C00000000"))
        assertEquals(null, VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("02010"))
        assertEquals(
            listOf("010C"),
            VehicleCommandQueryParser.parse(
                VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload("02010C0000000000")!!,
                "\r"
            )
        )
        assertEquals(
            "010C",
            VehicleCommandQueryParser.extractCanIsoTpSingleFramePayload(
                "7E8 F1 02 01 0C 00 00 00 00",
                extendedAddressing = true,
                canHeaderLength = 3
            )
        )
    }
}
