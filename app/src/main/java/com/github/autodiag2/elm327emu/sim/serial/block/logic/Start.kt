package com.github.autodiag2.elm327emu.sim.serial.block.logic

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior

import com.github.autodiag2.elm327emu.sim.serial.block.BlockController
import com.github.autodiag2.elm327emu.sim.serial.block.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.block.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.block.validateObdHexAscii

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
import com.github.autodiag2.elm327emu.sim.serial.block.BlockView
import com.github.autodiag2.elm327emu.sim.serial.engine.ScriptExpressionEngine

class StartBlockController(name: String = "Start", view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    BlockController(name = name, view = view, parent = parent, id = id)

internal object StartBlockBehavior : BlockControllerBehavior {
    override val typeName = "start"
    override fun toJsonContent(block: BlockController) = JSONObject().apply { put("name", block.name) }
    override fun fromJson(content: JSONObject, id: Int) = StartBlockController(content.optString("name", "Start"), id = id)
}
