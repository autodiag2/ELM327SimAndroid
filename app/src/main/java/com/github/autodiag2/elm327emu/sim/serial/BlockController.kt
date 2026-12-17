package com.github.autodiag2.elm327emu.sim.serial

import android.content.Context
import android.util.Log
import org.json.JSONObject
import com.github.autodiag2.elm327emu.BuildConfig
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.sim.serial.block.*

internal const val DEFAULT_TIMEOUT_MS: Int = 0

internal enum class HexAsciiValidationError {
    EMPTY,
    INVALID_CHARACTERS,
    ODD_LENGTH
}

internal fun validateHexPayload(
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

internal fun validateObdHexAscii(
    value: String,
    allowExpressions: Boolean = false
): HexAsciiValidationError? = validateHexPayload(value, allowExpressions)

abstract class BlockController(
    var name: String = "",
    view: BlockView? = null,
    var parent: BlockController? = null,
    id: Int? = null,
    var state: State = State.IDLE
) : ElementController<BlockView>(
    view = view,
    id = id
) {
    var failureReason: String? = null
    open val shouldOpenConfigurationOnAdd: Boolean = false
    open val hasAdvancedSettings: Boolean = false
    open var advancedModeEnabled: Boolean = false
    internal val configurationExpressions = mutableMapOf<String, BlockConfigurationExpression>()

    enum class State {
        IDLE,
        IN_PROGRESS,
        SUCCESS,
        FAILED
    }

    enum class Category {
        SEND,
        RECEIVE,
        MISC
    }

    enum class Type(val category: Category) {
        DELAY(Category.MISC),
        RECV(Category.RECEIVE),
        VEHICLE_COMMANDS_RECEIVE(Category.RECEIVE),
        SEND(Category.SEND),
        CONTAINER(Category.MISC),
        ECU(Category.MISC),
        CONTROLS(Category.MISC),
        AND(Category.MISC),
        OR(Category.MISC),
        XOR(Category.MISC),
        LOG(Category.MISC),
        NOT(Category.MISC),
        CLIENT_CONNECTED(Category.MISC),
        CLIENT_DISCONNECTED(Category.MISC),
        START(Category.MISC),
        PATH_ROUTER(Category.MISC),
        JOIN(Category.MISC),
        SHADOW(Category.MISC),
        VARIABLE_WRITE(Category.MISC),
        VARIABLE_CONTROLLER(Category.MISC),
        VEHICLE_COMMAND_SEND(Category.SEND),
        SEND_SIGNAL(Category.SEND),
        CUSTOM_SIGNAL(Category.MISC),
        SIGNAL_MULTIPLEXER(Category.MISC)
    }

    val type: Type
        get() = when (this) {
            is SignalMultiplexerBlockController -> Type.SIGNAL_MULTIPLEXER
            is CustomSignalBlockController -> Type.CUSTOM_SIGNAL
            is SignalSendBlockController -> Type.SEND_SIGNAL
            is VehicleCommandSendBlockController -> Type.VEHICLE_COMMAND_SEND
            is VehicleCommandsReceiveBlockController -> Type.VEHICLE_COMMANDS_RECEIVE
            is ReceiveBlockController -> Type.RECV
            is SendBlockController -> Type.SEND
            is VariableControllerBlockController -> Type.VARIABLE_CONTROLLER
            is VariableWriteBlockController -> Type.VARIABLE_WRITE
            is EcuContainerBlockController -> Type.ECU
            is ControlsContainerBlockController -> Type.CONTROLS
            is ContainerBlockController -> Type.CONTAINER
            is PathRouterBlockController -> Type.PATH_ROUTER
            is JoinBlockController -> Type.JOIN
            is ShadowBlockController -> Type.SHADOW
            is DelayBlockController -> Type.DELAY
            is LogBlockController -> Type.LOG
            is ClientConnectedBlockController -> Type.CLIENT_CONNECTED
            is ClientDisconnectedBlockController -> Type.CLIENT_DISCONNECTED
            is StartBlockController -> Type.START
            is AndBlockController -> Type.AND
            is OrBlockController -> Type.OR
            is XorBlockController -> Type.XOR
            is NotBlockController -> Type.NOT
            else -> throw IllegalStateException("Unknown block controller: ${javaClass.name}")
        }

    val category: Category
        get() = type.category

    companion object {
        fun parseEscapedBytes(text: String): ByteArray {
            val output = java.io.ByteArrayOutputStream()
            var index = 0
            while (index < text.length) {
                val character = text[index]
                if (character != '\\') {
                    output.write(character.code)
                    index++
                    continue
                }
                if (index + 1 >= text.length) {
                    output.write('\\'.code)
                    index++
                    continue
                }
                when (text[index + 1]) {
                    'r' -> {
                        output.write(13)
                        index += 2
                    }
                    'n' -> {
                        output.write(10)
                        index += 2
                    }
                    't' -> {
                        output.write(9)
                        index += 2
                    }
                    '\\' -> {
                        output.write('\\'.code)
                        index += 2
                    }
                    '0' -> {
                        output.write(0)
                        index += 2
                    }
                    'x' -> {
                        if (index + 3 < text.length) {
                            val value = text.substring(index + 2, index + 4).toIntOrNull(16)
                            if (value != null) {
                                output.write(value)
                                index += 4
                            } else {
                                output.write('\\'.code)
                                index++
                            }
                        } else {
                            output.write('\\'.code)
                            index++
                        }
                    }
                    else -> {
                        output.write('\\'.code)
                        index++
                    }
                }
            }
            return output.toByteArray()
        }

        fun fromJson(
            jsonBlock: JSONObject,
            id: Int,
            parseErrorHandler: ((String) -> Unit)?,
            stringResolver: ((Int, Array<out Any?>) -> String)? = null
        ): BlockController? {
            val block = BlockControllerFactory.fromJson(
                jsonBlock,
                id,
                parseErrorHandler,
                stringResolver
            )
            if (block != null && jsonBlock.has("advancedMode")) {
                block.advancedModeEnabled = jsonBlock.optBoolean("advancedMode", false)
            }
            return block
        }

        fun create(
            type: Type,
            name: String = "",
            interpretEscapes: Boolean = true
        ): BlockController = BlockControllerFactory.createDefault(type, name, interpretEscapes)
    }

    fun resolveShadowTarget(): BlockController? {
        val shadow = this as? ShadowBlockController ?: return null
        val targetId = shadow.shadowTargetId ?: return null
        return view?.parentView?.model?.blocks?.find {
            it.id == targetId && it !is ShadowBlockController
        }
    }

    fun contentBlock(): BlockController = resolveShadowTarget() ?: this

    fun resetState() {
        state = State.IDLE
        failureReason = null
    }

    fun onDataChanged() {
        view!!.parentView.model!!.onDataChanged()
    }

    fun viewRefresh() {
        view!!.parentView.refresh()
    }

    fun recvMatches(received: ByteArray, expectedText: String? = null): Boolean {
        val receive = this as? ReceiveBlockBaseController ?: return false
        return BlockControllerFactory.behaviorFor(receive)
            .recvMatches(this, received, expectedText ?: receive.text)
    }

    public fun logDebug(message: String) {
        if (BuildConfig.DEBUG) {
            Log.d("sim.serial.BlockController", message)
        }
    }

    fun toJson(): JSONObject {
        val jsonBlock = JSONObject()
        jsonBlock.put("id", id)
        val behavior = BlockControllerFactory.behaviorFor(this)
        jsonBlock.put("type", behavior.typeName)
        jsonBlock.put("content", behavior.toJsonContent(this))
        if (advancedModeEnabled) jsonBlock.put("advancedMode", true)
        if (configurationExpressions.isNotEmpty()) {
            jsonBlock.put("expressions", JSONObject().apply {
                configurationExpressions.forEach { (key, expression) ->
                    put(key, JSONObject().apply {
                        put("expression", expression.expression)
                        put("type", expression.type.name)
                        put("fallback", expression.fallback)
                    })
                }
            })
        }
        view?.let { blockView ->
            jsonBlock.put("view", JSONObject().apply {
                put("x", blockView.x)
                put("y", blockView.y)
            })
        }
        return jsonBlock
    }

    public fun edit() {
        if (this is ShadowBlockController) {
            if (parent is ControlsContainerBlockController) return
            resolveShadowTarget()?.edit()
            return
        }
        if (this is StartBlockController || this is GateBlockController) {
            editNameOnly()
        } else {
            BlockControllerFactory.behaviorFor(this).edit(this)
        }
    }

    fun isGate(): Boolean =
        this is GateBlockController || this is SignalMultiplexerBlockController

    open fun getSignal(): SimSignal? = (this as? SignalSliderController)?.getSignal()
    open fun hasSignalSlider(): Boolean = (this as? SignalSliderController)?.hasSignalSlider() == true
    open fun getSignalMin(): Double? = (this as? SignalSliderController)?.getSignalMin()
    open fun getSignalMax(): Double? = (this as? SignalSliderController)?.getSignalMax()
    open fun getSignalStep(): Double? = (this as? SignalSliderController)?.getSignalStep()
    open fun getSignalUnit(): String? = (this as? SignalSliderController)?.getSignalUnit()
    open fun getSignalDisplayName(context: Context): String =
        (this as? SignalSliderController)?.getSignalDisplayName(context) ?: name
    open fun updateSignalValue(value: Double) {
        (this as? SignalSliderController)?.updateSignalValue(value)
    }

    fun dp(amount: Int): Int = view!!.parentView.model!!.dp(amount)
}

internal fun BlockController.hasIncomingPort(): Boolean =
    this !is StartBlockController && this !is ControlsContainerBlockController

typealias TimedBlockController = com.github.autodiag2.elm327emu.sim.serial.block.TimedBlockController
typealias TextBlockController = com.github.autodiag2.elm327emu.sim.serial.block.TextBlockController
typealias TimedTextBlockController = com.github.autodiag2.elm327emu.sim.serial.block.TimedTextBlockController
typealias SignalSliderController = com.github.autodiag2.elm327emu.sim.serial.block.SignalSliderController
typealias VehicleCommandPayload = com.github.autodiag2.elm327emu.sim.serial.block.VehicleCommandPayload
typealias StartBlockController = com.github.autodiag2.elm327emu.sim.serial.block.StartBlockController
typealias PathRouterBlockController = com.github.autodiag2.elm327emu.sim.serial.block.PathRouterBlockController
typealias JoinBlockController = com.github.autodiag2.elm327emu.sim.serial.block.JoinBlockController
typealias ShadowBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ShadowBlockController
typealias DelayBlockController = com.github.autodiag2.elm327emu.sim.serial.block.DelayBlockController
typealias LogBlockController = com.github.autodiag2.elm327emu.sim.serial.block.LogBlockController
typealias ClientConnectedBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ClientConnectedBlockController
typealias ClientDisconnectedBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ClientDisconnectedBlockController
typealias ReceiveBlockBaseController = com.github.autodiag2.elm327emu.sim.serial.block.ReceiveBlockBaseController
typealias ReceiveBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ReceiveBlockController
typealias VehicleCommandsReceiveBlockController = com.github.autodiag2.elm327emu.sim.serial.block.VehicleCommandsReceiveBlockController
typealias VehicleCommandReceiveTrigger = com.github.autodiag2.elm327emu.sim.serial.block.VehicleCommandReceiveTrigger
typealias SendBlockController = com.github.autodiag2.elm327emu.sim.serial.block.SendBlockController
typealias ContainerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ContainerBlockController
typealias EcuContainerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.EcuContainerBlockController
typealias ControlsContainerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ControlsContainerBlockController
typealias VariableWriteBlockController = com.github.autodiag2.elm327emu.sim.serial.block.VariableWriteBlockController
typealias VariableControllerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.VariableControllerBlockController
typealias GateBlockController = com.github.autodiag2.elm327emu.sim.serial.block.GateBlockController
typealias AndBlockController = com.github.autodiag2.elm327emu.sim.serial.block.AndBlockController
typealias OrBlockController = com.github.autodiag2.elm327emu.sim.serial.block.OrBlockController
typealias XorBlockController = com.github.autodiag2.elm327emu.sim.serial.block.XorBlockController
typealias NotBlockController = com.github.autodiag2.elm327emu.sim.serial.block.NotBlockController
typealias VehicleCommandSendBlockController = com.github.autodiag2.elm327emu.sim.serial.block.VehicleCommandSendBlockController
typealias SignalSendBlockController = com.github.autodiag2.elm327emu.sim.serial.block.SignalSendBlockController
typealias CustomSignalBlockController = com.github.autodiag2.elm327emu.sim.serial.block.CustomSignalBlockController
typealias SignalMultiplexerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.SignalMultiplexerBlockController
