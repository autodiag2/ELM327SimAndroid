package com.github.autodiag2.elm327emu.sim.script.block

import android.content.Context
import androidx.core.content.ContextCompat
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.VariableWriteBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.EcuContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.LogBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.ReceiveBlockBaseController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.ReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.CustomSignalBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SendBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SignalMultiplexerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.SignalSendBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.send.VehicleCommandSendBlockController
import kotlin.math.max

/** Shared decisions for block canvas and controls presentation. */
internal object BlockPresentation {
    enum class Layout { CONTAINER, PATH_ROUTER, COMMAND_CHOICES, STANDARD }

    fun layout(block: BlockController): Layout {
        if (block is ContainerBlockController) return Layout.CONTAINER
        return when (val content = block.contentBlock()) {
            is PathRouterBlockController -> Layout.PATH_ROUTER
            is VehicleCommandsReceiveBlockController ->
                if (content.commands.size > 1) Layout.COMMAND_CHOICES else Layout.STANDARD
            else -> Layout.STANDARD
        }
    }

    fun title(content: BlockController): String =
        if (content is CustomSignalBlockController) {
            content.customSignal?.name?.takeIf { it.isNotBlank() } ?: content.name
        } else {
            content.name
        }

    fun containerTitle(block: BlockController): String {
        val ecu = block as? EcuContainerBlockController ?: return block.name
        val responseAddressExpression = ecu.configurationExpressions["responseAddress"]?.expression
            ?.takeIf { it.isNotBlank() }
        val responseAddress = responseAddressExpression ?: ecu.responseAddress.uppercase()
        return responseAddress.trim().takeIf { it.isNotEmpty() }
            ?.let { block.name + " - " + it } ?: block.name
    }

    fun isBinarySignalSlider(content: BlockController): Boolean {
        if (content !is CustomSignalBlockController && content !is SignalSendBlockController) return false
        val minimum = content.getSignalMin() ?: return false
        val maximum = content.getSignalMax() ?: return false
        val step = content.getSignalStep() ?: return false
        return minimum == 0.0 && maximum == 1.0 && step >= maximum - minimum
    }

    fun usesCommandSummaryStyle(content: BlockController): Boolean =
        content !is SignalSendBlockController &&
            content !is CustomSignalBlockController &&
            (content is SendBlockController ||
                content is VehicleCommandSendBlockController ||
                content is ReceiveBlockController ||
                content is VehicleCommandsReceiveBlockController)

    fun iconColor(context: Context, block: BlockController, themeColor: (Int) -> Int): Int = when {
        block is EcuContainerBlockController -> themeColor(androidx.appcompat.R.attr.colorAccent)
        block is StartBlockController -> themeColor(R.attr.colorAccentSuccess)
        block.category == BlockController.Category.SEND -> ContextCompat.getColor(context, R.color.sol_violet)
        block.category == BlockController.Category.RECEIVE -> ContextCompat.getColor(context, R.color.sol_blue)
        else -> themeColor(android.R.attr.textColorSecondary)
    }

    fun standardWidth(textWidth: Float, hasSlider: Boolean, padding: Float, iconSlot: Float): Float =
        max(if (hasSlider) 300f else 260f, minOf(420f, textWidth + padding * 2f + iconSlot))

    fun standardHeight(
        titleHeight: Int,
        summaryHeight: Int?,
        hasSlider: Boolean,
        padding: Float,
        sliderHeight: Float
    ): Float {
        val requiredHeight = titleHeight + (summaryHeight ?: 0) +
            (if (summaryHeight == null) 0 else 4) + padding * 2f +
            (if (hasSlider) sliderHeight else 0f)
        return max(if (hasSlider) 212f else 100f, requiredHeight)
    }

    fun summary(context: Context, content: BlockController, incomingLinkCount: (Int) -> Int): List<String> {
        val summary = when (content) {
            is StartBlockController -> ""
            is DelayBlockController -> {
                val timeoutExpression = content.configurationExpressions["timeoutMs"]?.expression
                    ?.takeIf { it.isNotBlank() }
                context.getString(
                    R.string.sim_custom_serial_script_delay_summary,
                    timeoutExpression ?: content.timeoutMs.toString()
                )
            }
            is SendBlockController -> content.text
            is SignalSendBlockController -> {
                val signal = content.getSignal()
                if (signal == null) {
                    content.signalPath
                } else {
                    if (isBinarySignalSlider(content)) {
                        content.getSignalDisplayName(context)
                    } else {
                        val unit = signal.unit?.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""
                        val value = content.signalValue.let {
                            if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
                        }
                        content.getSignalDisplayName(context) + "\n" + value + unit
                    }
                }
            }
            is CustomSignalBlockController -> {
                val config = content.customSignal
                if (config == null) {
                    ""
                } else if (isBinarySignalSlider(content)) {
                    ""
                } else {
                    val value = content.signalValue.let {
                        if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
                    }
                    value + config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                }
            }
            is VehicleCommandSendBlockController -> {
                val config = content.customSignal
                if (config == null) {
                    content.text
                } else {
                    val value = content.signalValue.let {
                        if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
                    }
                    content.text + "\n" + config.name + "\n" + value +
                        config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                }
            }
            is VehicleCommandsReceiveBlockController -> content.commands.joinToString("\n") { it.command }
            is ReceiveBlockBaseController -> content.text
            is LogBlockController -> content.text
            is VariableWriteBlockController -> content.variableName + " = " + content.valueExpression
            is SignalMultiplexerBlockController ->
                if (content.linkValidationError.isNullOrBlank()) {
                    context.getString(
                        R.string.sim_custom_serial_script_signal_multiplexer_summary,
                        incomingLinkCount(content.id)
                    )
                } else {
                    context.getString(R.string.sim_custom_serial_script_signal_multiplexer_invalid_links)
                }
            else -> ""
        }

        return if (summary.isBlank()) emptyList() else summary
            .split(Regex("\\\\\\r\\\\\\n|\\\\\\r|\\\\\\n|\\r\\n|\\r|\\n"))
    }

}
