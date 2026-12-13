package com.github.autodiag2.elm327emu.sim.serial.block.misc

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.TextBlockController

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
import com.github.autodiag2.elm327emu.sim.serial.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.serial.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.serial.setConfigurationExpression
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

class LogBlockController(name: String = "Log", text: String = "", logLevel: LogLevel = LogLevel.DEBUG, view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    TextBlockController(name = name, text = text, view = view, parent = parent, id = id) {
    override val hasAdvancedSettings = true
    var logLevel: LogLevel = logLevel
}

internal object LogBlockBehavior : BlockControllerBehavior {
    override val typeName = "log"
    override fun toJsonContent(block: BlockController) = (block as LogBlockController).let { JSONObject().apply { put("name", it.name); put("text", it.text); put("level", it.logLevel.name.lowercase()) } }
    override fun fromJson(content: JSONObject, id: Int) =
        LogBlockController(content.optString("name", "Log"), content.optString("text", ""), LogLevel.valueOf(content.optString("level", "DEBUG").uppercase()), id = id)
    override fun edit(block: BlockController) { with(block as LogBlockController) {

        val layout = android.view.LayoutInflater
            .from(view!!.context)
            .inflate(
                R.layout.sim_customserial_edit_log,
                null
            ) as LinearLayout
        val nameInput = addNameConfigurationEditor(layout)

        val level = layout.findViewById<Spinner>(
            R.id.sim_customserial_edit_log_level
        )

        val message = layout.findViewById<EditText>(
            R.id.sim_customserial_edit_log_text
        )

        val levels = LogLevel.entries
        val levelExpression = EditText(view!!.context).apply {
            hint = view!!.context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(configurationInput("logLevel", ""))
        }
        val levelExpressionLabel = TextView(view!!.context).apply {
            setText(R.string.sim_custom_serial_script_log_level_expression)
        }
        (layout as LinearLayout).addView(levelExpressionLabel)
        layout.addView(levelExpression)
        layout.addAdvancedModeToggle(block, listOf(levelExpressionLabel, levelExpression))

        level.setSelection(
            levels.indexOf(logLevel).coerceAtLeast(0)
        )

        message.setText(text)

        android.app.AlertDialog.Builder(view!!.context)
            .setTitle(name.ifBlank { view!!.context.getString(R.string.sim_custom_serial_script_block_name_log) })
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                saveNameConfiguration(nameInput)
                if (!setConfigurationExpression("logLevel", levelExpression.text.toString(), ConfigurationExpressionType.STRING, logLevel.name)) {
                    logLevel = levels[level.selectedItemPosition]
                }
                text = message.text.toString()
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    
    } }
}
