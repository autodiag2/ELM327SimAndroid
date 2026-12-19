package com.github.autodiag2.elm327emu.sim.serial.block.network.send

import com.github.autodiag2.elm327emu.sim.serial.block.BlockController

interface VehicleCommandPayload {
    fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController> = emptyList(),
        valueExpressionEvaluator: SignalValueExpressionEvaluator? = null,
        requestedObdCommands: List<String>? = null
    ): ByteArray
}
