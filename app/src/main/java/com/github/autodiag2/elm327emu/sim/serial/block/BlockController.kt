package com.github.autodiag2.elm327emu.sim.serial.block

import android.content.Context
import android.util.Log
import org.json.JSONObject
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.SimGeneratorGuiManager
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.ElementController
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig

internal const val DEFAULT_TIMEOUT_MS: Int = 0

internal enum class HexAsciiValidationError {
    EMPTY,
    INVALID_CHARACTERS,
    ODD_LENGTH
}

internal fun validateObdHexAscii(
    value: String,
    allowExpressions: Boolean = false
): HexAsciiValidationError? {
    if (allowExpressions) {
        var index = 0
        while (index < value.length) {
            if (value[index].code != 36) {
                index++
                continue
            }
            if (index + 1 < value.length && value[index + 1].code == 36) {
                index += 2
                continue
            }
            if (index + 1 < value.length &&
                (value[index + 1] == '{' || value[index + 1] == '_' || value[index + 1].isLetter())
            ) {
                return null
            }
            index++
        }
    }

    val normalized = value
        .replace("0x", "", ignoreCase = true)
        .replace(Regex("[\\s,;:_-]"), "")
    return when {
        normalized.isEmpty() -> HexAsciiValidationError.EMPTY
        normalized.any { it !in "0123456789abcdefABCDEF" } -> HexAsciiValidationError.INVALID_CHARACTERS
        normalized.length % 2 != 0 -> HexAsciiValidationError.ODD_LENGTH
        else -> null
    }
}

open class BlockController(
    var type: BlockController.Type,
    var timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    var text: String = "",
    var match: String = "regex",
    var ignoreCase: Boolean = true,
    var interpretEscapes: Boolean = true,
    var name: String = "",
    view: BlockView? = null,
    val children: MutableList<Int> = mutableListOf(),
    var parent: BlockController? = null,
    id: Int? = null,
    var state: State = State.IDLE,
    var logLevel: LogLevel = LogLevel.DEBUG,
    var variableName: String = "",
    var valueExpression: String = "",
    var signalPath: String = "",
    var signalValue: Double = 0.0,
    val disabledPathTargets: MutableSet<Int> = mutableSetOf(),
    val pathButtonLabels: MutableMap<Int, String> = mutableMapOf(),
    var shadowTargetId: Int? = null,
    var customSignal: CustomSignalConfig? = null,
    var linkValidationError: String? = null,
    var linkValidationErrorFromAttempt: Boolean = false,
    var signalMinOverride: Double? = null,
    var signalMaxOverride: Double? = null
) : ElementController<BlockView>(
    view = view,
    id = id
) {
    enum class State {
        IDLE,
        IN_PROGRESS,
        SUCCESS,
        FAILED
    }

    enum class Type {
        DELAY,
        RECV,
        SEND,
        CONTAINER,
        AND,
        OR,
        XOR,
        LOG,
        NOT,
        CLIENT_CONNECTED,
        CLIENT_DISCONNECTED,
        START,
        PATH_ROUTER,
        SHADOW,
        VARIABLE_WRITE,
        SEND_OBD,
        SEND_SIGNAL,
        CUSTOM_SIGNAL,
        SIGNAL_MULTIPLEXER
    }

    companion object {
        fun parseEscapedBytes(
            text: String
        ): ByteArray {
            val output =
                java.io.ByteArrayOutputStream()

            var i = 0

            while (i < text.length) {
                val c = text[i]

                if (c != '\\') {
                    output.write(c.code)
                    i++
                    continue
                }

                if (i + 1 >= text.length) {
                    output.write('\\'.code)
                    i++
                    continue
                }

                when (text[i + 1]) {
                    'r' -> {
                        output.write('\r'.code)
                        i += 2
                    }

                    'n' -> {
                        output.write('\n'.code)
                        i += 2
                    }

                    't' -> {
                        output.write('\t'.code)
                        i += 2
                    }

                    '\\' -> {
                        output.write('\\'.code)
                        i += 2
                    }

                    '0' -> {
                        output.write(0)
                        i += 2
                    }

                    'x' -> {
                        if (i + 3 < text.length) {
                            val hex =
                                text.substring(
                                    i + 2,
                                    i + 4
                                )

                            val value =
                                hex.toIntOrNull(16)

                            if (value != null) {
                                output.write(value)
                                i += 4
                            } else {
                                output.write('\\'.code)
                                i++
                            }
                        } else {
                            output.write('\\'.code)
                            i++
                        }
                    }

                    else -> {
                        /*
                         * Preserve unknown escapes.
                         * Example: "\q" remains "\q".
                         */
                        output.write('\\'.code)
                        i++
                    }
                }
            }

            return output.toByteArray()
        }

        fun fromJson(
            jsonBlock: JSONObject,
            id: Int,
            parseErrorHandler: ((String) -> Unit)?
        ): BlockController? = BlockControllerFactory.fromJson(jsonBlock, id, parseErrorHandler)

        fun create(
            type: Type,
            name: String = "",
            interpretEscapes: Boolean = true
        ): BlockController = BlockControllerFactory.createDefault(type, name, interpretEscapes)
    }

    fun resolveShadowTarget(): BlockController? {
        if (type != Type.SHADOW) return null
        val targetId = shadowTargetId ?: return null
        return view?.parentView?.model?.blocks?.find {
            it.id == targetId && it.type != Type.SHADOW
        }
    }

    fun contentBlock(): BlockController {
        return resolveShadowTarget() ?: this
    }

    fun resetState() {
        state = State.IDLE
    }

    fun onDataChanged() {
        view!!.parentView.model!!.onDataChanged()
    }

    fun viewRefresh() {
        view!!.parentView.refresh()
    }

    fun recvMatches(
        received: ByteArray,
        expectedText: String = text
    ): Boolean = BlockControllerFactory.behaviorFor(type).recvMatches(this, received, expectedText)



    public fun logDebug(
        message: String
    ) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "sim.serial.BlockController",
                message
            )
        }
    }

    fun toJson(): JSONObject {
        val jsonBlock = JSONObject()
        jsonBlock.put("id", id)
        val behavior = BlockControllerFactory.behaviorFor(type)
        jsonBlock.put("type", behavior.typeName)
        jsonBlock.put("content", behavior.toJsonContent(this))
        val blockView = view
        if (blockView != null) {
            val viewJson = JSONObject()
            viewJson.put("x", blockView.x)
            viewJson.put("y", blockView.y)
            jsonBlock.put("view", viewJson)
        }
        return jsonBlock
    }
    


    public fun edit() {
        if (type == Type.SHADOW) {
            resolveShadowTarget()?.edit()
            return
        }
        BlockControllerFactory.behaviorFor(type).edit(this)
    }








    fun isGate(): Boolean {
        return when (type) {
            BlockController.Type.AND,
            BlockController.Type.OR,
            BlockController.Type.XOR,
            BlockController.Type.NOT,
            BlockController.Type.SIGNAL_MULTIPLEXER -> true

            else -> false
        }
    }
    
    fun getSignal(): SimSignal? {
        return try {
            libautodiag.getSimSignals().firstOrNull { it.path == signalPath }
        } catch (_: Exception) {
            null
        }
    }

    fun hasSignalSlider(): Boolean =
        (type == Type.SEND_SIGNAL && getSignal() != null) ||
            (type == Type.SEND_OBD && customSignal != null) ||
            (type == Type.CUSTOM_SIGNAL && customSignal != null)

    fun getSignalMin(): Double? =
        if (type == Type.SEND_OBD || type == Type.CUSTOM_SIGNAL) customSignal?.min
        else getSignal()?.let { signalMinOverride ?: it.min }
    fun getSignalMax(): Double? =
        if (type == Type.SEND_OBD || type == Type.CUSTOM_SIGNAL) customSignal?.max
        else getSignal()?.let { signalMaxOverride ?: it.max }
    fun getSignalStep(): Double? =
        if (type == Type.SEND_OBD || type == Type.CUSTOM_SIGNAL) customSignal?.step else getSignal()?.step
    fun getSignalUnit(): String? =
        if (type == Type.SEND_OBD || type == Type.CUSTOM_SIGNAL) customSignal?.unit else getSignal()?.unit

    fun getSignalDisplayName(context: Context): String {
        customSignal?.let { return it.name }
        val signal = getSignal() ?: return signalPath
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }

    fun setSignalRange(min: Double, max: Double) {
        require(min.isFinite() && max.isFinite() && min <= max) {
            "Signal minimum and maximum must be finite and minimum must not exceed maximum."
        }
        signalMinOverride = min
        signalMaxOverride = max
        updateSignalValue(signalValue)
    }

    fun updateSignalValue(value: Double) {
        val min = getSignalMin() ?: return
        val max = getSignalMax() ?: return
        val step = getSignalStep()?.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
        val clamped = value.coerceIn(min, max)
        signalValue = (min + kotlin.math.round((clamped - min) / step) * step).coerceIn(min, max)
        view?.parentView?.refresh()
    }


















    // TEMP area
    fun dp(
        amount: Int
    ): Int {
        return view!!
            .parentView!!
            .model!!
            .dp(amount)
    }
    // End TEMP area
}


internal interface BlockControllerBehavior {
    val typeName: String
    fun toJsonContent(block: BlockController): JSONObject
    fun fromJson(content: JSONObject, id: Int): BlockController
    fun edit(block: BlockController) {}
    fun recvMatches(block: BlockController, received: ByteArray, expectedText: String): Boolean = false
}

internal object BlockControllerFactory {
    fun behaviorFor(type: BlockController.Type): BlockControllerBehavior = when (type) {
        BlockController.Type.START -> StartBlockBehavior
        BlockController.Type.PATH_ROUTER -> PathRouterBlockBehavior
        BlockController.Type.SHADOW -> ShadowBlockBehavior
        BlockController.Type.DELAY -> DelayBlockBehavior
        BlockController.Type.LOG -> LogBlockBehavior
        BlockController.Type.CLIENT_CONNECTED -> ClientConnectedBlockBehavior
        BlockController.Type.CLIENT_DISCONNECTED -> ClientDisconnectedBlockBehavior
        BlockController.Type.RECV -> ReceiveBlockBehavior
        BlockController.Type.SEND -> SendBlockBehavior
        BlockController.Type.SEND_OBD -> ObdResponseBlockBehavior
        BlockController.Type.SEND_SIGNAL -> SignalSendBlockBehavior
        BlockController.Type.CUSTOM_SIGNAL -> CustomSignalBlockBehavior
        BlockController.Type.SIGNAL_MULTIPLEXER -> SignalMultiplexerBlockBehavior
        BlockController.Type.VARIABLE_WRITE -> VariableWriteBlockBehavior
        BlockController.Type.CONTAINER -> ContainerBlockBehavior
        BlockController.Type.AND -> AndBlockBehavior
        BlockController.Type.OR -> OrBlockBehavior
        BlockController.Type.XOR -> XorBlockBehavior
        BlockController.Type.NOT -> NotBlockBehavior
    }

    fun fromJson(jsonBlock: JSONObject, id: Int, parseErrorHandler: ((String) -> Unit)?): BlockController? {
        val typeString = jsonBlock.getString("type")
        val type = when (typeString) {
            "delay" -> BlockController.Type.DELAY
            "recv" -> BlockController.Type.RECV
            "send" -> BlockController.Type.SEND
            "send_obd" -> BlockController.Type.SEND_OBD
            "send_signal" -> BlockController.Type.SEND_SIGNAL
            "custom_signal", "define_signal" -> BlockController.Type.CUSTOM_SIGNAL
            "signal_multiplexer" -> BlockController.Type.SIGNAL_MULTIPLEXER
            "container" -> BlockController.Type.CONTAINER
            "and" -> BlockController.Type.AND
            "or" -> BlockController.Type.OR
            "xor" -> BlockController.Type.XOR
            "not" -> BlockController.Type.NOT
            "log" -> BlockController.Type.LOG
            "client_connected" -> BlockController.Type.CLIENT_CONNECTED
            "client_disconnected" -> BlockController.Type.CLIENT_DISCONNECTED
            "start" -> BlockController.Type.START
            "path_router" -> BlockController.Type.PATH_ROUTER
            "shadow" -> BlockController.Type.SHADOW
            "variable_write" -> BlockController.Type.VARIABLE_WRITE
            else -> {
                parseErrorHandler?.invoke("Unknown block type: $typeString")
                return null
            }
        }
        return behaviorFor(type).fromJson(jsonBlock.getJSONObject("content"), id)
    }

    fun createDefault(type: BlockController.Type, name: String, interpretEscapes: Boolean): BlockController = when (type) {
        BlockController.Type.START -> StartBlockController(name = name.ifBlank { "Start" })
        BlockController.Type.PATH_ROUTER -> PathRouterBlockController(name = name.ifBlank { "Path router" })
        BlockController.Type.SHADOW -> ShadowBlockController()
        BlockController.Type.DELAY -> DelayBlockController(name = name.ifBlank { "Delay" }, timeoutMs = 10)
        BlockController.Type.LOG -> LogBlockController(name = name.ifBlank { "Log" })
        BlockController.Type.CLIENT_CONNECTED -> ClientConnectedBlockController(name = name.ifBlank { "Client connected" })
        BlockController.Type.CLIENT_DISCONNECTED -> ClientDisconnectedBlockController(name = name.ifBlank { "Client disconnected" })
        BlockController.Type.RECV -> ReceiveBlockController(name = name.ifBlank { "Recv" }, interpretEscapes = interpretEscapes)
        BlockController.Type.SEND -> SendBlockController(name = name.ifBlank { "Send" }, interpretEscapes = interpretEscapes)
        BlockController.Type.SEND_OBD -> ObdResponseBlockController(name = name.ifBlank { "Send OBD" }, interpretEscapes = interpretEscapes)
        BlockController.Type.SEND_SIGNAL -> SignalSendBlockController(name = name.ifBlank { "Send signal" })
        BlockController.Type.CUSTOM_SIGNAL -> CustomSignalBlockController(name = name.ifBlank { "Custom Signal" })
        BlockController.Type.SIGNAL_MULTIPLEXER -> SignalMultiplexerBlockController(name = name.ifBlank { "Signal multiplexer" })
        BlockController.Type.VARIABLE_WRITE -> VariableWriteBlockController(name = name.ifBlank { "Write variable" })
        BlockController.Type.CONTAINER -> ContainerBlockController(name = name)
        BlockController.Type.AND -> AndBlockController(name = name.ifBlank { "AND" })
        BlockController.Type.OR -> OrBlockController(name = name.ifBlank { "OR" })
        BlockController.Type.XOR -> XorBlockController(name = name.ifBlank { "XOR" })
        BlockController.Type.NOT -> NotBlockController(name = name.ifBlank { "NOT" })
    }
}
