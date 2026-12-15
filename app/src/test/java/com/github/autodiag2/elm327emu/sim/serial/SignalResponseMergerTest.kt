package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.R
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
        assertEquals(R.string.sim_custom_serial_script_signal_merge_overlapping_bits, error!!.messageResId)
        assertEquals(listOf("first", "second", 2, 1), error.formatArgs)
    }

    @Test
    fun mergesDifferentObdHeadersWhenTheHeaderBytesAreTargeted() {
        val sources = listOf(
            SignalMergeSource(
                "service",
                byteArrayOf(0x42, 0x0C, 0x00),
                byteArrayOf(0x41, 0x0C, 0x00),
                byteArrayOf(0x03, 0x00, 0x00)
            ),
            SignalMergeSource(
                "pid",
                byteArrayOf(0x42, 0x0D, 0x00),
                byteArrayOf(0x42, 0x0C, 0x00),
                byteArrayOf(0x00, 0xFF.toByte(), 0x00)
            )
        )

        assertNull(SignalResponseMerger.incompatibility(sources))
        assertArrayEquals(
            byteArrayOf(0x42, 0x0D, 0x00),
            SignalResponseMerger.merge(sources)
        )
    }

    @Test
    fun rejectsDifferentObdPidsWhenTheirPidBytesAreNotTargeted() {
        val sources = listOf(
            SignalMergeSource("rpm", byteArrayOf(0x41, 0x0C, 0x00), byteArrayOf(0x41, 0x0C, 0x00), byteArrayOf(0, 0, 0x0F)),
            SignalMergeSource("speed", byteArrayOf(0x41, 0x0D, 0x00), byteArrayOf(0x41, 0x0D, 0x00), byteArrayOf(0, 0, 0xF0.toByte()))
        )

        val error = SignalResponseMerger.incompatibility(sources)

        assertNotNull(error)
        assertEquals(R.string.sim_custom_serial_script_signal_merge_baseline_mismatch, error!!.messageResId)
        assertEquals(listOf(1), error.formatArgs)
    }

    @Test
    fun allowsObdHeaderTargetingAndIgnoresUnmaskedResponseBits() {
        val sources = listOf(
            SignalMergeSource(
                "custom",
                byteArrayOf(0x42, 0x0D, 0x01),
                byteArrayOf(0x41, 0x0C, 0x00),
                byteArrayOf(0x03, 0xFF.toByte(), 0x00)
            )
        )

        assertNull(SignalResponseMerger.incompatibility(sources))
        assertArrayEquals(
            byteArrayOf(0x42, 0x0D, 0x00),
            SignalResponseMerger.merge(sources)
        )
    }

    @Test
    fun customSignalWritesOnlyItsConfiguredBits() {
        val config = CustomSignalConfig(
            min = 0.0,
            max = 15.0,
            byteOffset = 2,
            bitOffset = 0,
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
        assertEquals(
            R.string.sim_custom_serial_script_signal_range_exceeds_response,
            (error as SignalMergeException).issue.messageResId
        )
    }

    @Test
    fun combinesDistinctService01PidRecordsInRequestOrder() {
        val sources = listOf(
            SignalMergeSource(
                "rpm",
                byteArrayOf(0x41, 0x0C, 0x1A, 0xF8.toByte()),
                byteArrayOf(0x41, 0x0C, 0x00, 0x00),
                byteArrayOf(0, 0, 0xFF.toByte(), 0xFF.toByte())
            ),
            SignalMergeSource(
                "speed",
                byteArrayOf(0x41, 0x0D, 0x64),
                byteArrayOf(0x41, 0x0D, 0x00),
                byteArrayOf(0, 0, 0xFF.toByte())
            )
        )

        assertNull(SignalResponseMerger.incompatibility(sources, optimizeMultipleObdPids = true))
        assertArrayEquals(
            byteArrayOf(0x41, 0x0D, 0x64, 0x0C, 0x1A, 0xF8.toByte()),
            SignalResponseMerger.merge(
                sources,
                optimizeMultipleObdPids = true,
                requestedObdCommands = listOf("010D", "010C")
            )
        )
    }

    @Test
    fun combinesService02PidAndFreezeFrameRecords() {
        val sources = listOf(
            SignalMergeSource(
                "rpm",
                byteArrayOf(0x42, 0x0C, 0x00, 0x12, 0x34),
                byteArrayOf(0x42, 0x0C, 0x00, 0x00, 0x00),
                byteArrayOf(0, 0, 0, 0xFF.toByte(), 0xFF.toByte())
            ),
            SignalMergeSource(
                "speed",
                byteArrayOf(0x42, 0x0D, 0x00, 0x50),
                byteArrayOf(0x42, 0x0D, 0x00, 0x00),
                byteArrayOf(0, 0, 0, 0xFF.toByte())
            )
        )

        assertArrayEquals(
            byteArrayOf(0x42, 0x0C, 0x00, 0x12, 0x34, 0x0D, 0x00, 0x50),
            SignalResponseMerger.merge(
                sources,
                optimizeMultipleObdPids = true,
                requestedObdCommands = listOf("020C00", "020D00")
            )
        )
    }

    @Test
    fun rejectsMoreThanSixOptimizedPids() {
        val sources = (0..6).map { pid ->
            SignalMergeSource(
                "pid-$pid",
                byteArrayOf(0x41, pid.toByte(), 0x01),
                byteArrayOf(0x41, pid.toByte(), 0x00),
                byteArrayOf(0, 0, 0xFF.toByte())
            )
        }

        val issue = SignalResponseMerger.incompatibility(sources, optimizeMultipleObdPids = true)

        assertNotNull(issue)
        assertEquals(
            R.string.sim_custom_serial_script_signal_multiplexer_optimized_too_many_pids,
            issue!!.messageResId
        )
    }

    @Test
    fun rejectsOptimizedSignalsThatDoNotMatchTheScantoolRequest() {
        val sources = listOf(
            SignalMergeSource(
                "rpm",
                byteArrayOf(0x41, 0x0C, 0x01),
                byteArrayOf(0x41, 0x0C, 0x00),
                byteArrayOf(0, 0, 0xFF.toByte())
            )
        )

        val error = runCatching {
            SignalResponseMerger.merge(
                sources,
                optimizeMultipleObdPids = true,
                requestedObdCommands = listOf("010D")
            )
        }.exceptionOrNull()

        assertNotNull(error)
        assertEquals(
            R.string.sim_custom_serial_script_signal_multiplexer_optimized_request_mismatch,
            (error as SignalMergeException).issue.messageResId
        )
    }

    @Test
    fun invertsValueExpressionToDeriveSliderBounds() {
        val range = inverseSignalValueExpressionRange("\$input / 4", 8)

        assertNotNull(range)
        assertEquals(0.0, range!!.first, 1e-5)
        assertEquals(1020.0, range.second, 1e-5)
    }

    @Test
    fun invertsDecreasingValueExpressionToDeriveOrderedSliderBounds() {
        val range = inverseSignalValueExpressionRange("255 - \$input", 8)

        assertNotNull(range)
        assertEquals(0.0, range!!.first, 1e-5)
        assertEquals(255.0, range.second, 1e-5)
    }


    @Test
    fun rejectsRequestsContainingMoreThanSixPidsEvenWhenOnlySixSignalsAreLinked() {
        val sources = (0 until 6).map { pid ->
            SignalMergeSource(
                "pid-$pid",
                byteArrayOf(0x41, pid.toByte(), 0x01),
                byteArrayOf(0x41, pid.toByte(), 0x00),
                byteArrayOf(0, 0, 0xFF.toByte())
            )
        }

        val issue = SignalResponseMerger.incompatibility(
            sources,
            optimizeMultipleObdPids = true,
            requestedObdCommands = (0..6).map { pid -> "01%02X".format(pid) }
        )

        assertNotNull(issue)
        assertEquals(
            R.string.sim_custom_serial_script_signal_multiplexer_optimized_too_many_pids,
            issue!!.messageResId
        )
    }


    @Test
    fun derivesSliderBoundsAndStepFromSignalExpression() {
        val range = inverseSignalValueExpressionRange("\$input * 256", 16)
        val step = inverseSignalValueExpressionStep("\$input * 256")

        assertNotNull(range)
        assertEquals(0.0, range!!.first, 1e-8)
        assertEquals(255.99609375, range.second, 1e-8)
        assertNotNull(step)
        assertEquals(1.0 / 256.0, step!!, 1e-8)
    }

    @Test
    fun derivesOffsetAndScaledSliderBounds() {
        val offsetRange = inverseSignalValueExpressionRange("\$input - 10", 16)
        val scaledRange = inverseSignalValueExpressionRange("\$input * 2", 16)

        assertNotNull(offsetRange)
        assertEquals(10.0, offsetRange!!.first, 1e-8)
        assertEquals(65545.0, offsetRange.second, 1e-8)
        assertNotNull(scaledRange)
        assertEquals(0.0, scaledRange!!.first, 1e-8)
        assertEquals(32767.5, scaledRange.second, 1e-8)
        assertEquals(0.5, inverseSignalValueExpressionStep("\$input * 2")!!, 1e-8)
    }

    @Test
    fun requiresManualRangeWhenExpressionReferencesOtherVariables() {
        assertEquals(null, inverseSignalValueExpressionRange("\$input * 256 + \$offset", 16))
        assertEquals(null, inverseSignalValueExpressionStep("\$input * 256 + \$offset"))
    }


    @Test
    fun previewsSignalExpansionWhenBuildingMultiplexerPayload() {
        val signal = CustomSignalBlockController(
            text = "AABB0000",
            signalValue = 0.5,
            customSignal = CustomSignalConfig(
                min = 0.0,
                max = 65535.0 / 256.0,
                step = 1.0 / 256.0,
                byteOffset = 2,
                bitLength = 16
            ),
            signalValueExpression = "\$input * 256"
        )

        val source = signal.toSignalMergeSource({ it })

        assertArrayEquals(
            byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0x00, 0x80.toByte()),
            SignalResponseMerger.merge(listOf(source))
        )
    }

}
