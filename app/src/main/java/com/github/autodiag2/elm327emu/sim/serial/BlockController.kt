package com.github.autodiag2.elm327emu.sim.serial

typealias BlockController = com.github.autodiag2.elm327emu.sim.serial.block.BlockController
internal typealias HexAsciiValidationError = com.github.autodiag2.elm327emu.sim.serial.block.HexAsciiValidationError
typealias StartBlockController = com.github.autodiag2.elm327emu.sim.serial.block.StartBlockController
typealias PathRouterBlockController = com.github.autodiag2.elm327emu.sim.serial.block.PathRouterBlockController
typealias ShadowBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ShadowBlockController
typealias DelayBlockController = com.github.autodiag2.elm327emu.sim.serial.block.DelayBlockController
typealias LogBlockController = com.github.autodiag2.elm327emu.sim.serial.block.LogBlockController
typealias ClientConnectedBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ClientConnectedBlockController
typealias ClientDisconnectedBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ClientDisconnectedBlockController
typealias ReceiveBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ReceiveBlockController
typealias SendBlockController = com.github.autodiag2.elm327emu.sim.serial.block.SendBlockController
typealias ContainerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ContainerBlockController
typealias VariableWriteBlockController = com.github.autodiag2.elm327emu.sim.serial.block.VariableWriteBlockController
typealias GateBlockController = com.github.autodiag2.elm327emu.sim.serial.block.GateBlockController
typealias AndBlockController = com.github.autodiag2.elm327emu.sim.serial.block.AndBlockController
typealias OrBlockController = com.github.autodiag2.elm327emu.sim.serial.block.OrBlockController
typealias XorBlockController = com.github.autodiag2.elm327emu.sim.serial.block.XorBlockController
typealias NotBlockController = com.github.autodiag2.elm327emu.sim.serial.block.NotBlockController
typealias ObdResponseBlockController = com.github.autodiag2.elm327emu.sim.serial.block.ObdResponseBlockController
typealias SignalSendBlockController = com.github.autodiag2.elm327emu.sim.serial.block.SignalSendBlockController
typealias CustomSignalBlockController = com.github.autodiag2.elm327emu.sim.serial.block.CustomSignalBlockController
typealias SignalMultiplexerBlockController = com.github.autodiag2.elm327emu.sim.serial.block.SignalMultiplexerBlockController

internal fun validateObdHexAscii(value: String, allowExpressions: Boolean = false): HexAsciiValidationError? =
    com.github.autodiag2.elm327emu.sim.serial.block.validateObdHexAscii(value, allowExpressions)
