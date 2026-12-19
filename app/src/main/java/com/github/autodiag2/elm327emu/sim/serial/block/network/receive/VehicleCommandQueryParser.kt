package com.github.autodiag2.elm327emu.sim.serial.block.network.receive



internal object VehicleCommandQueryParser {
    fun parse(
        input: String,
        lineEnding: String
    ): List<String> {
        var request = input
        if (lineEnding.isNotEmpty() && request.endsWith(lineEnding)) {
            request = request.dropLast(lineEnding.length)
        }
        request = request.trim().trimEnd('\r', '\n', ' ', '\t')
            .replace(Regex("(?i)0x"), "")
            .replace(Regex("[\\s,;:_-]"), "")
            .uppercase()

        if (
            request.length >= 3 &&
            request.length % 2 != 0 &&
            request.last() in '0'..'9'
        ) {
            request = request.dropLast(1)
        }

        if (request.length < 2 || request.any { it !in "0123456789ABCDEF" }) {
            return emptyList()
        }

        val service = request.substring(0, 2).toIntOrNull(16) ?: return emptyList()
        val parameterWidth = when (service) {
            0x01, 0x05, 0x06, 0x08, 0x09, 0x1A, 0x21 -> 2
            0x02, 0x22, 0x23 -> 4
            else -> return listOf(request)
        }

        val parameters = request.substring(2)
        if (parameters.isEmpty() || parameters.length % parameterWidth != 0) {
            return listOf(request)
        }

        return parameters.chunked(parameterWidth).map { parameter ->
            request.substring(0, 2) + parameter
        }
    }

    fun format(command: String, spaces: Boolean): String {
        if (!spaces || command.length % 2 != 0) return command
        return command.chunked(2).joinToString(" ")
    }

    fun isCanProtocol(
        protocol: Int,
        isCan11Bits: Boolean,
        isCan29Bits: Boolean
    ): Boolean = isCan11Bits || isCan29Bits || protocol in 6..12

    fun normalizeForMatching(
        rawInput: String,
        canProtocol: Boolean,
        autoFormat: Boolean,
        extendedAddressing: Boolean
    ): String? {
        if (!canProtocol || autoFormat) return rawInput
        return extractCanIsoTpSingleFramePayload(rawInput, extendedAddressing)
    }

    fun extractCanIsoTpSingleFramePayload(
        frameText: String,
        extendedAddressing: Boolean = false,
        canHeaderLength: Int = 0
    ): String? {
        val tokens = frameText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        var normalized = tokens.joinToString("")
        if (canHeaderLength > 0) {
            val headerByteCount = canHeaderLength / 2
            val headerTokenCount = when {
                tokens.first().length == canHeaderLength &&
                    tokens.first().all { it.digitToIntOrNull(16) != null } &&
                    tokens.size > 1 -> 1
                canHeaderLength % 2 == 0 &&
                    tokens.size > headerByteCount &&
                    tokens.take(headerByteCount).all {
                        it.length == 2 && it.all { character -> character.digitToIntOrNull(16) != null }
                    } -> headerByteCount
                else -> 0
            }
            normalized = if (headerTokenCount > 0) {
                tokens.drop(headerTokenCount).joinToString("")
            } else if (
                tokens.size == 1 &&
                normalized.length > canHeaderLength &&
                normalized.take(canHeaderLength).all { it.digitToIntOrNull(16) != null }
            ) {
                normalized.drop(canHeaderLength)
            } else {
                normalized
            }
        }
        if (normalized.isEmpty() || normalized.length % 2 != 0 || normalized.any { it.digitToIntOrNull(16) == null }) {
            return null
        }
        val frame = normalized.chunked(2).map { it.toInt(16) }
        val pciIndex = if (extendedAddressing) 1 else 0
        if (frame.size <= pciIndex) return null
        val pci = frame[pciIndex]
        if ((pci and 0xF0) != 0) return null
        val payloadLength = pci and 0x0F
        if (payloadLength == 0 || frame.size < pciIndex + 1 + payloadLength) return null
        return frame.subList(pciIndex + 1, pciIndex + 1 + payloadLength)
            .joinToString("") { "%02X".format(it) }
    }
}
