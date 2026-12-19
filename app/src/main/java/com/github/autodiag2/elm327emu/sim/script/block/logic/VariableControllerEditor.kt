package com.github.autodiag2.elm327emu.sim.script.block.logic

import android.app.AlertDialog
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.View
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
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.engine.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.script.engine.ScriptExpressionEngine
import com.github.autodiag2.elm327emu.sim.script.engine.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.script.engine.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.script.engine.configurationInput
import com.github.autodiag2.elm327emu.sim.script.engine.hasConfigurationVariableReference
import com.github.autodiag2.elm327emu.sim.script.engine.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.script.engine.setConfigurationExpression
import kotlin.math.roundToInt

internal object VariableControllerEditor {
    fun show(controller: VariableControllerBlockController) {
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
