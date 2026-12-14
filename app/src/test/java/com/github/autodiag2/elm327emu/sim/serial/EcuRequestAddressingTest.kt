package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressKind
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressParser
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressValidationIssue
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcuRequestAddressingTest {
    @Test
    fun readsKwpQueryTesterAndEcuAddressFromAtshState() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 5,
            customHeader = "81 10 F1",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(EcuAddressKind.K_LINE, context.addressKind)
        assertEquals(0xF1L, context.queryAddress)
        assertEquals(0x10L, context.ecuAddress)
        assertTrue(
            EcuAddressParser.matchesConfiguredAddresses(
                "F1",
                "10",
                context.queryAddress,
                context.ecuAddress,
                context.addressKind
            )
        )
        assertFalse(
            EcuAddressParser.matchesConfiguredAddresses(
                "F2",
                "10",
                context.queryAddress,
                context.ecuAddress,
                context.addressKind
            )
        )
        assertFalse(
            EcuAddressParser.matchesConfiguredAddresses(
                "F1",
                "11",
                context.queryAddress,
                context.ecuAddress,
                context.addressKind
            )
        )
    }

    @Test
    fun buildsKwpResponseHeaderUsingConfiguredEcuAndObservedTesterAddresses() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 5,
            customHeader = "81 10 F1",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertArrayEquals(
            byteArrayOf(0x41, 0xF1.toByte(), 0x10),
            EcuRequestAddressing.responseHeader(context, 0x10)
        )
    }

    @Test
    fun readsJ1850TesterSourceAndEcuTargetAddressesFromAtshState() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 1,
            customHeader = "68 6A F1",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(EcuAddressKind.K_LINE, context.addressKind)
        assertEquals(0xF1L, context.queryAddress)
        assertEquals(0x6AL, context.ecuAddress)
        assertArrayEquals(
            byteArrayOf(0x41, 0xF1.toByte(), 0x6A),
            EcuRequestAddressing.responseHeader(context, 0x6A)
        )
    }

    @Test
    fun readsCan11BitRequestIdentifierAndSelectsItsResponseIdentifier() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 6,
            customHeader = "07 E0",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(EcuAddressKind.CAN_11, context.addressKind)
        assertEquals(0x7E0L, context.queryAddress)
        assertNull(context.ecuAddress)
        assertTrue(
            EcuAddressParser.matchesConfiguredAddresses(
                "7E0",
                "7E8",
                context.queryAddress,
                context.ecuAddress,
                context.addressKind
            )
        )
        assertFalse(
            EcuAddressParser.matchesConfiguredAddresses(
                "7E1",
                "7E8",
                context.queryAddress,
                context.ecuAddress,
                context.addressKind
            )
        )
        assertEquals(
            0x7E8L,
            EcuAddressParser.selectResponseAddress("7E0", "7E8", context.queryAddress, context.addressKind)
        )
    }

    @Test
    fun readsCan29BitRequestIdentifierAndSelectsItsResponseIdentifier() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 7,
            customHeader = "18 DA 10 F1",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(EcuAddressKind.CAN_29, context.addressKind)
        assertEquals(0x18DA10F1L, context.queryAddress)
        assertNull(context.ecuAddress)
        assertEquals(
            0x18DAF110L,
            EcuAddressParser.selectResponseAddress("18DA10F1", "18DAF110", context.queryAddress, context.addressKind)
        )
    }

    @Test
    fun routesMixedProtocolAddressListsToTheMatchingCanAddressKind() {
        val can11 = EcuRequestAddressing.fromElmState(
            protocol = 6,
            customHeader = "07 97",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )
        val can29 = EcuRequestAddressing.fromElmState(
            protocol = 7,
            customHeader = "18 DA 10 F1",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )
        val kwp = EcuRequestAddressing.fromElmState(
            protocol = 5,
            customHeader = "81 10 F1",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertTrue(
            EcuAddressParser.matchesConfiguredAddresses(
                "797, F1",
                "79A, 10",
                kwp.queryAddress,
                kwp.ecuAddress,
                kwp.addressKind
            )
        )
        assertEquals(
            0x10L,
            EcuAddressParser.selectResponseAddress(
                "797, F1",
                "79A, 10",
                kwp.queryAddress,
                kwp.addressKind
            )
        )

        assertTrue(
            EcuAddressParser.matchesConfiguredAddresses(
                "797, F1",
                "79A, 10",
                can11.queryAddress,
                can11.ecuAddress,
                can11.addressKind
            )
        )
        assertEquals(
            0x79AL,
            EcuAddressParser.selectResponseAddress(
                "797, F1",
                "79A, 10",
                can11.queryAddress,
                can11.addressKind
            )
        )
        assertTrue(
            EcuAddressParser.matchesConfiguredAddresses(
                "797, F1",
                "79A, 10",
                can29.queryAddress,
                can29.ecuAddress,
                can29.addressKind
            )
        )
        assertEquals(
            0x18DAF110L,
            EcuAddressParser.selectResponseAddress(
                "797, F1",
                "79A, 10",
                can29.queryAddress,
                can29.addressKind
            )
        )
    }

    @Test
    fun validatesRequiredAddressPairsForKwpAndCanProtocols() {
        assertEquals(
            EcuAddressValidationIssue.MISSING_QUERY_ADDRESS,
            EcuAddressParser.validationIssue("", "", listOf(5))
        )
        assertEquals(
            EcuAddressValidationIssue.MISSING_RESPONSE_ADDRESS,
            EcuAddressParser.validationIssue("F1", "", listOf(5))
        )
        assertEquals(
            EcuAddressValidationIssue.QUERY_PROTOCOL_MISMATCH,
            EcuAddressParser.validationIssue("7E0", "7E8", listOf(5))
        )
        assertNull(EcuAddressParser.validationIssue("F1", "10", listOf(5)))
        assertNull(EcuAddressParser.validationIssue("7E0", "7E8", listOf(6)))
        assertNull(EcuAddressParser.validationIssue("18DA10F1", "18DAF110", listOf(7)))
    }
}
