package com.github.autodiag2.elm327emu.sim.serial.block

import android.content.Context
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.SignalValueExpressionEvaluator

abstract class TimedBlockController(
    name: String = "",
    var timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : BlockController(name, view, parent, id)

abstract class TextBlockController(
    name: String = "",
    var text: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : BlockController(name, view, parent, id)

abstract class TimedTextBlockController(
    name: String = "",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    var text: String = "",
    var interpretEscapes: Boolean = true,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : TimedBlockController(name, timeoutMs, view, parent, id)

interface SignalSliderController {
    val signalValue: Double
    fun hasSignalSlider(): Boolean
    fun getSignal(): SimSignal?
    fun getSignalMin(): Double?
    fun getSignalMax(): Double?
    fun getSignalStep(): Double?
    fun getSignalUnit(): String?
    fun getSignalDisplayName(context: Context): String
    fun updateSignalValue(value: Double)
}

interface VehicleCommandPayload {
    fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController> = emptyList(),
        valueExpressionEvaluator: SignalValueExpressionEvaluator? = null
    ): ByteArray
}

typealias ObdResponsePayload = VehicleCommandPayload
