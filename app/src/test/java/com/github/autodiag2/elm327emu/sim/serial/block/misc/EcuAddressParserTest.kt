package com.github.autodiag2.elm327emu.sim.serial.block.misc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
    fun detectsKLineProtocolOptions() {
        assertEquals(
            listOf(3, 4, 5),
            EcuAddressParser.detectProtocols("10")
        )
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
        assertEquals(
            EcuAddressValidationIssue.REQUEST_PROTOCOL_MISMATCH,
            EcuAddressParser.validationIssue("10", "10", listOf(6))
        )
        assertEquals(
            EcuAddressValidationIssue.RESPONSE_PROTOCOL_MISMATCH,
            EcuAddressParser.validationIssue("797", "10", listOf(6))
        )
        assertNull(
            EcuAddressParser.validationIssue("797", "79A", listOf(6, 8, 11, 12))
        )
    }
}
