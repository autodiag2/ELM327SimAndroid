package com.github.autodiag2.elm327emu.sim.script.block.logic.block_state

import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.script.block.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.script.block.validateObdHexAscii

import android.content.Context
import org.json.JSONObject
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.script.block.BlockView

abstract class GateBlockController(
    name: String,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : BlockController(name = name, view = view, parent = parent, id = id)
