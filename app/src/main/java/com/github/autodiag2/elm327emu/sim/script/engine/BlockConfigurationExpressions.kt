package com.github.autodiag2.elm327emu.sim.script.engine

import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.TextBlockController
import com.github.autodiag2.elm327emu.sim.script.block.TimedBlockController
import com.github.autodiag2.elm327emu.sim.script.block.TimedTextBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.VariableControllerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.VariableWriteBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.ReceiveBlockBaseController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SignalSendBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.VehicleCommandSendBlockController

enum class ConfigurationExpressionType {
    STRING,
    DOUBLE,
    INTEGER,
    BOOLEAN
}

data class BlockConfigurationExpression(
    val expression: String,
    val type: ConfigurationExpressionType,
    val fallback: String
) {
    internal fun evaluate(engine: ScriptExpressionEngine): Any? {
        val value = try {
            if (type == ConfigurationExpressionType.STRING) {
                engine.interpolate(expression)
            } else {
                engine.evaluate(expression)
            }
        } catch (_: Exception) {
            null
        }
        return when (type) {
            ConfigurationExpressionType.STRING -> value?.toString() ?: fallback
            ConfigurationExpressionType.DOUBLE -> value.asDouble() ?: fallback.toDoubleOrNull()
            ConfigurationExpressionType.INTEGER -> value.asInteger() ?: fallback.toIntOrNull()
            ConfigurationExpressionType.BOOLEAN -> value.asBoolean() ?: fallback.toBooleanStrictOrNull()
        }
    }

    private fun Any?.asDouble(): Double? = when (this) {
        is Number -> toDouble().takeIf { it.isFinite() }
        is String -> trim().toDoubleOrNull()?.takeIf { it.isFinite() }
        else -> null
    }

    private fun Any?.asInteger(): Int? {
        val number = when (this) {
            is Number -> toDouble()
            is String -> trim().toDoubleOrNull()
            else -> null
        } ?: return null
        return number.takeIf { it.isFinite() && it % 1.0 == 0.0 && it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt()
    }

    private fun Any?.asBoolean(): Boolean? = when (this) {
        is Boolean -> this
        is Number -> toDouble().takeIf { it.isFinite() }?.let { it != 0.0 }
        is String -> when (trim().lowercase()) {
            "true", "1", "yes", "on" -> true
            "false", "0", "no", "off" -> false
            else -> null
        }
        else -> null
    }
}

internal fun hasConfigurationVariableReference(value: String): Boolean {
    return Regex("\\$[A-Za-z_][A-Za-z0-9_]*|\\$\\{").containsMatchIn(value)
}

fun BlockController.configurationInput(key: String, fallback: Any?): String {
    return configurationExpressions[key]?.expression ?: fallback?.toString().orEmpty()
}

fun BlockController.setConfigurationExpression(
    key: String,
    expression: String,
    type: ConfigurationExpressionType,
    fallback: Any?
): Boolean {
    if (hasConfigurationVariableReference(expression)) {
        configurationExpressions[key] = BlockConfigurationExpression(
            expression = expression,
            type = type,
            fallback = fallback?.toString().orEmpty()
        )
        return true
    }
    configurationExpressions.remove(key)
    return false
}

fun LinearLayout.addAdvancedModeToggle(
    block: BlockController,
    advancedViews: List<android.view.View>,
    basicViews: List<android.view.View> = emptyList()
) {
    if (!block.hasAdvancedSettings || advancedViews.isEmpty()) return

    val toggle = android.widget.Switch(context).apply {
        setText(R.string.sim_custom_serial_script_advanced)
        isChecked = block.advancedModeEnabled
    }
    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
        addView(toggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
    }
    addView(header, 0, LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ))
    fun updateVisibility(advanced: Boolean) {
        advancedViews.forEach {
            it.visibility = if (advanced) android.view.View.VISIBLE else android.view.View.GONE
        }
        basicViews.forEach {
            it.visibility = if (advanced) android.view.View.GONE else android.view.View.VISIBLE
        }
    }
    toggle.setOnCheckedChangeListener { _, checked ->
        block.advancedModeEnabled = checked
        updateVisibility(checked)
    }
    updateVisibility(toggle.isChecked)
}

fun BlockController.addNameConfigurationEditor(layout: LinearLayout): EditText {
    val context = layout.context
    val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    column.addView(TextView(context).apply {
        setText(R.string.sim_custom_serial_script_block_name_label)
    })
    val input = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        setSingleLine(true)
        setText(configurationInput("name", name))
    }
    column.addView(
        input,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    )
    layout.addView(
        column,
        0,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    )
    return input
}

fun BlockController.saveNameConfiguration(input: EditText) {
    val value = input.text.toString()
    if (!setConfigurationExpression("name", value, ConfigurationExpressionType.STRING, name)) {
        name = value
    }
}

fun BlockController.editNameOnly() {
    val context = view?.context ?: return
    val layout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }
    val input = addNameConfigurationEditor(layout)
    AlertDialog.Builder(context)
        .setTitle(R.string.sim_custom_serial_script_block_configuration_title)
        .setView(layout)
        .setPositiveButton(android.R.string.ok) { _, _ ->
            saveNameConfiguration(input)
            onDataChanged()
        }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}

internal fun BlockController.applyConfigurationExpressions(engine: ScriptExpressionEngine) {
    if (configurationExpressions.isEmpty()) return

    val previousSignalMin = (this as? SignalSendBlockController)?.signalMinOverride
    val previousSignalMax = (this as? SignalSendBlockController)?.signalMaxOverride
    val previousInputMinimum = (this as? VariableControllerBlockController)?.inputMinimum
    val previousInputMaximum = (this as? VariableControllerBlockController)?.inputMaximum
    val previousInputValue = (this as? VariableControllerBlockController)?.inputValue
    val previousCustomSignal = (this as? VehicleCommandSendBlockController)?.customSignal
    var evaluatedSignalValue: Double? = null
    var evaluatedInputValue: Double? = null

    for ((key, expression) in configurationExpressions.toMap()) {
        val value = expression.evaluate(engine) ?: continue
        when (key) {
            "name" -> name = value as String
            "timeoutMs" -> (this as? TimedBlockController)?.timeoutMs = (value as Int).coerceAtLeast(0)
            "text" -> (this as? TextBlockController)?.text = value as String
            "interpretEscapes" -> (this as? TimedTextBlockController)?.interpretEscapes = value as Boolean
            "signal.value" -> evaluatedSignalValue = value as Double
            "input.min" -> (this as? VariableControllerBlockController)?.inputMinimum = value as Double
            "input.max" -> (this as? VariableControllerBlockController)?.inputMaximum = value as Double
            "input.value" -> evaluatedInputValue = value as Double
            "signal.min" -> when (this) {
                is SignalSendBlockController -> signalMinOverride = value as Double
                is VehicleCommandSendBlockController -> customSignal = customSignal?.copy(min = value as Double)
            }
            "signal.max" -> when (this) {
                is SignalSendBlockController -> signalMaxOverride = value as Double
                is VehicleCommandSendBlockController -> customSignal = customSignal?.copy(max = value as Double)
            }
            "signal.step" -> (this as? VehicleCommandSendBlockController)?.let {
                it.customSignal = it.customSignal?.copy(step = value as Double)
            }
            "signal.byteOffset" -> (this as? VehicleCommandSendBlockController)?.let {
                it.customSignal = it.customSignal?.copy(byteOffset = value as Int)
            }
            "signal.bitOffset" -> (this as? VehicleCommandSendBlockController)?.let {
                it.customSignal = it.customSignal?.copy(bitOffset = value as Int)
            }
            "signal.bitLength" -> (this as? VehicleCommandSendBlockController)?.let {
                it.customSignal = it.customSignal?.copy(bitLength = value as Int)
            }
            "signal.name" -> (this as? VehicleCommandSendBlockController)?.let {
                it.customSignal = it.customSignal?.copy(name = value as String)
            }
            "signal.unit" -> (this as? VehicleCommandSendBlockController)?.let {
                it.customSignal = it.customSignal?.copy(unit = value as String)
            }
            "signal.path" -> (this as? SignalSendBlockController)?.signalPath = value as String
            "variableName" -> (this as? VariableWriteBlockController)?.variableName = value as String
            "logLevel" -> (this as? LogBlockController)?.let {
                it.logLevel = runCatching { LogLevel.valueOf((value as String).uppercase()) }.getOrDefault(it.logLevel)
            }
            "match" -> (this as? ReceiveBlockBaseController)?.match = value as String
            "ignoreCase" -> (this as? ReceiveBlockBaseController)?.ignoreCase = value as Boolean
            else -> {
                if (key.startsWith("pathButtonLabel.")) {
                    val targetId = key.substringAfter("pathButtonLabel.").toIntOrNull()
                    if (targetId != null) {
                        (this as? PathRouterBlockController)?.pathButtonLabels?.set(targetId, value as String)
                    }
                }
            }
        }
    }

    if (this is SignalSendBlockController) {
        val min = getSignalMin()
        val max = getSignalMax()
        if (min == null || max == null || !min.isFinite() || !max.isFinite() || min > max) {
            signalMinOverride = previousSignalMin
            signalMaxOverride = previousSignalMax
        }
        updateSignalValue(evaluatedSignalValue ?: signalValue)
    } else if (this is VehicleCommandSendBlockController) {
        customSignal?.let { current ->
            val previous = previousCustomSignal ?: return@let
            var valid = current
            if (!valid.min.isFinite() || !valid.max.isFinite() || valid.min > valid.max) {
                valid = valid.copy(min = previous.min, max = previous.max)
            }
            if (!valid.step.isFinite() || valid.step <= 0.0) {
                valid = valid.copy(step = previous.step)
            }
            if (valid.byteOffset < 0) valid = valid.copy(byteOffset = previous.byteOffset)
            if (valid.bitOffset !in 0..7) valid = valid.copy(bitOffset = previous.bitOffset)
            if (valid.bitLength !in 1..32) valid = valid.copy(bitLength = previous.bitLength)
            customSignal = valid
        }
        updateSignalValue(evaluatedSignalValue ?: signalValue)
    }

    if (this is VariableControllerBlockController) {
        if (!inputMinimum.isFinite() || !inputMaximum.isFinite() || inputMinimum > inputMaximum) {
            inputMinimum = previousInputMinimum ?: 0.0
            inputMaximum = previousInputMaximum ?: 100.0
        }
        updateSignalValue(evaluatedInputValue ?: previousInputValue ?: inputValue)
    }

    view?.parentView?.refresh()
}
