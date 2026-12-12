package com.github.autodiag2.elm327emu.sim.serial

import android.app.AlertDialog
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.block.TextBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.TimedBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.TimedTextBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableWriteBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.ReceiveBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.SignalSendBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.ObdResponseBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableControllerBlockController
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
    internal fun evaluate(engine: SerialExpressionEngine): Any? {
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

fun LinearLayout.addAdvancedModeToggle(vararg advancedViews: android.view.View) {
    val toggle = android.widget.Switch(context).apply {
        setText(R.string.sim_custom_serial_script_advanced)
    }
    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
        addView(
            toggle,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
    }
    addView(
        header,
        0,
        LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    )
    fun updateVisibility(advanced: Boolean) {
        advancedViews.forEach {
            it.visibility = if (advanced) android.view.View.VISIBLE else android.view.View.GONE
        }
    }
    toggle.setOnCheckedChangeListener { _, checked -> updateVisibility(checked) }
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

internal fun BlockController.applyConfigurationExpressions(engine: SerialExpressionEngine) {
    if (configurationExpressions.isEmpty()) return

    val previousSignalMin = (this as? SignalSendBlockController)?.signalMinOverride
    val previousSignalMax = (this as? SignalSendBlockController)?.signalMaxOverride
    val previousInputMinimum = (this as? VariableControllerBlockController)?.inputMinimum
    val previousInputMaximum = (this as? VariableControllerBlockController)?.inputMaximum
    val previousInputValue = (this as? VariableControllerBlockController)?.inputValue
    val previousCustomSignal = (this as? ObdResponseBlockController)?.customSignal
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
                is ObdResponseBlockController -> customSignal = customSignal?.copy(min = value as Double)
            }
            "signal.max" -> when (this) {
                is SignalSendBlockController -> signalMaxOverride = value as Double
                is ObdResponseBlockController -> customSignal = customSignal?.copy(max = value as Double)
            }
            "signal.step" -> (this as? ObdResponseBlockController)?.let {
                it.customSignal = it.customSignal?.copy(step = value as Double)
            }
            "signal.factor" -> (this as? ObdResponseBlockController)?.let {
                it.customSignal = it.customSignal?.copy(factor = value as Double)
            }
            "signal.offset" -> (this as? ObdResponseBlockController)?.let {
                it.customSignal = it.customSignal?.copy(offset = value as Double)
            }
            "signal.byteOffset" -> (this as? ObdResponseBlockController)?.let {
                it.customSignal = it.customSignal?.copy(byteOffset = value as Int)
            }
            "signal.bitOffset" -> (this as? ObdResponseBlockController)?.let {
                it.customSignal = it.customSignal?.copy(bitOffset = value as Int)
            }
            "signal.bitLength" -> (this as? ObdResponseBlockController)?.let {
                it.customSignal = it.customSignal?.copy(bitLength = value as Int)
            }
            "signal.name" -> (this as? ObdResponseBlockController)?.let {
                it.customSignal = it.customSignal?.copy(name = value as String)
            }
            "signal.unit" -> (this as? ObdResponseBlockController)?.let {
                it.customSignal = it.customSignal?.copy(unit = value as String)
            }
            "signal.path" -> (this as? SignalSendBlockController)?.signalPath = value as String
            "variableName" -> (this as? VariableWriteBlockController)?.variableName = value as String
            "logLevel" -> (this as? LogBlockController)?.let {
                it.logLevel = runCatching { LogLevel.valueOf((value as String).uppercase()) }.getOrDefault(it.logLevel)
            }
            "match" -> (this as? ReceiveBlockController)?.match = value as String
            "ignoreCase" -> (this as? ReceiveBlockController)?.ignoreCase = value as Boolean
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
    } else if (this is ObdResponseBlockController) {
        customSignal?.let { current ->
            val previous = previousCustomSignal ?: return@let
            var valid = current
            if (!valid.min.isFinite() || !valid.max.isFinite() || valid.min > valid.max) {
                valid = valid.copy(min = previous.min, max = previous.max)
            }
            if (!valid.step.isFinite() || valid.step <= 0.0) {
                valid = valid.copy(step = previous.step)
            }
            if (!valid.factor.isFinite() || valid.factor == 0.0) {
                valid = valid.copy(factor = previous.factor)
            }
            if (valid.byteOffset < 0) valid = valid.copy(byteOffset = previous.byteOffset)
            if (valid.bitOffset !in 0..7) valid = valid.copy(bitOffset = previous.bitOffset)
            if (valid.bitLength !in 1..32) valid = valid.copy(bitLength = previous.bitLength)
            val rawLimit = (1L shl valid.bitLength) - 1L
            val minimumRaw = (valid.min - valid.offset) / valid.factor
            val maximumRaw = (valid.max - valid.offset) / valid.factor
            if (!minimumRaw.isFinite() || !maximumRaw.isFinite() ||
                minimumRaw < 0.0 || maximumRaw < 0.0 ||
                minimumRaw > rawLimit.toDouble() || maximumRaw > rawLimit.toDouble()
            ) {
                valid = valid.copy(
                    min = previous.min,
                    max = previous.max,
                    factor = previous.factor,
                    offset = previous.offset
                )
            }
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
