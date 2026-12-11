package com.github.autodiag2.elm327emu.sim.serial.block.logic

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
import com.github.autodiag2.elm327emu.sim.serial.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.serial.setConfigurationExpression
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

class VariableWriteBlockController(name: String = "Write variable", variableName: String = "", valueExpression: String = "", view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    BlockController(name = name, view = view, parent = parent, id = id) {
    var variableName: String = variableName
    var valueExpression: String = valueExpression
}

internal object VariableWriteBlockBehavior : BlockControllerBehavior {
    override val typeName = "variable_write"
    override fun toJsonContent(block: BlockController) = (block as VariableWriteBlockController).let { JSONObject().apply { put("name", it.name); put("variable", it.variableName); put("value", it.valueExpression) } }
    override fun fromJson(content: JSONObject, id: Int) =
        VariableWriteBlockController(content.optString("name", "Write variable"), content.optString("variable", ""), content.optString("value", ""), id = id)
    override fun edit(block: BlockController) { with(block as VariableWriteBlockController) {

        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_variable_write,
                    null
                ) as LinearLayout
        val blockNameInput = addNameConfigurationEditor(layout)

        val variable =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_variable_write_name
            )

        variable.setText(configurationInput("variableName", variableName))

        val warning =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_variable_write_warning
            )

        fun updateWarning() {
            warning.visibility = if (
                SerialExpressionEngine.isManagedSpecialVariable(variable.text.toString())
            ) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }
        }

        variable.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateWarning()
            }

            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        updateWarning()

        val value =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_variable_write_value
            )

        value.setText(valueExpression)

        android.app.AlertDialog.Builder(view!!.context)
            .setTitle(R.string.sim_custom_serial_script_block_name_variable_write)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                saveNameConfiguration(blockNameInput)
                val variableExpression = variable.text.toString().trim()
                if (!setConfigurationExpression("variableName", variableExpression, ConfigurationExpressionType.STRING, variableName)) {
                    variableName = variableExpression
                }
                valueExpression = value.text.toString()
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    
    } }
}
