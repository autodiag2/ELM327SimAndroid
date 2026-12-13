package com.github.autodiag2.elm327emu.sim.serial.block.network

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.TimedBlockController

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

class ClientConnectedBlockController(name: String = "Client connected", timeoutMs: Int = DEFAULT_TIMEOUT_MS, view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    TimedBlockController(name = name, timeoutMs = timeoutMs, view = view, parent = parent, id = id) {
    override val hasAdvancedSettings = true
}

internal object ClientConnectedBlockBehavior : BlockControllerBehavior {
    override val typeName = "client_connected"
    override fun toJsonContent(block: BlockController) = (block as ClientConnectedBlockController).let { JSONObject().apply { put("name", it.name); put("timeoutMs", it.timeoutMs) } }
    override fun fromJson(content: JSONObject, id: Int) =
        ClientConnectedBlockController(content.optString("name", "Client connected"), content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS), id = id)
    override fun edit(block: BlockController) = editClientConnectionStateBlock(block as TimedBlockController)
}
internal fun editClientConnectionStateBlock(block: TimedBlockController) {
    with(block) {

        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_client_connection_state,
                    null
                )

        val timeoutLabel = layout.findViewById<TextView>(R.id.sim_customserial_edit_client_connection_state_timeout_label)
        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_client_connection_state_timeout
            )

        val nameInput = addNameConfigurationEditor(layout as LinearLayout)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.setText(configurationInput("timeoutMs", timeoutMs))
        (layout as LinearLayout).addAdvancedModeToggle(block, listOf(timeoutLabel, input))

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_client_connection_state
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                saveNameConfiguration(nameInput)
                val timeoutExpression = input.text.toString()
                if (!setConfigurationExpression("timeoutMs", timeoutExpression, ConfigurationExpressionType.INTEGER, timeoutMs)) {
                    timeoutMs = timeoutExpression.toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                }

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    
    }
}

