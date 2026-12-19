package com.github.autodiag2.elm327emu.sim.script.block.logic

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.MotionEvent
import android.view.View
import android.util.TypedValue
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.cardview.widget.CardView
import androidx.core.content.ContextCompat
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import com.github.autodiag2.elm327emu.sim.script.engine.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.script.engine.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.script.engine.ScriptExpressionEngine
import com.github.autodiag2.elm327emu.sim.script.engine.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.script.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.script.block.SignalSliderController
import com.github.autodiag2.elm327emu.sim.script.engine.configurationInput
import com.github.autodiag2.elm327emu.sim.script.engine.hasConfigurationVariableReference
import com.github.autodiag2.elm327emu.sim.script.engine.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.script.engine.setConfigurationExpression
import org.json.JSONArray
import org.json.JSONObject
import java.text.DecimalFormat
import java.util.Random
import kotlin.math.roundToInt

enum class VariableDriveType { CURVE, RANDOM, CYCLE, EXPRESSION }

data class VariableCurvePoint(val x: Double, val y: Double)

data class VariableDrivePreview(
    val value: String? = null,
    val unit: String? = null,
    val example: String? = null
)

internal fun evaluateVariableDrivePreviews(
    drives: List<VariableDrive>,
    input: Double,
    initialVariables: Map<String, Any?>,
    eolProvider: () -> String
): Map<String, VariableDrivePreview> {
    val engine = ScriptExpressionEngine(initialVariables.toMutableMap(), eolProvider)
    engine.setVariable("input", input)
    val previews = linkedMapOf<String, VariableDrivePreview>()

    for (drive in drives) {
        val result = runCatching {
            drive.copyDrive().evaluate(input, engine)
        }
        val value = result.getOrNull()
        if (result.isSuccess &&
            !ScriptExpressionEngine.isManagedSpecialVariable(drive.targetVariable)
        ) {
            engine.setVariable(drive.targetVariable, value)
        }
        val unit = (drive as? CurveVariableDrive)?.yUnit?.let {
            evaluatePreviewDisplayExpression(it, engine)
        }
        previews[drive.targetVariable] = if (result.isSuccess) {
            VariableDrivePreview(
                value = engine.toText(value),
                unit = unit
            )
        } else {
            VariableDrivePreview(
                unit = unit,
                example = when (drive) {
                    is CurveVariableDrive -> "${drive.minimum}–${drive.maximum}"
                    is RandomVariableDrive -> "${drive.minimum}–${drive.maximum}"
                    is CyclicVariableDrive -> drive.legacyValues?.firstOrNull()
                        ?: "${drive.minimum}–${drive.maximum}"
                    is ExpressionVariableDrive -> drive.expression
                }
            )
        }
    }

    return previews
}

private fun evaluatePreviewDisplayExpression(
    expression: String,
    engine: ScriptExpressionEngine
): String? {
    if (expression.isBlank()) return null
    val evaluated = runCatching {
        engine.toText(engine.evaluate(expression))
    }.getOrNull()
    return (evaluated ?: runCatching {
        engine.interpolate(expression)
    }.getOrDefault(expression)).takeIf { it.isNotBlank() }
}

sealed class VariableDrive(open var targetVariable: String) {
    abstract val type: VariableDriveType
    internal abstract fun evaluate(input: Double, engine: ScriptExpressionEngine): Any?
    abstract fun copyDrive(): VariableDrive
    abstract fun toJson(): JSONObject

    companion object {
        fun fromJson(json: JSONObject): VariableDrive? {
            val target = json.optString("target", "")
            if (!target.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) || ScriptExpressionEngine.isManagedSpecialVariable(target)) return null
            return when (runCatching { VariableDriveType.valueOf(json.optString("type")) }.getOrNull()) {
                VariableDriveType.CURVE -> {
                    val points = mutableListOf<VariableCurvePoint>()
                    json.optJSONArray("points")?.let { values ->
                        for (index in 0 until values.length()) {
                            val point = values.optJSONObject(index) ?: continue
                            val x = point.optDouble("x")
                            val y = point.optDouble("y")
                            if (x.isFinite() && y.isFinite()) {
                                points.add(VariableCurvePoint(x, y))
                            }
                        }
                    }
                    val normalizedOutput = json.optBoolean(
                        "normalizedOutput",
                        json.optBoolean("relativeY", false)
                    )
                    val minimum = json.optDouble("minimum", 0.0)
                    val maximum = json.optDouble("maximum", 100.0)
                    val outputMinimum = if (normalizedOutput) {
                        minimum
                    } else {
                        points.minOfOrNull { it.y } ?: minimum
                    }
                    val outputMaximum = if (normalizedOutput) {
                        maximum
                    } else {
                        points.maxOfOrNull { it.y } ?: maximum
                    }
                    val normalizedPoints = if (normalizedOutput) {
                        points
                    } else {
                        val outputRange = outputMaximum - outputMinimum
                        points.map { point ->
                            VariableCurvePoint(
                                point.x,
                                if (outputRange == 0.0) 0.0 else (point.y - outputMinimum) / outputRange
                            )
                        }
                    }
                    CurveVariableDrive(
                        targetVariable = target,
                        points = normalizedPoints.toMutableList(),
                        minimum = outputMinimum,
                        maximum = outputMaximum,
                        minimumExpression = json.optString("minimumExpression")
                            .takeIf { normalizedOutput && it.isNotBlank() },
                        maximumExpression = json.optString("maximumExpression")
                            .takeIf { normalizedOutput && it.isNotBlank() },
                        xUnit = json.optString("xUnit"),
                        yUnit = json.optString("yUnit"),
                        advancedMode = json.optBoolean("advancedMode", false)
                    )
                }
                VariableDriveType.RANDOM -> RandomVariableDrive(
                    target,
                    json.optDouble("minimum", 0.0),
                    json.optDouble("maximum", 100.0),
                    json.optLong("seed", 0L)
                )
                VariableDriveType.CYCLE -> {
                    val values = mutableListOf<String>()
                    json.optJSONArray("values")?.let { array ->
                        for (index in 0 until array.length()) values.add(array.optString(index))
                    }
                    CyclicVariableDrive(
                        targetVariable = target,
                        minimum = json.optDouble("minimum", 0.0),
                        maximum = json.optDouble("maximum", 100.0),
                        gearCount = json.optInt("gearCount", values.size.takeIf { it > 0 } ?: 4),
                        index = json.optInt("index", 0),
                        minimumExpression = json.optString("minimumExpression").takeIf { it.isNotBlank() },
                        maximumExpression = json.optString("maximumExpression").takeIf { it.isNotBlank() },
                        legacyValues = values.takeIf { json.has("values") },
                        reverse = json.optBoolean("reverse", true)
                    )
                }
                VariableDriveType.EXPRESSION -> ExpressionVariableDrive(target, json.optString("expression", "\$input"))
                null -> null
            }
        }
    }
}

class CurveVariableDrive(
    override var targetVariable: String,
    val points: MutableList<VariableCurvePoint> = mutableListOf(
        VariableCurvePoint(0.0, 0.0),
        VariableCurvePoint(100.0, 1.0)
    ),
    var minimum: Double = 0.0,
    var maximum: Double = 100.0,
    var minimumExpression: String? = null,
    var maximumExpression: String? = null,
    var xUnit: String = "",
    var yUnit: String = "",
    var advancedMode: Boolean = false
) : VariableDrive(targetVariable) {
    override val type = VariableDriveType.CURVE

    internal override fun evaluate(input: Double, engine: ScriptExpressionEngine): Any? {
        val sorted = points.sortedBy { it.x }
        if (sorted.isEmpty()) return 0.0
        val relativeValue = if (input <= sorted.first().x) {
            sorted.first().y
        } else if (input >= sorted.last().x) {
            sorted.last().y
        } else {
            val upper = sorted.indexOfFirst { it.x >= input }
            val left = sorted[upper - 1]
            val right = sorted[upper]
            if (right.x == left.x) {
                right.y
            } else {
                val fraction = (input - left.x) / (right.x - left.x)
                left.y + (right.y - left.y) * fraction
            }
        }
        val minValue = evaluateDriveRangeValue(minimumExpression, minimum, engine)
        val maxValue = evaluateDriveRangeValue(maximumExpression, maximum, engine)
        val validRange = minValue.isFinite() && maxValue.isFinite() && minValue <= maxValue
        val resolvedMinimum = if (validRange) minValue else minimum
        val resolvedMaximum = if (validRange) maxValue else maximum
        return resolvedMinimum + (resolvedMaximum - resolvedMinimum) * relativeValue
    }

    override fun copyDrive() = CurveVariableDrive(
        targetVariable,
        points.toMutableList(),
        minimum,
        maximum,
        minimumExpression,
        maximumExpression,
        xUnit,
        yUnit,
        advancedMode
    )

    override fun toJson() = JSONObject().apply {
        put("type", type.name)
        put("target", targetVariable)
        put("points", JSONArray().apply {
            points.forEach { put(JSONObject().put("x", it.x).put("y", it.y)) }
        })
        put("minimum", minimum)
        put("maximum", maximum)
        put("normalizedOutput", true)
        put("minimumExpression", minimumExpression.orEmpty())
        put("maximumExpression", maximumExpression.orEmpty())
        put("xUnit", xUnit)
        put("yUnit", yUnit)
        put("advancedMode", advancedMode)
    }
}

internal fun filterCurvePointsToRange(
    points: List<VariableCurvePoint>,
    minimum: Double,
    maximum: Double
): List<VariableCurvePoint> {
    val lowerBound = minOf(minimum, maximum)
    val upperBound = maxOf(minimum, maximum)
    return points.filter { it.x >= lowerBound && it.x <= upperBound }.sortedBy { it.x }
}

private fun evaluateDriveRangeValue(
    expression: String?,
    fallback: Double,
    engine: ScriptExpressionEngine
): Double {
    if (expression.isNullOrBlank()) return fallback
    val value = runCatching { engine.evaluate(expression) }.getOrNull()
    val number = when (value) {
        is Number -> value.toDouble()
        is String -> value.trim().toDoubleOrNull()
        else -> null
    }
    return number?.takeIf { it.isFinite() } ?: fallback
}

class RandomVariableDrive(
    override var targetVariable: String,
    var minimum: Double = 0.0,
    var maximum: Double = 100.0,
    seed: Long = 0L
) : VariableDrive(targetVariable) {
    override val type = VariableDriveType.RANDOM
    var seed: Long = seed
        set(value) {
            field = value
            random = Random(value)
        }
    private var random = Random(seed)

    internal override fun evaluate(input: Double, engine: ScriptExpressionEngine): Any? =
        minimum + random.nextDouble() * (maximum - minimum)

    override fun copyDrive() = RandomVariableDrive(targetVariable, minimum, maximum, seed)

    override fun toJson() = JSONObject().apply {
        put("type", type.name)
        put("target", targetVariable)
        put("minimum", minimum)
        put("maximum", maximum)
        put("seed", seed)
    }
}

class CyclicVariableDrive(
    override var targetVariable: String,
    var minimum: Double = 0.0,
    var maximum: Double = 100.0,
    var gearCount: Int = 4,
    var index: Int = 0,
    var minimumExpression: String? = null,
    var maximumExpression: String? = null,
    var legacyValues: MutableList<String>? = null,
    var reverse: Boolean = true
) : VariableDrive(targetVariable) {
    override val type = VariableDriveType.CYCLE

    constructor(targetVariable: String, values: MutableList<String>, index: Int = 0) :
        this(targetVariable, index = index, legacyValues = values)

    internal override fun evaluate(input: Double, engine: ScriptExpressionEngine): Any? {
        val oldValues = legacyValues
        if (!oldValues.isNullOrEmpty()) {
            val count = oldValues.size
            val cycleLength = if (reverse && count > 1) (count - 1) * 2 else count
            val currentIndex = index.mod(cycleLength)
            index = (index + 1).mod(cycleLength)
            val valueIndex = if (reverse && currentIndex >= count) cycleLength - currentIndex else currentIndex
            return engine.evaluate(oldValues[valueIndex])
        }
        val count = gearCount.coerceAtLeast(1)
        val cycleLength = if (reverse && count > 1) (count - 1) * 2 else count
        val currentIndex = index.mod(cycleLength)
        index = (index + 1).mod(cycleLength)
        val valueIndex = if (reverse && currentIndex >= count) cycleLength - currentIndex else currentIndex
        val minValue = evaluateDriveRangeValue(minimumExpression, minimum, engine)
        val maxValue = evaluateDriveRangeValue(maximumExpression, maximum, engine)
        val validRange = minValue.isFinite() && maxValue.isFinite() && minValue <= maxValue
        val resolvedMinimum = if (validRange) minValue else minimum
        val resolvedMaximum = if (validRange) maxValue else maximum
        if (count == 1) return resolvedMinimum
        return resolvedMinimum +
            (resolvedMaximum - resolvedMinimum) * valueIndex.toDouble() / (count - 1).toDouble()
    }

    override fun copyDrive() = CyclicVariableDrive(
        targetVariable,
        minimum,
        maximum,
        gearCount,
        index,
        minimumExpression,
        maximumExpression,
        legacyValues?.toMutableList(),
        reverse
    )

    override fun toJson() = JSONObject().apply {
        put("type", type.name)
        put("target", targetVariable)
        put("minimum", minimum)
        put("maximum", maximum)
        put("gearCount", gearCount)
        put("index", index)
        put("minimumExpression", minimumExpression.orEmpty())
        put("maximumExpression", maximumExpression.orEmpty())
        put("reverse", reverse)
        legacyValues?.let { put("values", JSONArray(it)) }
    }
}

class ExpressionVariableDrive(
    override var targetVariable: String,
    var expression: String = "\$input"
) : VariableDrive(targetVariable) {
    override val type = VariableDriveType.EXPRESSION

    internal override fun evaluate(input: Double, engine: ScriptExpressionEngine): Any? {
        val assignment = Regex("^\\s*\\$" + Regex.escape(targetVariable) + "\\s*=\\s*")
        return engine.evaluate(assignment.replaceFirst(expression.trim(), ""))
    }

    override fun copyDrive() = ExpressionVariableDrive(targetVariable, expression)

    override fun toJson() = JSONObject().apply {
        put("type", type.name)
        put("target", targetVariable)
        put("expression", expression)
    }
}

class VariableControllerBlockController(
    name: String = "Variable controller",
    var inputValue: Double = 0.0,
    var inputMinimum: Double = 0.0,
    var inputMaximum: Double = 100.0,
    val drives: MutableList<VariableDrive> = mutableListOf(),
    var inputAdvancedMode: Boolean = false,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : BlockController(name, view, parent, id), SignalSliderController {
    override val hasAdvancedSettings = true
    override var advancedModeEnabled: Boolean
        get() = inputAdvancedMode
        set(value) { inputAdvancedMode = value }

    override val signalValue: Double get() = inputValue
    override fun hasSignalSlider() = drives.any { it is CurveVariableDrive || it is ExpressionVariableDrive }
    override fun getSignal(): com.github.autodiag2.elm327emu.SimSignal? = null
    override fun getSignalMin() = inputMinimum
    override fun getSignalMax() = inputMaximum
    override fun getSignalStep() = 1.0
    override fun getSignalUnit(): String? = null
    override fun getSignalDisplayName(context: Context) = name

    override fun updateSignalValue(value: Double) {
        inputValue = value.coerceIn(minOf(inputMinimum, inputMaximum), maxOf(inputMinimum, inputMaximum))
    }

    internal fun evaluateDrives(
        engine: ScriptExpressionEngine,
        advanceDiscreteDrives: Boolean = true
    ) {
        engine.setVariable("input", inputValue)
        drives.forEach { drive ->
            if (drive is CurveVariableDrive) {
                val lowerBound = minOf(inputMinimum, inputMaximum)
                val upperBound = maxOf(inputMinimum, inputMaximum)
                drive.points.retainAll { it.x >= lowerBound && it.x <= upperBound }
            }
            val isDiscrete = drive is RandomVariableDrive || drive is CyclicVariableDrive
            if ((!isDiscrete || advanceDiscreteDrives) &&
                !ScriptExpressionEngine.isManagedSpecialVariable(drive.targetVariable)
            ) {
                engine.setVariable(drive.targetVariable, drive.evaluate(inputValue, engine))
            }
        }
    }
}

internal object VariableControllerBlockBehavior : BlockControllerBehavior {
    override val typeName = "variable_controller"

    override fun toJsonContent(block: BlockController) = (block as VariableControllerBlockController).let { controller ->
        JSONObject().apply {
            put("name", controller.name)
            put("inputValue", controller.inputValue)
            put("inputMinimum", controller.inputMinimum)
            put("inputMaximum", controller.inputMaximum)
            put("inputAdvancedMode", controller.inputAdvancedMode)
            put("drives", JSONArray().apply { controller.drives.forEach { put(it.toJson()) } })
        }
    }

    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val drives = mutableListOf<VariableDrive>()
        content.optJSONArray("drives")?.let { array ->
            for (index in 0 until array.length()) {
                VariableDrive.fromJson(array.optJSONObject(index) ?: continue)?.let(drives::add)
            }
        }
        return VariableControllerBlockController(
            name = content.optString("name", "Variable controller"),
            inputValue = content.optDouble("inputValue", 0.0),
            inputMinimum = content.optDouble("inputMinimum", 0.0),
            inputMaximum = content.optDouble("inputMaximum", 100.0),
            drives = drives,
            inputAdvancedMode = content.optBoolean("inputAdvancedMode", false),
            id = id
        )
    }

    override fun edit(block: BlockController) {
        val controller = block as VariableControllerBlockController
        val context = controller.view?.context ?: return
        val working = controller.drives.map { it.copyDrive() }.toMutableList()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20)
        }
        val nameInput = controller.addNameConfigurationEditor(layout)

        fun addField(
            label: Int,
            value: String,
            hint: String? = null
        ): Pair<TextView, EditText> {
            val caption = TextView(context).apply { setText(label) }
            val input = EditText(context).apply {
                setSingleLine(true)
                setText(value)
                this.hint = hint
            }
            layout.addView(caption)
            layout.addView(input)
            return caption to input
        }

        val (minimumLabel, minimumInput) = addField(
            R.string.sim_custom_serial_script_variable_controller_input_minimum,
            controller.configurationInput("input.min", controller.inputMinimum),
            context.getString(R.string.sim_custom_serial_script_variable_controller_input_hint)
        )
        val (maximumLabel, maximumInput) = addField(
            R.string.sim_custom_serial_script_variable_controller_input_maximum,
            controller.configurationInput("input.max", controller.inputMaximum),
            context.getString(R.string.sim_custom_serial_script_variable_controller_input_hint)
        )
        val (valueLabel, valueInput) = addField(
            R.string.sim_custom_serial_script_variable_controller_input_value,
            controller.configurationInput("input.value", controller.inputValue),
            context.getString(R.string.sim_custom_serial_script_variable_controller_input_hint)
        )
        controller.advancedModeEnabled = controller.advancedModeEnabled ||
            listOf("input.min", "input.max", "input.value").any {
                controller.configurationExpressions.containsKey(it)
            }

        val inputSliderValue = TextView(context)
        val inputSlider = SeekBar(context).apply {
            max = 1000
        }
        layout.addView(inputSliderValue)
        layout.addView(inputSlider)

        val sliderMinimum = controller.inputMinimum
        val sliderMaximum = controller.inputMaximum
        val sliderRange = sliderMaximum - sliderMinimum
        var sliderValue = controller.inputValue.coerceIn(
            minOf(sliderMinimum, sliderMaximum),
            maxOf(sliderMinimum, sliderMaximum)
        )

        fun valueForProgress(progress: Int): Double =
            if (sliderRange == 0.0) sliderMinimum
            else sliderMinimum + sliderRange * progress.toDouble() / inputSlider.max

        fun progressForValue(value: Double): Int =
            if (sliderRange == 0.0) 0
            else (((value - sliderMinimum) / sliderRange) * inputSlider.max)
                .roundToInt()
                .coerceIn(0, inputSlider.max)

        fun updateSliderValueLabel() {
            inputSliderValue.text = context.getString(
                R.string.sim_custom_serial_script_variable_controller_input_value_slider,
                sliderValue
            )
        }

        inputSlider.progress = progressForValue(sliderValue)
        updateSliderValueLabel()

        layout.addAdvancedModeToggle(
            controller,
            listOf(minimumLabel, minimumInput, maximumLabel, maximumInput, valueLabel, valueInput),
            listOf(inputSliderValue, inputSlider)
        )
        val cards = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        layout.addView(cards)
        val previewTextViews = mutableListOf<Pair<String, TextView>>()

        fun updateCardPreviews() {
            val previews = controller.view?.parentView?.model
                ?.previewVariableDrives(sliderValue, working)
                .orEmpty()
            previewTextViews.forEach { (target, textView) ->
                val preview = previews[target]
                textView.text = if (preview?.value != null) {
                    listOfNotNull(
                        preview.value,
                        preview.unit?.takeIf { it.isNotBlank() }
                    ).joinToString(" ")
                } else {
                    context.getString(
                        R.string.sim_custom_serial_script_variable_controller_preview_example,
                        preview?.example ?: "—"
                    ) + preview?.unit?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                }
            }
        }

        inputSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                sliderValue = valueForProgress(progress)
                updateSliderValueLabel()
                updateCardPreviews()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        val addButton = Button(context).apply {
            setText(R.string.sim_custom_serial_script_variable_controller_add_drive)
        }
        layout.addView(addButton)

        lateinit var refreshCards: () -> Unit

        fun openDriveEditor(existingIndex: Int?) {
            val current = existingIndex?.let { working.getOrNull(it)?.copyDrive() }
                ?: CurveVariableDrive(
                    targetVariable = "",
                    points = mutableListOf(
                        VariableCurvePoint(controller.inputMinimum, 0.0),
                        VariableCurvePoint(controller.inputMaximum, 1.0)
                    )
                )
            val detail = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20)
            }
            detail.addView(TextView(context).apply {
                setText(R.string.sim_custom_serial_script_variable_controller_target)
            })
            val target = EditText(context).apply {
                setSingleLine(true)
                setText(current.targetVariable)
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_target_hint)
            }
            detail.addView(target)
            detail.addView(TextView(context).apply {
                setText(R.string.sim_custom_serial_script_variable_controller_drive_type)
            })
            val spinner = Spinner(context).apply {
                adapter = ArrayAdapter(
                    context,
                    android.R.layout.simple_spinner_item,
                    listOf(
                        context.getString(R.string.sim_custom_serial_script_variable_controller_curve),
                        context.getString(R.string.sim_custom_serial_script_variable_controller_random),
                        context.getString(R.string.sim_custom_serial_script_variable_controller_cycle),
                        context.getString(R.string.sim_custom_serial_script_variable_controller_expression)
                    )
                ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                setSelection(current.type.ordinal)
            }
            detail.addView(spinner)
            val advancedMode = Switch(context).apply {
                setText(R.string.sim_custom_serial_script_advanced)
            }
            detail.addView(advancedMode)

            fun field(
                label: Int,
                value: String,
                multiline: Boolean = false,
                parent: LinearLayout = detail,
                hint: String? = null
            ): Pair<TextView, EditText> {
                val caption = TextView(context).apply { setText(label) }
                val input = EditText(context).apply {
                    setText(value)
                    this.hint = hint
                    if (multiline) {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        minLines = 3
                    } else {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        setSingleLine(true)
                    }
                }
                parent.addView(caption)
                parent.addView(input)
                return caption to input
            }

            fun parsePoints(value: String): List<VariableCurvePoint> {
                return value.split(',', ';', '\n')
                    .mapNotNull { item ->
                        val pair = item.trim().split(':', limit = 2)
                        if (pair.size != 2) {
                            null
                        } else {
                            val x = pair[0].trim().toDoubleOrNull()
                            val y = pair[1].trim().toDoubleOrNull()
                            if (x == null || y == null || !x.isFinite() || !y.isFinite()) {
                                null
                            } else {
                                VariableCurvePoint(x, y)
                            }
                        }
                    }
                    .sortedBy { it.x }
            }

            fun hasOnlyCompletePoints(value: String): Boolean =
                value.split(',', ';', '\n').all { item ->
                    val trimmed = item.trim()
                    if (trimmed.isEmpty()) {
                        true
                    } else {
                        val pair = trimmed.split(':', limit = 2)
                        if (pair.size != 2) {
                            false
                        } else {
                            val x = pair[0].trim().toDoubleOrNull()
                            val y = pair[1].trim().toDoubleOrNull()
                            x != null && y != null && x.isFinite() && y.isFinite()
                        }
                    }
                }

            val curveDrive = current as? CurveVariableDrive
            val curveText = curveDrive?.points?.joinToString(", ") {
                it.x.toString() + ":" + it.y.toString()
            } ?: "${controller.inputMinimum}:0, ${controller.inputMaximum}:1"
            val defaultControllerNames = setOf(
                context.getString(R.string.sim_custom_serial_script_block_name_variable_controller),
                "Variable controller"
            )

            fun controllerInputAxisName(): String =
                controller.name.trim().takeIf {
                    it.isNotBlank() && it !in defaultControllerNames
                } ?: context.getString(
                    R.string.sim_custom_serial_script_variable_controller_input_axis_label
                )

            fun targetVariableAxisName(): String =
                target.text.toString().trim().ifBlank {
                    context.getString(
                        R.string.sim_custom_serial_script_variable_controller_target_axis_label
                    )
                }

            val curveAdvancedFields = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            val (curveLabel, curveInput) = field(
                R.string.sim_custom_serial_script_variable_controller_curve_points,
                curveText,
                true,
                curveAdvancedFields,
                context.getString(R.string.sim_custom_serial_script_variable_controller_curve_points_hint)
            )
            val (xUnitLabel, xUnit) = field(
                R.string.sim_custom_serial_script_variable_controller_x_axis_unit,
                curveDrive?.xUnit.orEmpty(),
                parent = curveAdvancedFields,
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_axis_unit_expression_hint)
            )
            val (yUnitLabel, yUnit) = field(
                R.string.sim_custom_serial_script_variable_controller_y_axis_unit,
                curveDrive?.yUnit.orEmpty(),
                parent = curveAdvancedFields,
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_axis_unit_expression_hint)
            )
            val (curveMinimumLabel, curveMinimum) = field(
                R.string.sim_custom_serial_script_variable_controller_y_minimum,
                curveDrive?.minimumExpression ?: curveDrive?.minimum?.toString() ?: "0",
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_range_expression_hint)
            )
            val (curveMaximumLabel, curveMaximum) = field(
                R.string.sim_custom_serial_script_variable_controller_y_maximum,
                curveDrive?.maximumExpression ?: curveDrive?.maximum?.toString() ?: "100",
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_range_expression_hint)
            )
            val curveGraph = VariableCurveGraphView(context)
            detail.addView(
                curveGraph,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    (180 * context.resources.displayMetrics.density).toInt()
                )
            )
            val (pointEntryLabel, pointEntry) = field(
                R.string.sim_custom_serial_script_variable_controller_add_point_entry,
                "",
                parent = curveAdvancedFields,
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_add_point_hint)
            )
            val addPointButton = Button(context).apply {
                setText(R.string.sim_custom_serial_script_variable_controller_add_point)
            }
            curveAdvancedFields.addView(addPointButton)
            var updatingCurveInput = false

            fun setCurveInputPoints(points: List<VariableCurvePoint>) {
                val value = points.joinToString(", ") { "${it.x}:${it.y}" }
                if (curveInput.text.toString() != value) {
                    updatingCurveInput = true
                    try {
                        curveInput.setText(value)
                    } finally {
                        updatingCurveInput = false
                    }
                }
            }

            fun evaluateNumericExpression(expression: String): Double? =
                controller.view?.parentView?.model?.evaluateNumericExpression(expression)

            fun evaluateDisplayExpression(expression: String): String {
                if (expression.isBlank()) return ""
                return controller.view?.parentView?.model
                    ?.evaluateDisplayExpression(expression)
                    ?.takeIf { it.isNotBlank() }
                    ?: expression
            }

            fun currentControllerInputRange(): Pair<Double, Double> {
                val minimum = minimumInput.text.toString().trim().let { raw ->
                    raw.toDoubleOrNull()?.takeIf { it.isFinite() }
                        ?: evaluateNumericExpression(raw)
                        ?: controller.inputMinimum
                }
                val maximum = maximumInput.text.toString().trim().let { raw ->
                    raw.toDoubleOrNull()?.takeIf { it.isFinite() }
                        ?: evaluateNumericExpression(raw)
                        ?: controller.inputMaximum
                }
                return minOf(minimum, maximum) to maxOf(minimum, maximum)
            }

            fun refreshCurveGraph() {
                val (xMinimum, xMaximum) = currentControllerInputRange()
                val rawPoints = curveInput.text.toString()
                val parsedPoints = parsePoints(rawPoints)
                val validPoints = filterCurvePointsToRange(parsedPoints, xMinimum, xMaximum)
                if (hasOnlyCompletePoints(rawPoints) && validPoints.size != parsedPoints.size) {
                    setCurveInputPoints(validPoints)
                }
                val yMinimum = curveMinimum.text.toString().trim().let { raw ->
                    raw.toDoubleOrNull()?.takeIf { it.isFinite() }
                        ?: evaluateNumericExpression(raw)
                        ?: curveDrive?.minimum
                        ?: 0.0
                }
                val yMaximum = curveMaximum.text.toString().trim().let { raw ->
                    raw.toDoubleOrNull()?.takeIf { it.isFinite() }
                        ?: evaluateNumericExpression(raw)
                        ?: curveDrive?.maximum
                        ?: 100.0
                }
                curveGraph.updateCurve(
                    validPoints,
                    evaluateDisplayExpression(xUnit.text.toString()),
                    evaluateDisplayExpression(yUnit.text.toString()),
                    xMinimum,
                    xMaximum,
                    yMinimum,
                    yMaximum,
                    controllerInputAxisName(),
                    targetVariableAxisName()
                )
            }

            curveGraph.onPointsChanged = { points ->
                setCurveInputPoints(points)
                refreshCurveGraph()
            }
            curveInput.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!updatingCurveInput) refreshCurveGraph()
                }
                override fun afterTextChanged(value: Editable?) {}
            })
            xUnit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    refreshCurveGraph()
                }
                override fun afterTextChanged(value: Editable?) {}
            })
            yUnit.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    refreshCurveGraph()
                }
                override fun afterTextChanged(value: Editable?) {}
            })
            curveMinimum.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    refreshCurveGraph()
                }
                override fun afterTextChanged(value: Editable?) {}
            })
            curveMaximum.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    refreshCurveGraph()
                }
                override fun afterTextChanged(value: Editable?) {}
            })
            refreshCurveGraph()
            addPointButton.setOnClickListener {
                val pair = pointEntry.text.toString().trim().split(':', limit = 2)
                val x = pair.getOrNull(0)?.trim()?.toDoubleOrNull()
                val y = pair.getOrNull(1)?.trim()?.toDoubleOrNull()
                if (pair.size != 2 || x == null || y == null || !x.isFinite() || !y.isFinite()) {
                    pointEntry.error = context.getString(
                        R.string.sim_custom_serial_script_variable_controller_invalid_point_named,
                        controllerInputAxisName(),
                        targetVariableAxisName()
                    )
                    return@setOnClickListener
                }
                val (xMinimum, xMaximum) = currentControllerInputRange()
                if (x < xMinimum || x > xMaximum) {
                    pointEntry.error = context.getString(
                        R.string.sim_custom_serial_script_variable_controller_point_outside_input_range,
                        xMinimum,
                        xMaximum
                    )
                    return@setOnClickListener
                }
                if (y < 0.0 || y > 1.0) {
                    pointEntry.error = context.getString(
                        R.string.sim_custom_serial_script_variable_controller_invalid_output_factor
                    )
                    return@setOnClickListener
                }
                val points = filterCurvePointsToRange(
                    parsePoints(curveInput.text.toString()),
                    xMinimum,
                    xMaximum
                ).toMutableList()
                points.add(VariableCurvePoint(x, y))
                setCurveInputPoints(points.sortedBy { it.x })
                refreshCurveGraph()
                pointEntry.setText("")
            }

            val random = current as? RandomVariableDrive
            val (randomMinLabel, randomMin) = field(
                R.string.sim_custom_serial_script_variable_controller_random_minimum,
                random?.minimum?.toString() ?: "0",
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_random_minimum_hint)
            )
            val (randomMaxLabel, randomMax) = field(
                R.string.sim_custom_serial_script_variable_controller_random_maximum,
                random?.maximum?.toString() ?: "100",
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_random_maximum_hint)
            )
            val (seedLabel, seed) = field(
                R.string.sim_custom_serial_script_variable_controller_random_seed,
                random?.seed?.toString() ?: "0",
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_random_seed_hint)
            )

            val cycle = current as? CyclicVariableDrive
            val (cycleMinimumLabel, cycleMinimum) = field(
                R.string.sim_custom_serial_script_variable_controller_y_minimum,
                cycle?.minimumExpression ?: cycle?.minimum?.toString() ?: "0",
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_range_expression_hint)
            )
            val (cycleMaximumLabel, cycleMaximum) = field(
                R.string.sim_custom_serial_script_variable_controller_y_maximum,
                cycle?.maximumExpression ?: cycle?.maximum?.toString() ?: "100",
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_range_expression_hint)
            )
            val (cycleGearsLabel, cycleGears) = field(
                R.string.sim_custom_serial_script_variable_controller_cycle_gears,
                (cycle?.legacyValues?.size ?: cycle?.gearCount ?: 4).toString(),
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_cycle_gears_hint)
            )
            val reverseCycle = CheckBox(context).apply {
                setText(R.string.sim_custom_serial_script_variable_controller_reverse_cycle)
                isChecked = cycle?.reverse ?: true
            }
            detail.addView(reverseCycle)
            val (expressionLabel, expression) = field(
                R.string.sim_custom_serial_script_variable_controller_expression,
                (current as? ExpressionVariableDrive)?.expression ?: "\$input",
                true,
                hint = context.getString(R.string.sim_custom_serial_script_variable_controller_expression_hint)
            )
            detail.addView(curveAdvancedFields)

            fun refreshCurveLabels() {
                val inputName = controllerInputAxisName()
                val outputName = targetVariableAxisName()
                curveLabel.text = context.getString(
                    R.string.sim_custom_serial_script_variable_controller_curve_points_named,
                    inputName,
                    outputName
                )
                pointEntryLabel.text = context.getString(
                    R.string.sim_custom_serial_script_variable_controller_add_point_entry_named,
                    inputName,
                    outputName
                )
                xUnitLabel.text = context.getString(
                    R.string.sim_custom_serial_script_variable_controller_axis_unit_named,
                    inputName
                )
                yUnitLabel.text = context.getString(
                    R.string.sim_custom_serial_script_variable_controller_axis_unit_named,
                    outputName
                )
                curveMinimumLabel.text = context.getString(
                    R.string.sim_custom_serial_script_variable_controller_axis_minimum_named,
                    outputName
                )
                curveMaximumLabel.text = context.getString(
                    R.string.sim_custom_serial_script_variable_controller_axis_maximum_named,
                    outputName
                )
                cycleMinimumLabel.text = curveMinimumLabel.text
                cycleMaximumLabel.text = curveMaximumLabel.text
            }

            target.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(value: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(value: CharSequence?, start: Int, before: Int, count: Int) {
                    refreshCurveLabels()
                    refreshCurveGraph()
                }
                override fun afterTextChanged(value: Editable?) {}
            })
            refreshCurveLabels()
            refreshCurveGraph()

            advancedMode.isChecked = when (current) {
                is CurveVariableDrive -> current.advancedMode
                is RandomVariableDrive -> current.seed != 0L
                is CyclicVariableDrive -> !current.reverse
                else -> false
            }

            fun updateFields(type: Int) {
                val curveVisibility = if (type == 0) View.VISIBLE else View.GONE
                val randomVisibility = if (type == 1) View.VISIBLE else View.GONE
                val cycleVisibility = if (type == 2) View.VISIBLE else View.GONE
                val expressionVisibility = if (type == 3) View.VISIBLE else View.GONE
                val advancedVisibility = if (advancedMode.isChecked) View.VISIBLE else View.GONE
                advancedMode.visibility = if (
                    curveVisibility == View.VISIBLE ||
                    randomVisibility == View.VISIBLE ||
                    cycleVisibility == View.VISIBLE
                ) View.VISIBLE else View.GONE
                curveAdvancedFields.visibility = if (
                    curveVisibility == View.VISIBLE && advancedMode.isChecked
                ) View.VISIBLE else View.GONE
                curveMinimumLabel.visibility = curveVisibility
                curveMinimum.visibility = curveVisibility
                curveMaximumLabel.visibility = curveVisibility
                curveMaximum.visibility = curveVisibility
                curveGraph.visibility = curveVisibility
                randomMinLabel.visibility = randomVisibility
                randomMin.visibility = randomVisibility
                randomMaxLabel.visibility = randomVisibility
                randomMax.visibility = randomVisibility
                seedLabel.visibility = if (randomVisibility == View.VISIBLE) advancedVisibility else View.GONE
                seed.visibility = if (randomVisibility == View.VISIBLE) advancedVisibility else View.GONE
                reverseCycle.visibility = if (cycleVisibility == View.VISIBLE) advancedVisibility else View.GONE
                cycleMinimumLabel.visibility = cycleVisibility
                cycleMinimum.visibility = cycleVisibility
                cycleMaximumLabel.visibility = cycleVisibility
                cycleMaximum.visibility = cycleVisibility
                cycleGearsLabel.visibility = cycleVisibility
                cycleGears.visibility = cycleVisibility
                expressionLabel.visibility = expressionVisibility
                expression.visibility = expressionVisibility
            }

            advancedMode.setOnCheckedChangeListener { _, _ ->
                updateFields(spinner.selectedItemPosition)
            }
            spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                    updateFields(position)
                }
            }
            updateFields(current.type.ordinal)

            fun parseRange(input: EditText, fallback: Double): Pair<Double, String?>? {
                val raw = input.text.toString().trim()
                val numeric = raw.toDoubleOrNull()
                if (numeric != null && numeric.isFinite()) return numeric to null
                val evaluated = evaluateNumericExpression(raw)
                if (evaluated != null) return evaluated to raw
                if (hasConfigurationVariableReference(raw)) return fallback to raw
                input.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_y_range)
                return null
            }

            val actionRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.END
                setPadding(0, 12, 0, 0)
            }
            val okButton = Button(context).apply {
                setText(android.R.string.ok)
            }
            val cancelButton = Button(context).apply {
                setText(android.R.string.cancel)
            }
            val removeButton = Button(context).apply {
                setText(R.string.sim_custom_serial_script_variable_controller_remove)
                visibility = if (existingIndex != null) View.VISIBLE else View.GONE
            }
            actionRow.addView(okButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            actionRow.addView(cancelButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            actionRow.addView(removeButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            detail.addView(actionRow)

            val editor = AlertDialog.Builder(context)
                .setTitle(R.string.sim_custom_serial_script_variable_controller_drive_title)
                .setView(ScrollView(context).apply { addView(detail) })
                .create()
            editor.setOnShowListener {
                okButton.setOnClickListener {
                    val variable = target.text.toString().trim()
                    if (!variable.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) || ScriptExpressionEngine.isManagedSpecialVariable(variable)) {
                        target.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_target)
                        return@setOnClickListener
                    }
                    if (working.withIndex().any {
                        it.index != existingIndex && it.value.targetVariable == variable
                    }) {
                        target.error = context.getString(R.string.sim_custom_serial_script_variable_controller_duplicate_target)
                        return@setOnClickListener
                    }
                    val drive = when (spinner.selectedItemPosition) {
                        0 -> {
                            val rawPoints = curveInput.text.toString()
                            if (!hasOnlyCompletePoints(rawPoints)) {
                                curveInput.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_curve)
                                return@setOnClickListener
                            }
                            val (xMinimum, xMaximum) = currentControllerInputRange()
                            val points = filterCurvePointsToRange(
                                parsePoints(rawPoints),
                                xMinimum,
                                xMaximum
                            )
                            if (points.size < 2 || points.zipWithNext().any { it.first.x == it.second.x }) {
                                curveInput.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_curve)
                                return@setOnClickListener
                            }
                            if (points.any { it.y < 0.0 || it.y > 1.0 }) {
                                curveInput.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_output_factor)
                                return@setOnClickListener
                            }
                            val minimum = parseRange(curveMinimum, curveDrive?.minimum ?: 0.0)
                            if (minimum == null) return@setOnClickListener
                            val maximum = parseRange(curveMaximum, curveDrive?.maximum ?: 100.0)
                            if (maximum == null) return@setOnClickListener
                            if (minimum.first > maximum.first) {
                                curveMaximum.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_y_range)
                                return@setOnClickListener
                            }
                            CurveVariableDrive(
                                targetVariable = variable,
                                points = points.toMutableList(),
                                minimum = minimum.first,
                                maximum = maximum.first,
                                minimumExpression = minimum.second,
                                maximumExpression = maximum.second,
                                xUnit = xUnit.text.toString().trim(),
                                yUnit = yUnit.text.toString().trim(),
                                advancedMode = advancedMode.isChecked
                            )
                        }
                        1 -> {
                            val minimum = randomMin.text.toString().trim().toDoubleOrNull()
                            val maximum = randomMax.text.toString().trim().toDoubleOrNull()
                            val randomSeed = seed.text.toString().trim().toLongOrNull()
                            if (minimum == null || maximum == null || randomSeed == null ||
                                !minimum.isFinite() || !maximum.isFinite() || minimum > maximum
                            ) {
                                randomMax.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_random_range)
                                return@setOnClickListener
                            }
                            RandomVariableDrive(variable, minimum, maximum, randomSeed)
                        }
                        2 -> {
                            val minimum = parseRange(cycleMinimum, cycle?.minimum ?: 0.0)
                            if (minimum == null) return@setOnClickListener
                            val maximum = parseRange(cycleMaximum, cycle?.maximum ?: 100.0)
                            if (maximum == null) return@setOnClickListener
                            val gears = cycleGears.text.toString().trim().toIntOrNull()
                            if (minimum.first > maximum.first || gears == null || gears < 1) {
                                cycleGears.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_cycle_gears)
                                return@setOnClickListener
                            }
                            CyclicVariableDrive(
                                targetVariable = variable,
                                minimum = minimum.first,
                                maximum = maximum.first,
                                gearCount = gears,
                                minimumExpression = minimum.second,
                                maximumExpression = maximum.second,
                                reverse = reverseCycle.isChecked
                            )
                        }
                        else -> {
                            val formula = expression.text.toString().trim()
                            if (formula.isEmpty()) {
                                expression.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_expression)
                                return@setOnClickListener
                            }
                            ExpressionVariableDrive(variable, formula)
                        }
                    }
                    if (existingIndex == null) working.add(drive) else working[existingIndex] = drive
                    refreshCards()
                    editor.dismiss()
                }
                cancelButton.setOnClickListener {
                    editor.dismiss()
                }
                removeButton.setOnClickListener {
                    val index = existingIndex ?: return@setOnClickListener
                    if (index in working.indices) {
                        working.removeAt(index)
                        refreshCards()
                    }
                    editor.dismiss()
                }
            }
            editor.show()
        }

        refreshCards = {
            cards.removeAllViews()
            previewTextViews.clear()
            working.forEachIndexed { index, drive ->
                val row = android.view.LayoutInflater.from(context)
                    .inflate(R.layout.sim_item, cards, false)
                val card = row.findViewById<CardView>(R.id.ecu_row_cardview)
                val content = card.getChildAt(0) as LinearLayout
                val title = row.findViewById<TextView>(R.id.ecu_title)
                val preview = row.findViewById<TextView>(R.id.ecu_open)
                val titleColumn = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
                content.removeView(title)
                titleColumn.addView(title, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                titleColumn.addView(TextView(context).apply {
                    setText(when (drive.type) {
                        VariableDriveType.CURVE -> R.string.sim_custom_serial_script_variable_controller_curve
                        VariableDriveType.RANDOM -> R.string.sim_custom_serial_script_variable_controller_random
                        VariableDriveType.CYCLE -> R.string.sim_custom_serial_script_variable_controller_cycle
                        VariableDriveType.EXPRESSION -> R.string.sim_custom_serial_script_variable_controller_expression
                    })
                    textSize = 12f
                    val value = TypedValue()
                    context.theme.resolveAttribute(android.R.attr.textColorSecondary, value, true)
                    setTextColor(value.data)
                })
                content.addView(
                    titleColumn,
                    0,
                    LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                )
                title.text = drive.targetVariable.ifBlank {
                    context.getString(R.string.sim_custom_serial_script_variable_controller_unnamed_target)
                }
                preview.apply {
                    text = ""
                    gravity = android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
                    maxWidth = (120 * context.resources.displayMetrics.density).toInt()
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(
                        (8 * context.resources.displayMetrics.density).toInt(),
                        0,
                        0,
                        0
                    )
                }
                card.setOnClickListener { openDriveEditor(index) }
                cards.addView(row)
                previewTextViews.add(drive.targetVariable to preview)
            }
            updateCardPreviews()
        }
        refreshCards()
        addButton.setOnClickListener { openDriveEditor(null) }

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_variable_controller)
            .setView(ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (controller.advancedModeEnabled) {
                    val minValue = minimumInput.text.toString().trim().toDoubleOrNull()
                    val maxValue = maximumInput.text.toString().trim().toDoubleOrNull()
                    val minExpression = minimumInput.text.toString()
                    val maxExpression = maximumInput.text.toString()
                    if ((minValue == null && !hasConfigurationVariableReference(minExpression)) ||
                        (maxValue == null && !hasConfigurationVariableReference(maxExpression))
                    ) {
                        minimumInput.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_input_range)
                        return@setOnClickListener
                    }
                    val resolvedMin = minValue ?: controller.inputMinimum
                    val resolvedMax = maxValue ?: controller.inputMaximum
                    if (!resolvedMin.isFinite() || !resolvedMax.isFinite() || resolvedMin > resolvedMax) {
                        maximumInput.error = context.getString(R.string.sim_custom_serial_script_variable_controller_invalid_input_range)
                        return@setOnClickListener
                    }
                    controller.setConfigurationExpression("input.min", minExpression, ConfigurationExpressionType.DOUBLE, controller.inputMinimum)
                    controller.setConfigurationExpression("input.max", maxExpression, ConfigurationExpressionType.DOUBLE, controller.inputMaximum)
                    controller.setConfigurationExpression("input.value", valueInput.text.toString(), ConfigurationExpressionType.DOUBLE, controller.inputValue)
                    if (minValue != null) controller.inputMinimum = minValue
                    if (maxValue != null) controller.inputMaximum = maxValue
                    if (!hasConfigurationVariableReference(valueInput.text.toString())) {
                        valueInput.text.toString().trim().toDoubleOrNull()?.takeIf { it.isFinite() }?.let(controller::updateSignalValue)
                    }
                } else {
                    controller.configurationExpressions.remove("input.min")
                    controller.configurationExpressions.remove("input.max")
                    controller.configurationExpressions.remove("input.value")
                    controller.updateSignalValue(sliderValue)
                }
                controller.inputAdvancedMode = controller.advancedModeEnabled
                controller.saveNameConfiguration(nameInput)
                controller.drives.clear()
                controller.drives.addAll(working)
                controller.onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }
}

private class VariableCurveGraphView(context: Context) : View(context) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY
        strokeWidth = 1f
        style = Paint.Style.STROKE
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.DKGRAY
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    }
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sol_blue)
        strokeWidth = 3f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sol_blue)
        style = Paint.Style.FILL
    }
    private var points = emptyList<VariableCurvePoint>()
    private var xUnit = ""
    private var yUnit = ""
    private var xAxisLabel = context.getString(R.string.sim_custom_serial_script_variable_controller_input_axis_label)
    private var yAxisLabel = context.getString(R.string.sim_custom_serial_script_variable_controller_target_axis_label)
    private var xMinimum = 0.0
    private var xMaximum = 100.0
    private var yMinimum = 0.0
    private var yMaximum = 100.0
    private var selectedPointIndex = -1
    private var gestureActive = false
    private var gestureXMinimum = 0.0
    private var gestureXMaximum = 100.0
    private var gestureYMinimum = 0.0
    private var gestureYMaximum = 1.0
    var onPointsChanged: ((List<VariableCurvePoint>) -> Unit)? = null

    private data class PlotBounds(
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float
    )

    fun updateCurve(
        points: List<VariableCurvePoint>,
        xUnit: String = this.xUnit,
        yUnit: String = this.yUnit,
        xMinimum: Double = this.xMinimum,
        xMaximum: Double = this.xMaximum,
        yMinimum: Double = this.yMinimum,
        yMaximum: Double = this.yMaximum,
        xAxisLabel: String = this.xAxisLabel,
        yAxisLabel: String = this.yAxisLabel
    ) {
        this.xMinimum = minOf(xMinimum, xMaximum)
        this.xMaximum = maxOf(xMinimum, xMaximum)
        this.points = filterCurvePointsToRange(points, this.xMinimum, this.xMaximum)
        this.xUnit = xUnit.trim()
        this.yUnit = yUnit.trim()
        this.yMinimum = yMinimum
        this.yMaximum = yMaximum
        this.xAxisLabel = xAxisLabel
        this.yAxisLabel = yAxisLabel
        selectedPointIndex = selectedPointIndex.coerceIn(-1, this.points.lastIndex)
        invalidate()
    }

    private fun plotBounds(): PlotBounds {
        val density = resources.displayMetrics.density
        return PlotBounds(
            left = 54f * density,
            right = width - 16f * density,
            top = 24f * density,
            bottom = height - 46f * density
        )
    }

    private fun xRange(): Pair<Double, Double> {
        val minimum = minOf(xMinimum, xMaximum)
        val maximum = maxOf(xMinimum, xMaximum)
        return if (maximum <= minimum) {
            (minimum - 0.5) to (maximum + 0.5)
        } else {
            minimum to maximum
        }
    }

    private fun yRange(): Pair<Double, Double> = 0.0 to 1.0

    private fun formatAxisValue(value: Double): String =
        DecimalFormat("0.##").format(value)

    private fun xToCanvas(value: Double, range: Pair<Double, Double>, bounds: PlotBounds): Float =
        bounds.left + ((value - range.first) / (range.second - range.first)).toFloat() *
            (bounds.right - bounds.left)

    private fun yToCanvas(value: Double, range: Pair<Double, Double>, bounds: PlotBounds): Float =
        bounds.bottom - ((value - range.first) / (range.second - range.first)).toFloat() *
            (bounds.bottom - bounds.top)

    private fun canvasToX(value: Float, range: Pair<Double, Double>, bounds: PlotBounds): Double =
        range.first + (value - bounds.left) / (bounds.right - bounds.left) *
            (range.second - range.first)

    private fun canvasToY(value: Float, range: Pair<Double, Double>, bounds: PlotBounds): Double =
        range.first + (bounds.bottom - value) / (bounds.bottom - bounds.top) *
            (range.second - range.first)

    private fun mapTouchToPoint(x: Float, y: Float, bounds: PlotBounds): VariableCurvePoint {
        val mappedX = canvasToX(x, gestureXMinimum to gestureXMaximum, bounds)
            .coerceIn(gestureXMinimum, gestureXMaximum)
        val mappedY = canvasToY(y, gestureYMinimum to gestureYMaximum, bounds)
            .coerceIn(gestureYMinimum, gestureYMaximum)
        return VariableCurvePoint(mappedX, mappedY)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bounds = plotBounds()
        if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return
        canvas.drawColor(Color.WHITE)

        val xScale = if (gestureActive) gestureXMinimum to gestureXMaximum else xRange()
        val yScale = if (gestureActive) gestureYMinimum to gestureYMaximum else yRange()
        val tickCount = 4
        for (index in 0..tickCount) {
            val fraction = index.toDouble() / tickCount
            val y = bounds.top + (bounds.bottom - bounds.top) * fraction.toFloat()
            val xValue = xScale.first + (xScale.second - xScale.first) * fraction
            val yValue = yMinimum + (yMaximum - yMinimum) * (1.0 - fraction)
            canvas.drawLine(bounds.left, y, bounds.right, y, gridPaint)
            canvas.drawText(
                formatAxisValue(yValue),
                4f * resources.displayMetrics.density,
                y + axisPaint.textSize / 3f,
                axisPaint
            )
            val x = bounds.left + (bounds.right - bounds.left) * fraction.toFloat()
            canvas.drawLine(x, bounds.top, x, bounds.bottom, gridPaint)
            val label = formatAxisValue(xValue)
            canvas.drawText(
                label,
                x - axisPaint.measureText(label) / 2f,
                bounds.bottom + 16f * resources.displayMetrics.density,
                axisPaint
            )
        }

        val xLabel = xAxisLabel +
            xUnit.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        val yLabel = yAxisLabel +
            yUnit.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        canvas.drawText(
            yLabel,
            bounds.left,
            14f * resources.displayMetrics.density,
            axisPaint
        )
        canvas.drawText(
            xLabel,
            bounds.right - axisPaint.measureText(xLabel),
            height - 4f * resources.displayMetrics.density,
            axisPaint
        )

        if (points.isEmpty()) return
        val path = Path()
        points.forEachIndexed { index, point ->
            val x = xToCanvas(point.x, xScale, bounds)
            val y = yToCanvas(point.y.coerceIn(0.0, 1.0), yScale, bounds)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, curvePaint)
        points.forEach { point ->
            val x = xToCanvas(point.x, xScale, bounds)
            val y = yToCanvas(point.y.coerceIn(0.0, 1.0), yScale, bounds)
            canvas.drawCircle(x, y, 5f * resources.displayMetrics.density, pointPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bounds = plotBounds()
        if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < bounds.left || event.x > bounds.right ||
                    event.y < bounds.top || event.y > bounds.bottom
                ) {
                    return false
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                val xScale = xRange()
                val yScale = yRange()
                gestureXMinimum = xScale.first
                gestureXMaximum = xScale.second
                gestureYMinimum = yScale.first
                gestureYMaximum = yScale.second
                gestureActive = true
                val density = resources.displayMetrics.density
                val hitRadius = 20f * density
                var closestIndex = -1
                var closestDistance = Float.MAX_VALUE
                points.forEachIndexed { index, point ->
                    val pointX = xToCanvas(point.x, xScale, bounds)
                    val pointY = yToCanvas(
                        point.y.coerceIn(0.0, 1.0),
                        yScale,
                        bounds
                    )
                    val dx = event.x - pointX
                    val dy = event.y - pointY
                    val distance = dx * dx + dy * dy
                    if (distance <= hitRadius * hitRadius && distance < closestDistance) {
                        closestIndex = index
                        closestDistance = distance
                    }
                }
                if (closestIndex >= 0) {
                    selectedPointIndex = closestIndex
                } else {
                    val newPoint = mapTouchToPoint(event.x, event.y, bounds)
                    val sorted = points.toMutableList()
                    val insertionIndex = sorted.indexOfFirst { it.x > newPoint.x }.let {
                        if (it < 0) sorted.size else it
                    }
                    val epsilon = maxOf((gestureXMaximum - gestureXMinimum) * 0.0001, 0.000001)
                    val minimumX = sorted.getOrNull(insertionIndex - 1)?.x?.plus(epsilon)
                        ?: gestureXMinimum
                    val maximumX = sorted.getOrNull(insertionIndex)?.x?.minus(epsilon)
                        ?: gestureXMaximum
                    if (minimumX > maximumX) {
                        selectedPointIndex = closestIndex
                        gestureActive = false
                        return closestIndex >= 0
                    }
                    val x = newPoint.x.coerceIn(minimumX, maximumX)
                    sorted.add(insertionIndex, VariableCurvePoint(x, newPoint.y))
                    points = sorted
                    selectedPointIndex = insertionIndex
                    onPointsChanged?.invoke(points)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (selectedPointIndex !in points.indices) return true
                val newPoint = mapTouchToPoint(event.x, event.y, bounds)
                val sorted = points.toMutableList()
                val epsilon = maxOf((gestureXMaximum - gestureXMinimum) * 0.0001, 0.000001)
                val minimumX = sorted.getOrNull(selectedPointIndex - 1)?.x?.plus(epsilon)
                    ?: gestureXMinimum
                val maximumX = sorted.getOrNull(selectedPointIndex + 1)?.x?.minus(epsilon)
                    ?: gestureXMaximum
                if (minimumX > maximumX) return true
                sorted[selectedPointIndex] = VariableCurvePoint(
                    newPoint.x.coerceIn(minimumX, maximumX),
                    newPoint.y
                )
                points = sorted
                onPointsChanged?.invoke(points)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                selectedPointIndex = -1
                gestureActive = false
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                selectedPointIndex = -1
                gestureActive = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
