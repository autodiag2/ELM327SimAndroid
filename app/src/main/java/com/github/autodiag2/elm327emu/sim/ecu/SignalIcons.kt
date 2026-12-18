package com.github.autodiag2.elm327emu.sim.ecu

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.SimSignal
import java.util.Locale

/** Icons are selected from stable signal identifiers and units, independent of translation. */
object SignalIcons {
    fun forSignal(signal: SimSignal): Int {
        val name = signal.path.lowercase(Locale.ROOT).replace('-', '_')
        val unit = signal.unit.orEmpty().lowercase(Locale.ROOT)
        return when {
            unit == "bool" || (signal.min == 0.0 && signal.max == 1.0 && signal.step >= 1.0) ->
                R.drawable.ic_signal_switch
            name.contains("temperature") || name.contains("temp") || unit in setOf("°c", "°f", "celsius", "fahrenheit") ->
                R.drawable.ic_signal_temperature
            name.contains("vehicle_speed") || name.contains("wheel_speed") || unit in setOf("km/h", "mph") ->
                R.drawable.ic_signal_vehicle
            name.contains("engine_speed") || unit == "rpm" -> R.drawable.ic_signal_gauge
            name.contains("pressure") || unit in setOf("kpa", "bar", "psi") -> R.drawable.ic_signal_gauge
            name.contains("voltage") || name.contains("current") || unit in setOf("v", "a", "mv") ->
                R.drawable.ic_signal_electric
            name.contains("fuel") || name.contains("tank") -> R.drawable.ic_signal_fuel
            name.contains("flow") || name.contains("air_mass") -> R.drawable.ic_signal_flow
            name.contains("distance") || unit in setOf("km", "mi") -> R.drawable.ic_signal_distance
            name.contains("position") || name.contains("throttle") || name.contains("pedal") ->
                R.drawable.ic_signal_position
            name.contains("engine") || name.contains("torque") -> R.drawable.ic_signal_engine
            else -> R.drawable.ic_signal_wave
        }
    }
}
