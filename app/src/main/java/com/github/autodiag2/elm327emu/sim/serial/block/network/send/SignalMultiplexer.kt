package com.github.autodiag2.elm327emu.sim.serial.block.network.send

import android.text.InputType
import android.widget.*
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.serial.block.BlockController
import com.github.autodiag2.elm327emu.sim.serial.block.BlockView
import com.github.autodiag2.elm327emu.sim.serial.engine.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.serial.block.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.engine.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.TimedBlockController
import com.github.autodiag2.elm327emu.sim.serial.engine.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.engine.setConfigurationExpression
import org.json.JSONObject

class SignalMultiplexerBlockController(name: String = "Signal multiplexer", timeoutMs: Int = DEFAULT_TIMEOUT_MS, view: BlockView? = null, parent: BlockController? = null, id: Int? = null) :
    TimedBlockController(name = name, timeoutMs = timeoutMs, view = view, parent = parent, id = id), VehicleCommandPayload {
    var linkValidationError: String? = null
    var linkValidationErrorFromAttempt: Boolean = false
    var optimizeMultipleObdPids: Boolean = false
    override val hasAdvancedSettings = true
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>,
        valueExpressionEvaluator: SignalValueExpressionEvaluator?,
        requestedObdCommands: List<String>?
    ): ByteArray = SignalResponseMerger.merge(
        signalSources.map { it.toSignalMergeSource(interpolate, valueExpressionEvaluator) },
        optimizeMultipleObdPids,
        requestedObdCommands
    )
}

internal object SignalMultiplexerBlockBehavior : BlockControllerBehavior {
    override val typeName = "signal_multiplexer"
    override fun toJsonContent(block: BlockController) = (block as SignalMultiplexerBlockController).let { mux -> JSONObject().apply {
        put("name", mux.name); put("timeoutMs", mux.timeoutMs); put("text", ""); put("interpret_esc", false)
        put("optimizeMultipleObdPids", mux.optimizeMultipleObdPids)
    } }
    override fun fromJson(content: JSONObject, id: Int) =
        SignalMultiplexerBlockController(content.optString("name", "Signal multiplexer"), content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS), id = id).apply {
            optimizeMultipleObdPids = content.optBoolean("optimizeMultipleObdPids", false)
        }
    override fun edit(block: BlockController) { with(block as SignalMultiplexerBlockController) {

        val context = view!!.context
        val controller = view!!.parentView.model!!
        val sources = controller.links
            .filter { it.to == id }
            .mapNotNull { link -> controller.blocks.find { it.id == link.from } }
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20)
        }
        val nameInput = EditText(context).apply {
            setSingleLine(true)
            setText(name)
            hint = context.getString(R.string.sim_custom_serial_script_signal_multiplexer_name_hint)
        }
        val timeoutLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_signal_multiplexer_timeout_label)
        }
        val timeoutInput = EditText(context).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setText(configurationInput("timeoutMs", timeoutMs))
            hint = context.getString(R.string.sim_custom_serial_script_signal_multiplexer_timeout_label)
        }
        val optimizeMultipleObdPidsInput = CheckBox(context).apply {
            setText(R.string.sim_custom_serial_script_signal_multiplexer_optimize_multiple_pids)
            isChecked = optimizeMultipleObdPids
        }
        val targetsLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_signal_multiplexer_targets)
        }
        val targets = TextView(context).apply {
            text = sources.takeIf { it.isNotEmpty() }?.joinToString("\n") {
                it.name.ifBlank { context.getString(R.string.sim_custom_serial_script_signal_multiplexer_unnamed_source) }
            } ?: context.getString(R.string.sim_custom_serial_script_signal_multiplexer_no_linked_signals)
        }
        val error = TextView(context).apply {
            text = linkValidationError.orEmpty()
            setTextColor(android.graphics.Color.RED)
            visibility = if (text.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
        }
        val previewLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_signal_multiplexer_preview)
        }
        val preview = TextView(context).apply {
            textSize = 13f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        fun refreshPreview() {
            val scriptEngine = controller.scriptEngine
            val evaluator: SignalValueExpressionEvaluator = { expression, input ->
                scriptEngine.evaluateSignalValueExpression(expression, input)
            }
            val result = runCatching {
                val mergeSources = sources.map {
                    it.toSignalMergeSource(scriptEngine::evaluateDisplayExpression, evaluator)
                }
                SignalResponseMerger.merge(
                    mergeSources,
                    optimizeMultipleObdPidsInput.isChecked
                ).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }
            }
            preview.text = result.getOrElse { failure ->
                failure.localizedSignalMergeMessage(context)
                    ?: context.getString(R.string.sim_custom_serial_script_signal_multiplexer_merge_failed)
            }
        }
        optimizeMultipleObdPidsInput.setOnCheckedChangeListener { _, _ -> refreshPreview() }
        layout.addView(nameInput)
        layout.addView(timeoutLabel)
        layout.addView(timeoutInput)
        layout.addAdvancedModeToggle(this, listOf(timeoutLabel, timeoutInput))
        layout.addView(optimizeMultipleObdPidsInput)
        layout.addView(targetsLabel)
        layout.addView(targets)
        layout.addView(previewLabel)
        layout.addView(preview)
        layout.addView(error)
        refreshPreview()
        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_signal_multiplexer)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                name = nameInput.text.toString().trim().ifBlank {
                    context.getString(R.string.sim_custom_serial_script_block_name_signal_multiplexer)
                }
                val timeoutExpression = timeoutInput.text.toString()
                if (!setConfigurationExpression(
                        "timeoutMs",
                        timeoutExpression,
                        ConfigurationExpressionType.INTEGER,
                        timeoutMs
                    )
                ) {
                    timeoutMs = timeoutExpression.toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                }
                optimizeMultipleObdPids = optimizeMultipleObdPidsInput.isChecked
                linkValidationError = null
                linkValidationErrorFromAttempt = false
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    
    } }
}
