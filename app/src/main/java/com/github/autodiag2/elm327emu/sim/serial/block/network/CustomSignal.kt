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
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

class CustomSignalBlockController(name: String = "Custom Signal", text: String = "410000", timeoutMs: Int = DEFAULT_TIMEOUT_MS, view: BlockView? = null, parent: BlockController? = null, id: Int? = null, signalValue: Double = 0.0, customSignal: CustomSignalConfig = CustomSignalConfig()) :
    ObdResponseBlockController(timeoutMs = timeoutMs, name = name, text = text, view = view, parent = parent, id = id, signalValue = signalValue, customSignal = customSignal) {
    override fun buildResponsePayload(interpolate: (String) -> String, signalSources: List<BlockController>): ByteArray {
        val config = requireNotNull(customSignal) { "Configure the signal before sending its response." }
        updateSignalValue(signalValue)
        return config.apply(buildBaseResponsePayload(interpolate), signalValue)
    }
}

internal object CustomSignalBlockBehavior : BlockControllerBehavior {
    override val typeName = "custom_signal"
    override fun toJsonContent(block: BlockController): JSONObject {
        val custom = block as CustomSignalBlockController
        val config = requireNotNull(custom.customSignal)
        val value = JSONObject()
        value.put("name", custom.name); value.put("text", custom.text); value.put("timeoutMs", custom.timeoutMs)
        value.put("signalValue", custom.signalValue); value.put("customSignal", customSignalConfigToJson(config, true))
        return value
    }
    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val config = content.optJSONObject("customSignal")?.let { customSignalConfigFromJson(it, true) } ?: CustomSignalConfig()
        return CustomSignalBlockController(content.optString("name", "Custom Signal"), content.optString("text", "410000"), content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS), id = id, signalValue = content.optDouble("signalValue", config.min), customSignal = config)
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

        fun addFieldRow(vararg definitions: Triple<String, String, String>) {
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
                    inputType = if (key == "name" || key == "unit" || key == "example") {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    } else {
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                    }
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
        }

        addFieldRow(
            Triple("name", "Name", current.name),
            Triple("unit", "Unit", current.unit)
        )
        addFieldRow(Triple("timeout", "Timeout (ms)", timeoutMs.toString()))
        addFieldRow(Triple("example", "Example response", text.ifBlank { "410000" }))
        val valueLabel = TextView(context).apply {
            textSize = 14f
        }
        val slider = SeekBar(context)
        val preview = TextView(context).apply {
            textSize = 13f
        }
        layout.addView(valueLabel)
        layout.addView(slider)
        layout.addView(TextView(context).apply {
            text = "Preview"
            textSize = 12f
        })
        layout.addView(preview)

        addFieldRow(
            Triple("min", "Minimum", current.min.toString()),
            Triple("max", "Maximum", current.max.toString())
        )
        addFieldRow(
            Triple("step", "Slider step", current.step.toString()),
            Triple("factor", "Factor", current.factor.toString())
        )
        addFieldRow(
            Triple("offset", "Physical offset", current.offset.toString()),
            Triple("byteOffset", "Byte offset", current.byteOffset.toString())
        )
        addFieldRow(
            Triple("bitOffset", "Bit offset", current.bitOffset.toString()),
            Triple("bitLength", "Bit span", current.bitLength.toString())
        )

        var selectedValue = previousConfig?.let { signalValue } ?: current.min
        var activeConfig: CustomSignalConfig? = null
        var activeBase: ByteArray? = null
        var updatingSlider = false

        fun parsedConfig(): Pair<CustomSignalConfig?, MutableMap<String, String>> {
            val validation = mutableMapOf<String, String>()
            fun number(key: String): Double? = fields[key]?.text?.toString()?.trim()?.toDoubleOrNull()
                ?.takeIf { it.isFinite() } ?: run {
                    validation[key] = "Enter a valid number"
                    null
                }
            fun integer(key: String): Int? = fields[key]?.text?.toString()?.trim()?.toIntOrNull()
                ?: run {
                    validation[key] = "Enter an integer"
                    null
                }
            val min = number("min")
            val max = number("max")
            val step = number("step")
            val factor = number("factor")
            val offset = number("offset")
            val byteOffset = integer("byteOffset")
            val bitOffset = integer("bitOffset")
            val bitLength = integer("bitLength")
            if (min == null || max == null || step == null || factor == null || offset == null ||
                byteOffset == null || bitOffset == null || bitLength == null
            ) return Pair(null, validation)
            val config = CustomSignalConfig(
                name = fields.getValue("name").text.toString().trim().ifBlank { "Signal" },
                unit = fields.getValue("unit").text.toString().trim(),
                min = min,
                max = max,
                step = step,
                byteOffset = byteOffset,
                bitOffset = bitOffset,
                bitLength = bitLength,
                factor = factor,
                offset = offset,
                messageType = "OBD"
            )
            if (min > max) validation["max"] = "Maximum must be greater than or equal to minimum"
            if (step <= 0.0) validation["step"] = "Step must be greater than zero"
            if (factor == 0.0) validation["factor"] = "Factor must not be zero"
            if (byteOffset < 0) validation["byteOffset"] = "Byte offset must be non-negative"
            if (bitOffset !in 0..7) validation["bitOffset"] = "Bit offset must be between 0 and 7"
            if (bitLength !in 1..32) validation["bitLength"] = "Bit span must be between 1 and 32"
            if (bitLength in 1..32 && factor != 0.0) {
                val rawLimit = (1L shl bitLength) - 1L
                val minRaw = (min - offset) / factor
                val maxRaw = (max - offset) / factor
                if (minRaw < 0.0 || minRaw > rawLimit.toDouble()) {
                    validation["min"] = "Minimum is outside the 0–$rawLimit raw range"
                }
                if (maxRaw < 0.0 || maxRaw > rawLimit.toDouble()) {
                    validation["max"] = "Maximum exceeds the $bitLength-bit raw limit of $rawLimit"
                }
            }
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

        fun refreshPreview(): Boolean {
            val (config, validation) = parsedConfig()
            val base = parseExample()
            if (base == null) validation["example"] = "Enter an even number of hexadecimal digits"
            if (config != null && validation.isEmpty() && base != null) {
                try {
                    config.mask(base.size)
                    if (config.mask(base.size).take(2).any { it.toInt() != 0 }) {
                        validation["byteOffset"] = "OBD service and PID bytes cannot be modified"
                    }
                } catch (error: Exception) {
                    val message = error.message ?: "Bit range exceeds the example response"
                    val field = if (message.contains("exceeds")) "byteOffset" else "bitLength"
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
                slider.isEnabled = false
                valueLabel.text = "Invalid signal configuration"
                preview.text = "Unavailable"
                return false
            }
            val validConfig = config ?: return false
            val validBase = base ?: return false
            activeConfig = validConfig
            activeBase = validBase
            val count = kotlin.math.floor((validConfig.max - validConfig.min) / validConfig.step + 1e-9)
                .toInt().coerceIn(0, 100000)
            val clamped = selectedValue.coerceIn(validConfig.min, validConfig.max)
            selectedValue = (validConfig.min + kotlin.math.round((clamped - validConfig.min) / validConfig.step) * validConfig.step)
                .coerceIn(validConfig.min, validConfig.max)
            updatingSlider = true
            slider.max = count
            slider.progress = kotlin.math.round((selectedValue - validConfig.min) / validConfig.step)
                .toInt().coerceIn(0, count)
            slider.isEnabled = count > 0
            updatingSlider = false
            val shown = if (selectedValue == selectedValue.toLong().toDouble()) selectedValue.toLong().toString() else selectedValue.toString()
            valueLabel.text = "Value: $shown" + validConfig.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            preview.text = try {
                validConfig.apply(validBase, selectedValue).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            } catch (error: Exception) {
                "Invalid: " + (error.message ?: "Cannot build response")
            }
            return true
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshPreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        fields.values.forEach { it.addTextChangedListener(watcher) }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider) return
                val config = activeConfig ?: return
                selectedValue = (config.min + progress * config.step).coerceAtMost(config.max)
                val shown = if (selectedValue == selectedValue.toLong().toDouble()) selectedValue.toLong().toString() else selectedValue.toString()
                valueLabel.text = "Value: $shown" + config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                preview.text = try {
                    config.apply(activeBase ?: return, selectedValue)
                        .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                } catch (error: Exception) {
                    "Invalid: " + (error.message ?: "Cannot build response")
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        refreshPreview()

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle("Custom Signal")
            .setView(android.widget.ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshPreview()) return@setOnClickListener
                val config = activeConfig ?: return@setOnClickListener
                text = fields.getValue("example").text.toString()
                timeoutMs = fields.getValue("timeout").text.toString().toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                customSignal = config.copy(messageType = "OBD")
                updateSignalValue(selectedValue)
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    
    } }
}
