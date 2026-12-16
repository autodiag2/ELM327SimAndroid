package com.github.autodiag2.elm327emu.sim.serial.block

typealias GateBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.GateBlockController
typealias AndBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.AndBlockController
typealias NotBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.NotBlockController
typealias OrBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.OrBlockController
typealias XorBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.block_state.XorBlockController
typealias PathRouterBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.PathRouterBlockController
typealias JoinBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.JoinBlockController
typealias VariableWriteBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableWriteBlockController
typealias VariableControllerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.VariableControllerBlockController
typealias StartBlockController = com.github.autodiag2.elm327emu.sim.serial.block.logic.StartBlockController
typealias ContainerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.misc.ContainerBlockController
typealias EcuContainerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuContainerBlockController
typealias ControlsContainerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.misc.ControlsContainerBlockController
typealias LogBlockController = com.github.autodiag2.elm327emu.sim.serial.block.misc.LogBlockController
typealias ClientConnectedBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.ClientConnectedBlockController
typealias ClientDisconnectedBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.ClientDisconnectedBlockController
typealias ReceiveBlockBaseController = com.github.autodiag2.elm327emu.sim.serial.block.network.ReceiveBlockBaseController
typealias ReceiveBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.ReceiveBlockController
typealias VehicleCommandsReceiveBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.VehicleCommandsReceiveBlockController
typealias VehicleCommandReceiveTrigger = com.github.autodiag2.elm327emu.sim.serial.block.network.VehicleCommandReceiveTrigger
typealias SendBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.SendBlockController
typealias VehicleCommandSendBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.VehicleCommandSendBlockController
typealias CustomSignalBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.CustomSignalBlockController
typealias SignalSendBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.SignalSendBlockController
typealias SignalMultiplexerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.network.SignalMultiplexerBlockController
