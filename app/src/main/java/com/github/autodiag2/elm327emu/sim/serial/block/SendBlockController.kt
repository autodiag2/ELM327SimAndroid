package com.github.autodiag2.elm327emu.sim.serial.block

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

class SendBlockController(name: String = "Send", timeoutMs: Int = DEFAULT_TIMEOUT_MS, text: String = "", interpretEscapes: Boolean = true, view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    BlockController(type = BlockController.Type.SEND, timeoutMs = timeoutMs, name = name, text = text, interpretEscapes = interpretEscapes, view = view, parent = parent, id = id)

internal object SendBlockBehavior : BlockControllerBehavior {
    override val typeName = "send"
    override fun toJsonContent(block: BlockController) = JSONObject().apply { put("name", block.name); put("timeoutMs", block.timeoutMs); put("text", block.text); put("interpret_esc", block.interpretEscapes) }
    override fun fromJson(content: JSONObject, id: Int) =
        SendBlockController(content.optString("name", "Send"), content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS), content.optString("text", ""), content.optBoolean("interpret_esc", true), id = id)
    override fun edit(block: BlockController) = editSendBlock(block)
}
internal fun editSendBlock(block: BlockController) {
    with(block) {

        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_send,
                    null
                ) as LinearLayout

        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_timeout
            )

        timeout.setText(
            block.timeoutMs
                .toString()
        )

        val initial_text_label =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_send_text_label
            )

        val initial_text =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_text
            )

        initial_text.setText(
            block.text
        )

        val hexValidationError = TextView(view!!.context).apply {
            setTextColor(0xffb00020.toInt())
            textSize = 12f
            visibility = android.view.View.GONE
        }

        if (type == BlockController.Type.SEND_OBD) {
            initial_text_label.setText(R.string.sim_customserial_edit_send_hex_text_label)
            layout.addView(hexValidationError, layout.indexOfChild(initial_text) + 1)

            fun updateHexValidation() {
                val error = validateObdHexAscii(initial_text.text.toString(), allowExpressions = true)
                hexValidationError.text = when (error) {
                    HexAsciiValidationError.EMPTY ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_empty)
                    HexAsciiValidationError.INVALID_CHARACTERS ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_invalid_characters)
                    HexAsciiValidationError.ODD_LENGTH ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_odd_length)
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
        if (type == BlockController.Type.SIGNAL_MULTIPLEXER) {
            timeout.visibility = android.view.View.GONE
        }
        if (type == BlockController.Type.SEND_OBD || type == BlockController.Type.SIGNAL_MULTIPLEXER) {
            escapes.visibility = android.view.View.GONE
        }
        if (type == BlockController.Type.SIGNAL_MULTIPLEXER) {
            initial_text.visibility = android.view.View.GONE
        }

        val dialog = android.app.AlertDialog.Builder(view!!.context)
            .setTitle(
                when (type) {
                    BlockController.Type.SEND_OBD -> R.string.sim_custom_serial_script_block_name_send_obd
                    BlockController.Type.SIGNAL_MULTIPLEXER -> R.string.sim_custom_serial_script_block_name_signal_multiplexer
                    else -> R.string.sim_custom_serial_script_send
                }
            )
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (type == BlockController.Type.SEND_OBD && validateObdHexAscii(initial_text.text.toString(), allowExpressions = true) != null) {
                    val error = validateObdHexAscii(initial_text.text.toString(), allowExpressions = true)
                    hexValidationError.text = when (error) {
                        HexAsciiValidationError.EMPTY ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_empty)
                        HexAsciiValidationError.INVALID_CHARACTERS ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_invalid_characters)
                        HexAsciiValidationError.ODD_LENGTH ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_odd_length)
                        null -> ""
                    }
                    hexValidationError.visibility = android.view.View.VISIBLE
                    return@setOnClickListener
                }

                timeoutMs =
                    timeout.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                text = initial_text.text.toString()
                interpretEscapes = escapes.isChecked
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    
    }
}

