package com.github.autodiag2.elm327emu.sim.serial.block.misc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class EcuAddressParserTest {
    @Test
    fun protocolWaitingIsEnabledByDefaultForNewAndImportedEcus() {
        assertTrue(EcuContainerBlockController().waitForProtocol)
        val imported = EcuContainerBlockBehavior.fromJson(JSONObject(), 1) as EcuContainerBlockController
        assertTrue(imported.waitForProtocol)
    }

    @Test
    fun parsesMixedProtocolAddressKinds() {
        assertEquals(
            listOf(EcuAddressKind.CAN_11, EcuAddressKind.K_LINE),
            EcuAddressParser.parseQueryAddressKinds("797, F1")
        )
        assertEquals(
            listOf(EcuAddressKind.CAN_11, EcuAddressKind.K_LINE),
            EcuAddressParser.parseResponseAddressKinds("79A, 10")
        )
    }

    @Test
    fun validatesMixedProtocolAddressLists() {
        assertNull(EcuAddressParser.validationIssue("797, F1", "79A, 10", listOf(6, 7)))
        assertNull(EcuAddressParser.validationIssue("F1", "10", listOf(7)))
        assertEquals(
            EcuAddressValidationIssue.RESPONSE_PROTOCOL_MISMATCH,
            EcuAddressParser.validationIssue("797, F1", "79A", listOf(6, 7))
        )
    }

    @Test
    fun selectsTheFirstAddressForEachProtocolKind() {
        assertTrue(EcuAddressParser.matchesQueryAddress("797, 798, F1", 0x797, EcuAddressKind.CAN_11))
        assertFalse(EcuAddressParser.matchesQueryAddress("797, 798, F1", 0x798, EcuAddressKind.CAN_11))
        assertEquals(
            0x79AL,
            EcuAddressParser.selectResponseAddress("797, F1", "79A, 10", 0x797, EcuAddressKind.CAN_11)
        )
        assertEquals(
            listOf(6),
            EcuAddressParser.ambiguousProtocols("797, 798, F1", "79A, 79B, 10", listOf(6, 7))
        )
    }

    @Test
    fun selectsShortCan29AddressAndBuildsResponseIdentifier() {
        val queryAddress = 0x18DA10F1L
        assertTrue(EcuAddressParser.matchesQueryAddress("797, F1", queryAddress, EcuAddressKind.CAN_29))
        assertEquals(
            0x18DAF110L,
            EcuAddressParser.selectResponseAddress("797, F1", "79A, 10", queryAddress, EcuAddressKind.CAN_29)
        )
        assertTrue(
            EcuAddressParser.matchesConfiguredAddresses(
                "797, F1",
                "79A, 10",
                queryAddress,
                null,
                EcuAddressKind.CAN_29
            )
        )
        assertFalse(
            EcuAddressParser.matchesConfiguredAddresses(
                "797, F1",
                "79A, 10",
                0x18DA11F1L,
                null,
                EcuAddressKind.CAN_29
            )
        )
    }

    @Test
    fun warnsForMultipleShortCan29AddressesAndChoosesTheFirst() {
        val queryAddress = 0x18DA10F1L
        assertEquals(
            listOf(7),
            EcuAddressParser.ambiguousProtocols("F1, F2", "10, 11", listOf(7))
        )
        assertEquals(
            0x18DAF110L,
            EcuAddressParser.selectResponseAddress("F1, F2", "10, 11", queryAddress, EcuAddressKind.CAN_29)
        )
    }

    @Test
    fun keepsFullCan29AndKLineAddressSupport() {
        assertEquals(
            0x18DAF110L,
            EcuAddressParser.selectResponseAddress(
                "18DA10F1",
                "18DAF110",
                0x18DA10F1L,
                EcuAddressKind.CAN_29
            )
        )
        assertTrue(
            EcuAddressParser.matchesConfiguredAddresses(
                "F1",
                "10",
                0xF1,
                0x10,
                EcuAddressKind.K_LINE
            )
        )
    }

    @Test
    fun parsesResponseAddressValuesAndRejectsMalformedValues() {
        assertEquals(
            listOf(0x7E8L, 0x7E9L),
            EcuAddressParser.parseResponseAddressValues("7E8, 7E9")
        )
        assertEquals(
            listOf(0x10L, 0x11L),
            EcuAddressParser.parseResponseAddressValues("10; 11")
        )
        assertNull(EcuAddressParser.parseResponseAddressValues("7E8, 8FF"))
        assertNull(EcuAddressParser.parseResponseAddressValues("79?"))
        assertNull(EcuAddressParser.parseQueryAddressKinds("79G"))
        assertNull(EcuAddressParser.parseQueryAddressKinds("8FF"))
        assertNull(EcuAddressParser.parseQueryAddressKinds("28DAF110"))
    }
}
