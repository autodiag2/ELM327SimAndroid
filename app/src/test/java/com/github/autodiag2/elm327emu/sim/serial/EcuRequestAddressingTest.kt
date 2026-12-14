package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuAddressKind
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class EcuRequestAddressingTest {
    @Test
    fun readsKwpEcuAndTesterAddressesFromAtshState() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 5,
            customHeader = "80 10 F1",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(EcuAddressKind.K_LINE, context.addressKind)
        assertEquals(0x10L, context.ecuAddress)
        assertEquals(0xF1L, context.testerAddress)
    }

    @Test
    fun usesElmDefaultAddressesWhenAtshWasNotSet() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 5,
            customHeader = "",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(0x6BL, context.ecuAddress)
        assertEquals(0xF1L, context.testerAddress)
        assertArrayEquals(
            byteArrayOf(0x41, 0xF1.toByte(), 0x10),
            EcuRequestAddressing.responseHeader(context, 0xF1, 0x10)
        )
    }

    @Test
    fun buildsKwpResponseHeaderUsingTesterAddressFromAtsh() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 5,
            customHeader = "80 10 F2",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertArrayEquals(
            byteArrayOf(0x41, 0xF2.toByte(), 0x10),
            EcuRequestAddressing.responseHeader(context, 0xF1, 0x10)
        )
    }

    @Test
    fun readsJ1850SingleByteEcuAndTesterAddressesFromAtsh() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 1,
            customHeader = "68 6A F1",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(EcuAddressKind.K_LINE, context.addressKind)
        assertEquals(0x6AL, context.ecuAddress)
        assertEquals(0xF1L, context.testerAddress)
        assertArrayEquals(
            byteArrayOf(0x41, 0xF1.toByte(), 0x6A),
            EcuRequestAddressing.responseHeader(context, 0xF1, 0x6A)
        )
    }

    @Test
    fun readsCan11BitRequestAddressFromAtsh() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 6,
            customHeader = "07 E0",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(EcuAddressKind.CAN_11, context.addressKind)
        assertEquals(0x7E0L, context.ecuAddress)
        assertEquals(0x7E0L, context.testerAddress)
    }

    @Test
    fun readsCan29BitRequestAddressFromAtsh() {
        val context = EcuRequestAddressing.fromElmState(
            protocol = 7,
            customHeader = "18 DA F1 10",
            testerAddress = 0xF1,
            ecuAddress = 0xE8,
            priority29Bits = 0x18
        )

        assertEquals(EcuAddressKind.CAN_29, context.addressKind)
        assertEquals(0x18DAF110L, context.ecuAddress)
        assertEquals(0x18DAF110L, context.testerAddress)
    }
}
