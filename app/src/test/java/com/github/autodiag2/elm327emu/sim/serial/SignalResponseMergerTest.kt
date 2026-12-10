package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignalResponseMergerTest {
    @Test
    fun mergesSignalsTargetingDistinctBitsOfSameResponse() {
        val sources = listOf(
            SignalMergeSource(
                "low",
                byteArrayOf(0x41, 0x0C, 0x0A),
                byteArrayOf(0x41, 0x0C, 0x00),
                byteArrayOf(0, 0, 0x0F)
            ),
            SignalMergeSource(
                "high",
                byteArrayOf(0x41, 0x0C, 0xA0.toByte()),
                byteArrayOf(0x41, 0x0C, 0x00),
                byteArrayOf(0, 0, 0xF0.toByte())
            )
        )

        assertNull(SignalResponseMerger.incompatibility(sources))
        assertArrayEquals(
            byteArrayOf(0x41, 0x0C, 0xAA.toByte()),
            SignalResponseMerger.merge(sources)
        )
    }

    @Test
    fun mergesDistinctBitsInCanPayloads() {
        val sources = listOf(
            SignalMergeSource(
                "low",
                byteArrayOf(0xA5.toByte(), 0x55),
                byteArrayOf(0xA0.toByte(), 0x55),
                byteArrayOf(0x0F, 0x00),
                "CAN"
            ),
            SignalMergeSource(
                "high",
                byteArrayOf(0xAA.toByte(), 0x55),
                byteArrayOf(0x0A, 0x55),
                byteArrayOf(0xF0.toByte(), 0x00),
                "CAN"
            )
        )

        assertNull(SignalResponseMerger.incompatibility(sources))
        assertArrayEquals(
            byteArrayOf(0xA5.toByte(), 0x55),
            SignalResponseMerger.merge(sources)
        )
    }

    @Test
    fun rejectsSignalsTargetingTheSameBit() {
        val sources = listOf(
            SignalMergeSource("first", byteArrayOf(0x41, 0x0C, 0x01), byteArrayOf(0x41, 0x0C, 0x00), byteArrayOf(0, 0, 0x03)),
            SignalMergeSource("second", byteArrayOf(0x41, 0x0C, 0x02), byteArrayOf(0x41, 0x0C, 0x00), byteArrayOf(0, 0, 0x02))
        )

        val error = SignalResponseMerger.incompatibility(sources)

        assertNotNull(error)
        assertTrue(error!!.contains("same bit"))
        assertTrue(error.contains("first"))
        assertTrue(error.contains("second"))
    }

    @Test
    fun rejectsDifferentObdPids() {
        val sources = listOf(
            SignalMergeSource("rpm", byteArrayOf(0x41, 0x0C, 0x00), byteArrayOf(0x41, 0x0C, 0x00), byteArrayOf(0, 0, 0xFF.toByte())),
            SignalMergeSource("speed", byteArrayOf(0x41, 0x0D, 0x00), byteArrayOf(0x41, 0x0D, 0x00), byteArrayOf(0, 0, 0xFF.toByte()))
        )

        val error = SignalResponseMerger.incompatibility(sources)

        assertNotNull(error)
        assertTrue(error!!.contains("different OBD commands"))
        assertTrue(error.contains("41 0C"))
        assertTrue(error.contains("41 0D"))
    }

    @Test
    fun rejectsSignalsThatOverlapObdServiceOrPidBytes() {
        val sources = listOf(
            SignalMergeSource(
                "custom",
                byteArrayOf(0x41, 0x0C, 0x01),
                byteArrayOf(0x41, 0x0C, 0x00),
                byteArrayOf(0x01, 0x00, 0x00)
            )
        )

        val error = SignalResponseMerger.incompatibility(sources)

        assertNotNull(error)
        assertTrue(error!!.contains("service or PID"))
    }

    @Test
    fun customSignalWritesOnlyItsConfiguredBits() {
        val config = CustomSignalConfig(
            min = 0.0,
            max = 15.0,
            byteOffset = 2,
            bitOffset = 4,
            bitLength = 4
        )

        assertArrayEquals(
            byteArrayOf(0x41, 0x0C, 0xA5.toByte()),
            config.apply(byteArrayOf(0x41, 0x0C, 0x05), 10.0)
        )
        assertArrayEquals(
            byteArrayOf(0, 0, 0xF0.toByte()),
            config.mask(3)
        )
    }

    @Test
    fun rejectsCustomSignalsThatExceedPayloadBounds() {
        val config = CustomSignalConfig(byteOffset = 3, bitLength = 16)

        val error = runCatching {
            config.apply(byteArrayOf(0x41, 0x0C, 0x00), 1.0)
        }.exceptionOrNull()

        assertNotNull(error)
        assertTrue(error!!.message!!.contains("exceeds"))
    }
}
