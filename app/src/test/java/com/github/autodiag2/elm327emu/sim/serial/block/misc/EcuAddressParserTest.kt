package com.github.autodiag2.elm327emu.sim.serial.block.misc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcuAddressParserTest {
    @Test
    fun detectsCan11BitProtocolOptionsForExactAndPatternAddresses() {
        assertEquals(
            listOf(6, 8, 11, 12),
            EcuAddressParser.detectProtocols("797, 798, 79?")
        )
    }

    @Test
    fun detectsCan29BitProtocolOptions() {
        assertEquals(
            listOf(7, 9, 10),
            EcuAddressParser.detectProtocols("18DAF110")
        )
    }

    @Test
    fun detectsJ1850AndKLineProtocolOptionsForByteAddresses() {
        assertEquals(
            listOf(1, 2, 3, 4, 5),
            EcuAddressParser.detectProtocols("10")
        )
    }

    @Test
    fun parsesMultipleResponseAddresses() {
        assertEquals(
            listOf(0x7E8L, 0x7E9L),
            EcuAddressParser.parseResponseAddressValues("7E8, 7E9")
        )
        assertEquals(
            listOf(0x10L, 0x11L),
            EcuAddressParser.parseResponseAddressValues("10; 11")
        )
        assertNull(EcuAddressParser.parseResponseAddressValues("7E8, 8FF"))
    }

    @Test
    fun selectsResponseAddressPairedWithMatchingRequestAddress() {
        assertEquals(
            0x7E9L,
            EcuAddressParser.selectResponseAddress(
                "7E0, 7E1",
                "7E8, 7E9",
                0x7E1,
                EcuAddressKind.CAN_11
            )
        )
        assertEquals(
            0x7E8L,
            EcuAddressParser.selectResponseAddress(
                "7E?",
                "7E8",
                0x7E0,
                EcuAddressKind.CAN_11
            )
        )
        assertEquals(
            0x10L,
            EcuAddressParser.selectResponseAddress(
                "10",
                "10",
                0x10,
                EcuAddressKind.K_LINE
            )
        )
    }

    @Test
    fun matchesMultipleRequestAddressesAndWildcards() {
        assertTrue(EcuAddressParser.matchesRequestAddress("10, 11", 0x11, EcuAddressKind.K_LINE))
        assertTrue(EcuAddressParser.matchesRequestAddress("7E0; 7E1", 0x7E1, EcuAddressKind.CAN_11))
        assertTrue(EcuAddressParser.matchesRequestAddress("7E?", 0x7E8, EcuAddressKind.CAN_11))
        assertFalse(EcuAddressParser.matchesRequestAddress("10, 11", 0x12, EcuAddressKind.K_LINE))
    }

    @Test
    fun parsesResponseAddressValues() {
        assertEquals(0x79AL, EcuAddressParser.parseResponseAddressValue("79A"))
        assertEquals(0x18DAF110L, EcuAddressParser.parseResponseAddressValue("18DAF110"))
        assertEquals(0x10L, EcuAddressParser.parseResponseAddressValue("0x10"))
    }

    @Test
    fun rejectsMalformedAndOutOfRangeAddresses() {
        assertNull(EcuAddressParser.detectProtocols("79G"))
        assertNull(EcuAddressParser.detectProtocols("8FF"))
        assertNull(EcuAddressParser.detectProtocols("28DAF110"))
        assertNull(EcuAddressParser.parseResponseAddressValue("79?"))
    }

    @Test
    fun validatesConfiguredProtocolAddressFormats() {
        assertNull(
            EcuAddressParser.validationIssue("10", "10", "F1, F2", listOf(1, 2, 3, 4, 5))
        )
        assertEquals(
            EcuAddressValidationIssue.TESTER_PROTOCOL_MISMATCH,
            EcuAddressParser.validationIssue("10", "10", "7E0", listOf(4))
        )
        assertEquals(
            EcuAddressValidationIssue.REQUEST_PROTOCOL_MISMATCH,
            EcuAddressParser.validationIssue("10", "10", "", listOf(6))
        )
        assertEquals(
            EcuAddressValidationIssue.RESPONSE_PROTOCOL_MISMATCH,
            EcuAddressParser.validationIssue("797", "10", "", listOf(6))
        )
        assertNull(
            EcuAddressParser.validationIssue("797", "79A", "", listOf(6, 8, 11, 12))
        )
        assertNull(
            EcuAddressParser.validationIssue("18DAF110", "18DA10F1", "18DAF110", listOf(7, 9, 10))
        )
    }

    @Test
    fun blankTesterAddressAcceptsAnyTester() {
        assertTrue(EcuAddressParser.matchesRequestAddress("", 0xF1, EcuAddressKind.K_LINE))
    }
}
