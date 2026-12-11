package com.github.autodiag2.elm327emu.sim.serial.block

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

open class ObdResponseBlockController(
    type: BlockController.Type = BlockController.Type.SEND_OBD, timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    text: String = "", interpretEscapes: Boolean = false, name: String = "",
    view: BlockView? = null, parent: BlockController? = null, id: Int? = null,
    signalPath: String = "", signalValue: Double = 0.0, customSignal: CustomSignalConfig? = null,
    signalMinOverride: Double? = null, signalMaxOverride: Double? = null
) : BlockController(type = type, timeoutMs = timeoutMs, text = text, interpretEscapes = interpretEscapes, name = name, view = view, parent = parent, id = id, signalPath = signalPath, signalValue = signalValue, customSignal = customSignal, signalMinOverride = signalMinOverride, signalMaxOverride = signalMaxOverride) {
    fun buildBaseResponsePayload(interpolate: (String) -> String): ByteArray {
        val interpolated = interpolate(text)
        val validationError = validateObdHexAscii(interpolated)
        require(validationError == null) {
            when (validationError) {
                HexAsciiValidationError.EMPTY -> "OBD data must not be empty"
                HexAsciiValidationError.INVALID_CHARACTERS -> "OBD data must contain only hexadecimal ASCII characters"
                HexAsciiValidationError.ODD_LENGTH -> "OBD data must contain complete byte pairs"
                null -> ""
            }
        }
        val input = interpolated.replace("0x", "", ignoreCase = true).replace(Regex("[\\s,;:_-]"), "")
        return ByteArray(input.length / 2) { index -> input.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    }

    open fun buildResponsePayload(interpolate: (String) -> String, signalSources: List<BlockController> = emptyList()): ByteArray {
        val base = buildBaseResponsePayload(interpolate)
        val config = customSignal ?: return base
        updateSignalValue(signalValue)
        return config.apply(base, signalValue)
    }
}

internal fun customSignalConfigFromJson(value: JSONObject, forceObd: Boolean = false) = CustomSignalConfig(
    name = value.optString("name", "Signal"), unit = value.optString("unit", ""),
    min = value.optDouble("min", 0.0), max = value.optDouble("max", 255.0),
    step = value.optDouble("step", 1.0), byteOffset = value.optInt("byteOffset", 2),
    bitOffset = value.optInt("bitOffset", 0), bitLength = value.optInt("bitLength", 8),
    factor = value.optDouble("factor", 1.0), offset = value.optDouble("offset", 0.0),
    messageType = if (forceObd) "OBD" else value.optString("messageType", "OBD")
)

internal fun customSignalConfigToJson(config: CustomSignalConfig, forceObd: Boolean = false) = JSONObject().apply {
    put("name", config.name); put("unit", config.unit); put("min", config.min); put("max", config.max)
    put("step", config.step); put("byteOffset", config.byteOffset); put("bitOffset", config.bitOffset)
    put("bitLength", config.bitLength); put("factor", config.factor); put("offset", config.offset)
    put("messageType", if (forceObd) "OBD" else config.messageType)
}

internal object ObdResponseBlockBehavior : BlockControllerBehavior {
    override val typeName = "send_obd"
    override fun toJsonContent(block: BlockController) = JSONObject().apply {
        put("name", block.name); put("timeoutMs", block.timeoutMs); put("text", block.text); put("interpret_esc", block.interpretEscapes)
        block.customSignal?.let { put("signalValue", block.signalValue); put("customSignal", customSignalConfigToJson(it)) }
    }
    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val config = content.optJSONObject("customSignal")?.let { customSignalConfigFromJson(it) }
        return ObdResponseBlockController(
            timeoutMs = content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
            name = content.optString("name", "Send OBD"),
            text = content.optString("text", ""),
            interpretEscapes = content.optBoolean("interpret_esc", false),
            id = id,
            customSignal = config,
            signalValue = content.optDouble("signalValue", config?.min ?: 0.0)
        )
    }
    override fun edit(block: BlockController) = editSendBlock(block)
}
