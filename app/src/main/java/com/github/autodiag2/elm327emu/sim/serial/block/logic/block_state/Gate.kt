package com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state

import com.github.autodiag2.elm327emu.sim.serial.block.BlockController
import com.github.autodiag2.elm327emu.sim.serial.block.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.block.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.block.validateObdHexAscii

import android.content.Context
import org.json.JSONObject
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.block.BlockView

abstract class GateBlockController(
    name: String,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : BlockController(name = name, view = view, parent = parent, id = id)
