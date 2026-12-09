package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class ObdResponseFramerTest {
    @Test
    fun canPayloadWithinSingleFrameGetsSingleFramePci() {
        val payload = byteArrayOf(0x01, 0x0C, 0x00, 0xAA, 0xBB, 0xCC, 0xDD)

        val frames = ObdResponseFramer.split(payload, true)

        assertEquals(1, frames.size)
        assertArrayEquals(
            byteArrayOf(0x07, 0x01, 0x0C, 0x00, 0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0xDD.toByte()),
            frames[0]
        )
    }

    @Test
    fun canPayloadLargerThanSingleFrameUsesFirstAndConsecutiveFrames() {
        val payload = ByteArray(13) { it.toByte() }

        val frames = ObdResponseFramer.split(payload, true)

        assertEquals(3, frames.size)
        assertArrayEquals(
            byteArrayOf(0x10, 0x0D, 0, 1, 2, 3, 4, 5),
            frames[0]
        )
        assertArrayEquals(
            byteArrayOf(0x21, 6, 7, 8, 9, 10, 11, 12),
            frames[1]
        )
        assertArrayEquals(byteArrayOf(0x22, 12), frames[2])
    }

    @Test
    fun regularObdPayloadIsSplitIntoIndependentSevenByteMessages() {
        val payload = ByteArray(15) { it.toByte() }

        val frames = ObdResponseFramer.split(payload, false)

        assertEquals(3, frames.size)
        assertArrayEquals(byteArrayOf(0, 1, 2, 3, 4, 5, 6), frames[0])
        assertArrayEquals(byteArrayOf(7, 8, 9, 10, 11, 12, 13), frames[1])
        assertArrayEquals(byteArrayOf(14), frames[2])
    }

    @Test
    fun canConsecutiveFrameSequenceWrapsAtFifteen() {
        val frames = ObdResponseFramer.split(ByteArray(120) { it.toByte() }, true)

        assertEquals(18, frames.size)
        assertEquals(0x2F, frames[15][0].toInt() and 0xFF)
        assertEquals(0x20, frames[16][0].toInt() and 0xFF)
        assertEquals(0x21, frames[17][0].toInt() and 0xFF)
    }
}
