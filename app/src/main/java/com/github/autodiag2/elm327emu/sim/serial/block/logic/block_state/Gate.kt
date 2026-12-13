package com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state

import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.validateObdHexAscii

import android.content.Context
import org.json.JSONObject
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig

abstract class GateBlockController(
    name: String,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : BlockController(name = name, view = view, parent = parent, id = id) {
    override val shouldOpenConfigurationOnAdd = false
}
