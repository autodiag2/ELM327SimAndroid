package com.github.autodiag2.elm327emu.sim.ecu

import com.github.autodiag2.elm327emu.SimSignal

internal val SimSignal.isBooleanSignal: Boolean
    get() = unit.equals("bool", ignoreCase = true) || (min == 0.0 && max == 1.0 && step >= 1.0)

internal val SimSignal.displayUnit: String?
    get() = unit?.takeIf { !isBooleanSignal && it.isNotBlank() }
