package com.github.autodiag2.elm327emu.sim.script.block.network.receive

import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import com.github.autodiag2.elm327emu.sim.script.engine.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.script.block.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.script.engine.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.script.engine.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.script.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.engine.configurationInput
import com.github.autodiag2.elm327emu.sim.script.engine.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.script.engine.setConfigurationExpression
import com.github.autodiag2.elm327emu.ui.CodeTypeface
import org.json.JSONArray
import org.json.JSONObject

data class VehicleCommandReceiveTrigger(
    val command: String,
    val targetId: Int? = null,
    val enabled: Boolean = true,
    val buttonLabel: String = ""
)

class VehicleCommandsReceiveBlockController(
    name: String = "Receive vehicle commands",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    match: String = "exact",
    ignoreCase: Boolean = true,
    interpretEscapes: Boolean = true,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    restartOnUnmatch: Boolean = true,
    var commands: MutableList<VehicleCommandReceiveTrigger> = mutableListOf(VehicleCommandReceiveTrigger("010C"))
) : ReceiveBlockBaseController(
    name = name,
    timeoutMs = timeoutMs,
    match = match,
    ignoreCase = ignoreCase,
    text = "",
    interpretEscapes = interpretEscapes,
    view = view,
    parent = parent,
    id = id,
    restartOnUnmatch = restartOnUnmatch
) {
    fun commandButtonLabels(): List<String> =
        commands.map { it.buttonLabel.ifBlank { it.command } }
}

internal object VehicleCommandsReceiveBlockBehavior : BlockControllerBehavior {
    override val typeName = "recv_vehicle_commands"

    override fun toJsonContent(block: BlockController): JSONObject {
        val receive = block as VehicleCommandsReceiveBlockController
        return JSONObject().apply {
            put("name", receive.name)
            put("timeoutMs", receive.timeoutMs)
            put("match", receive.match)
            put("ignoreCase", receive.ignoreCase)
            put("restartOnUnmatch", receive.restartOnUnmatch)
            put("interpret_esc", receive.interpretEscapes)
            put("commands", JSONArray().apply {
                receive.commands.forEach { trigger ->
                    put(JSONObject().apply {
                        put("command", trigger.command)
                        trigger.targetId?.let { put("targetId", it) }
                        put("enabled", trigger.enabled)
                        put("buttonLabel", trigger.buttonLabel)
                    })
                }
            })
        }
    }

    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val commands = mutableListOf<VehicleCommandReceiveTrigger>()
        content.optJSONArray("commands")?.let { array ->
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val command = item.optString("command").trim()
                if (command.isNotEmpty()) {
                    commands.add(
                        VehicleCommandReceiveTrigger(
                            command = command,
                            targetId = if (item.has("targetId")) item.optInt("targetId") else null,
                            enabled = item.optBoolean("enabled", true),
                            buttonLabel = item.optString("buttonLabel", "")
                        )
                    )
                }
            }
        }
        if (commands.isEmpty()) commands.add(VehicleCommandReceiveTrigger("010C"))
        return VehicleCommandsReceiveBlockController(
            name = content.optString("name", "Receive vehicle commands"),
            timeoutMs = content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
            match = content.optString("match", "exact"),
            ignoreCase = content.optBoolean("ignoreCase", true),
            interpretEscapes = content.optBoolean("interpret_esc", true),
            id = id,
            restartOnUnmatch = content.optBoolean("restartOnUnmatch", true),
            commands = commands
        )
    }

    override fun recvMatches(
        block: BlockController,
        received: ByteArray,
        expectedText: String
    ): Boolean = ReceiveBlockBehavior.recvMatches(block, received, expectedText)

    override fun edit(block: BlockController) {
        val receive = block as VehicleCommandsReceiveBlockController
        val context = receive.view?.context ?: return
        val controller = receive.view?.parentView?.model ?: return
        val routeTargets = controller.links
            .filter { it.from == receive.id }
            .mapNotNull { link -> controller.blocks.find { it.id == link.to && it !is ShadowBlockController } }
            .distinctBy { it.id }
            .sortedWith(
                compareBy<BlockController> { it.view?.getWorldCoords()?.x ?: Float.MAX_VALUE }
                    .thenBy { it.view?.getWorldCoords()?.y ?: Float.MAX_VALUE }
                    .thenBy { it.id }
            )

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16)
        }
        val nameInput = receive.addNameConfigurationEditor(root)

        root.addView(TextView(context).apply {
            setText(R.string.sim_custom_serial_script_receive_vehicle_commands_commands)
        })

        val rowsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(
            rowsContainer,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        data class CommandRow(
            val view: LinearLayout,
            val command: EditText,
            val buttonLabel: EditText,
            val route: Spinner,
            val remove: Button
        )
        val rows = mutableListOf<CommandRow>()
        val advancedCommandViews = mutableListOf<android.view.View>()
        val routeLabels = routeTargets.map { "#${it.id} · ${it.name.ifBlank { it.type.name }}" }
            .ifEmpty { listOf(context.getString(R.string.sim_custom_serial_script_receive_vehicle_commands_unassigned)) }

        fun updateCommandRowsVisibility() {
            val multiple = rows.size > 1
            rows.forEach { commandRow ->
                commandRow.route.visibility = if (multiple) android.view.View.VISIBLE else android.view.View.GONE
                commandRow.remove.visibility = if (multiple) android.view.View.VISIBLE else android.view.View.GONE
            }
        }

        fun addCommandRow(trigger: VehicleCommandReceiveTrigger?) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 8, 0, 8)
            }
            val fields = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val commandInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setSingleLine(true)
                typeface = CodeTypeface.regular(context)
                hint = context.getString(R.string.sim_custom_serial_script_receive_vehicle_commands_command_hint)
                setText(trigger?.command.orEmpty())
            }
            fields.addView(
                commandInput,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f)
            )

            val routeSpinner = Spinner(context).apply {
                adapter = ArrayAdapter(
                    context,
                    android.R.layout.simple_spinner_item,
                    routeLabels
                ).also {
                    it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                }
                isEnabled = routeTargets.isNotEmpty()
                val selected = routeTargets.indexOfFirst { target -> target.id == trigger?.targetId }
                val defaultSelection = if (selected >= 0) {
                    selected
                } else {
                    rows.size.coerceAtMost((routeTargets.size - 1).coerceAtLeast(0))
                }
                setSelection(if (routeTargets.isEmpty()) 0 else defaultSelection)
            }
            fields.addView(
                routeSpinner,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )

            val buttonLabelInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                setSingleLine(true)
                hint = context.getString(R.string.sim_custom_serial_script_receive_vehicle_commands_button_label_hint)
                setText(trigger?.buttonLabel.orEmpty())
                visibility = if (receive.advancedModeEnabled) android.view.View.VISIBLE else android.view.View.GONE
            }

            val remove = Button(context).apply {
                setText(R.string.sim_custom_serial_script_receive_vehicle_commands_remove)
                setOnClickListener {
                    if (rows.size > 1) {
                        rows.find { it.view === row }?.let {
                            rows.remove(it)
                            rowsContainer.removeView(row)
                            updateCommandRowsVisibility()
                        }
                    }
                }
            }
            row.addView(fields)
            row.addView(buttonLabelInput)
            advancedCommandViews.add(buttonLabelInput)
            row.addView(
                remove,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            rowsContainer.addView(row)
            rows.add(CommandRow(row, commandInput, buttonLabelInput, routeSpinner, remove))
            updateCommandRowsVisibility()
        }

        receive.commands.ifEmpty { mutableListOf(VehicleCommandReceiveTrigger("010C")) }.forEach(::addCommandRow)

        val addCommand = Button(context).apply {
            setText(R.string.sim_custom_serial_script_receive_vehicle_commands_add)
            setOnClickListener {
                addCommandRow(null)
                updateCommandRowsVisibility()
            }
        }
        root.addView(addCommand)

        val matchLabel = TextView(context).apply {
            setText(R.string.sim_customserial_edit_recv_match_label)
        }
        val matchMode = Spinner(context).apply {
            adapter = ArrayAdapter.createFromResource(
                context,
                R.array.sim_customserial_edit_recv_match_choices,
                R.layout.sim_customserial_edit_recv_match_item
            ).apply {
                setDropDownViewResource(R.layout.sim_customserial_edit_recv_match_item)
            }
            setSelection(if (receive.match == "regex") 1 else 0)
        }
        root.addView(matchLabel)
        root.addView(matchMode)

        val ignoreCase = CheckBox(context).apply {
            setText(R.string.sim_customserial_edit_recv_ignore_case)
            isChecked = receive.ignoreCase
        }
        val restartOnUnmatch = CheckBox(context).apply {
            setText(R.string.sim_customserial_edit_recv_restart_on_unmatch)
            isChecked = receive.restartOnUnmatch
        }
        val interpretEscapes = CheckBox(context).apply {
            setText(R.string.sim_customserial_edit_recv_interpret_escapes)
            isChecked = receive.interpretEscapes
        }
        root.addView(ignoreCase)
        root.addView(restartOnUnmatch)
        root.addView(interpretEscapes)

        val timeoutLabel = TextView(context).apply {
            setText(R.string.sim_customserial_edit_recv_timeout_label)
        }
        val timeout = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(receive.configurationInput("timeoutMs", receive.timeoutMs))
        }
        root.addView(timeoutLabel)
        root.addView(timeout)

        val matchExpressionLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_match_expression)
        }
        val matchExpression = EditText(context).apply {
            hint = context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(receive.configurationInput("match", ""))
        }
        val ignoreCaseExpressionLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_ignore_case_expression)
        }
        val ignoreCaseExpression = EditText(context).apply {
            hint = context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(receive.configurationInput("ignoreCase", ""))
        }
        val interpretEscapesExpressionLabel = TextView(context).apply {
            setText(R.string.sim_custom_serial_script_interpret_escapes_expression)
        }
        val interpretEscapesExpression = EditText(context).apply {
            hint = context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(receive.configurationInput("interpretEscapes", ""))
        }
        root.addView(matchExpressionLabel)
        root.addView(matchExpression)
        root.addView(ignoreCaseExpressionLabel)
        root.addView(ignoreCaseExpression)
        root.addView(interpretEscapesExpressionLabel)
        root.addView(interpretEscapesExpression)

        root.addAdvancedModeToggle(
            receive,
            listOf(
                timeoutLabel,
                timeout,
                matchLabel,
                matchMode,
                matchExpressionLabel,
                matchExpression,
                ignoreCaseExpressionLabel,
                ignoreCaseExpression,
                interpretEscapesExpressionLabel,
                interpretEscapesExpression,
                addCommand
            ) + advancedCommandViews
        )

        val scroll = ScrollView(context).apply {
            addView(
                root,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_receive_vehicle_commands)
            .setView(scroll)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                receive.saveNameConfiguration(nameInput)
                val timeoutExpression = timeout.text.toString()
                if (!receive.setConfigurationExpression("timeoutMs", timeoutExpression, ConfigurationExpressionType.INTEGER, receive.timeoutMs)) {
                    receive.timeoutMs = timeoutExpression.toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                }
                val selectedMatch = if (matchMode.selectedItemPosition == 1) "regex" else "exact"
                if (!receive.setConfigurationExpression("match", matchExpression.text.toString(), ConfigurationExpressionType.STRING, receive.match)) {
                    receive.match = selectedMatch
                }
                if (!receive.setConfigurationExpression("ignoreCase", ignoreCaseExpression.text.toString(), ConfigurationExpressionType.BOOLEAN, receive.ignoreCase)) {
                    receive.ignoreCase = ignoreCase.isChecked
                }
                if (!receive.setConfigurationExpression("interpretEscapes", interpretEscapesExpression.text.toString(), ConfigurationExpressionType.BOOLEAN, receive.interpretEscapes)) {
                    receive.interpretEscapes = interpretEscapes.isChecked
                }
                receive.restartOnUnmatch = restartOnUnmatch.isChecked

                receive.commands = rows.mapNotNull { row ->
                    val command = row.command.text.toString().trim()
                    if (command.isEmpty()) {
                        null
                    } else {
                        val targetIndex = row.route.selectedItemPosition
                        VehicleCommandReceiveTrigger(
                            command = command,
                            targetId = if (rows.size > 1) routeTargets.getOrNull(targetIndex)?.id else null,
                            buttonLabel = row.buttonLabel.text.toString().trim()
                        )
                    }
                }.toMutableList().ifEmpty { mutableListOf(VehicleCommandReceiveTrigger("010C")) }

                receive.onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }
}
