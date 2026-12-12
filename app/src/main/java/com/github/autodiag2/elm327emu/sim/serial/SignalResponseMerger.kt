package com.github.autodiag2.elm327emu.sim.serial

import android.content.Context
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.libautodiag
import kotlin.math.roundToLong

data class SignalMergeIssue(
    val messageResId: Int,
    val formatArgs: List<Any> = emptyList()
) {
    fun localizedMessage(context: Context): String {
        return context.getString(messageResId, *formatArgs.toTypedArray())
    }
}

class SignalMergeException(
    val issue: SignalMergeIssue
) : IllegalArgumentException()

fun Throwable.localizedSignalMergeMessage(context: Context): String? {
    return (this as? SignalMergeException)?.issue?.localizedMessage(context)
}

enum class SignalByteOrder {
    BIG_ENDIAN,
    LITTLE_ENDIAN
}

enum class SignalBitOrder {
    MSB0,
    LSB0
}

typealias SignalValueExpressionEvaluator = (String, Double) -> Double

internal fun evaluateSignalValueExpression(
    expression: String,
    input: Double,
    evaluator: SignalValueExpressionEvaluator? = null
): Double {
    return evaluator?.invoke(expression, input)
        ?: SerialExpressionEngine(mutableMapOf<String, Any?>("input" to input)) { "" }
            .evaluateDoubleWithInput(expression, input)
}

internal fun isObdServiceResponse(payload: ByteArray): Boolean =
    payload.size >= 2 && (payload[0].toInt() and 0xFF) in 0x41..0x4A

data class CustomSignalConfig(
    val name: String = "Signal",
    val unit: String = "",
    val min: Double = 0.0,
    val max: Double = 255.0,
    val step: Double = 1.0,
    val byteOffset: Int = 2,
    val bitOffset: Int = 0,
    val bitLength: Int = 8,
    val byteOrder: SignalByteOrder = SignalByteOrder.BIG_ENDIAN,
    val bitOrder: SignalBitOrder = SignalBitOrder.MSB0,
    val messageType: String = "VEHICLE_COMMAND"
) {
    private fun bitPosition(index: Int): Pair<Int, Int> {
        val absoluteBit = bitOffset + index
        val byteIndex = byteOffset + absoluteBit / 8
        val bitInByte = absoluteBit % 8
        val bitIndex = when (bitOrder) {
            SignalBitOrder.LSB0 -> bitInByte
            SignalBitOrder.MSB0 -> 7 - bitInByte
        }
        return byteIndex to bitIndex
    }

    private fun rawBitIndex(index: Int): Int = when (byteOrder) {
        SignalByteOrder.LITTLE_ENDIAN -> index
        SignalByteOrder.BIG_ENDIAN -> bitLength - index - 1
    }

    fun mask(size: Int): ByteArray {
        if (byteOffset < 0 || bitOffset !in 0..7 || bitLength !in 1..32) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_invalid_configuration)
            )
        }
        val result = ByteArray(size)
        for (index in 0 until bitLength) {
            val (byteIndex, bitIndex) = bitPosition(index)
            if (byteIndex !in result.indices) {
                throw SignalMergeException(
                    SignalMergeIssue(R.string.sim_custom_serial_script_signal_range_exceeds_response)
                )
            }
            result[byteIndex] = (result[byteIndex].toInt() or (1 shl bitIndex)).toByte()
        }
        return result
    }

    fun apply(
        payload: ByteArray,
        value: Double,
        transform: (Double) -> Double = { it }
    ): ByteArray {
        if (!min.isFinite() || !max.isFinite()) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_invalid_number)
            )
        }
        if (min > max) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_invalid_range)
            )
        }
        if (step <= 0.0 || !step.isFinite()) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_step_invalid)
            )
        }
        if (!value.isFinite()) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_invalid_number)
            )
        }
        mask(payload.size)
        val physicalValue = value.coerceIn(min, max)
        val rawValue = transform(physicalValue)
        if (!rawValue.isFinite()) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_invalid_number)
            )
        }
        val raw = rawValue.roundToLong()
        val maximumRaw = (1L shl bitLength) - 1L
        if (raw !in 0L..maximumRaw) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_value_outside_range)
            )
        }
        val result = payload.copyOf()
        for (index in 0 until bitLength) {
            val (byteIndex, bitIndex) = bitPosition(index)
            val rawBitIndex = rawBitIndex(index)
            val bitMask = 1 shl bitIndex
            val byteValue = result[byteIndex].toInt() and 0xFF
            val nextValue = if ((raw and (1L shl rawBitIndex)) != 0L) {
                byteValue or bitMask
            } else {
                byteValue and bitMask.inv()
            }
            result[byteIndex] = nextValue.toByte()
        }
        return result
    }
}

data class SignalMergeSource(
    val name: String,
    val response: ByteArray,
    val baseline: ByteArray,
    val mask: ByteArray,
    val messageType: String = "OBD"
)

object SignalResponseMerger {
    fun incompatibility(sources: List<SignalMergeSource>): SignalMergeIssue? {
        if (sources.isEmpty()) {
            return SignalMergeIssue(R.string.sim_custom_serial_script_signal_multiplexer_no_linked_signals)
        }
        val first = sources.first()
        if (first.messageType !in setOf("OBD", "CAN", "VEHICLE_COMMAND")) {
            return SignalMergeIssue(
                R.string.sim_custom_serial_script_signal_merge_unsupported_type,
                listOf(first.messageType)
            )
        }
        if (first.messageType == "OBD" && first.response.size < 2) {
            return SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_obd_response_too_short)
        }
        if (first.response.size != first.baseline.size || first.response.size != first.mask.size) {
            return SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_mask_size_mismatch)
        }
        for (source in sources.drop(1)) {
            if (source.response.size != first.response.size ||
                source.baseline.size != first.baseline.size ||
                source.mask.size != first.mask.size ||
                source.response.size != source.baseline.size ||
                source.response.size != source.mask.size
            ) {
                return SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_response_length_mismatch)
            }
            if (source.messageType != first.messageType) {
                return SignalMergeIssue(
                    R.string.sim_custom_serial_script_signal_merge_message_type_mismatch,
                    listOf(first.messageType, source.messageType)
                )
            }
            if (first.messageType == "OBD") {
                val firstPrefix = first.baseline.take(2).toByteArray()
                val sourcePrefix = source.baseline.take(2).toByteArray()
                if (!firstPrefix.contentEquals(sourcePrefix)) {
                    return SignalMergeIssue(
                        R.string.sim_custom_serial_script_signal_merge_obd_command_mismatch,
                        listOf(firstPrefix.toHex(), sourcePrefix.toHex())
                    )
                }
            }
        }
        for (source in sources) {
            if (source.messageType == "OBD" && source.mask.size >= 2 &&
                (source.mask[0].toInt() != 0 || source.mask[1].toInt() != 0)
            ) {
                return SignalMergeIssue(
                    R.string.sim_custom_serial_script_signal_merge_obd_header_bits,
                    listOf(source.name)
                )
            }
        }

        val combinedMask = ByteArray(first.mask.size)
        val owners = Array(first.mask.size) { arrayOfNulls<String>(8) }
        for (source in sources) {
            for (index in source.mask.indices) {
                val mask = source.mask[index].toInt() and 0xFF
                for (bit in 0 until 8) {
                    if ((mask and (1 shl bit)) == 0) continue
                    val owner = owners[index][bit]
                    if (owner != null) {
                        return SignalMergeIssue(
                            R.string.sim_custom_serial_script_signal_merge_overlapping_bits,
                            listOf(owner, source.name, index, bit)
                        )
                    }
                    owners[index][bit] = source.name
                }
                combinedMask[index] = (combinedMask[index].toInt() or mask).toByte()
                val changedOutsideMask =
                    ((source.response[index].toInt() xor source.baseline[index].toInt()) and mask.inv()) and 0xFF
                if (changedOutsideMask != 0) {
                    return SignalMergeIssue(
                        R.string.sim_custom_serial_script_signal_merge_outside_range,
                        listOf(source.name)
                    )
                }
            }
        }

        for (source in sources.drop(1)) {
            for (index in combinedMask.indices) {
                val immutableMask = (combinedMask[index].toInt() and 0xFF).inv() and 0xFF
                val difference =
                    (source.baseline[index].toInt() xor first.baseline[index].toInt()) and immutableMask
                if (difference != 0) {
                    return SignalMergeIssue(
                        R.string.sim_custom_serial_script_signal_merge_baseline_mismatch,
                        listOf(index)
                    )
                }
            }
        }
        return null
    }

    fun merge(sources: List<SignalMergeSource>): ByteArray {
        incompatibility(sources)?.let { throw SignalMergeException(it) }
        val result = sources.first().baseline.copyOf()
        for (source in sources) {
            for (index in result.indices) {
                val mask = source.mask[index].toInt() and 0xFF
                val current = result[index].toInt() and 0xFF
                val value = source.response[index].toInt() and 0xFF
                result[index] = ((current and mask.inv()) or (value and mask)).toByte()
            }
        }
        return result
    }
}

fun ByteArray.toHex(): String =
    joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

fun BlockController.toSignalMergeSource(
    interpolate: (String) -> String,
    valueExpressionEvaluator: SignalValueExpressionEvaluator? = null
): SignalMergeSource {
    return when (this) {
        is SignalSendBlockController -> {
            val signal = getSignal()
                ?: throw SignalMergeException(
                    SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_unknown_signal, listOf(signalPath))
                )
            updateSignalValue(signalValue)
            val baseline = libautodiag.getObdSignalResponse(signalPath, signal.min)
                ?: throw SignalMergeException(
                    SignalMergeIssue(
                        R.string.sim_custom_serial_script_signal_merge_unsupported_obd_response,
                        listOf(signal.name)
                    )
                )
            val response = libautodiag.getObdSignalResponse(signalPath, signalValue)
                ?: throw SignalMergeException(
                    SignalMergeIssue(
                        R.string.sim_custom_serial_script_signal_merge_unsupported_obd_response,
                        listOf(signal.name)
                    )
                )
            val mask = libautodiag.getObdSignalResponseMask(signalPath)
                ?: throw SignalMergeException(
                    SignalMergeIssue(
                        R.string.sim_custom_serial_script_signal_merge_bit_range_unavailable,
                        listOf(signalPath)
                    )
                )
            SignalMergeSource(signal.name.ifBlank { signal.path }, response, baseline, mask, "OBD")
        }
        is CustomSignalBlockController -> {
            val config = customSignal
                ?: throw SignalMergeException(
                    SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_configure_before_linking)
                )
            updateSignalValue(signalValue)
            val baseline = buildBaseResponsePayload(interpolate)
            val expression = (this as? CustomSignalBlockController)?.signalValueExpression ?: "\$input"
            val response = config.apply(baseline, signalValue) { input ->
                evaluateSignalValueExpression(expression, input, valueExpressionEvaluator)
            }
            SignalMergeSource(
                config.name,
                response,
                baseline,
                config.mask(baseline.size),
                if (isObdServiceResponse(baseline)) "OBD" else "VEHICLE_COMMAND"
            )
        }
        is ObdResponseBlockController -> {
            val config = customSignal
                ?: throw SignalMergeException(
                    SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_only_signal_sources)
                )
            updateSignalValue(signalValue)
            val baseline = buildBaseResponsePayload(interpolate)
            val response = config.apply(baseline, signalValue) { input ->
                evaluateSignalValueExpression("\$input", input, valueExpressionEvaluator)
            }
            SignalMergeSource(config.name, response, baseline, config.mask(baseline.size), config.messageType)
        }
        else -> throw SignalMergeException(
            SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_only_signal_sources)
        )
    }
}
