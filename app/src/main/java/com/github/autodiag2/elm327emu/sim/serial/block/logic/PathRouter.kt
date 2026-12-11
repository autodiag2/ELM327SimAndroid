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
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.serial.setConfigurationExpression
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

class PathRouterBlockController(
    name: String = "Path router",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    disabledPathTargets: MutableSet<Int> = mutableSetOf(),
    pathButtonLabels: MutableMap<Int, String> = mutableMapOf()
) : BlockController(name = name, view = view, parent = parent, id = id) {
    var disabledPathTargets: MutableSet<Int> = disabledPathTargets
    var pathButtonLabels: MutableMap<Int, String> = pathButtonLabels
}

internal object PathRouterBlockBehavior : BlockControllerBehavior {
    override val typeName = "path_router"
    override fun toJsonContent(block: BlockController): JSONObject {
        val value = JSONObject()
        val router = block as PathRouterBlockController
        value.put("name", router.name)
        val disabledPaths = JSONArray()
        router.disabledPathTargets.sorted().forEach(disabledPaths::put)
        value.put("disabledPaths", disabledPaths)
        val buttonLabels = JSONObject()
        router.pathButtonLabels.toSortedMap().forEach { (targetId, label) -> buttonLabels.put(targetId.toString(), label) }
        value.put("buttonLabels", buttonLabels)
        return value
    }
    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val disabled = mutableSetOf<Int>()
        content.optJSONArray("disabledPaths")?.let { array -> for (i in 0 until array.length()) disabled.add(array.optInt(i)) }
        val labels = mutableMapOf<Int, String>()
        content.optJSONObject("buttonLabels")?.let { json ->
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                key.toIntOrNull()?.let { labels[it] = json.optString(key) }
            }
        }
        return PathRouterBlockController(content.optString("name", "Path router"), id = id, disabledPathTargets = disabled, pathButtonLabels = labels)
    }
    override fun edit(block: BlockController) { with(block as PathRouterBlockController) {

        val context = view!!.context
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(configurationInput("name", name))
        }
        layout.addView(
            input,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val buttonInputs = view!!.getPathRouterTargets().mapIndexed { index, target ->
            val buttonInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setSingleLine(true)
                hint = context.getString(R.string.sim_custom_serial_script_path_button_hint, index + 1)
                setText(configurationInput("pathButtonLabel.${target.id}", pathButtonLabels[target.id] ?: (index + 1).toString()))
            }
            layout.addView(TextView(context).apply {
                text = context.getString(R.string.sim_custom_serial_script_path_outgoing, index + 1)
            })
            layout.addView(
                buttonInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            target.id to buttonInput
        }

        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_path_router)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                saveNameConfiguration(input)
                pathButtonLabels.clear()
                buttonInputs.forEachIndexed { index, (targetId, buttonInput) ->
                    val label = buttonInput.text.toString().trim()
                    val key = "pathButtonLabel.$targetId"
                    if (setConfigurationExpression(key, label, ConfigurationExpressionType.STRING, index + 1)) {
                        return@forEachIndexed
                    }
                    if (label.isNotEmpty() && label != (index + 1).toString()) {
                        pathButtonLabels[targetId] = label
                    }
                }
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    
    } }
}
