package com.github.autodiag2.elm327emu.sim.serial.block.misc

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
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

open class ContainerBlockController(name: String = "", var children: MutableList<Int> = mutableListOf(), view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    BlockController(name = name, view = view, parent = parent, id = id)

internal object ContainerBlockBehavior : BlockControllerBehavior {
    override val typeName = "container"
    override fun toJsonContent(block: BlockController): JSONObject {
        val value = JSONObject()
        value.put("name", block.name)
        val blocks = JSONArray()
        (block as ContainerBlockController).children.forEach(blocks::put)
        value.put("blocks", blocks)
        return value
    }
    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val children = mutableListOf<Int>()
        content.optJSONArray("blocks")?.let { array -> for (i in 0 until array.length()) children.add(array.getInt(i)) }
        return ContainerBlockController(content.optString("name", ""), children, id = id)
    }
    override fun edit(block: BlockController) = editContainerName(
        block as ContainerBlockController,
        R.string.sim_custom_serial_script_container
    )
}

class ControlsContainerBlockController(
    name: String = "Controls",
    children: MutableList<Int> = mutableListOf(),
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : ContainerBlockController(name, children, view, parent, id)

internal object ControlsContainerBlockBehavior : BlockControllerBehavior {
    override val typeName = "controls"
    override fun toJsonContent(block: BlockController): JSONObject = JSONObject().apply {
        put("name", block.name)
        put("blocks", JSONArray().apply {
            (block as ControlsContainerBlockController).children.forEach(::put)
        })
    }

    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val children = mutableListOf<Int>()
        content.optJSONArray("blocks")?.let { array ->
            for (index in 0 until array.length()) children.add(array.getInt(index))
        }
        return ControlsContainerBlockController(
            content.optString("name", "Controls"),
            children,
            id = id
        )
    }

    override fun edit(block: BlockController) = editContainerName(
        block as ControlsContainerBlockController,
        R.string.sim_custom_serial_script_block_name_controls
    )
}

private fun editContainerName(block: ContainerBlockController, titleResource: Int) {
    val blockView = block.view ?: return
    val context = blockView.context
    val layout = android.view.LayoutInflater.from(context)
        .inflate(R.layout.sim_customserial_edit_container, null)
    val input = layout.findViewById<EditText>(R.id.sim_customserial_edit_container_name)
    input.setText(block.configurationInput("name", block.name))

    android.app.AlertDialog.Builder(context)
        .setTitle(titleResource)
        .setView(layout)
        .setPositiveButton(android.R.string.ok) { _, _ ->
            block.saveNameConfiguration(input)
            block.onDataChanged()
        }
        .setNegativeButton(android.R.string.cancel, null)
        .show()
}
