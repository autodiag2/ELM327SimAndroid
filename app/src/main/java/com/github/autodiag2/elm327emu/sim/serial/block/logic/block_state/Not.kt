package com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior

import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.validateObdHexAscii

import android.content.Context
import org.json.JSONObject
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig

class NotBlockController(
    name: String = "NOT",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : GateBlockController(name = name, view = view, parent = parent, id = id)

internal object NotBlockBehavior : BlockControllerBehavior {
    override val typeName = "not"
    override fun toJsonContent(block: BlockController): JSONObject = JSONObject().apply { put("name", block.name) }
    override fun fromJson(content: JSONObject, id: Int): BlockController =
        NotBlockController(name = content.optString("name", "NOT"), id = id)
}
