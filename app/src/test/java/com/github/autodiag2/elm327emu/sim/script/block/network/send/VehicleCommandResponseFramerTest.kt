package com.github.autodiag2.elm327emu.sim.script.block.network.send

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class VehicleCommandResponseFramerTest {
    @Test
    fun canPayloadWithinSingleFrameGetsSingleFramePci() {
        val payload = bytes(0x01, 0x0C, 0x00, 0xAA, 0xBB, 0xCC, 0xDD)

        val frames = VehicleCommandResponseFramer.split(payload, true)

        assertEquals(1, frames.size)
        assertArrayEquals(
            bytes(0x07, 0x01, 0x0C, 0x00, 0xAA, 0xBB, 0xCC, 0xDD),
            frames[0]
        )
    }

    @Test
    fun canPayloadLargerThanSingleFrameUsesFirstAndConsecutiveFrames() {
        val payload = ByteArray(14) { it.toByte() }

        val frames = VehicleCommandResponseFramer.split(payload, true)

        assertEquals(3, frames.size)
        assertArrayEquals(
            bytes(0x10, 0x0E, 0, 1, 2, 3, 4, 5),
            frames[0]
        )
        assertArrayEquals(
            bytes(0x21, 6, 7, 8, 9, 10, 11, 12),
            frames[1]
        )
        assertArrayEquals(bytes(0x22, 13), frames[2])
    }

    @Test
    fun regularVehicleCommandPayloadIsSplitIntoIndependentSevenByteMessages() {
        val payload = ByteArray(15) { it.toByte() }

        val frames = VehicleCommandResponseFramer.split(payload, false)

        assertEquals(3, frames.size)
        assertArrayEquals(bytes(0, 1, 2, 3, 4, 5, 6), frames[0])
        assertArrayEquals(bytes(7, 8, 9, 10, 11, 12, 13), frames[1])
        assertArrayEquals(bytes(14), frames[2])
    }

    @Test
    fun canPayloadAtTwelveBitLimitUsesStandardFirstFrameLength() {
        val frames = VehicleCommandResponseFramer.split(ByteArray(4095), true)

        assertArrayEquals(bytes(0x1F, 0xFF, 0, 0, 0, 0, 0, 0), frames.first())
    }

    @Test
    fun canPayloadBeyondTwelveBitLimitUsesExtendedLengthAndWrapsSequenceNumbers() {
        val payload = ByteArray(4096) { it.toByte() }

        val frames = VehicleCommandResponseFramer.split(payload, true)

        assertEquals(586, frames.size)
        assertArrayEquals(bytes(0x10, 0, 0, 0, 0x10, 0, 0, 1), frames.first())
        assertArrayEquals(bytes(0x21, 2, 3, 4, 5, 6, 7, 8), frames[1])
        assertEquals(0x2F, frames[15][0].toInt() and 0xFF)
        assertEquals(0x20, frames[16][0].toInt() and 0xFF)
        assertEquals(0x29, frames.last()[0].toInt() and 0xFF)
        assertEquals(7, frames.last().size)

        val reassembled = ByteArray(payload.size)
        var outputOffset = 0
        frames.forEachIndexed { index, frame ->
            val pciSize = if (index == 0) 6 else 1
            frame.copyInto(reassembled, outputOffset, pciSize, frame.size)
            outputOffset += frame.size - pciSize
        }

        assertEquals(payload.size, outputOffset)
        assertArrayEquals(payload, reassembled)
    }

    @Test
    fun autoFormatRemovesTheExtendedFirstFramePci() {
        val firstFrame = bytes(0x10, 0, 0, 0, 0x10, 0, 0xAA, 0xBB)

        assertArrayEquals(
            bytes(0xAA, 0xBB),
            VehicleCommandResponseFramer.removeProtocolControlInformation(firstFrame)
        )
    }

    @Test
    fun canConsecutiveFrameSequenceWrapsAtFifteen() {
        val frames = VehicleCommandResponseFramer.split(ByteArray(120) { it.toByte() }, true)

        assertEquals(18, frames.size)
        assertEquals(0x2F, frames[15][0].toInt() and 0xFF)
        assertEquals(0x20, frames[16][0].toInt() and 0xFF)
        assertEquals(0x21, frames[17][0].toInt() and 0xFF)
    }

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
}
