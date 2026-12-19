package com.github.autodiag2.elm327emu.sim.script.block.network.send

import com.github.autodiag2.elm327emu.sim.script.block.BlockController

interface VehicleCommandPayload {
    fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController> = emptyList(),
        valueExpressionEvaluator: SignalValueExpressionEvaluator? = null,
        requestedObdCommands: List<String>? = null
    ): ByteArray
}
