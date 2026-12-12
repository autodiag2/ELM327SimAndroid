package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertEquals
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
            VehicleCommandQueryParser.parse("020C010D01\\r", "\\r")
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
}
