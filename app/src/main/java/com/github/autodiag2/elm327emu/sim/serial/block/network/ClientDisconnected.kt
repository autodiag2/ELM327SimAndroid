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
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

class ClientDisconnectedBlockController(name: String = "Client disconnected", timeoutMs: Int = DEFAULT_TIMEOUT_MS, view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    TimedBlockController(name = name, timeoutMs = timeoutMs, view = view, parent = parent, id = id)

internal object ClientDisconnectedBlockBehavior : BlockControllerBehavior {
    override val typeName = "client_disconnected"
    override fun toJsonContent(block: BlockController) = (block as ClientDisconnectedBlockController).let { JSONObject().apply { put("name", it.name); put("timeoutMs", it.timeoutMs) } }
    override fun fromJson(content: JSONObject, id: Int) =
        ClientDisconnectedBlockController(content.optString("name", "Client disconnected"), content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS), id = id)
    override fun edit(block: BlockController) = editClientConnectionStateBlock(block as TimedBlockController)
}
