package com.github.autodiag2.elm327emu.sim.script.block.misc

import android.app.AlertDialog
import android.graphics.Color
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.libautodiag
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import com.github.autodiag2.elm327emu.sim.script.engine.addNameConfigurationEditor
import com.github.autodiag2.elm327emu.sim.script.engine.configurationInput
import com.github.autodiag2.elm327emu.sim.script.engine.saveNameConfiguration
import com.github.autodiag2.elm327emu.sim.script.block.BlockControllerBehavior
import org.json.JSONArray
import org.json.JSONObject

class EcuContainerBlockController(
    name: String = "",
    children: MutableList<Int> = mutableListOf(),
    var queryAddresses: String = "",
    var responseAddress: String = "",
    var protocols: MutableList<Int> = mutableListOf(),
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    var waitForProtocol: Boolean = true
) : ContainerBlockController(name, children, view, parent, id) {
    var nestingViolation: Boolean = false
        private set

    fun hasEcuAncestor(): Boolean {
        var ancestor = parent
        while (ancestor != null) {
            if (ancestor is EcuContainerBlockController) return true
            ancestor = ancestor.parent
        }
        return false
    }

    fun markNestingViolation(reason: String) {
        nestingViolation = true
        state = BlockController.State.FAILED
        failureReason = reason
    }

    fun clearNestingViolation() {
        if (!nestingViolation) return
        nestingViolation = false
        resetState()
    }
}

internal enum class EcuAddressKind {
    K_LINE,
    CAN_11,
    CAN_29
}

internal enum class EcuAddressValidationIssue {
    INVALID_QUERY_ADDRESS,
    INVALID_RESPONSE_ADDRESS,
    MISSING_QUERY_ADDRESS,
    MISSING_RESPONSE_ADDRESS,
    QUERY_PROTOCOL_MISMATCH,
    RESPONSE_PROTOCOL_MISMATCH
}

internal data class EcuProtocolDefaultAddresses(
    val query: String,
    val response: String
)

internal object EcuAddressParser {
    fun parseQueryAddressKinds(value: String): List<EcuAddressKind>? =
        parseAddressKinds(value, allowPattern = true)

    fun parseResponseAddressKinds(value: String): List<EcuAddressKind>? =
        parseAddressKinds(value, allowPattern = false)

    fun parseResponseAddressValues(value: String): List<Long>? {
        if (value.isBlank()) return emptyList()
        val addresses = splitAddresses(value)
        if (addresses.isEmpty()) return emptyList()
        return addresses.map { address ->
            val kind = parseAddressKind(address, allowPattern = false) ?: return null
            normalize(address).toLongOrNull(16)?.takeIf {
                when (kind) {
                    EcuAddressKind.K_LINE -> it <= 0xFFL
                    EcuAddressKind.CAN_11 -> it <= 0x7FFL
                    EcuAddressKind.CAN_29 -> it <= 0x1FFFFFFFL
                }
            } ?: return null
        }
    }

    fun matchesQueryAddress(
        value: String,
        address: Long,
        expectedKind: EcuAddressKind
    ): Boolean {
        val pattern = firstAddressForKind(value, expectedKind, allowPattern = true) ?: return false
        return matchesAddressToken(pattern, address, expectedKind)
    }

    fun defaultAddressesForProtocol(protocol: Int): EcuProtocolDefaultAddresses? = when (protocol) {
        1, 2, 3 -> EcuProtocolDefaultAddresses("F1", "6A")
        4, 5 -> EcuProtocolDefaultAddresses("F1", "33")
        6, 8, 11, 12 -> EcuProtocolDefaultAddresses("7DF", "7E8")
        7, 9 -> EcuProtocolDefaultAddresses("18DB33F1", "18DAF110")
        10 -> EcuProtocolDefaultAddresses("18EAFFF9", "18E8FF00")
        else -> null
    }

    fun selectResponseAddress(
        queryAddresses: String,
        responseAddresses: String,
        queryAddress: Long,
        expectedKind: EcuAddressKind,
        protocol: Int? = null
    ): Long? {
        val defaults = protocol?.let(::defaultAddressesForProtocol)
        val queryPattern = firstAddressForKind(queryAddresses, expectedKind, allowPattern = true)
            ?: defaults?.query
            ?: return null
        if (!matchesAddressToken(queryPattern, queryAddress, expectedKind)) return null

        val responseToken = firstAddressForKind(responseAddresses, expectedKind, allowPattern = false)
            ?: defaults?.response
            ?: return null
        val responseValue = addressValueForKind(responseToken, expectedKind) ?: return null

        return if (expectedKind == EcuAddressKind.CAN_29 && normalize(responseToken).length == 2) {
            val prefix = queryAddress and 0xFFFF0000L
            val testerAddress = queryAddress and 0xFFL
            prefix or (testerAddress shl 8) or responseValue
        } else {
            responseValue
        }
    }

    fun matchesConfiguredAddresses(
        queryAddresses: String,
        responseAddresses: String,
        queryAddress: Long,
        ecuRequestAddress: Long?,
        expectedKind: EcuAddressKind,
        protocol: Int? = null
    ): Boolean {
        val defaults = protocol?.let(::defaultAddressesForProtocol)
        val queryPattern = firstAddressForKind(queryAddresses, expectedKind, allowPattern = true)
            ?: defaults?.query
            ?: return false
        if (!matchesAddressToken(queryPattern, queryAddress, expectedKind)) return false

        val responseToken = firstAddressForKind(responseAddresses, expectedKind, allowPattern = false)
            ?: defaults?.response
            ?: return false
        if (selectResponseAddress(
                queryAddresses,
                responseAddresses,
                queryAddress,
                expectedKind,
                protocol
            ) == null
        ) return false

        return when {
            expectedKind == EcuAddressKind.K_LINE ->
                ecuRequestAddress == addressValueForKind(responseToken, expectedKind)

            expectedKind == EcuAddressKind.CAN_29 && normalize(responseToken).length == 2 ->
                ((queryAddress ushr 8) and 0xFFL) == addressValueForKind(responseToken, expectedKind)

            else -> true
        }
    }

    fun validationIssue(
        queryAddresses: String,
        responseAddresses: String,
        protocols: Collection<Int>
    ): EcuAddressValidationIssue? {
        parseQueryAddressKinds(queryAddresses)
            ?: return EcuAddressValidationIssue.INVALID_QUERY_ADDRESS
        parseResponseAddressKinds(responseAddresses)
            ?: return EcuAddressValidationIssue.INVALID_RESPONSE_ADDRESS
        return null
    }

    fun ambiguousProtocols(
        queryAddresses: String,
        responseAddresses: String,
        protocols: Collection<Int>
    ): List<Int> = protocols.distinct().filter { protocol ->
        val kind = expectedKindForProtocol(protocol) ?: return@filter false
        addressTokensForKind(queryAddresses, kind, allowPattern = true).size > 1 ||
            addressTokensForKind(responseAddresses, kind, allowPattern = false).size > 1
    }

    fun expectedKindForProtocol(protocol: Int): EcuAddressKind? = when (protocol) {
        1, 2, 3, 4, 5 -> EcuAddressKind.K_LINE
        6, 8, 11, 12 -> EcuAddressKind.CAN_11
        7, 9, 10 -> EcuAddressKind.CAN_29
        else -> null
    }

    private fun addressTokensForKind(
        value: String,
        expectedKind: EcuAddressKind,
        allowPattern: Boolean
    ): List<String> = splitAddresses(value).filter {
        addressTokenSupportsKind(it, expectedKind, allowPattern)
    }

    private fun firstAddressForKind(
        value: String,
        expectedKind: EcuAddressKind,
        allowPattern: Boolean
    ): String? = addressTokensForKind(value, expectedKind, allowPattern).firstOrNull()

    private fun addressTokenSupportsKind(
        value: String,
        expectedKind: EcuAddressKind,
        allowPattern: Boolean
    ): Boolean {
        val address = normalize(value)
        val isShortCan29Address = expectedKind == EcuAddressKind.CAN_29 && address.length == 2
        val allowedLengths = when (expectedKind) {
            EcuAddressKind.K_LINE -> listOf(2)
            EcuAddressKind.CAN_11 -> listOf(3)
            EcuAddressKind.CAN_29 -> listOf(2, 8)
        }
        if (address.length !in allowedLengths) return false
        if (!address.all {
                it in "0123456789abcdefABCDEF" || (allowPattern && it == '?')
            }
        ) return false

        val firstNibble = address.first().digitToIntOrNull(16)
        if (expectedKind == EcuAddressKind.CAN_11 && firstNibble != null && firstNibble > 7) return false
        if (expectedKind == EcuAddressKind.CAN_29 && address.length == 8 &&
            firstNibble != null && firstNibble > 1
        ) return false

        if ('?' !in address) {
            val number = address.toLongOrNull(16) ?: return false
            val maximum = when {
                expectedKind == EcuAddressKind.K_LINE -> 0xFFL
                expectedKind == EcuAddressKind.CAN_11 -> 0x7FFL
                isShortCan29Address -> 0xFFL
                else -> 0x1FFFFFFFL
            }
            if (number > maximum) return false
        }
        return true
    }

    private fun matchesAddressToken(
        pattern: String,
        address: Long,
        expectedKind: EcuAddressKind
    ): Boolean {
        val normalized = normalize(pattern).uppercase()
        val target = when {
            expectedKind == EcuAddressKind.CAN_29 && normalized.length == 2 ->
                formatAddress(address and 0xFFL, EcuAddressKind.K_LINE)
            else -> formatAddress(address, expectedKind)
        } ?: return false
        return normalized.length == target.length && normalized.indices.all { index ->
            normalized[index] == '?' || normalized[index] == target[index]
        }
    }

    private fun addressValueForKind(value: String, expectedKind: EcuAddressKind): Long? {
        if (!addressTokenSupportsKind(value, expectedKind, allowPattern = false)) return null
        return normalize(value).toLongOrNull(16)
    }

    private fun parseAddressKinds(
        value: String,
        allowPattern: Boolean
    ): List<EcuAddressKind>? {
        val addresses = splitAddresses(value)
        if (addresses.isEmpty()) return emptyList()
        val kinds = mutableListOf<EcuAddressKind>()
        for (address in addresses) {
            kinds.add(parseAddressKind(address, allowPattern = allowPattern) ?: return null)
        }
        return kinds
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

    private fun formatAddress(address: Long, kind: EcuAddressKind): String? {
        val (maximum, width) = when (kind) {
            EcuAddressKind.K_LINE -> 0xFFL to 2
            EcuAddressKind.CAN_11 -> 0x7FFL to 3
            EcuAddressKind.CAN_29 -> 0x1FFFFFFFL to 8
        }
        if (address !in 0L..maximum) return null
        return "%0${width}X".format(address)
    }

    private fun splitAddresses(value: String): List<String> =
        value.split(Regex("[,;\\s]+")).map { it.trim() }.filter { it.isNotEmpty() }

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
            put("queryAddresses", ecu.queryAddresses)
            put("responseAddress", ecu.responseAddress)
            put("protocols", JSONArray().apply {
                ecu.protocols.forEach { put(it) }
            })
            put("waitForProtocol", ecu.waitForProtocol)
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
        val legacyRequestAddresses = content.optString("requestAddresses", "")
        val legacyTesterAddresses = content.optString("testerAddresses", "")
        val legacyRequestTokens = legacyRequestAddresses.split(Regex("[,;\\s]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val legacyTesterTokens = legacyTesterAddresses.split(Regex("[,;\\s]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        fun addressWidth(value: String) = value.trim().replace(Regex("(?i)^0x"), "").length
        val hasKLineAddresses = protocols.any { it in 1..5 } ||
            legacyRequestTokens.any { addressWidth(it) == 2 } ||
            legacyTesterTokens.any { addressWidth(it) == 2 }
        val hasCanAddresses = protocols.any { it in 6..12 } ||
            legacyRequestTokens.any { addressWidth(it) == 3 || addressWidth(it) == 8 } ||
            legacyTesterTokens.any { addressWidth(it) == 3 || addressWidth(it) == 8 }
        val legacyQueryAddresses = when {
            hasKLineAddresses && hasCanAddresses ->
                (legacyTesterTokens + legacyRequestTokens.filter { addressWidth(it) != 2 })
                    .distinct()
                    .joinToString(", ")
            hasKLineAddresses -> legacyTesterAddresses
            else -> legacyRequestAddresses
        }
        val queryAddresses = if (content.has("queryAddresses")) {
            content.optString("queryAddresses", "")
        } else {
            legacyQueryAddresses
        }
        return EcuContainerBlockController(
            name = content.optString("name", ""),
            children = children,
            queryAddresses = queryAddresses,
            responseAddress = content.optString("responseAddress", ""),
            protocols = protocols,
            id = id,
            waitForProtocol = content.optBoolean(
                "waitForProtocol",
                content.optBoolean("ignoreWrongProtocol", true)
            )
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
        val waitForProtocolInput = CheckBox(context).apply {
            setText(R.string.sim_custom_serial_script_ecu_wait_for_protocol)
            isChecked = ecu.waitForProtocol
        }
        layout.addView(waitForProtocolInput)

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

        fun addressInput(
            key: String,
            value: String,
            hintResource: Int,
            singleLine: Boolean
        ) = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setSingleLine(singleLine)
            minLines = 1
            maxLines = if (singleLine) 1 else 3
            hint = context.getString(hintResource)
            setText(ecu.configurationInput(key, value))
        }

        val queryAddressInput = addressInput(
            "queryAddresses",
            ecu.queryAddresses,
            R.string.sim_custom_serial_script_ecu_request_addresses_hint,
            false
        )
        addLabeledField(R.string.sim_custom_serial_script_ecu_request_addresses, queryAddressInput)

        val responseAddressInput = addressInput(
            "responseAddress",
            ecu.responseAddress,
            R.string.sim_custom_serial_script_ecu_response_address_hint,
            false
        )
        addLabeledField(R.string.sim_custom_serial_script_ecu_response_address, responseAddressInput)
        layout.addView(TextView(context).apply {
            setText(R.string.sim_custom_serial_script_ecu_address_note)
            textSize = 12f
        })

        val warning = TextView(context).apply {
            setTextColor(Color.RED)
            visibility = View.GONE
        }
        layout.addView(warning)

        val ambiguousWarning = TextView(context).apply {
            setTextColor(Color.rgb(190, 110, 0))
            textSize = 12f
            visibility = View.GONE
        }
        layout.addView(ambiguousWarning)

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

        fun updateWarning(): EcuAddressValidationIssue? {
            val issue = EcuAddressParser.validationIssue(
                queryAddressInput.text.toString(),
                responseAddressInput.text.toString(),
                selectedProtocols()
            )
            val message = when (issue) {
                EcuAddressValidationIssue.INVALID_QUERY_ADDRESS ->
                    R.string.sim_custom_serial_script_ecu_invalid_request_address
                EcuAddressValidationIssue.INVALID_RESPONSE_ADDRESS ->
                    R.string.sim_custom_serial_script_ecu_invalid_response_address
                EcuAddressValidationIssue.MISSING_QUERY_ADDRESS ->
                    R.string.sim_custom_serial_script_ecu_missing_query_address
                EcuAddressValidationIssue.MISSING_RESPONSE_ADDRESS ->
                    R.string.sim_custom_serial_script_ecu_missing_response_address
                EcuAddressValidationIssue.QUERY_PROTOCOL_MISMATCH ->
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
            val ambiguous = EcuAddressParser.ambiguousProtocols(
                queryAddressInput.text.toString(),
                responseAddressInput.text.toString(),
                selectedProtocols()
            )
            if (ambiguous.isEmpty()) {
                ambiguousWarning.visibility = View.GONE
            } else {
                ambiguousWarning.text = context.getString(
                    R.string.sim_custom_serial_script_ecu_multiple_addresses_warning,
                    ambiguous.joinToString()
                )
                ambiguousWarning.visibility = View.VISIBLE
            }
            return issue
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

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateWarning()
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        queryAddressInput.addTextChangedListener(watcher)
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
                if (updateWarning() != null) return@setOnClickListener
                ecu.saveNameConfiguration(nameInput)
                ecu.queryAddresses = queryAddressInput.text.toString().trim()
                ecu.responseAddress = responseAddressInput.text.toString().trim()
                ecu.protocols.clear()
                ecu.protocols.addAll(selectedProtocols())
                ecu.waitForProtocol = waitForProtocolInput.isChecked
                ecu.onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }
}
