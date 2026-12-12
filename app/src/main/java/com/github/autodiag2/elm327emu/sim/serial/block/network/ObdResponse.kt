package com.github.autodiag2.elm327emu.sim.serial.block.network

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.TimedTextBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.SignalSliderController
import com.github.autodiag2.elm327emu.sim.serial.block.VehicleCommandPayload

import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.validateHexPayload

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
import com.github.autodiag2.elm327emu.sim.serial.SignalByteOrder
import com.github.autodiag2.elm327emu.sim.serial.SignalBitOrder
import com.github.autodiag2.elm327emu.sim.serial.SignalValueExpressionEvaluator
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

open class VehicleCommandBlockController(
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    text: String = "",
    interpretEscapes: Boolean = false,
    name: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig? = null
) : TimedTextBlockController(
    name = name,
    timeoutMs = timeoutMs,
    text = text,
    interpretEscapes = interpretEscapes,
    view = view,
    parent = parent,
    id = id
), SignalSliderController, VehicleCommandPayload {
    override var signalValue: Double = signalValue
    var customSignal: CustomSignalConfig? = customSignal

    open override fun hasSignalSlider(): Boolean = customSignal != null
    open override fun getSignal(): SimSignal? = null
    open override fun getSignalMin(): Double? = customSignal?.min
    open override fun getSignalMax(): Double? = customSignal?.max
    open override fun getSignalStep(): Double? = customSignal?.step
    open override fun getSignalUnit(): String? = customSignal?.unit
    open override fun getSignalDisplayName(context: Context): String = customSignal?.name ?: name

    open override fun updateSignalValue(value: Double) {
        val config = customSignal ?: return
        val step = config.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
        val clamped = value.coerceIn(config.min, config.max)
        signalValue = (config.min + kotlin.math.round((clamped - config.min) / step) * step).coerceIn(config.min, config.max)
        view?.parentView?.refresh()
    }
    fun buildBaseVehicleCommandPayload(interpolate: (String) -> String): ByteArray {
        val interpolated = interpolate(text)
        val validationError = validateHexPayload(interpolated)
        require(validationError == null) {
            when (validationError) {
                HexAsciiValidationError.EMPTY ->
                    view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_empty)
                HexAsciiValidationError.INVALID_CHARACTERS ->
                    view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_invalid_characters)
                HexAsciiValidationError.ODD_LENGTH ->
                    view!!.context.getString(R.string.sim_custom_serial_script_vehicle_command_payload_odd_length)
                null -> ""
            }
        }
        val input = interpolated.replace("0x", "", ignoreCase = true).replace(Regex("[\\s,;:_-]"), "")
        return ByteArray(input.length / 2) { index -> input.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    }

    fun buildBaseResponsePayload(interpolate: (String) -> String): ByteArray =
        buildBaseVehicleCommandPayload(interpolate)

    open override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>,
        valueExpressionEvaluator: SignalValueExpressionEvaluator?
    ): ByteArray {
        val base = buildBaseVehicleCommandPayload(interpolate)
        val config = customSignal ?: return base
        updateSignalValue(signalValue)
        return config.apply(base, signalValue)
    }
}

open class ObdResponseBlockController(
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    text: String = "",
    interpretEscapes: Boolean = false,
    name: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig? = null
) : VehicleCommandBlockController(
    timeoutMs = timeoutMs,
    text = text,
    interpretEscapes = interpretEscapes,
    name = name,
    view = view,
    parent = parent,
    id = id,
    signalValue = signalValue,
    customSignal = customSignal
)

internal fun customSignalConfigFromJson(value: JSONObject, forceObd: Boolean = false) = CustomSignalConfig(
    name = value.optString("name", "Signal"), unit = value.optString("unit", ""),
    min = value.optDouble("min", 0.0), max = value.optDouble("max", 255.0),
    step = value.optDouble("step", 1.0), byteOffset = value.optInt("byteOffset", 2),
    bitOffset = value.optInt("bitOffset", 0), bitLength = value.optInt("bitLength", 8),
    byteOrder = runCatching { SignalByteOrder.valueOf(value.optString("byteOrder", "LITTLE_ENDIAN")) }
        .getOrDefault(SignalByteOrder.LITTLE_ENDIAN),
    bitOrder = runCatching { SignalBitOrder.valueOf(value.optString("bitOrder", "LSB0")) }
        .getOrDefault(SignalBitOrder.LSB0),
    messageType = if (forceObd) "OBD" else value.optString("messageType", "VEHICLE_COMMAND")
)

internal fun customSignalConfigToJson(config: CustomSignalConfig, forceObd: Boolean = false) = JSONObject().apply {
    put("name", config.name); put("unit", config.unit); put("min", config.min); put("max", config.max)
    put("step", config.step); put("byteOffset", config.byteOffset); put("bitOffset", config.bitOffset)
    put("bitLength", config.bitLength); put("byteOrder", config.byteOrder.name)
    put("bitOrder", config.bitOrder.name)
    put("messageType", if (forceObd) "OBD" else config.messageType)
}

internal object ObdResponseBlockBehavior : BlockControllerBehavior {
    override val typeName = "send_obd"
    override fun toJsonContent(block: BlockController) = (block as VehicleCommandBlockController).let { obd -> JSONObject().apply {
        put("name", obd.name); put("timeoutMs", obd.timeoutMs); put("text", obd.text); put("interpret_esc", obd.interpretEscapes)
        obd.customSignal?.let { put("signalValue", obd.signalValue); put("customSignal", customSignalConfigToJson(it)) }
    } }
    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val config = content.optJSONObject("customSignal")?.let { customSignalConfigFromJson(it, forceObd = true) }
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
