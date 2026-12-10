package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.libautodiag
import kotlin.math.roundToLong

data class CustomSignalConfig(
    val name: String = "Signal",
    val unit: String = "",
    val min: Double = 0.0,
    val max: Double = 255.0,
    val step: Double = 1.0,
    val byteOffset: Int = 2,
    val bitOffset: Int = 0,
    val bitLength: Int = 8,
    val factor: Double = 1.0,
    val offset: Double = 0.0,
    val messageType: String = "OBD"
) {
    fun mask(size: Int): ByteArray {
        require(byteOffset >= 0 && bitOffset in 0..7 && bitLength in 1..32) {
            "Custom signal bit range is invalid"
        }
        val result = ByteArray(size)
        for (bit in 0 until bitLength) {
            val absoluteBit = bitOffset + bit
            val byteIndex = byteOffset + absoluteBit / 8
            require(byteIndex in result.indices) {
                "Custom signal bit range exceeds the example response"
            }
            result[byteIndex] = (result[byteIndex].toInt() or (1 shl (absoluteBit % 8))).toByte()
        }
        return result
    }

    fun apply(payload: ByteArray, value: Double): ByteArray {
        require(min.isFinite() && max.isFinite() && min <= max) { "Custom signal range is invalid" }
        require(step > 0.0 && step.isFinite()) { "Custom signal step must be positive" }
        require(factor != 0.0 && factor.isFinite()) { "Custom signal factor must be finite and non-zero" }
        require(value.isFinite() && offset.isFinite()) { "Custom signal value and offset must be finite" }
        mask(payload.size)
        val physicalValue = value.coerceIn(min, max)
        val raw = ((physicalValue - offset) / factor).roundToLong()
        val maximumRaw = (1L shl bitLength) - 1L
        require(raw in 0L..maximumRaw) {
            "Custom signal value cannot be represented by its bit range"
        }
        val result = payload.copyOf()
        for (bit in 0 until bitLength) {
            val absoluteBit = bitOffset + bit
            val byteIndex = byteOffset + absoluteBit / 8
            require(byteIndex in result.indices) {
                "Custom signal bit range exceeds the example response"
            }
            val bitMask = 1 shl (absoluteBit % 8)
            val byteValue = result[byteIndex].toInt() and 0xFF
            val nextValue = if ((raw and (1L shl bit)) != 0L) {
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
    fun incompatibility(sources: List<SignalMergeSource>): String? {
        if (sources.isEmpty()) return "The multiplexer has no linked signals."
        val first = sources.first()
        if (first.messageType !in setOf("OBD", "CAN")) {
            return "Unsupported signal message type '" + first.messageType + "'."
        }
        if (first.messageType == "OBD" && first.response.size < 2) {
            return "OBD responses must include the service and PID bytes."
        }
        if (first.response.size != first.baseline.size || first.response.size != first.mask.size) {
            return "Signal response and bit mask sizes do not match."
        }
        for (source in sources.drop(1)) {
            if (source.response.size != first.response.size ||
                source.baseline.size != first.baseline.size ||
                source.mask.size != first.mask.size ||
                source.response.size != source.baseline.size ||
                source.response.size != source.mask.size
            ) {
                return "Signals produce responses with different lengths."
            }
            if (source.messageType != first.messageType) {
                return "Signals use different message types: " + first.messageType + " and " + source.messageType + "."
            }
            if (first.messageType == "OBD") {
                val firstPrefix = first.baseline.take(2).toByteArray()
                val sourcePrefix = source.baseline.take(2).toByteArray()
                if (!firstPrefix.contentEquals(sourcePrefix)) {
                    return "Signals target different OBD commands: " + firstPrefix.toHex() + " and " + sourcePrefix.toHex() + "."
                }
            }
        }
        for (source in sources) {
            if (source.messageType == "OBD" && source.mask.size >= 2 &&
                (source.mask[0].toInt() != 0 || source.mask[1].toInt() != 0)
            ) {
                return "Signal '" + source.name + "' targets the OBD response service or PID bytes. Multiplexed OBD signals must target response data bytes."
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
                        return "Signals '$owner' and '${source.name}' target the same bit (byte $index, bit $bit)."
                    }
                    owners[index][bit] = source.name
                }
                combinedMask[index] = (combinedMask[index].toInt() or mask).toByte()
                val changedOutsideMask =
                    ((source.response[index].toInt() xor source.baseline[index].toInt()) and mask.inv()) and 0xFF
                if (changedOutsideMask != 0) {
                    return "Signal '${source.name}' changes bits outside its declared signal range."
                }
            }
        }

        for (source in sources.drop(1)) {
            for (index in combinedMask.indices) {
                val immutableMask = (combinedMask[index].toInt() and 0xFF).inv() and 0xFF
                val difference =
                    (source.baseline[index].toInt() xor first.baseline[index].toInt()) and immutableMask
                if (difference != 0) {
                    return "Signal baselines differ outside the selected bit ranges at byte $index."
                }
            }
        }
        return null
    }

    fun merge(sources: List<SignalMergeSource>): ByteArray {
        val error = incompatibility(sources)
        require(error == null) { error ?: "Signals are incompatible." }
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

fun BlockController.toSignalMergeSource(interpolate: (String) -> String): SignalMergeSource {
    return when {
        type == BlockController.Type.SEND_SIGNAL -> {
            val signal = getSignal()
                ?: throw IllegalArgumentException("Unknown signal: $signalPath")
            updateSignalValue(signalValue)
            val baseline = requireNotNull(libautodiag.getObdSignalResponse(signalPath, signal.min)) {
                "Signal '$signalPath' has no supported OBD response."
            }
            val response = requireNotNull(libautodiag.getObdSignalResponse(signalPath, signalValue)) {
                "Signal '$signalPath' has no supported OBD response."
            }
            val mask = requireNotNull(libautodiag.getObdSignalResponseMask(signalPath)) {
                "Native library cannot determine the bit range for '$signalPath'."
            }
            SignalMergeSource(signal.name.ifBlank { signal.path }, response, baseline, mask, "OBD")
        }
        type == BlockController.Type.SEND_OBD && customSignal != null -> {
            val obd = this as? ObdResponseBlockController
                ?: throw IllegalArgumentException("Custom signals require an OBD send block.")
            val config = requireNotNull(customSignal)
            updateSignalValue(signalValue)
            val baseline = obd.buildBaseResponsePayload(interpolate)
            val response = config.apply(baseline, signalValue)
            SignalMergeSource(config.name, response, baseline, config.mask(baseline.size), config.messageType)
        }
        type == BlockController.Type.DEFINE_SIGNAL -> {
            val obd = this as? DefineSignalBlockController
                ?: throw IllegalArgumentException("Define signal blocks must use the OBD send pipeline.")
            val config = requireNotNull(customSignal) {
                "Configure a signal before linking it to a multiplexer."
            }
            updateSignalValue(signalValue)
            val baseline = obd.buildBaseResponsePayload(interpolate)
            val response = config.apply(baseline, signalValue)
            SignalMergeSource(config.name, response, baseline, config.mask(baseline.size), config.messageType)
        }
        else -> throw IllegalArgumentException("Only signal source blocks can be linked to a signal multiplexer.")
    }
}

