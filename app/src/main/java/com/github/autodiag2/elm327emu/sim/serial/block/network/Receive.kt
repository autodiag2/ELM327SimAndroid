package com.github.autodiag2.elm327emu.sim.serial.block.network

import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior
import com.github.autodiag2.elm327emu.sim.serial.block.TimedTextBlockController

import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.DEFAULT_TIMEOUT_MS
import com.github.autodiag2.elm327emu.sim.serial.HexAsciiValidationError
import com.github.autodiag2.elm327emu.sim.serial.validateObdHexAscii

import android.content.Context
import com.github.autodiag2.elm327emu.ui.CodeTypeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.*
import androidx.core.view.setPadding
import org.json.JSONArray
import org.json.JSONObject
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.SimGeneratorGuiManager
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.ConfigurationExpressionType
import com.github.autodiag2.elm327emu.sim.serial.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.serial.addAdvancedModeToggle
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.serial.setConfigurationExpression
import com.github.autodiag2.elm327emu.sim.serial.CustomSignalConfig
import com.github.autodiag2.elm327emu.sim.serial.SerialExpressionEngine
import com.github.autodiag2.elm327emu.sim.serial.SignalResponseMerger
import com.github.autodiag2.elm327emu.sim.serial.toSignalMergeSource

abstract class ReceiveBlockBaseController(
    name: String = "Recv", timeoutMs: Int = DEFAULT_TIMEOUT_MS, match: String = "regex",
    ignoreCase: Boolean = false, text: String = "", interpretEscapes: Boolean = true,
    view: BlockView? = null, parent: BlockController? = null, id: Int? = null,
    var restartOnUnmatch: Boolean = true
) : TimedTextBlockController(name = name, timeoutMs = timeoutMs, text = text, interpretEscapes = interpretEscapes, view = view, parent = parent, id = id) {
    override val hasAdvancedSettings = true
    var match: String = match
    var ignoreCase: Boolean = ignoreCase
}

class ReceiveBlockController(
    name: String = "Recv", timeoutMs: Int = DEFAULT_TIMEOUT_MS, match: String = "regex",
    ignoreCase: Boolean = false, text: String = "", interpretEscapes: Boolean = true,
    view: BlockView? = null, parent: BlockController? = null, id: Int? = null,
    restartOnUnmatch: Boolean = true
) : ReceiveBlockBaseController(
    name, timeoutMs, match, ignoreCase, text, interpretEscapes, view, parent, id, restartOnUnmatch
)

internal object ReceiveBlockBehavior : BlockControllerBehavior {
    override val typeName = "recv"
    override fun toJsonContent(block: BlockController): JSONObject {
        val receive = block as ReceiveBlockController
        return JSONObject().apply {
            put("name", receive.name)
            put("timeoutMs", receive.timeoutMs)
            put("match", receive.match)
            put("ignoreCase", receive.ignoreCase)
            put("restartOnUnmatch", receive.restartOnUnmatch)
            put("text", receive.text)
            put("interpret_esc", receive.interpretEscapes)
        }
    }
    override fun fromJson(content: JSONObject, id: Int) = ReceiveBlockController(
        content.optString("name", "Recv"), content.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
        content.optString("match", "regex"), content.optBoolean("ignoreCase", false),
        content.optString("text", ""), content.optBoolean("interpret_esc", true),
        id = id, restartOnUnmatch = content.optBoolean("restartOnUnmatch", true)
    )
    override fun edit(block: BlockController) { with(block as ReceiveBlockController) {

        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_recv,
                    null
                )

        val timeoutLabel = layout.findViewById<TextView>(R.id.sim_customserial_edit_recv_timeout_label)
        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_recv_timeout
            )

        val nameInput = addNameConfigurationEditor(layout as LinearLayout)
        timeout.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        timeout.setText(configurationInput("timeoutMs", timeoutMs))

        val modeLabel = layout.findViewById<TextView>(R.id.sim_customserial_edit_recv_match_label)
        val mode =
            layout.findViewById<Spinner>(
                R.id.sim_customserial_edit_recv_match
            )

        mode.adapter =
            ArrayAdapter.createFromResource(
                view!!.context,
                R.array.sim_customserial_edit_recv_match_choices,
                R.layout.sim_customserial_edit_recv_match_item
            ).apply {
                setDropDownViewResource(
                    R.layout.sim_customserial_edit_recv_match_item
                )
            }

        mode.setSelection(
            if (match == "regex") {
                1
            } else {
                0
            }
        )

        val initial_text =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_recv_pattern
            )

        initial_text.typeface = CodeTypeface.regular(initial_text.context)
        initial_text.setText(text)
        fun updatePatternHint() {
            initial_text.hint = view!!.context.getString(
                if (mode.selectedItemPosition == 1) {
                    R.string.sim_custom_serial_script_receive_regex_hint
                } else {
                    R.string.sim_custom_serial_script_receive_exact_hint
                }
            )
        }
        mode.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: android.widget.AdapterView<*>?,
                selectedView: android.view.View?,
                position: Int,
                id: Long
            ) {
                updatePatternHint()
            }

            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        }
        updatePatternHint()

        val ignore_case =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_ignore_case
            )

        ignore_case.isChecked =
            ignoreCase

        val restartOnUnmatchInput =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_restart_on_unmatch
            )

        restartOnUnmatchInput.isChecked = restartOnUnmatch

        val escapes =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_interpret_escapes
            )

        escapes.isChecked =
            interpretEscapes

        val matchExpression = EditText(view!!.context).apply {
            hint = view!!.context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(configurationInput("match", ""))
        }
        val ignoreCaseExpression = EditText(view!!.context).apply {
            hint = view!!.context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(configurationInput("ignoreCase", ""))
        }
        val interpretEscapesExpression = EditText(view!!.context).apply {
            hint = view!!.context.getString(R.string.sim_custom_serial_script_variable_expression_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            setText(configurationInput("interpretEscapes", ""))
        }
        val matchExpressionLabel = TextView(view!!.context).apply {
            setText(R.string.sim_custom_serial_script_match_expression)
        }
        val ignoreCaseExpressionLabel = TextView(view!!.context).apply {
            setText(R.string.sim_custom_serial_script_ignore_case_expression)
        }
        val interpretEscapesExpressionLabel = TextView(view!!.context).apply {
            setText(R.string.sim_custom_serial_script_interpret_escapes_expression)
        }
        (layout as LinearLayout).addView(matchExpressionLabel)
        layout.addView(matchExpression)
        layout.addView(ignoreCaseExpressionLabel)
        layout.addView(ignoreCaseExpression)
        layout.addView(interpretEscapesExpressionLabel)
        layout.addView(interpretEscapesExpression)
        layout.addAdvancedModeToggle(
            block,
            listOf(
                timeoutLabel,
                timeout,
                modeLabel,
                mode,
                matchExpressionLabel,
                matchExpression,
                ignoreCaseExpressionLabel,
                ignoreCaseExpression,
                interpretEscapesExpressionLabel,
                interpretEscapesExpression
            )
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_receive
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                saveNameConfiguration(nameInput)
                val timeoutExpression = timeout.text.toString()
                if (!setConfigurationExpression("timeoutMs", timeoutExpression, ConfigurationExpressionType.INTEGER, timeoutMs)) {
                    timeoutMs = timeoutExpression.toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                }

                val selectedMatch = if (mode.selectedItemPosition == 1) "regex" else "exact"
                if (!setConfigurationExpression("match", matchExpression.text.toString(), ConfigurationExpressionType.STRING, match)) {
                    match = selectedMatch
                }

                text = initial_text.text.toString()

                if (!setConfigurationExpression("ignoreCase", ignoreCaseExpression.text.toString(), ConfigurationExpressionType.BOOLEAN, ignoreCase)) {
                    ignoreCase = ignore_case.isChecked
                }
                if (!setConfigurationExpression("interpretEscapes", interpretEscapesExpression.text.toString(), ConfigurationExpressionType.BOOLEAN, interpretEscapes)) {
                    interpretEscapes = escapes.isChecked
                }

                restartOnUnmatch = restartOnUnmatchInput.isChecked

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    
    } }
    override fun recvMatches(block: BlockController, received: ByteArray, expectedText: String): Boolean {
        with(block as ReceiveBlockBaseController) {

        val expected =
            if (interpretEscapes) {
                BlockController.parseEscapedBytes(expectedText)
            } else {
                expectedText.toByteArray(
                    Charsets.ISO_8859_1
                )
            }

        val result =
            when (match.lowercase()) {
                "exact" -> {
                    if (ignoreCase) {
                        received
                            .toString(Charsets.ISO_8859_1)
                            .equals(
                                expected.toString(
                                    Charsets.ISO_8859_1
                                ),
                                ignoreCase = true
                            )
                    } else {
                        received.contentEquals(
                            expected
                        )
                    }
                }

                "regex" -> {
                    val pattern =
                        if (interpretEscapes) {
                            BlockController.parseEscapedBytes(expectedText)
                                .toString(
                                    Charsets.ISO_8859_1
                                )
                        } else {
                            expectedText
                        }

                    Regex(
                        pattern,
                        if (ignoreCase) {
                            setOf(RegexOption.IGNORE_CASE)
                        } else {
                            emptySet()
                        }
                    ).containsMatchIn(
                        received.toString(
                            Charsets.ISO_8859_1
                        )
                    )
                }

                else -> {
                    logDebug(
                        "Unknown match mode '${match}', " +
                            "using exact"
                    )

                    if (ignoreCase) {
                        received
                            .toString(Charsets.ISO_8859_1)
                            .equals(
                                expected.toString(
                                    Charsets.ISO_8859_1
                                ),
                                ignoreCase = true
                            )
                    } else {
                        received.contentEquals(
                            expected
                        )
                    }
                }
            }

        logDebug(
            "MATCH " +
                "${if (result) "SUCCESS" else "FAILED"} " +
                "block=${id} " +
                "mode=${match} " +
                "ignoreCase=${ignoreCase} " +
                "expected=${expected.toDebugString()} " +
                "received=${received.toDebugString()}"
        )

        return result
    
        }
    }
    private fun ByteArray.toDebugString(): String {

        return buildString {
            for (byte in this@toDebugString) {
                val value =
                    byte.toInt() and 0xFF

                when (value) {
                    0x0D -> append("\\r")
                    0x0A -> append("\\n")
                    0x09 -> append("\\t")
                    0x00 -> append("\\0")
                    0x5C -> append("\\\\")
                    else -> {
                        if (value in 0x20..0x7E) {
                            append(value.toChar())
                        } else {
                            append(
                                "\\x%02X".format(value)
                            )
                        }
                    }
                }
            }
        }
    
    }
}
