package com.github.autodiag2.elm327emu.sim.script.block

import com.github.autodiag2.elm327emu.sim.script.block.logic.JoinBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.VariableControllerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.VariableWriteBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.AndBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.NotBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.OrBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.XorBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ControlsContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.EcuContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.ClientConnectedBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.ClientDisconnectedBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.ReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.CustomSignalBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SendBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SignalMultiplexerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SignalSendBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.VehicleCommandSendBlockController
import org.json.JSONObject
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.JoinBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.VariableWriteBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.VariableControllerBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.AndBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.NotBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.OrBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.logic.block_state.XorBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.misc.ControlsContainerBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.misc.EcuContainerBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.misc.LogBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.ClientConnectedBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.ClientDisconnectedBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.ReceiveBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandsReceiveBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SendBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.send.VehicleCommandSendBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.send.CustomSignalBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SignalSendBlockBehavior
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SignalMultiplexerBlockBehavior

internal interface BlockControllerBehavior {
    val typeName: String
    fun toJsonContent(block: BlockController): JSONObject
    fun fromJson(content: JSONObject, id: Int): BlockController
    fun edit(block: BlockController) {}
    fun recvMatches(block: BlockController, received: ByteArray, expectedText: String): Boolean = false
}

internal object BlockControllerFactory {
    private data class Registration(
        val behavior: BlockControllerBehavior,
        val nameResource: Int,
        val defaultName: String?,
        val create: (String, Boolean) -> BlockController
    )

    private val registrations by lazy {
        BlockController.Type.values().associateWith(::register)
    }

    private val typesByName by lazy {
        registrations.entries.associate { (type, registration) -> registration.behavior.typeName to type }
    }

    private fun register(type: BlockController.Type): Registration = when (type) {
        BlockController.Type.START -> Registration(
            StartBlockBehavior, R.string.sim_custom_serial_script_block_name_start, "Start"
        ) { name, _ -> StartBlockController(name = name) }
        BlockController.Type.PATH_ROUTER -> Registration(
            PathRouterBlockBehavior, R.string.sim_custom_serial_script_block_name_path_router, "Path router"
        ) { name, _ -> PathRouterBlockController(name = name) }
        BlockController.Type.JOIN -> Registration(
            JoinBlockBehavior, R.string.sim_custom_serial_script_block_name_join, "Join"
        ) { name, _ -> JoinBlockController(name = name) }
        BlockController.Type.SHADOW -> Registration(
            ShadowBlockBehavior, 0, null
        ) { _, _ -> ShadowBlockController() }
        BlockController.Type.DELAY -> Registration(
            DelayBlockBehavior, R.string.sim_custom_serial_script_block_name_delay, "Delay"
        ) { name, _ -> DelayBlockController(name = name, timeoutMs = 10) }
        BlockController.Type.LOG -> Registration(
            LogBlockBehavior, R.string.sim_custom_serial_script_block_name_log, "Log"
        ) { name, _ -> LogBlockController(name = name) }
        BlockController.Type.CLIENT_CONNECTED -> Registration(
            ClientConnectedBlockBehavior, R.string.sim_custom_serial_script_block_name_client_connected, "Client connected"
        ) { name, _ -> ClientConnectedBlockController(name = name) }
        BlockController.Type.CLIENT_DISCONNECTED -> Registration(
            ClientDisconnectedBlockBehavior, R.string.sim_custom_serial_script_block_name_client_disconnected, "Client disconnected"
        ) { name, _ -> ClientDisconnectedBlockController(name = name) }
        BlockController.Type.RECV -> Registration(
            ReceiveBlockBehavior, R.string.sim_custom_serial_script_block_name_recv, "Recv"
        ) { name, interpretEscapes -> ReceiveBlockController(name = name, interpretEscapes = interpretEscapes) }
        BlockController.Type.VEHICLE_COMMANDS_RECEIVE -> Registration(
            VehicleCommandsReceiveBlockBehavior, R.string.sim_custom_serial_script_block_name_receive_vehicle_commands, "Receive vehicle commands"
        ) { name, interpretEscapes -> VehicleCommandsReceiveBlockController(name = name, interpretEscapes = interpretEscapes) }
        BlockController.Type.SEND -> Registration(
            SendBlockBehavior, R.string.sim_custom_serial_script_block_name_send, "Send"
        ) { name, interpretEscapes -> SendBlockController(name = name, interpretEscapes = interpretEscapes) }
        BlockController.Type.VEHICLE_COMMAND_SEND -> Registration(
            VehicleCommandSendBlockBehavior, R.string.sim_custom_serial_script_block_name_vehicle_command, "Vehicle command"
        ) { name, interpretEscapes -> VehicleCommandSendBlockController(name = name, interpretEscapes = interpretEscapes) }
        BlockController.Type.SEND_SIGNAL -> Registration(
            SignalSendBlockBehavior, R.string.sim_custom_serial_script_block_name_send_signal, "Send signal"
        ) { name, _ -> SignalSendBlockController(name = name) }
        BlockController.Type.CUSTOM_SIGNAL -> Registration(
            CustomSignalBlockBehavior, R.string.sim_custom_serial_script_block_name_custom_signal, "Custom Signal"
        ) { name, _ -> CustomSignalBlockController(name = name) }
        BlockController.Type.SIGNAL_MULTIPLEXER -> Registration(
            SignalMultiplexerBlockBehavior, R.string.sim_custom_serial_script_block_name_signal_multiplexer, "Signal multiplexer"
        ) { name, _ -> SignalMultiplexerBlockController(name = name) }
        BlockController.Type.VARIABLE_WRITE -> Registration(
            VariableWriteBlockBehavior, R.string.sim_custom_serial_script_block_name_variable_write, "Write variable"
        ) { name, _ -> VariableWriteBlockController(name = name) }
        BlockController.Type.VARIABLE_CONTROLLER -> Registration(
            VariableControllerBlockBehavior, R.string.sim_custom_serial_script_block_name_variable_controller, "Variable controller"
        ) { name, _ -> VariableControllerBlockController(name = name) }
        BlockController.Type.ECU -> Registration(
            EcuContainerBlockBehavior, R.string.sim_custom_serial_script_block_name_ecu, null
        ) { name, _ -> EcuContainerBlockController(name = name) }
        BlockController.Type.CONTROLS -> Registration(
            ControlsContainerBlockBehavior, R.string.sim_custom_serial_script_block_name_controls, "Controls"
        ) { name, _ -> ControlsContainerBlockController(name = name) }
        BlockController.Type.CONTAINER -> Registration(
            ContainerBlockBehavior, R.string.sim_custom_serial_script_block_name_container, null
        ) { name, _ -> ContainerBlockController(name = name) }
        BlockController.Type.AND -> Registration(
            AndBlockBehavior, R.string.sim_custom_serial_script_block_name_and, "AND"
        ) { name, _ -> AndBlockController(name = name) }
        BlockController.Type.OR -> Registration(
            OrBlockBehavior, R.string.sim_custom_serial_script_block_name_or, "OR"
        ) { name, _ -> OrBlockController(name = name) }
        BlockController.Type.XOR -> Registration(
            XorBlockBehavior, R.string.sim_custom_serial_script_block_name_xor, "XOR"
        ) { name, _ -> XorBlockController(name = name) }
        BlockController.Type.NOT -> Registration(
            NotBlockBehavior, R.string.sim_custom_serial_script_block_name_not, "NOT"
        ) { name, _ -> NotBlockController(name = name) }
    }

    fun behaviorFor(type: BlockController.Type): BlockControllerBehavior =
        registrations.getValue(type).behavior

    fun behaviorFor(block: BlockController): BlockControllerBehavior = behaviorFor(block.type)

    fun defaultNameResource(type: BlockController.Type): Int = registrations.getValue(type).nameResource

    fun createDefault(type: BlockController.Type, name: String, interpretEscapes: Boolean): BlockController {
        val registration = registrations.getValue(type)
        val resolvedName = registration.defaultName?.let { name.ifBlank { it } } ?: name
        return registration.create(resolvedName, interpretEscapes)
    }

    fun typeForName(typeName: String): BlockController.Type? = when (typeName) {
        "send_obd" -> BlockController.Type.VEHICLE_COMMAND_SEND
        "define_signal" -> BlockController.Type.CUSTOM_SIGNAL
        else -> typesByName[typeName]
    }

    fun fromJson(
        jsonBlock: JSONObject,
        id: Int,
        parseErrorHandler: ((String) -> Unit)?,
        stringResolver: ((Int, Array<out Any?>) -> String)? = null
    ): BlockController? {
        val typeString = jsonBlock.getString("type")
        val type = typeForName(typeString) ?: run {
            parseErrorHandler?.invoke(
                stringResolver?.invoke(
                    R.string.sim_custom_serial_script_import_unknown_block_type,
                    arrayOf(typeString)
                ) ?: "Unknown block type: $typeString"
            )
            return null
        }
        val content = jsonBlock.getJSONObject("content")
        val block = behaviorFor(type).fromJson(content, id)
        if (!content.has("name") && stringResolver != null) {
            val nameResource = defaultNameResource(type)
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
                    com.github.autodiag2.elm327emu.sim.script.engine.ConfigurationExpressionType.valueOf(
                        value.optString("type", "")
                    )
                }.getOrNull() ?: continue
                block.configurationExpressions[key] =
                    com.github.autodiag2.elm327emu.sim.script.engine.BlockConfigurationExpression(
                        expression = expression,
                        type = expressionType,
                        fallback = value.optString("fallback", "")
                    )
            }
        }
        return block
    }

}
