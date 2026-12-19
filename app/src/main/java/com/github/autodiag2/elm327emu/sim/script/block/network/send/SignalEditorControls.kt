package com.github.autodiag2.elm327emu.sim.script.block.network.send

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.engine.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.script.engine.hasConfigurationVariableReference
import com.github.autodiag2.elm327emu.sim.script.engine.setConfigurationExpression
import kotlin.math.ceil
import kotlin.math.round

/** Shared text fields used by the signal configuration dialogs. */
internal class SignalEditorFields(
    private val context: Context,
    private val layout: LinearLayout,
    private val showErrors: Boolean = true,
    private val columnPadding: Int = 4,
    private val labelTextSize: Float = 12f
) {
    val inputs = linkedMapOf<String, EditText>()
    val errors = linkedMapOf<String, TextView>()

    fun addRow(vararg definitions: Triple<String, String, String>): LinearLayout {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for ((key, label, value) in definitions) {
            val column = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(columnPadding)
            }
            column.addView(TextView(context).apply {
                text = label
                textSize = labelTextSize
            })
            val input = EditText(context).apply {
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setText(value)
            }
            val error = TextView(context).apply {
                setTextColor(Color.RED)
                textSize = 10f
            }
            inputs[key] = input
            errors[key] = error
            column.addView(input)
            if (showErrors) column.addView(error)
            row.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        layout.addView(row)
        return row
    }

    fun addRange(min: String, max: String): SignalRangeFields = SignalRangeFields(
        addRow(
            Triple("min", context.getString(R.string.sim_custom_serial_script_signal_minimum), min),
            Triple("max", context.getString(R.string.sim_custom_serial_script_signal_maximum), max)
        ),
        inputs.getValue("min"),
        inputs.getValue("max")
    )
}

internal class SignalRangeFields(
    val row: LinearLayout,
    val min: EditText,
    val max: EditText
) {
    fun read(fallbackMin: Double, fallbackMax: Double): SignalRangeInput =
        SignalRangeInput(
            parseSignalNumber(min.text.toString(), fallbackMin),
            parseSignalNumber(max.text.toString(), fallbackMax)
        )
}

internal data class SignalRangeInput(val min: Double?, val max: Double?) {
    val isOrdered: Boolean get() = min != null && max != null && min <= max
}

internal fun parseSignalNumber(input: String, expressionFallback: Double): Double? {
    val text = input.trim()
    return if (hasConfigurationVariableReference(text)) {
        expressionFallback.takeIf { it.isFinite() }
    } else {
        text.toDoubleOrNull()?.takeIf { it.isFinite() }
    }
}

/** Maps a finite signal range to the bounded integer positions supported by SeekBar. */
internal class SignalSliderRange(
    private val min: Double,
    private val max: Double,
    private val step: Double,
    tolerance: Double = 0.0
) {
    init {
        require(min.isFinite() && max.isFinite() && min <= max)
        require(step.isFinite() && step > 0.0)
    }

    val steps = ceil((max - min) / step - tolerance).toInt().coerceIn(0, 100000)

    fun progressFor(value: Double): Int =
        round((value.coerceIn(min, max) - min) / step).toInt().coerceIn(0, steps)

    fun valueAt(progress: Int): Double =
        (min + progress.coerceIn(0, steps) * step).coerceIn(min, max)
}

internal fun formatSignalNumber(value: Double): String =
    if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

internal fun EditText.onSignalTextChanged(action: (String) -> Unit) {
    addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            action(s?.toString().orEmpty())
        }
        override fun afterTextChanged(s: Editable?) {}
    })
}

internal fun BlockController.saveSignalRangeExpressions(
    fields: SignalRangeFields,
    fallbackMin: Double,
    fallbackMax: Double
) {
    setConfigurationExpression("signal.min", fields.min.text.toString(), ConfigurationExpressionType.DOUBLE, fallbackMin)
    setConfigurationExpression("signal.max", fields.max.text.toString(), ConfigurationExpressionType.DOUBLE, fallbackMax)
}
