package com.github.autodiag2.elm327emu.sim.serial.block.network

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior

import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.HexAsciiValidationError

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.*
import androidx.core.view.setPadding
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.SimGeneratorGuiManager
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SignalByteOrder
import com.github.autodiag2.elm327emu.sim.serial.SignalBitOrder
import com.github.autodiag2.elm327emu.sim.serial.SignalValueExpressionEvaluator
import com.github.autodiag2.elm327emu.sim.serial.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.serial.evaluateSignalValueExpression
import com.github.autodiag2.elm327emu.sim.serial.inverseSignalValueExpressionRange
import com.github.autodiag2.elm327emu.sim.serial.inverseSignalValueExpressionInput
import com.github.autodiag2.elm327emu.sim.serial.inverseSignalValueExpressionStep
import com.github.autodiag2.elm327emu.sim.serial.expressionVariableReferences
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.hasConfigurationVariableReference
import com.github.autodiag2.elm327emu.sim.serial.setConfigurationExpression
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.isObdServiceResponse
import com.github.autodiag2.elm327emu.sim.serial.SignalMergeIssue
import com.github.autodiag2.elm327emu.sim.serial.SignalMergeException
import com.github.autodiag2.elm327emu.sim.serial.localizedSignalMergeMessage
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

class CustomSignalBlockController(
    name: String = "Custom Signal",
    text: String = "410000",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig = CustomSignalConfig(),
    var signalValueExpression: String = "\$input"
) : VehicleCommandSendBlockController(
    timeoutMs = timeoutMs,
    name = name,
    text = text,
    view = view,
    parent = parent,
    id = id,
    signalValue = signalValue,
    customSignal = customSignal
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>,
        valueExpressionEvaluator: SignalValueExpressionEvaluator?,
        requestedObdCommands: List<String>?
    ): ByteArray {
        val config = customSignal ?: throw SignalMergeException(
            SignalMergeIssue(R.string.sim_custom_serial_script_signal_merge_configure_before_sending)
        )
        updateSignalValue(signalValue)
        return config.apply(buildBaseVehicleCommandPayload(interpolate), signalValue) { input ->
            evaluateSignalValueExpression(signalValueExpression, input, valueExpressionEvaluator)
        }
    }
}

internal object CustomSignalBlockBehavior : BlockControllerBehavior {
    override val typeName = "custom_signal"
    override fun toJsonContent(block: BlockController): JSONObject {
        val custom = block as CustomSignalBlockController
        val config = requireNotNull(custom.customSignal)
        val value = JSONObject()
        value.put("name", custom.name); value.put("text", custom.text); value.put("timeoutMs", custom.timeoutMs)
        value.put("signalValue", custom.signalValue)
        value.put("signalValueExpression", custom.signalValueExpression)
        value.put("customSignal", customSignalConfigToJson(config.copy(messageType = "VEHICLE_COMMAND")))
        return value
    }
    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val configJson = content.optJSONObject("customSignal")
        val config = configJson?.let { customSignalConfigFromJson(it).copy(messageType = "VEHICLE_COMMAND") } ?: CustomSignalConfig()
        val legacyFactor = configJson?.optDouble("factor", 1.0) ?: 1.0
        val legacyOffset = configJson?.optDouble("offset", 0.0) ?: 0.0
        val legacyExpression = if (legacyFactor.isFinite() && legacyFactor != 0.0 &&
            (legacyFactor != 1.0 || legacyOffset != 0.0)
        ) {
            "(\$input - $legacyOffset) / $legacyFactor"
        } else {
            "\$input"
        }
        return CustomSignalBlockController(
            name = content.optString("name", "Custom Signal"),
            text = content.optString("text", "410000"),
            timeoutMs = content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
            id = id,
            signalValue = content.optDouble("signalValue", config.min),
            customSignal = config,
            signalValueExpression = content.optString("signalValueExpression", legacyExpression)
        )
    }
    override fun edit(block: BlockController) { with(block as CustomSignalBlockController) {

        val context = view!!.context
        val previousConfig = customSignal
        val current = previousConfig ?: CustomSignalConfig()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18)
        }
        val fields = linkedMapOf<String, EditText>()
        val errors = linkedMapOf<String, TextView>()

        fun addFieldRow(vararg definitions: Triple<String, String, String>): LinearLayout {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for ((key, label, value) in definitions) {
                val column = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(4)
                }
                column.addView(TextView(context).apply {
                    text = label
                    textSize = 12f
                })
                val input = EditText(context).apply {
                    setSingleLine(true)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    setText(value)
                }
                val error = TextView(context).apply {
                    setTextColor(android.graphics.Color.RED)
                    textSize = 10f
                }
                fields[key] = input
                errors[key] = error
                column.addView(input)
                column.addView(error)
                row.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            layout.addView(row)
            return row
        }

        addFieldRow(
            Triple("name", context.getString(R.string.sim_custom_serial_script_signal_name), configurationInput("signal.name", current.name)),
            Triple("unit", context.getString(R.string.sim_custom_serial_script_signal_unit), configurationInput("signal.unit", current.unit))
        )
        addFieldRow(Triple("example", context.getString(R.string.sim_custom_serial_script_signal_example_response), text.ifBlank { "410000" }))
        addFieldRow(
            Triple("byteOffset", context.getString(R.string.sim_custom_serial_script_signal_byte_offset), configurationInput("signal.byteOffset", current.byteOffset)),
            Triple("bitOffset", context.getString(R.string.sim_custom_serial_script_signal_bit_offset), configurationInput("signal.bitOffset", current.bitOffset)),
            Triple("bitLength", context.getString(R.string.sim_custom_serial_script_signal_bit_length), configurationInput("signal.bitLength", current.bitLength))
        )
        val valueExpressionLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_signal_value_expression)
        }
        val valueExpressionInput = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            hint = context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            setText(signalValueExpression)
        }
        val valueExpressionError = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.sol_yellow))
            textSize = 10f
            visibility = android.view.View.GONE
        }
        layout.addView(valueExpressionLabel)
        layout.addView(valueExpressionInput)
        layout.addView(valueExpressionError)
        val byteOrderValues = SignalByteOrder.entries
        val bitOrderValues = SignalBitOrder.entries
        val byteOrderSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_item,
                listOf(
                    context.getString(R.string.sim_custom_serial_script_signal_byte_order_big),
                    context.getString(R.string.sim_custom_serial_script_signal_byte_order_little)
                )
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(byteOrderValues.indexOf(current.byteOrder).coerceAtLeast(0))
        }
        val bitOrderSpinner = Spinner(context).apply {
            adapter = ArrayAdapter(
                context,
                android.R.layout.simple_spinner_item,
                listOf(
                    context.getString(R.string.sim_custom_serial_script_signal_bit_order_msb0),
                    context.getString(R.string.sim_custom_serial_script_signal_bit_order_lsb0)
                )
            ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(bitOrderValues.indexOf(current.bitOrder).coerceAtLeast(0))
        }
        val conventionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            val byteColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply { setText(R.string.sim_custom_serial_script_signal_byte_order) })
                addView(byteOrderSpinner)
            }
            val bitColumn = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply { setText(R.string.sim_custom_serial_script_signal_bit_order) })
                addView(bitOrderSpinner)
            }
            addView(byteColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(bitColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        layout.addView(conventionRow)
        val headerWarning = TextView(context).apply {
            setTextColor(ContextCompat.getColor(context, R.color.sol_yellow))
            textSize = 12f
            visibility = android.view.View.GONE
        }
        layout.addView(headerWarning)
        val valueLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_signal_value)
            textSize = 14f
        }
        val slider = SeekBar(context)
        val preview = TextView(context).apply {
            textSize = 13f
        }
        layout.addView(valueLabel)
        layout.addView(slider)
        layout.addView(TextView(context).apply {
            setText(R.string.sim_custom_serial_script_signal_preview)
            textSize = 12f
        })
        layout.addView(preview)
        val minMaxRow = addFieldRow(
            Triple("min", context.getString(R.string.sim_custom_serial_script_signal_minimum), configurationInput("signal.min", current.min)),
            Triple("max", context.getString(R.string.sim_custom_serial_script_signal_maximum), configurationInput("signal.max", current.max))
        )
        val stepRow = addFieldRow(
            Triple("step", context.getString(R.string.sim_custom_serial_script_signal_step), configurationInput("signal.step", current.step))
        )
        val timeoutRow = addFieldRow(
            Triple("timeout", context.getString(R.string.sim_custom_serial_script_signal_timeout), configurationInput("timeoutMs", timeoutMs))
        )
        var selectedValue = previousConfig?.let { signalValue } ?: current.min
        var manualRange = current.valueRangeManual ||
            hasConfigurationVariableReference(fields.getValue("min").text.toString()) ||
            hasConfigurationVariableReference(fields.getValue("max").text.toString())
        var manualStep = current.valueStepManual ||
            hasConfigurationVariableReference(fields.getValue("step").text.toString())
        var expressionRange: Pair<Double, Double>? = null
        var autoRangeActive = false
        var activeConfig: CustomSignalConfig? = null
        var activeBase: ByteArray? = null
        var updatingSlider = false
        var updatingExpressionRange = false

        fun parsedConfig(): Pair<CustomSignalConfig?, MutableMap<String, String>> {
            val validation = mutableMapOf<String, String>()
            fun number(key: String): Double? {
                val raw = fields[key]?.text?.toString()?.trim().orEmpty()
                if (hasConfigurationVariableReference(raw)) {
                    return when (key) {
                        "min" -> current.min
                        "max" -> current.max
                        else -> current.step
                    }
                }
                return raw.toDoubleOrNull()?.takeIf { it.isFinite() } ?: run {
                    validation[key] = context.getString(R.string.sim_custom_serial_script_signal_invalid_number)
                    null
                }
            }
            fun integer(key: String): Int? {
                val raw = fields[key]?.text?.toString()?.trim().orEmpty()
                if (hasConfigurationVariableReference(raw)) {
                    return when (key) {
                        "byteOffset" -> current.byteOffset
                        "bitOffset" -> current.bitOffset
                        else -> current.bitLength
                    }
                }
                return raw.toIntOrNull() ?: run {
                    validation[key] = context.getString(R.string.sim_custom_serial_script_signal_invalid_integer)
                    null
                }
            }
            val min = number("min")
            val max = number("max")
            val step = number("step")
            val byteOffset = integer("byteOffset")
            val bitOffset = integer("bitOffset")
            val bitLength = integer("bitLength")
            if (min == null || max == null || step == null ||
                byteOffset == null || bitOffset == null || bitLength == null
            ) return Pair(null, validation)
            val config = CustomSignalConfig(
                name = if (hasConfigurationVariableReference(fields.getValue("name").text.toString())) current.name else fields.getValue("name").text.toString().trim().ifBlank { context.getString(R.string.sim_custom_serial_script_signal_default_name) },
                unit = if (hasConfigurationVariableReference(fields.getValue("unit").text.toString())) current.unit else fields.getValue("unit").text.toString().trim(),
                min = min,
                max = max,
                step = step,
                byteOffset = byteOffset,
                bitOffset = bitOffset,
                bitLength = bitLength,
                byteOrder = byteOrderValues[byteOrderSpinner.selectedItemPosition],
                bitOrder = bitOrderValues[bitOrderSpinner.selectedItemPosition],
                messageType = "VEHICLE_COMMAND",
                valueRangeManual = manualRange,
                valueStepManual = manualStep
            )
            if (min > max) validation["max"] = context.getString(R.string.sim_custom_serial_script_signal_maximum_below_minimum)
            if (step <= 0.0) validation["step"] = context.getString(R.string.sim_custom_serial_script_signal_step_invalid)
            if (byteOffset < 0) validation["byteOffset"] = context.getString(R.string.sim_custom_serial_script_signal_byte_offset_invalid)
            if (bitOffset !in 0..7) validation["bitOffset"] = context.getString(R.string.sim_custom_serial_script_signal_bit_offset_invalid)
            if (bitLength !in 1..32) validation["bitLength"] = context.getString(R.string.sim_custom_serial_script_signal_bit_length_invalid)
            return Pair(config, validation)
        }

        fun parseExample(): ByteArray? {
            val input = fields.getValue("example").text.toString()
                .replace("0x", "", ignoreCase = true)
                .replace(Regex("[\\s,;:_-]"), "")
            if (input.isEmpty() || input.length % 2 != 0 ||
                !input.all { it in "0123456789abcdefABCDEF" }
            ) return null
            return ByteArray(input.length / 2) { index ->
                input.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        }

        fun transformSignalValue(input: Double): Double {
            val expression = valueExpressionInput.text.toString().ifBlank { "\$input" }
            return view?.parentView?.model?.stateMachine?.evaluateSignalValueExpression(expression, input)
                ?: evaluateSignalValueExpression(expression, input)
        }

        fun refreshPreview(): Boolean {
            val (config, validation) = parsedConfig()
            val base = parseExample()
            if (base == null) validation["example"] = context.getString(R.string.sim_custom_serial_script_signal_example_invalid)
            headerWarning.text = ""
            headerWarning.visibility = android.view.View.GONE
            if (config != null && base != null && isObdServiceResponse(base)) {
                val mask = runCatching { config.mask(base.size) }.getOrNull()
                if (mask?.take(2)?.any { it.toInt() != 0 } == true) {
                    headerWarning.setText(R.string.sim_custom_serial_script_signal_obd_header_warning)
                    headerWarning.visibility = android.view.View.VISIBLE
                }
            }
            if (config != null && validation.isEmpty() && base != null) {
                try {
                    config.mask(base.size)
                } catch (error: Exception) {
                    val issue = (error as? SignalMergeException)?.issue
                    val message = error.localizedSignalMergeMessage(context)
                        ?: context.getString(R.string.sim_custom_serial_script_signal_invalid_configuration)
                    val field = if (
                        issue?.messageResId == R.string.sim_custom_serial_script_signal_range_exceeds_response
                    ) "byteOffset" else "bitLength"
                    validation[field] = message
                }
            }
            for ((key, label) in errors) {
                label.text = validation[key].orEmpty()
            }
            val valid = validation.isEmpty() && config != null && base != null
            if (!valid) {
                activeConfig = null
                activeBase = null
                autoRangeActive = false
                slider.isEnabled = false
                valueLabel.setText(R.string.sim_custom_serial_script_signal_invalid_configuration)
                preview.setText(R.string.sim_custom_serial_script_signal_unavailable_preview)
                return false
            }
            val validConfig = config ?: return false
            val validBase = base ?: return false
            activeConfig = validConfig
            activeBase = validBase
            selectedValue = (selectedValue.takeIf { it.isFinite() } ?: validConfig.min)
                .coerceIn(validConfig.min, validConfig.max)
            autoRangeActive = expressionRange != null && !manualRange
            val range = validConfig.max - validConfig.min
            val maximumRaw = (1L shl validConfig.bitLength) - 1L
            val count = if (autoRangeActive) {
                minOf(maximumRaw, 1_000_000L).toInt()
            } else {
                kotlin.math.ceil(range / validConfig.step - 1e-9)
                    .toInt().coerceIn(0, 100000)
            }
            val progress = if (autoRangeActive) {
                val raw = runCatching { transformSignalValue(selectedValue) }.getOrNull()
                    ?.takeIf { it.isFinite() } ?: 0.0
                val ratio = (raw / maximumRaw).coerceIn(0.0, 1.0)
                kotlin.math.round(ratio * count).toInt().coerceIn(0, count)
            } else {
                kotlin.math.round((selectedValue - validConfig.min) / validConfig.step)
                    .toInt().coerceIn(0, count)
            }
            updatingSlider = true
            slider.max = count
            slider.progress = progress
            slider.isEnabled = count > 0
            updatingSlider = false
            val shown = if (selectedValue == selectedValue.toLong().toDouble()) {
                selectedValue.toLong().toString()
            } else {
                selectedValue.toString()
            }
            valueLabel.text = context.getString(
                R.string.sim_custom_serial_script_signal_value_format,
                shown,
                validConfig.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            )
            preview.text = try {
                validConfig.apply(validBase, selectedValue, ::transformSignalValue)
                    .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            } catch (error: Exception) {
                error.localizedSignalMergeMessage(context)
                    ?: context.getString(R.string.sim_custom_serial_script_signal_preview_error, "")
            }
            return true
        }

        fun formatNumber(value: Double): String =
            if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

        fun evaluateExpression(expression: String, input: Double): Double =
            view?.parentView?.model?.stateMachine?.evaluateSignalValueExpression(expression, input)
                ?: evaluateSignalValueExpression(expression, input)

        fun updateExpressionRange() {
            val bitLengthInput = fields.getValue("bitLength").text.toString()
            val bitLength = if (hasConfigurationVariableReference(bitLengthInput)) {
                current.bitLength
            } else {
                bitLengthInput.toIntOrNull()
            }?.takeIf { it in 1..32 }
            if (bitLength == null) {
                expressionRange = null
                valueExpressionError.setText(R.string.sim_custom_serial_script_signal_value_expression_manual_range_warning)
                valueExpressionError.visibility = android.view.View.VISIBLE
                refreshPreview()
                return
            }
            val expression = valueExpressionInput.text.toString().ifBlank { "\$input" }
            val references = expressionVariableReferences(expression)
            val canInvert = references.isNotEmpty() && references.all { it == "input" }
            val evaluator: SignalValueExpressionEvaluator = { formula, input ->
                evaluateExpression(formula, input)
            }
            val range = if (canInvert) {
                inverseSignalValueExpressionRange(expression, bitLength, evaluator)
            } else {
                null
            }
            expressionRange = range
            if (range == null) {
                if (manualRange) {
                    valueExpressionError.text = ""
                    valueExpressionError.visibility = android.view.View.GONE
                } else {
                    valueExpressionError.setText(R.string.sim_custom_serial_script_signal_value_expression_manual_range_warning)
                    valueExpressionError.visibility = android.view.View.VISIBLE
                }
            } else {
                if (!manualRange) {
                    updatingExpressionRange = true
                    fields.getValue("min").setText(formatNumber(range.first))
                    fields.getValue("max").setText(formatNumber(range.second))
                    updatingExpressionRange = false
                }
                if (!manualStep) {
                    inverseSignalValueExpressionStep(expression, evaluator)?.let { step ->
                        updatingExpressionRange = true
                        fields.getValue("step").setText(formatNumber(step))
                        updatingExpressionRange = false
                    }
                }
                valueExpressionError.text = ""
                valueExpressionError.visibility = android.view.View.GONE
            }
            refreshPreview()
        }

        fields.forEach { (key, field) ->
            field.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!updatingExpressionRange) {
                        if (key == "min" || key == "max") {
                            manualRange = true
                            updateExpressionRange()
                        } else if (key == "step") {
                            manualStep = true
                            refreshPreview()
                        } else if (key == "bitLength") {
                            updateExpressionRange()
                        } else {
                            refreshPreview()
                        }
                    }
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        valueExpressionInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateExpressionRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider) return
                val config = activeConfig ?: return
                if (autoRangeActive) {
                    val maximumRaw = (1L shl config.bitLength) - 1L
                    val ratio = if (slider.max == 0) 0.0 else progress.toDouble() / slider.max
                    val raw = kotlin.math.round(maximumRaw * ratio).toLong().toDouble()
                    val expression = valueExpressionInput.text.toString().ifBlank { "\$input" }
                    val input = inverseSignalValueExpressionInput(expression, raw) { formula, value ->
                        evaluateExpression(formula, value)
                    } ?: return
                    selectedValue = input.coerceIn(config.min, config.max)
                } else {
                    val target = config.min + progress * config.step
                    selectedValue = target.coerceIn(config.min, config.max)
                }
                val shown = if (selectedValue == selectedValue.toLong().toDouble()) {
                    selectedValue.toLong().toString()
                } else {
                    selectedValue.toString()
                }
                valueLabel.text = context.getString(
                    R.string.sim_custom_serial_script_signal_value_format,
                    shown,
                    config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                )
                preview.text = try {
                    config.apply(activeBase ?: return, selectedValue, ::transformSignalValue)
                        .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                } catch (error: Exception) {
                    error.localizedSignalMergeMessage(context)
                        ?: context.getString(R.string.sim_custom_serial_script_signal_preview_error, "")
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        updateExpressionRange()
        layout.addAdvancedModeToggle(
            block,
            listOf(
                valueExpressionLabel,
                valueExpressionInput,
                valueExpressionError,
                conventionRow,
                minMaxRow,
                stepRow,
                timeoutRow
            )
        )

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_custom_signal)
            .setView(android.widget.ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshPreview()) return@setOnClickListener
                val config = activeConfig ?: return@setOnClickListener
                val timeoutExpression = fields.getValue("timeout").text.toString()
                if (!setConfigurationExpression("timeoutMs", timeoutExpression, ConfigurationExpressionType.INTEGER, timeoutMs)) {
                    timeoutMs = timeoutExpression.toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                }
                setConfigurationExpression("signal.name", fields.getValue("name").text.toString(), ConfigurationExpressionType.STRING, current.name)
                setConfigurationExpression("signal.unit", fields.getValue("unit").text.toString(), ConfigurationExpressionType.STRING, current.unit)
                listOf(
                    "min" to ConfigurationExpressionType.DOUBLE,
                    "max" to ConfigurationExpressionType.DOUBLE,
                    "step" to ConfigurationExpressionType.DOUBLE,
                    "byteOffset" to ConfigurationExpressionType.INTEGER,
                    "bitOffset" to ConfigurationExpressionType.INTEGER,
                    "bitLength" to ConfigurationExpressionType.INTEGER
                ).forEach { (key, type) ->
                    val fallback = when (key) {
                        "min" -> current.min
                        "max" -> current.max
                        "step" -> current.step
                        "byteOffset" -> current.byteOffset
                        "bitOffset" -> current.bitOffset
                        else -> current.bitLength
                    }
                    setConfigurationExpression("signal.$key", fields.getValue(key).text.toString(), type, fallback)
                }
                setConfigurationExpression("signal.value", "", ConfigurationExpressionType.DOUBLE, selectedValue)
                signalValueExpression = valueExpressionInput.text.toString().ifBlank { "\$input" }
                signalValue = selectedValue.coerceIn(config.min, config.max)
                text = fields.getValue("example").text.toString()
                customSignal = config.copy(messageType = "VEHICLE_COMMAND")
                updateSignalValue(selectedValue)
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    
    } }
}
