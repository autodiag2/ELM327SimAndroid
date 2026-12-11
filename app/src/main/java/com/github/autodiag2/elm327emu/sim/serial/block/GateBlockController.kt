package com.github.autodiag2.elm327emu.sim.serial.block

import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.validateObdHexAscii

import android.content.Context
import org.json.JSONObject
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig

open class GateBlockController(
    type: BlockController.Type,
    name: String,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : BlockController(type = type, name = name, view = view, parent = parent, id = id)
