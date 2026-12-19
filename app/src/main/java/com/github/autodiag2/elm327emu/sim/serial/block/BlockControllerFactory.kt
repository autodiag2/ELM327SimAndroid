package com.github.autodiag2.elm327emu.sim.serial.block

import com.github.autodiag2.elm327emu.sim.serial.block.logic.JoinBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableControllerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableWriteBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.AndBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.NotBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.OrBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.XorBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ControlsContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.ClientConnectedBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.ClientDisconnectedBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.ReceiveBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.CustomSignalBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SendBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalMultiplexerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalSendBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.VehicleCommandSendBlockController
import org.json.JSONObject
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.block.logic.StartBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.logic.PathRouterBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.logic.JoinBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableWriteBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableControllerBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.AndBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.NotBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.OrBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.XorBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ContainerBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ControlsContainerBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuContainerBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.misc.LogBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.ClientConnectedBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.ClientDisconnectedBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.ReceiveBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.VehicleCommandsReceiveBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SendBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.VehicleCommandSendBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.CustomSignalBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalSendBlockBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.network.send.SignalMultiplexerBlockBehavior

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
        BlockController.Type.JOIN -> JoinBlockBehavior
        BlockController.Type.SHADOW -> ShadowBlockBehavior
        BlockController.Type.DELAY -> DelayBlockBehavior
        BlockController.Type.LOG -> LogBlockBehavior
        BlockController.Type.CLIENT_CONNECTED -> ClientConnectedBlockBehavior
        BlockController.Type.CLIENT_DISCONNECTED -> ClientDisconnectedBlockBehavior
        BlockController.Type.RECV -> ReceiveBlockBehavior
        BlockController.Type.VEHICLE_COMMANDS_RECEIVE -> VehicleCommandsReceiveBlockBehavior
        BlockController.Type.SEND -> SendBlockBehavior
        BlockController.Type.VEHICLE_COMMAND_SEND -> VehicleCommandSendBlockBehavior
        BlockController.Type.SEND_SIGNAL -> SignalSendBlockBehavior
        BlockController.Type.CUSTOM_SIGNAL -> CustomSignalBlockBehavior
        BlockController.Type.SIGNAL_MULTIPLEXER -> SignalMultiplexerBlockBehavior
        BlockController.Type.VARIABLE_WRITE -> VariableWriteBlockBehavior
        BlockController.Type.VARIABLE_CONTROLLER -> VariableControllerBlockBehavior
        BlockController.Type.ECU -> EcuContainerBlockBehavior
        BlockController.Type.CONTROLS -> ControlsContainerBlockBehavior
        BlockController.Type.CONTAINER -> ContainerBlockBehavior
        BlockController.Type.AND -> AndBlockBehavior
        BlockController.Type.OR -> OrBlockBehavior
        BlockController.Type.XOR -> XorBlockBehavior
        BlockController.Type.NOT -> NotBlockBehavior
    }

    fun behaviorFor(block: BlockController): BlockControllerBehavior = when (block) {
        is StartBlockController -> StartBlockBehavior
        is PathRouterBlockController -> PathRouterBlockBehavior
        is JoinBlockController -> JoinBlockBehavior
        is ShadowBlockController -> ShadowBlockBehavior
        is DelayBlockController -> DelayBlockBehavior
        is LogBlockController -> LogBlockBehavior
        is ClientConnectedBlockController -> ClientConnectedBlockBehavior
        is ClientDisconnectedBlockController -> ClientDisconnectedBlockBehavior
        is VehicleCommandsReceiveBlockController -> VehicleCommandsReceiveBlockBehavior
        is ReceiveBlockController -> ReceiveBlockBehavior
        is SendBlockController -> SendBlockBehavior
        is CustomSignalBlockController -> CustomSignalBlockBehavior
        is SignalSendBlockController -> SignalSendBlockBehavior
        is VehicleCommandSendBlockController -> VehicleCommandSendBlockBehavior
        is SignalMultiplexerBlockController -> SignalMultiplexerBlockBehavior
        is VariableControllerBlockController -> VariableControllerBlockBehavior
        is VariableWriteBlockController -> VariableWriteBlockBehavior
        is EcuContainerBlockController -> EcuContainerBlockBehavior
        is ControlsContainerBlockController -> ControlsContainerBlockBehavior
        is ContainerBlockController -> ContainerBlockBehavior
        is AndBlockController -> AndBlockBehavior
        is OrBlockController -> OrBlockBehavior
        is XorBlockController -> XorBlockBehavior
        is NotBlockController -> NotBlockBehavior
        else -> throw IllegalArgumentException("Unsupported block controller: ${block.javaClass.name}")
    }

    fun fromJson(
        jsonBlock: JSONObject,
        id: Int,
        parseErrorHandler: ((String) -> Unit)?,
        stringResolver: ((Int, Array<out Any?>) -> String)? = null
    ): BlockController? {
        val typeString = jsonBlock.getString("type")
        val type = when (typeString) {
            "delay" -> BlockController.Type.DELAY
            "recv" -> BlockController.Type.RECV
            "recv_vehicle_commands" -> BlockController.Type.VEHICLE_COMMANDS_RECEIVE
            "send" -> BlockController.Type.SEND
            "vehicle_command", "send_obd" -> BlockController.Type.VEHICLE_COMMAND_SEND
            "send_signal" -> BlockController.Type.SEND_SIGNAL
            "custom_signal", "define_signal" -> BlockController.Type.CUSTOM_SIGNAL
            "signal_multiplexer" -> BlockController.Type.SIGNAL_MULTIPLEXER
            "ecu" -> BlockController.Type.ECU
            "controls" -> BlockController.Type.CONTROLS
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
            "join" -> BlockController.Type.JOIN
            "shadow" -> BlockController.Type.SHADOW
            "variable_write" -> BlockController.Type.VARIABLE_WRITE
            "variable_controller" -> BlockController.Type.VARIABLE_CONTROLLER
            else -> {
                parseErrorHandler?.invoke(
                    stringResolver?.invoke(
                        R.string.sim_custom_serial_script_import_unknown_block_type,
                        arrayOf(typeString)
                    ) ?: "Unknown block type: $typeString"
                )
                return null
            }
        }
        val content = jsonBlock.getJSONObject("content")
        val block = behaviorFor(type).fromJson(content, id)
        if (!content.has("name") && stringResolver != null) {
            val nameResource = when (type) {
                BlockController.Type.START -> R.string.sim_custom_serial_script_block_name_start
                BlockController.Type.PATH_ROUTER -> R.string.sim_custom_serial_script_block_name_path_router
                BlockController.Type.JOIN -> R.string.sim_custom_serial_script_block_name_join
                BlockController.Type.SHADOW -> 0
                BlockController.Type.DELAY -> R.string.sim_custom_serial_script_block_name_delay
                BlockController.Type.LOG -> R.string.sim_custom_serial_script_block_name_log
                BlockController.Type.CLIENT_CONNECTED -> R.string.sim_custom_serial_script_block_name_client_connected
                BlockController.Type.CLIENT_DISCONNECTED -> R.string.sim_custom_serial_script_block_name_client_disconnected
                BlockController.Type.RECV -> R.string.sim_custom_serial_script_block_name_recv
                BlockController.Type.VEHICLE_COMMANDS_RECEIVE -> R.string.sim_custom_serial_script_block_name_receive_vehicle_commands
                BlockController.Type.SEND -> R.string.sim_custom_serial_script_block_name_send
                BlockController.Type.VEHICLE_COMMAND_SEND -> R.string.sim_custom_serial_script_block_name_vehicle_command
                BlockController.Type.SEND_SIGNAL -> R.string.sim_custom_serial_script_block_name_send_signal
                BlockController.Type.CUSTOM_SIGNAL -> R.string.sim_custom_serial_script_block_name_custom_signal
                BlockController.Type.SIGNAL_MULTIPLEXER -> R.string.sim_custom_serial_script_block_name_signal_multiplexer
                BlockController.Type.VARIABLE_WRITE -> R.string.sim_custom_serial_script_block_name_variable_write
                BlockController.Type.VARIABLE_CONTROLLER -> R.string.sim_custom_serial_script_block_name_variable_controller
                BlockController.Type.ECU -> R.string.sim_custom_serial_script_block_name_ecu
                BlockController.Type.CONTAINER -> R.string.sim_custom_serial_script_block_name_container
                BlockController.Type.CONTROLS -> R.string.sim_custom_serial_script_block_name_controls
                BlockController.Type.AND -> R.string.sim_custom_serial_script_block_name_and
                BlockController.Type.OR -> R.string.sim_custom_serial_script_block_name_or
                BlockController.Type.XOR -> R.string.sim_custom_serial_script_block_name_xor
                BlockController.Type.NOT -> R.string.sim_custom_serial_script_block_name_not
            }
            if (nameResource != 0) {
                block.name = stringResolver.invoke(nameResource, emptyArray())
            }
        }
        jsonBlock.optJSONObject("expressions")?.let { expressions ->
            val keys = expressions.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = expressions.optJSONObject(key) ?: continue
                val expression = value.optString("expression", "")
                val expressionType = runCatching {
                    com.github.autodiag2.elm327emu.sim.serial.ConfigurationExpressionType.valueOf(
                        value.optString("type", "")
                    )
                }.getOrNull() ?: continue
                block.configurationExpressions[key] =
                    com.github.autodiag2.elm327emu.sim.serial.BlockConfigurationExpression(
                        expression = expression,
                        type = expressionType,
                        fallback = value.optString("fallback", "")
                    )
            }
        }
        return block
    }

    fun createDefault(type: BlockController.Type, name: String, interpretEscapes: Boolean): BlockController = when (type) {
        BlockController.Type.START -> StartBlockController(name = name.ifBlank { "Start" })
        BlockController.Type.PATH_ROUTER -> PathRouterBlockController(name = name.ifBlank { "Path router" })
        BlockController.Type.JOIN -> JoinBlockController(name = name.ifBlank { "Join" })
        BlockController.Type.SHADOW -> ShadowBlockController()
        BlockController.Type.DELAY -> DelayBlockController(name = name.ifBlank { "Delay" }, timeoutMs = 10)
        BlockController.Type.LOG -> LogBlockController(name = name.ifBlank { "Log" })
        BlockController.Type.CLIENT_CONNECTED -> ClientConnectedBlockController(name = name.ifBlank { "Client connected" })
        BlockController.Type.CLIENT_DISCONNECTED -> ClientDisconnectedBlockController(name = name.ifBlank { "Client disconnected" })
        BlockController.Type.RECV -> ReceiveBlockController(name = name.ifBlank { "Recv" }, interpretEscapes = interpretEscapes)
        BlockController.Type.VEHICLE_COMMANDS_RECEIVE -> VehicleCommandsReceiveBlockController(name = name.ifBlank { "Receive vehicle commands" }, interpretEscapes = interpretEscapes)
        BlockController.Type.SEND -> SendBlockController(name = name.ifBlank { "Send" }, interpretEscapes = interpretEscapes)
        BlockController.Type.VEHICLE_COMMAND_SEND -> VehicleCommandSendBlockController(name = name.ifBlank { "Vehicle command" }, interpretEscapes = interpretEscapes)
        BlockController.Type.SEND_SIGNAL -> SignalSendBlockController(name = name.ifBlank { "Send signal" })
        BlockController.Type.CUSTOM_SIGNAL -> CustomSignalBlockController(name = name.ifBlank { "Custom Signal" })
        BlockController.Type.SIGNAL_MULTIPLEXER -> SignalMultiplexerBlockController(name = name.ifBlank { "Signal multiplexer" })
        BlockController.Type.VARIABLE_WRITE -> VariableWriteBlockController(name = name.ifBlank { "Write variable" })
        BlockController.Type.VARIABLE_CONTROLLER -> VariableControllerBlockController(name = name.ifBlank { "Variable controller" })
        BlockController.Type.ECU -> EcuContainerBlockController(name = name)
        BlockController.Type.CONTROLS -> ControlsContainerBlockController(name = name.ifBlank { "Controls" })
        BlockController.Type.CONTAINER -> ContainerBlockController(name = name)
        BlockController.Type.AND -> AndBlockController(name = name.ifBlank { "AND" })
        BlockController.Type.OR -> OrBlockController(name = name.ifBlank { "OR" })
        BlockController.Type.XOR -> XorBlockController(name = name.ifBlank { "XOR" })
        BlockController.Type.NOT -> NotBlockController(name = name.ifBlank { "NOT" })
    }
}
