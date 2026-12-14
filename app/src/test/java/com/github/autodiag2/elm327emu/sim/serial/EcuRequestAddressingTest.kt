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
    fun allowsMissingAddressesAndRejectsOnlyMalformedValues() {
        assertNull(EcuAddressParser.validationIssue("", "", listOf(5)))
        assertNull(EcuAddressParser.validationIssue("F1", "", listOf(5)))
        assertNull(EcuAddressParser.validationIssue("7E0", "7E8", listOf(5)))
        assertNull(EcuAddressParser.validationIssue("", "79A", listOf(6, 7)))
        assertNull(EcuAddressParser.validationIssue("797", "", listOf(6, 7)))
        assertEquals(
            EcuAddressValidationIssue.INVALID_QUERY_ADDRESS,
            EcuAddressParser.validationIssue("79G", "7E8", listOf(6))
        )
        assertEquals(
            EcuAddressValidationIssue.INVALID_RESPONSE_ADDRESS,
            EcuAddressParser.validationIssue("7E0", "7G8", listOf(6))
        )
    }

    @Test
    fun usesPerProtocolDefaultsWhenAddressListsAreEmpty() {
        val kwp = EcuRequestAddressing.fromElmState(
            protocol = 5,
            customHeader = "",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )
        assertEquals(0xF1L, kwp.queryAddress)
        assertEquals(0x33L, kwp.ecuAddress)
        assertTrue(EcuAddressParser.matchesConfiguredAddresses(
            "", "", kwp.queryAddress, kwp.ecuAddress, kwp.addressKind, kwp.protocol
        ))
        assertEquals(
            0x33L,
            EcuAddressParser.selectResponseAddress("", "", kwp.queryAddress, kwp.addressKind, kwp.protocol)
        )

        val can11 = EcuRequestAddressing.fromElmState(
            protocol = 6,
            customHeader = "",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )
        assertEquals(0x7DFL, can11.queryAddress)
        assertTrue(EcuAddressParser.matchesConfiguredAddresses(
            "", "", can11.queryAddress, can11.ecuAddress, can11.addressKind, can11.protocol
        ))
        assertEquals(
            0x7E8L,
            EcuAddressParser.selectResponseAddress("", "", can11.queryAddress, can11.addressKind, can11.protocol)
        )
        assertTrue(EcuAddressParser.matchesConfiguredAddresses(
            "F1", "79A", can11.queryAddress, can11.ecuAddress, can11.addressKind, can11.protocol
        ))
        assertEquals(
            0x79AL,
            EcuAddressParser.selectResponseAddress("F1", "79A", can11.queryAddress, can11.addressKind, can11.protocol)
        )
        assertTrue(EcuAddressParser.matchesConfiguredAddresses(
            "7DF", "", can11.queryAddress, can11.ecuAddress, can11.addressKind, can11.protocol
        ))

        val can29 = EcuRequestAddressing.fromElmState(
            protocol = 7,
            customHeader = "",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )
        assertEquals(0x18DB33F1L, can29.queryAddress)
        assertEquals(
            0x18DAF110L,
            EcuAddressParser.selectResponseAddress("", "", can29.queryAddress, can29.addressKind, can29.protocol)
        )

        val j1939 = EcuRequestAddressing.fromElmState(
            protocol = 10,
            customHeader = "",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )
        assertEquals(0x18EAFFF9L, j1939.queryAddress)
        assertEquals(
            0x18E8FF00L,
            EcuAddressParser.selectResponseAddress("", "", j1939.queryAddress, j1939.addressKind, j1939.protocol)
        )
    }

    @Test
    fun providesDefaultsForEveryElmProtocol() {
        val expected = mapOf(
            1 to ("F1" to "6A"),
            2 to ("F1" to "6A"),
            3 to ("F1" to "6A"),
            4 to ("F1" to "33"),
            5 to ("F1" to "33"),
            6 to ("7DF" to "7E8"),
            7 to ("18DB33F1" to "18DAF110"),
            8 to ("7DF" to "7E8"),
            9 to ("18DB33F1" to "18DAF110"),
            10 to ("18EAFFF9" to "18E8FF00"),
            11 to ("7DF" to "7E8"),
            12 to ("7DF" to "7E8")
        )
        expected.forEach { (protocol, pair) ->
            val defaults = EcuAddressParser.defaultAddressesForProtocol(protocol)
            assertEquals(pair.first, defaults?.query)
            assertEquals(pair.second, defaults?.response)
        }
    }
}
