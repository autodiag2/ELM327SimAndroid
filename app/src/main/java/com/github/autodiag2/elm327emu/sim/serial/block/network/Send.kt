package com.github.autodiag2.elm327emu.sim.serial.block.network

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.TimedTextBlockController

import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.validateHexPayload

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
import com.github.autodiag2.elm327emu.sim.serial.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.serial.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.serial.setConfigurationExpression
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource
import com.github.autodiag2.elm327emu.ui.CodeTypeface

class SendBlockController(name: String = "Send", timeoutMs: Int = DEFAULT_TIMEOUT_MS, text: String = "", interpretEscapes: Boolean = true, view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    TimedTextBlockController(name = name, timeoutMs = timeoutMs, text = text, interpretEscapes = interpretEscapes, view = view, parent = parent, id = id) {
    override val hasAdvancedSettings = true
}

internal object SendBlockBehavior : BlockControllerBehavior {
    override val typeName = "send"
    override fun toJsonContent(block: BlockController) = (block as SendBlockController).let { send -> JSONObject().apply { put("name", send.name); put("timeoutMs", send.timeoutMs); put("text", send.text); put("interpret_esc", send.interpretEscapes) } }
    override fun fromJson(content: JSONObject, id: Int) =
        SendBlockController(content.optString("name", "Send"), content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS), content.optString("text", ""), content.optBoolean("interpret_esc", true), id = id)
    override fun edit(block: BlockController) = editSendBlock(block)
}
internal fun editSendBlock(block: BlockController) {
    with(block as TimedTextBlockController) {

        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_send,
                    null
                ) as LinearLayout

        val timeoutLabel = layout.findViewById<TextView>(R.id.sim_customserial_edit_send_timeout_label)
        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_timeout
            )

        val nameInput = addNameConfigurationEditor(layout)
        timeout.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        timeout.setText(configurationInput("timeoutMs", timeoutMs))

        val initial_text_label =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_send_text_label
            )

        val initial_text =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_text
            )

        initial_text.typeface = CodeTypeface.regular(initial_text.context)
        initial_text.setText(
            text
        )

        val hexValidationError = TextView(view!!.context).apply {
            setTextColor(0xffb00020.toInt())
            textSize = 12f
            visibility = android.view.View.GONE
        }

        if (this is VehicleCommandSendBlockController) {
            initial_text_label.setText(R.string.sim_custom_serial_script_vehicle_command_payload)
            layout.addView(hexValidationError, layout.indexOfChild(initial_text) + 1)

            fun updateHexValidation() {
                val error = validateHexPayload(initial_text.text.toString(), allowExpressions = true)
                hexValidationError.text = when (error) {
                    HexAsciiValidationError.EMPTY ->
                        view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_empty)
                    HexAsciiValidationError.INVALID_CHARACTERS ->
                        view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_invalid_characters)
                    HexAsciiValidationError.ODD_LENGTH ->
                        view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_odd_length)
                    null -> ""
                }
                hexValidationError.visibility =
                    if (error == null) android.view.View.GONE else android.view.View.VISIBLE
            }

            initial_text.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateHexValidation()
                }

                override fun afterTextChanged(s: Editable?) {}
            })
            updateHexValidation()
        }

        val escapes =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_send_interpret_escapes
            )

        escapes.isChecked =
            interpretEscapes
        val escapesExpression = EditText(view!!.context).apply {
            hint = view!!.context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(configurationInput("interpretEscapes", ""))
        }
        val escapesExpressionLabel = TextView(view!!.context).apply {
            setText(R.string.sim_custom_serial_script_interpret_escapes_expression)
        }
        (layout as LinearLayout).addView(escapesExpressionLabel)
        layout.addView(escapesExpression)
        val isVehicleCommand = this is VehicleCommandSendBlockController
        if (isVehicleCommand) {
            escapes.visibility = android.view.View.GONE
            escapesExpressionLabel.visibility = android.view.View.GONE
            escapesExpression.visibility = android.view.View.GONE
        }
        if (isVehicleCommand) {
            layout.addAdvancedModeToggle(block, listOf(timeoutLabel, timeout))
        } else {
            layout.addAdvancedModeToggle(block, listOf(timeoutLabel, timeout, escapesExpressionLabel, escapesExpression))
        }

        val dialog = android.app.AlertDialog.Builder(view!!.context)
            .setTitle(
                when (this) {
                    is VehicleCommandSendBlockController -> R.string.sim_custom_serial_script_block_name_vehicle_command
                    else -> R.string.sim_custom_serial_script_send
                }
            )
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (this is VehicleCommandSendBlockController && validateHexPayload(initial_text.text.toString(), allowExpressions = true) != null) {
                    val error = validateHexPayload(initial_text.text.toString(), allowExpressions = true)
                    hexValidationError.text = when (error) {
                        HexAsciiValidationError.EMPTY ->
                            view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_empty)
                        HexAsciiValidationError.INVALID_CHARACTERS ->
                            view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_invalid_characters)
                        HexAsciiValidationError.ODD_LENGTH ->
                            view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_odd_length)
                        null -> ""
                    }
                    hexValidationError.visibility = android.view.View.VISIBLE
                    return@setOnClickListener
                }

                saveNameConfiguration(nameInput)
                val timeoutExpression = timeout.text.toString()
                if (!setConfigurationExpression("timeoutMs", timeoutExpression, ConfigurationExpressionType.INTEGER, timeoutMs)) {
                    timeoutMs = timeoutExpression.toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                }

                text = initial_text.text.toString()
                if (!setConfigurationExpression("interpretEscapes", escapesExpression.text.toString(), ConfigurationExpressionType.BOOLEAN, interpretEscapes)) {
                    interpretEscapes = escapes.isChecked
                }
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    
    }
}

