package com.github.autodiag2.elm327emu.sim.serial

internal object VehicleCommandQueryParser {
    fun parse(
        input: String,
        lineEnding: String
    ): List<String> {
        var request = input.trim()
        if (lineEnding.isNotEmpty() && request.endsWith(lineEnding)) {
            request = request.dropLast(lineEnding.length)
        }
        request = request.trimEnd('\r', '\n', ' ', '\t')
            .replace(Regex("(?i)0x"), "")
            .replace(Regex("[\\s,;:_-]"), "")
            .uppercase()

        if (request.length < 2 || request.any { it !in "0123456789ABCDEF" }) {
            return emptyList()
        }

        val service = request.substring(0, 2).toIntOrNull(16) ?: return emptyList()
        val parameterWidth = when (service) {
            0x01, 0x02, 0x05, 0x06, 0x08, 0x09, 0x0A, 0x21 -> 2
            0x22, 0x23 -> 4
            else -> return listOf(request)
        }

        var parameters = request.substring(2)
        if (
            parameters.isNotEmpty() &&
            parameters.length % parameterWidth != 0 &&
            parameters.last() in '1'..'9' &&
            (parameters.length - 1) % parameterWidth == 0
        ) {
            parameters = parameters.dropLast(1)
        }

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
}
