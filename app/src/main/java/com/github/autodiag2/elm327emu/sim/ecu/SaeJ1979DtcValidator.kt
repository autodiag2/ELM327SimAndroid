package com.github.autodiag2.elm327emu.sim.ecu

/** Validates the five-character DTC format used by SAE J1979 / OBD-II. */
object SaeJ1979DtcValidator {
    private val format = Regex("[PBCU][0-3][0-9A-F]{3}")

    fun normalize(input: CharSequence): String = input.toString().trim().uppercase()

    fun isValid(input: CharSequence): Boolean = format.matches(normalize(input))
}
