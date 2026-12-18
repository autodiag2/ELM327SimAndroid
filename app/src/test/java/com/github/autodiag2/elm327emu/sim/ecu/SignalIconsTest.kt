package com.github.autodiag2.elm327emu.sim.ecu

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.SimSignal
import org.junit.Assert.assertEquals
import org.junit.Test

class SignalIconsTest {
    private fun signal(path: String, unit: String, max: Double = 100.0) =
        SimSignal(path, path, unit, 0.0, max, 1.0, null)

    @Test
    fun choosesIconsForCommonSignals() {
        assertEquals(R.drawable.ic_signal_gauge, SignalIcons.forSignal(signal("SAEJ1979.engine_speed", "rpm")))
        assertEquals(R.drawable.ic_signal_vehicle, SignalIcons.forSignal(signal("SAEJ1979.vehicle_speed", "km/h")))
        assertEquals(R.drawable.ic_signal_temperature, SignalIcons.forSignal(signal("SAEJ1979.coolant_temp", "°C")))
        assertEquals(R.drawable.ic_signal_switch, SignalIcons.forSignal(signal("SAEJ1979.mil_status", "bool", 1.0)))
    }

    @Test
    fun usesUnitsAndFallbackForOtherSignals() {
        assertEquals(R.drawable.ic_signal_electric, SignalIcons.forSignal(signal("custom.sensor", "V")))
        assertEquals(R.drawable.ic_signal_wave, SignalIcons.forSignal(signal("custom.sensor", "raw")))
    }
}
