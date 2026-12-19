package com.github.autodiag2.elm327emu.sim.script.block

import com.github.autodiag2.elm327emu.R

/** Shared icon mapping for the add-block menu and script canvas. */
object BlockIconResources {
    fun forType(type: BlockController.Type): Int = when (type) {
        BlockController.Type.DELAY -> R.drawable.ic_block_delay
        BlockController.Type.RECV,
        BlockController.Type.VEHICLE_COMMANDS_RECEIVE -> R.drawable.ic_block_receive
        BlockController.Type.SEND,
        BlockController.Type.VEHICLE_COMMAND_SEND -> R.drawable.ic_block_send
        BlockController.Type.CONTAINER -> R.drawable.ic_block_container
        BlockController.Type.ECU -> R.drawable.ic_simulation_overview
        BlockController.Type.CONTROLS -> R.drawable.ic_ecu_controls
        BlockController.Type.AND -> R.drawable.ic_block_gate_and
        BlockController.Type.OR -> R.drawable.ic_block_gate_or
        BlockController.Type.XOR -> R.drawable.ic_block_gate_xor
        BlockController.Type.NOT -> R.drawable.ic_block_gate_not
        BlockController.Type.LOG -> R.drawable.ic_journal
        BlockController.Type.CLIENT_CONNECTED -> R.drawable.ic_link
        BlockController.Type.CLIENT_DISCONNECTED -> R.drawable.ic_block_unlink
        BlockController.Type.START -> R.drawable.ic_block_start
        BlockController.Type.PATH_ROUTER -> R.drawable.ic_block_path_router
        BlockController.Type.JOIN -> R.drawable.ic_block_junction
        BlockController.Type.SHADOW -> R.drawable.ic_block_shadow
        BlockController.Type.VARIABLE_WRITE -> R.drawable.ic_block_variable_write
        BlockController.Type.VARIABLE_CONTROLLER -> R.drawable.ic_ecu_controls
        BlockController.Type.SEND_SIGNAL,
        BlockController.Type.CUSTOM_SIGNAL -> R.drawable.ic_block_signal
        BlockController.Type.SIGNAL_MULTIPLEXER -> R.drawable.ic_block_multiplexer
    }

    fun forAddMenuItem(itemId: Int): Int? {
        val type = when (itemId) {
            R.id.sim_custom_serial_script_add_delay -> BlockController.Type.DELAY
            R.id.sim_custom_serial_script_add_receive_raw -> BlockController.Type.RECV
            R.id.sim_custom_serial_script_add_vehicle_commands_receive ->
                BlockController.Type.VEHICLE_COMMANDS_RECEIVE
            R.id.sim_custom_serial_script_add_send_raw -> BlockController.Type.SEND
            R.id.sim_custom_serial_script_add_vehicle_command_send ->
                BlockController.Type.VEHICLE_COMMAND_SEND
            R.id.sim_custom_serial_script_add_container -> BlockController.Type.CONTAINER
            R.id.sim_custom_serial_script_add_ecu -> BlockController.Type.ECU
            R.id.sim_custom_serial_script_add_controls -> BlockController.Type.CONTROLS
            R.id.sim_custom_serial_script_add_and -> BlockController.Type.AND
            R.id.sim_custom_serial_script_add_or -> BlockController.Type.OR
            R.id.sim_custom_serial_script_add_xor -> BlockController.Type.XOR
            R.id.sim_custom_serial_script_add_not -> BlockController.Type.NOT
            R.id.sim_custom_serial_script_add_log -> BlockController.Type.LOG
            R.id.sim_custom_serial_script_add_client_connected -> BlockController.Type.CLIENT_CONNECTED
            R.id.sim_custom_serial_script_add_client_disconnected -> BlockController.Type.CLIENT_DISCONNECTED
            R.id.sim_custom_serial_script_add_start -> BlockController.Type.START
            R.id.sim_custom_serial_script_add_path_router -> BlockController.Type.PATH_ROUTER
            R.id.sim_custom_serial_script_add_join -> BlockController.Type.JOIN
            R.id.sim_custom_serial_script_add_variable_write -> BlockController.Type.VARIABLE_WRITE
            R.id.sim_custom_serial_script_add_variable_controller ->
                BlockController.Type.VARIABLE_CONTROLLER
            R.id.sim_custom_serial_script_add_signal_multiplexer ->
                BlockController.Type.SIGNAL_MULTIPLEXER
            R.id.sim_custom_serial_script_add_send_signal -> BlockController.Type.SEND_SIGNAL
            R.id.sim_custom_serial_script_add_custom_signal -> BlockController.Type.CUSTOM_SIGNAL
            else -> null
        }
        return type?.let(::forType)
    }
}
