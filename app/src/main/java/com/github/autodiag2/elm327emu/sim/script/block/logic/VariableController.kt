package com.github.autodiag2.elm327emu.sim.script.block.logic

import android.content.Context
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import com.github.autodiag2.elm327emu.sim.script.block.SignalSliderController
import com.github.autodiag2.elm327emu.sim.script.engine.ScriptExpressionEngine
import org.json.JSONArray
import org.json.JSONObject

class VariableControllerBlockController(
    name: String = "Variable controller",
    var inputValue: Double = 0.0,
    var inputMinimum: Double = 0.0,
    var inputMaximum: Double = 100.0,
    val drives: MutableList<VariableDrive> = mutableListOf(),
    var inputAdvancedMode: Boolean = false,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : BlockController(name, view, parent, id), SignalSliderController {
    override val hasAdvancedSettings = true
    override var advancedModeEnabled: Boolean
        get() = inputAdvancedMode
        set(value) { inputAdvancedMode = value }

    override val signalValue: Double get() = inputValue
    override fun hasSignalSlider() = drives.any { it is CurveVariableDrive || it is ExpressionVariableDrive }
    override fun getSignal(): com.github.autodiag2.elm327emu.SimSignal? = null
    override fun getSignalMin() = inputMinimum
    override fun getSignalMax() = inputMaximum
    override fun getSignalStep() = 1.0
    override fun getSignalUnit(): String? = null
    override fun getSignalDisplayName(context: Context) = name

    override fun updateSignalValue(value: Double) {
        inputValue = value.coerceIn(minOf(inputMinimum, inputMaximum), maxOf(inputMinimum, inputMaximum))
    }

    internal fun evaluateDrives(
        engine: ScriptExpressionEngine,
        advanceDiscreteDrives: Boolean = true
    ) {
        engine.setVariable("input", inputValue)
        drives.forEach { drive ->
            if (drive is CurveVariableDrive) {
                val lowerBound = minOf(inputMinimum, inputMaximum)
                val upperBound = maxOf(inputMinimum, inputMaximum)
                drive.points.retainAll { it.x >= lowerBound && it.x <= upperBound }
            }
            val isDiscrete = drive is RandomVariableDrive || drive is CyclicVariableDrive
            if ((!isDiscrete || advanceDiscreteDrives) &&
                !ScriptExpressionEngine.isManagedSpecialVariable(drive.targetVariable)
            ) {
                engine.setVariable(drive.targetVariable, drive.evaluate(inputValue, engine))
            }
        }
    }
}

internal object VariableControllerBlockBehavior : BlockControllerBehavior {
    override val typeName = "variable_controller"

    override fun toJsonContent(block: BlockController) = (block as VariableControllerBlockController).let { controller ->
        JSONObject().apply {
            put("name", controller.name)
            put("inputValue", controller.inputValue)
            put("inputMinimum", controller.inputMinimum)
            put("inputMaximum", controller.inputMaximum)
            put("inputAdvancedMode", controller.inputAdvancedMode)
            put("drives", JSONArray().apply { controller.drives.forEach { put(it.toJson()) } })
        }
    }

    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val drives = mutableListOf<VariableDrive>()
        content.optJSONArray("drives")?.let { array ->
            for (index in 0 until array.length()) {
                VariableDrive.fromJson(array.optJSONObject(index) ?: continue)?.let(drives::add)
            }
        }
        return VariableControllerBlockController(
            name = content.optString("name", "Variable controller"),
            inputValue = content.optDouble("inputValue", 0.0),
            inputMinimum = content.optDouble("inputMinimum", 0.0),
            inputMaximum = content.optDouble("inputMaximum", 100.0),
            drives = drives,
            inputAdvancedMode = content.optBoolean("inputAdvancedMode", false),
            id = id
        )
    }

    override fun edit(block: BlockController) {
        VariableControllerEditor.show(block as VariableControllerBlockController)
    }
}
