package com.github.autodiag2.elm327emu.sim.script.block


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
import com.github.autodiag2.elm327emu.sim.script.engine.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.script.engine.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.script.engine.configurationInput
import com.github.autodiag2.elm327emu.sim.script.engine.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.script.engine.setConfigurationExpression
import com.github.autodiag2.elm327emu.sim.script.engine.ScriptExpressionEngine

class DelayBlockController(name: String = "Delay", timeoutMs: Int = 10, view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    TimedBlockController(name = name, timeoutMs = timeoutMs, view = view, parent = parent, id = id)

internal object DelayBlockBehavior : BlockControllerBehavior {
    override val typeName = "delay"
    override fun toJsonContent(block: BlockController) = (block as DelayBlockController).let { JSONObject().apply { put("name", it.name); put("timeoutMs", it.timeoutMs) } }
    override fun fromJson(content: JSONObject, id: Int) =
        DelayBlockController(content.optString("name", "Delay"), content.optInt("timeoutMs", 10), id = id)
    override fun edit(block: BlockController) { with(block as DelayBlockController) {

        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_delay,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_delay_timeout
            )

        val nameInput = addNameConfigurationEditor(layout as LinearLayout)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.setText(configurationInput("timeoutMs", timeoutMs))

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_delay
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
    
    } }
}
