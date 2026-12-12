package com.github.autodiag2.elm327emu.sim.serial.block.misc

import android.app.AlertDialog
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.sim.serial.BlockController
import com.github.autodiag2.elm327emu.sim.serial.BlockView
import com.github.autodiag2.elm327emu.sim.serial.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.serial.configurationInput
import com.github.autodiag2.elm327emu.sim.serial.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.serial.block.BlockControllerBehavior
import org.json.JSONArray
import org.json.JSONObject

class EcuContainerBlockController(
    name: String = "",
    children: MutableList<Int> = mutableListOf(),
    var requestAddresses: String = "",
    var responseAddress: String = "",
    var protocols: MutableList<Int> = mutableListOf(),
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : ContainerBlockController(name, children, view, parent, id)

internal enum class EcuAddressKind {
    K_LINE,
    CAN_11,
    CAN_29
}

internal enum class EcuAddressValidationIssue {
    INVALID_REQUEST_ADDRESS,
    INVALID_RESPONSE_ADDRESS,
    REQUEST_PROTOCOL_MISMATCH,
    RESPONSE_PROTOCOL_MISMATCH
}

internal object EcuAddressParser {
    fun parseRequestAddressKinds(value: String): List<EcuAddressKind>? {
        val addresses = value
            .split(Regex("[,;\\s]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        if (addresses.isEmpty()) return emptyList()
        val kinds = mutableListOf<EcuAddressKind>()
        for (address in addresses) {
            kinds.add(parseAddressKind(address, allowPattern = true) ?: return null)
        }
        return kinds.distinct()
    }

    fun parseResponseAddressKind(value: String): EcuAddressKind? {
        if (value.isBlank()) return null
        return parseAddressKind(value, allowPattern = false)
    }

    fun parseResponseAddressValue(value: String): Long? {
        val normalized = normalize(value)
        val kind = parseAddressKind(value, allowPattern = false) ?: return null
        val parsed = normalized.toLongOrNull(16) ?: return null
        return parsed.takeIf {
            when (kind) {
                EcuAddressKind.K_LINE -> it <= 0xFFL
                EcuAddressKind.CAN_11 -> it <= 0x7FFL
                EcuAddressKind.CAN_29 -> it <= 0x1FFFFFFFL
            }
        }
    }

    fun detectProtocols(value: String): List<Int>? {
        val kinds = parseRequestAddressKinds(value) ?: return null
        return kinds.flatMap { kind ->
            when (kind) {
                EcuAddressKind.K_LINE -> listOf(3, 4, 5)
                EcuAddressKind.CAN_11 -> listOf(6, 8, 11, 12)
                EcuAddressKind.CAN_29 -> listOf(7, 9, 10)
            }
        }.distinct().sorted()
    }

    fun validationIssue(
        requestAddresses: String,
        responseAddress: String,
        protocols: Collection<Int>
    ): EcuAddressValidationIssue? {
        val requestKinds = parseRequestAddressKinds(requestAddresses)
            ?: return EcuAddressValidationIssue.INVALID_REQUEST_ADDRESS
        val responseKind = if (responseAddress.isBlank()) {
            null
        } else {
            parseResponseAddressKind(responseAddress)
                ?: return EcuAddressValidationIssue.INVALID_RESPONSE_ADDRESS
        }
        for (protocol in protocols.distinct()) {
            val expected = expectedKindForProtocol(protocol) ?: continue
            if (expected !in requestKinds) {
                return EcuAddressValidationIssue.REQUEST_PROTOCOL_MISMATCH
            }
            if (responseKind != null && responseKind != expected) {
                return EcuAddressValidationIssue.RESPONSE_PROTOCOL_MISMATCH
            }
        }
        return null
    }

    fun expectedKindForProtocol(protocol: Int): EcuAddressKind? = when (protocol) {
        3, 4, 5 -> EcuAddressKind.K_LINE
        6, 8, 11, 12 -> EcuAddressKind.CAN_11
        7, 9, 10 -> EcuAddressKind.CAN_29
        else -> null
    }

    private fun parseAddressKind(value: String, allowPattern: Boolean): EcuAddressKind? {
        val address = normalize(value)
        if (address.length !in listOf(2, 3, 8)) return null
        if (!address.all {
                it in "0123456789abcdefABCDEF" || (allowPattern && it == '?')
            }
        ) return null

        val kind = when (address.length) {
            2 -> EcuAddressKind.K_LINE
            3 -> EcuAddressKind.CAN_11
            8 -> EcuAddressKind.CAN_29
            else -> return null
        }
        val firstNibble = address.first().digitToIntOrNull(16)
        if (kind == EcuAddressKind.CAN_11 && firstNibble != null && firstNibble > 7) return null
        if (kind == EcuAddressKind.CAN_29 && firstNibble != null && firstNibble > 1) return null
        if ('?' !in address) {
            val number = address.toLongOrNull(16) ?: return null
            val maximum = when (kind) {
                EcuAddressKind.K_LINE -> 0xFFL
                EcuAddressKind.CAN_11 -> 0x7FFL
                EcuAddressKind.CAN_29 -> 0x1FFFFFFFL
            }
            if (number > maximum) return null
        }
        return kind
    }

    private fun normalize(value: String): String =
        value.trim().replace(Regex("(?i)^0x"), "")
}

internal object EcuContainerBlockBehavior : BlockControllerBehavior {
    override val typeName = "ecu"

    override fun toJsonContent(block: BlockController): JSONObject {
        val ecu = block as EcuContainerBlockController
        return JSONObject().apply {
            put("name", ecu.name)
            put("blocks", JSONArray().apply {
                ecu.children.forEach { put(it) }
            })
            put("requestAddresses", ecu.requestAddresses)
            put("responseAddress", ecu.responseAddress)
            put("protocols", JSONArray().apply {
                ecu.protocols.forEach { put(it) }
            })
        }
    }

    override fun fromJson(content: JSONObject, id: Int): BlockController {
        val children = mutableListOf<Int>()
        content.optJSONArray("blocks")?.let { values ->
            for (index in 0 until values.length()) children.add(values.getInt(index))
        }
        val protocols = mutableListOf<Int>()
        content.optJSONArray("protocols")?.let { values ->
            for (index in 0 until values.length()) {
                val protocol = values.optInt(index, -1)
                if (protocol > 0) protocols.add(protocol)
            }
        }
        return EcuContainerBlockController(
            name = content.optString("name", ""),
            children = children,
            requestAddresses = content.optString("requestAddresses", ""),
            responseAddress = content.optString("responseAddress", ""),
            protocols = protocols,
            id = id
        )
    }

    override fun edit(block: BlockController) {
        val ecu = block as EcuContainerBlockController
        val context = ecu.view?.context ?: return
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16)
        }
        val nameInput = ecu.addNameConfigurationEditor(layout)

        fun addLabeledField(labelResource: Int, input: EditText) {
            layout.addView(TextView(context).apply {
                setText(labelResource)
            })
            layout.addView(
                input,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
        }

        val requestAddressInput = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(false)
            minLines = 1
            maxLines = 3
            hint = context.getString(R.string.sim_custom_serial_script_ecu_request_addresses_hint)
            setText(ecu.configurationInput("requestAddresses", ecu.requestAddresses))
        }
        addLabeledField(
            R.string.sim_custom_serial_script_ecu_request_addresses,
            requestAddressInput
        )
        layout.addView(TextView(context).apply {
            setText(R.string.sim_custom_serial_script_ecu_request_address_note)
            textSize = 12f
        })

        val responseAddressInput = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(true)
            hint = context.getString(R.string.sim_custom_serial_script_ecu_response_address_hint)
            setText(ecu.configurationInput("responseAddress", ecu.responseAddress))
        }
        addLabeledField(
            R.string.sim_custom_serial_script_ecu_response_address,
            responseAddressInput
        )

        val warning = TextView(context).apply {
            setTextColor(Color.RED)
            visibility = View.GONE
        }
        layout.addView(warning)

        layout.addView(TextView(context).apply {
            setText(R.string.sim_custom_serial_script_ecu_protocols)
        })

        val protocolLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        layout.addView(protocolLayout)

        val protocolNames = runCatching { libautodiag.getProtocols().toList() }
            .getOrDefault(emptyList())
        val protocolChecks = linkedMapOf<Int, CheckBox>()

        fun selectedProtocols(): List<Int> =
            protocolChecks.filterValues { it.isChecked }.keys.toList()

        fun updateWarning() {
            val issue = EcuAddressParser.validationIssue(
                requestAddressInput.text.toString(),
                responseAddressInput.text.toString(),
                selectedProtocols()
            )
            val message = when (issue) {
                EcuAddressValidationIssue.INVALID_REQUEST_ADDRESS ->
                    R.string.sim_custom_serial_script_ecu_invalid_request_address
                EcuAddressValidationIssue.INVALID_RESPONSE_ADDRESS ->
                    R.string.sim_custom_serial_script_ecu_invalid_response_address
                EcuAddressValidationIssue.REQUEST_PROTOCOL_MISMATCH ->
                    R.string.sim_custom_serial_script_ecu_request_protocol_mismatch
                EcuAddressValidationIssue.RESPONSE_PROTOCOL_MISMATCH ->
                    R.string.sim_custom_serial_script_ecu_response_protocol_mismatch
                null -> null
            }
            if (message == null) {
                warning.visibility = View.GONE
            } else {
                warning.setText(message)
                warning.visibility = View.VISIBLE
            }
        }

        protocolNames.forEachIndexed { index, fallbackName ->
            val protocol = index + 1
            val protocolName = runCatching {
                libautodiag.getProtocolString(protocol)
            }.getOrNull()?.takeIf { it.isNotBlank() } ?: fallbackName
            val checkBox = CheckBox(context).apply {
                text = protocolName
                isChecked = protocol in ecu.protocols
                setOnCheckedChangeListener { _, _ -> updateWarning() }
            }
            protocolChecks[protocol] = checkBox
            protocolLayout.addView(checkBox)
        }

        val detectButton = Button(context).apply {
            setText(R.string.sim_custom_serial_script_ecu_detect_protocols)
            setOnClickListener {
                val detected = EcuAddressParser.detectProtocols(requestAddressInput.text.toString())
                if (detected.isNullOrEmpty()) {
                    warning.setText(R.string.sim_custom_serial_script_ecu_invalid_request_address)
                    warning.visibility = View.VISIBLE
                    return@setOnClickListener
                }
                protocolChecks.forEach { (protocol, checkBox) ->
                    checkBox.isChecked = protocol in detected
                }
                updateWarning()
            }
        }
        layout.addView(detectButton, layout.indexOfChild(protocolLayout))

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateWarning()
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        requestAddressInput.addTextChangedListener(watcher)
        responseAddressInput.addTextChangedListener(watcher)
        updateWarning()

        val dialog = AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_ecu_dialog_title)
            .setView(ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                ecu.saveNameConfiguration(nameInput)
                ecu.requestAddresses = requestAddressInput.text.toString().trim()
                ecu.responseAddress = responseAddressInput.text.toString().trim()
                ecu.protocols.clear()
                ecu.protocols.addAll(selectedProtocols())
                ecu.onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }
}
