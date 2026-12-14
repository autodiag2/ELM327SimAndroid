package com.github.autodiag2.elm327emu.sim.serial.block.network

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior

import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.validateObdHexAscii

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.*
import androidx.core.view.setPadding
import org.json.JSONArray
import org.json.JSONObject
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.SimGeneratorGuiManager
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.serial.SignalValueExpressionEvaluator
import com.github.autodiag2.elm327emu.sim.serial.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.serial.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.hasConfigurationVariableReference
import com.github.autodiag2.elm327emu.sim.serial.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.serial.setConfigurationExpression
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.SignalMergeIssue
import com.github.autodiag2.elm327emu.sim.serial.SignalMergeException
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

class SignalSendBlockController(name: String = "Send signal", view: BlockView? = null, parent: BlockController? = null, id: Int? = null, signalPath: String = "", signalValue: Double = 0.0, signalMinOverride: Double? = null, signalMaxOverride: Double? = null) :
    VehicleCommandSendBlockController(name = name, signalValue = signalValue, view = view, parent = parent, id = id) {
    var signalPath: String = signalPath
    var signalMinOverride: Double? = signalMinOverride
    var signalMaxOverride: Double? = signalMaxOverride

    override fun getSignal(): SimSignal? = try {
        libautodiag.getSimSignals().firstOrNull { it.path == signalPath }
    } catch (_: Exception) {
        null
    }

    override fun hasSignalSlider(): Boolean = getSignal() != null
    override fun getSignalMin(): Double? = getSignal()?.let { signalMinOverride ?: it.min }
    override fun getSignalMax(): Double? = getSignal()?.let { signalMaxOverride ?: it.max }
    override fun getSignalStep(): Double? = getSignal()?.step
    override fun getSignalUnit(): String? = getSignal()?.unit
    override fun getSignalDisplayName(context: Context): String {
        val signal = getSignal() ?: return signalPath
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }
    fun setSignalRange(min: Double, max: Double) {
        if (!min.isFinite() || !max.isFinite() || min > max) {
            throw SignalMergeException(
                SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_invalid_range)
            )
        }
        signalMinOverride = min
        signalMaxOverride = max
        updateSignalValue(signalValue)
    }

    override fun updateSignalValue(value: Double) {
        val signal = getSignal() ?: return
        val min = getSignalMin() ?: signal.min
        val max = getSignalMax() ?: signal.max
        val step = getSignalStep()?.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
        val clamped = value.coerceIn(min, max)
        signalValue = (min + kotlin.math.round((clamped - min) / step) * step).coerceIn(min, max)
        view?.parentView?.refresh()
    }
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>,
        valueExpressionEvaluator: SignalValueExpressionEvaluator?,
        requestedObdCommands: List<String>?
    ): ByteArray {
        val signal = getSignal() ?: throw SignalMergeException(
            SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_unknown_signal, listOf(signalPath))
        )
        updateSignalValue(signalValue)
        return libautodiag.getObdSignalResponse(signalPath, signalValue)
            ?: throw SignalMergeException(
                SignalMergeIssue(
                    R.string.sim_custom_serial_script_signal_merge_unsupported_obd_response,
                    listOf(signal.name)
                )
            )
    }
}

internal object SignalSendBlockBehavior : BlockControllerBehavior {
    override val typeName = "send_signal"
    override fun toJsonContent(block: BlockController) = (block as SignalSendBlockController).let { signal -> JSONObject().apply {
        put("name", signal.name); put("signalPath", signal.signalPath); put("signalValue", signal.signalValue)
        signal.signalMinOverride?.let { put("signalMin", it) }; signal.signalMaxOverride?.let { put("signalMax", it) }
    } }
    override fun fromJson(content: JSONObject, id: Int) = SignalSendBlockController(
        content.optString("name", "Send signal"), id = id, signalPath = content.optString("signalPath", ""),
        signalValue = content.optDouble("signalValue", 0.0),
        signalMinOverride = if (content.has("signalMin")) content.optDouble("signalMin") else null,
        signalMaxOverride = if (content.has("signalMax")) content.optDouble("signalMax") else null
    )
    override fun edit(block: BlockController) { with(block as SignalSendBlockController) {

        val signals = try {
            libautodiag.getSimSignals().sortedBy { it.name.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }

        if (signals.isEmpty()) {
            android.app.AlertDialog.Builder(view!!.context)
                .setTitle(R.string.sim_custom_serial_script_block_name_send_signal)
                .setMessage(R.string.sim_custom_serial_script_signal_unavailable)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val context = view!!.context
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val blockNameInput = addNameConfigurationEditor(layout)
        val signalPathInput = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(configurationInput("signal.path", signalPath))
        }
        val signalPathLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_signal_path)
        }
        layout.addView(signalPathLabel)
        layout.addView(signalPathInput)
        val choices = Spinner(context)
        choices.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_item,
            signals.map {
                val label = getSignalDisplayNameFor(context, it)
                if (it.unit.isNullOrBlank()) label else "$label (${it.unit})"
            }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        val rangeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val minInput = EditText(context).apply {
            hint = context.getString(R.string.sim_custom_serial_script_signal_minimum)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
        }
        val maxInput = EditText(context).apply {
            hint = context.getString(R.string.sim_custom_serial_script_signal_maximum)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
        }
        rangeRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { setText(R.string.sim_custom_serial_script_signal_minimum) })
            addView(minInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rangeRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { setText(R.string.sim_custom_serial_script_signal_maximum) })
            addView(maxInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val rangeError = TextView(context)
        val valueText = TextView(context)
        val slider = SeekBar(context)
        layout.addView(choices)
        layout.addView(rangeRow)
        layout.addView(rangeError)
        layout.addView(valueText)
        layout.addView(slider)

        var selectedSignal = signals.firstOrNull { it.path == signalPath } ?: signals.first()
        var selectedValue = signalValue
        var selectedMin = signalMinOverride ?: selectedSignal.min
        var selectedMax = signalMaxOverride ?: selectedSignal.max
        var configuringSignal = false
        var updatingSlider = false
        var updatingValueInput = false
        val signalValueInput = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(configurationInput("signal.value", selectedValue))
        }
        val signalValueLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_signal_value)
        }
        layout.addView(signalValueLabel)
        layout.addView(signalValueInput)

        fun formatNumber(value: Double): String =
            if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

        fun refreshRange(): Boolean {
            val minText = minInput.text.toString().trim()
            val maxText = maxInput.text.toString().trim()
            val min = if (hasConfigurationVariableReference(minText)) selectedMin else minText.toDoubleOrNull()
            val max = if (hasConfigurationVariableReference(maxText)) selectedMax else maxText.toDoubleOrNull()
            minInput.error = null
            maxInput.error = null
            rangeError.text = ""

            if (min == null || !min.isFinite()) {
                minInput.error = context.getString(R.string.sim_custom_serial_script_signal_invalid_minimum)
                slider.isEnabled = false
                return false
            }
            if (max == null || !max.isFinite()) {
                maxInput.error = context.getString(R.string.sim_custom_serial_script_signal_invalid_maximum)
                slider.isEnabled = false
                return false
            }
            if (min > max) {
                rangeError.setText(R.string.sim_custom_serial_script_signal_invalid_range)
                slider.isEnabled = false
                return false
            }

            selectedMin = min
            selectedMax = max
            selectedValue = selectedValue.coerceIn(selectedMin, selectedMax)
            val step = selectedSignal.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
            val stepCount = kotlin.math.ceil((selectedMax - selectedMin) / step)
                .coerceIn(0.0, 100000.0).toInt()
            updatingSlider = true
            slider.isEnabled = true
            slider.max = stepCount
            slider.progress = kotlin.math.round((selectedValue - selectedMin) / step)
                .toInt().coerceIn(0, stepCount)
            selectedValue = (selectedMin + slider.progress * step).coerceAtMost(selectedMax)
            updatingSlider = false
            valueText.text = formatSignalValue(context, selectedSignal, selectedValue)
            return true
        }

        fun configureSignal(signal: SimSignal) {
            configuringSignal = true
            val isCurrentSignal = signal.path == signalPath
            selectedSignal = signal
            selectedMin = if (isCurrentSignal) signalMinOverride ?: signal.min else signal.min
            selectedMax = if (isCurrentSignal) signalMaxOverride ?: signal.max else signal.max
            selectedValue = if (isCurrentSignal) {
                signalValue
            } else {
                val current = try {
                    SimGeneratorGuiManager.getSignalValue(signal.path)
                } catch (_: Exception) {
                    Double.NaN
                }
                if (current.isNaN()) signal.min else current
            }
            minInput.setText(if (isCurrentSignal) configurationInput("signal.min", selectedMin) else formatNumber(selectedMin))
            maxInput.setText(if (isCurrentSignal) configurationInput("signal.max", selectedMax) else formatNumber(selectedMax))
            signalPathInput.setText(if (isCurrentSignal) configurationInput("signal.path", signal.path) else signal.path)
            configuringSignal = false
            refreshRange()
        }

        minInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!configuringSignal) refreshRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        maxInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!configuringSignal) refreshRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        signalValueInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (updatingValueInput || hasConfigurationVariableReference(s.toString())) return
                s.toString().trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.let {
                    selectedValue = it.coerceIn(selectedMin, selectedMax)
                    if (!configuringSignal) refreshRange()
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider || !slider.isEnabled) return
                val step = selectedSignal.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
                selectedValue = (selectedMin + progress * step).coerceAtMost(selectedMax)
                updatingValueInput = true
                signalValueInput.setText(formatNumber(selectedValue))
                updatingValueInput = false
                valueText.text = formatSignalValue(context, selectedSignal, selectedValue)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })

        choices.setSelection(signals.indexOf(selectedSignal).coerceAtLeast(0))
        choices.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, item: android.view.View?, position: Int, id: Long) {
                if (position in signals.indices && signals[position].path != selectedSignal.path) {
                    configureSignal(signals[position])
                }
            }
        }
        configureSignal(selectedSignal)
        layout.addAdvancedModeToggle(
            block,
            listOf(
                signalPathLabel,
                signalPathInput,
                rangeRow,
                rangeError,
                signalValueLabel,
                signalValueInput
            )
        )

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_send_signal)
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshRange()) return@setOnClickListener
                saveNameConfiguration(blockNameInput)
                val pathExpression = signalPathInput.text.toString()
                if (!setConfigurationExpression("signal.path", pathExpression, ConfigurationExpressionType.STRING, selectedSignal.path)) {
                    signalPath = pathExpression
                } else {
                    signalPath = selectedSignal.path
                }
                setConfigurationExpression("signal.min", minInput.text.toString(), ConfigurationExpressionType.DOUBLE, selectedMin)
                setConfigurationExpression("signal.max", maxInput.text.toString(), ConfigurationExpressionType.DOUBLE, selectedMax)
                val valueExpression = signalValueInput.text.toString()
                if (!setConfigurationExpression("signal.value", valueExpression, ConfigurationExpressionType.DOUBLE, selectedValue)) {
                    selectedValue = valueExpression.toDoubleOrNull()?.takeIf { it.isFinite() }?.coerceIn(selectedMin, selectedMax) ?: selectedValue
                }
                setSignalRange(selectedMin, selectedMax)
                updateSignalValue(selectedValue)
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    
    } }

    private fun getSignalDisplayNameFor(context: Context, signal: SimSignal): String {
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }

    private fun formatSignalValue(context: Context, signal: SimSignal, value: Double): String {
        val shown = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
        val unit = signal.unit?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
        return context.getString(R.string.sim_custom_serial_script_signal_value_format, shown, unit)
    }
}
