package com.github.autodiag2.elm327emu.sim.serial

import org.json.JSONArray
import org.json.JSONObject
import com.github.autodiag2.elm327emu.BuildConfig
import android.util.Log

// view imports
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.text.InputType
import android.text.TextWatcher
import android.text.Editable
import com.github.autodiag2.elm327emu.R
import androidx.core.view.setPadding
// end view imports

import com.github.autodiag2.elm327emu.log.LogLevel
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.SimGeneratorGuiManager
import com.github.autodiag2.elm327emu.libautodiag
import android.widget.SeekBar
import android.widget.TextView
import android.content.Context

private val DEFAULT_TIMEOUT_MS: Int = 0

internal enum class HexAsciiValidationError {
    EMPTY,
    INVALID_CHARACTERS,
    ODD_LENGTH
}

internal fun validateObdHexAscii(
    value: String,
    allowExpressions: Boolean = false
): HexAsciiValidationError? {
    if (allowExpressions) {
        var index = 0
        while (index < value.length) {
            if (value[index].code != 36) {
                index++
                continue
            }
            if (index + 1 < value.length && value[index + 1].code == 36) {
                index += 2
                continue
            }
            if (index + 1 < value.length &&
                (value[index + 1] == '{' || value[index + 1] == '_' || value[index + 1].isLetter())
            ) {
                return null
            }
            index++
        }
    }

    val normalized = value
        .replace("0x", "", ignoreCase = true)
        .replace(Regex("[\\s,;:_-]"), "")
    return when {
        normalized.isEmpty() -> HexAsciiValidationError.EMPTY
        normalized.any { it !in "0123456789abcdefABCDEF" } -> HexAsciiValidationError.INVALID_CHARACTERS
        normalized.length % 2 != 0 -> HexAsciiValidationError.ODD_LENGTH
        else -> null
    }
}

open class BlockController(
    var type: BlockController.Type,
    var timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    var text: String = "",
    var match: String = "regex",
    var ignoreCase: Boolean = true,
    var interpretEscapes: Boolean = true,
    var name: String = "",
    view: BlockView? = null,
    val children: MutableList<Int> = mutableListOf(),
    var parent: BlockController? = null,
    id: Int? = null,
    var state: State = State.IDLE,
    var logLevel: LogLevel = LogLevel.DEBUG,
    var variableName: String = "",
    var valueExpression: String = "",
    var signalPath: String = "",
    var signalValue: Double = 0.0,
    val disabledPathTargets: MutableSet<Int> = mutableSetOf(),
    val pathButtonLabels: MutableMap<Int, String> = mutableMapOf(),
    var shadowTargetId: Int? = null,
    var customSignal: CustomSignalConfig? = null,
    var linkValidationError: String? = null,
    var linkValidationErrorFromAttempt: Boolean = false,
    var signalMinOverride: Double? = null,
    var signalMaxOverride: Double? = null
) : ElementController<BlockView>(
    view = view,
    id = id
) {
    enum class State {
        IDLE,
        IN_PROGRESS,
        SUCCESS,
        FAILED
    }

    enum class Type {
        DELAY,
        RECV,
        SEND,
        CONTAINER,
        AND,
        OR,
        XOR,
        LOG,
        NOT,
        CLIENT_CONNECTED,
        CLIENT_DISCONNECTED,
        START,
        PATH_ROUTER,
        SHADOW,
        VARIABLE_WRITE,
        SEND_OBD,
        SEND_SIGNAL,
        DEFINE_SIGNAL,
        SIGNAL_MULTIPLEXER
    }

    companion object {
        fun parseEscapedBytes(
            text: String
        ): ByteArray {
            val output =
                java.io.ByteArrayOutputStream()

            var i = 0

            while (i < text.length) {
                val c = text[i]

                if (c != '\\') {
                    output.write(c.code)
                    i++
                    continue
                }

                if (i + 1 >= text.length) {
                    output.write('\\'.code)
                    i++
                    continue
                }

                when (text[i + 1]) {
                    'r' -> {
                        output.write('\r'.code)
                        i += 2
                    }

                    'n' -> {
                        output.write('\n'.code)
                        i += 2
                    }

                    't' -> {
                        output.write('\t'.code)
                        i += 2
                    }

                    '\\' -> {
                        output.write('\\'.code)
                        i += 2
                    }

                    '0' -> {
                        output.write(0)
                        i += 2
                    }

                    'x' -> {
                        if (i + 3 < text.length) {
                            val hex =
                                text.substring(
                                    i + 2,
                                    i + 4
                                )

                            val value =
                                hex.toIntOrNull(16)

                            if (value != null) {
                                output.write(value)
                                i += 4
                            } else {
                                output.write('\\'.code)
                                i++
                            }
                        } else {
                            output.write('\\'.code)
                            i++
                        }
                    }

                    else -> {
                        /*
                         * Preserve unknown escapes.
                         * Example: "\q" remains "\q".
                         */
                        output.write('\\'.code)
                        i++
                    }
                }
            }

            return output.toByteArray()
        }

        fun fromJson(
            jsonBlock: JSONObject,
            id: Int,
            parseErrorHandler: ((String) -> Unit)?
        ): BlockController? {
            val typeString =
                jsonBlock.getString("type")

            val type =
                when (typeString) {
                    "delay" -> Type.DELAY
                    "recv" -> Type.RECV
                    "send" -> Type.SEND
                    "send_obd" -> Type.SEND_OBD
                    "send_signal" -> Type.SEND_SIGNAL
                    "define_signal" -> Type.DEFINE_SIGNAL
                    "signal_multiplexer" -> Type.SIGNAL_MULTIPLEXER
                    "container" -> Type.CONTAINER
                    "and" -> Type.AND
                    "or" -> Type.OR
                    "xor" -> Type.XOR
                    "not" -> Type.NOT
                    "log" -> Type.LOG
                    "client_connected" -> Type.CLIENT_CONNECTED
                    "client_disconnected" -> Type.CLIENT_DISCONNECTED
                    "start" -> Type.START
                    "path_router" -> Type.PATH_ROUTER
                    "shadow" -> Type.SHADOW
                    "variable_write" -> Type.VARIABLE_WRITE
                    else -> {
                        parseErrorHandler?.invoke(
                            "Unknown block type: $typeString"
                        )
                        return null
                    }
                }

            val blockContent =
                jsonBlock.getJSONObject("content")

            return when (type) {
                BlockController.Type.SHADOW -> {
                    BlockController(
                        type = type,
                        shadowTargetId = blockContent.optInt("targetId", -1).takeIf { it > 0 },
                        id = id
                    )
                }
                BlockController.Type.START -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString(
                            "name",
                            "Start"
                        ),
                        id = id
                    )
                }
                BlockController.Type.PATH_ROUTER -> {
                    val disabledPaths = blockContent.optJSONArray("disabledPaths")
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Path router"),
                        disabledPathTargets = mutableSetOf<Int>().apply {
                            if (disabledPaths != null) {
                                for (index in 0 until disabledPaths.length()) {
                                    add(disabledPaths.optInt(index))
                                }
                            }
                        },
                        pathButtonLabels = mutableMapOf<Int, String>().apply {
                            val labels = blockContent.optJSONObject("buttonLabels")
                            if (labels != null) {
                                val keys = labels.keys()
                                while (keys.hasNext()) {
                                    val key = keys.next()
                                    key.toIntOrNull()?.let { put(it, labels.optString(key)) }
                                }
                            }
                        },
                        id = id
                    )
                }
                BlockController.Type.DELAY -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                10
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Delay"
                            ),
                        id = id
                    )
                }
                BlockController.Type.LOG -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Log"),
                        text = blockContent.optString("text", ""),
                        logLevel = LogLevel.valueOf(blockContent.optString("level", "DEBUG").uppercase()),
                        id = id
                    )
                }
                BlockController.Type.CLIENT_CONNECTED -> {
                    BlockController(
                        type = type,
                        timeoutMs = blockContent.optInt(
                            "timeoutMs",
                            DEFAULT_TIMEOUT_MS
                        ),
                        name = blockContent.optString(
                            "name",
                            "Client connected"
                        ),
                        id = id
                    )
                }
                BlockController.Type.CLIENT_DISCONNECTED -> {
                    BlockController(
                        type = type,
                        timeoutMs = blockContent.optInt(
                            "timeoutMs",
                            DEFAULT_TIMEOUT_MS
                        ),
                        name = blockContent.optString(
                            "name",
                            "Client disconnected"
                        ),
                        id = id
                    )
                }
                BlockController.Type.RECV -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                DEFAULT_TIMEOUT_MS
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Recv"
                            ),
                        match =
                            blockContent.optString(
                                "match",
                                "regex"
                            ),
                        ignoreCase = blockContent.optBoolean("ignoreCase", false),
                        text =
                            blockContent.optString(
                                "text",
                                ""
                            ),
                        interpretEscapes =
                            blockContent.optBoolean(
                                "interpret_esc",
                                true
                            ),
                        id = id
                    )
                }

                BlockController.Type.SEND -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                DEFAULT_TIMEOUT_MS
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Send"
                            ),
                        text =
                            blockContent.optString(
                                "text",
                                ""
                            ),
                        interpretEscapes =
                            blockContent.optBoolean(
                                "interpret_esc",
                                true
                            ),
                        id = id
                    )
                }

                BlockController.Type.VARIABLE_WRITE -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Write variable"),
                        variableName = blockContent.optString("variable", ""),
                        valueExpression = blockContent.optString("value", ""),
                        id = id
                    )
                }

                BlockController.Type.SEND_OBD -> {
                    val config = blockContent.optJSONObject("customSignal")?.let {
                        CustomSignalConfig(
                            name = it.optString("name", "Signal"),
                            unit = it.optString("unit", ""),
                            min = it.optDouble("min", 0.0),
                            max = it.optDouble("max", 255.0),
                            step = it.optDouble("step", 1.0),
                            byteOffset = it.optInt("byteOffset", 2),
                            bitOffset = it.optInt("bitOffset", 0),
                            bitLength = it.optInt("bitLength", 8),
                            factor = it.optDouble("factor", 1.0),
                            offset = it.optDouble("offset", 0.0),
                            messageType = it.optString("messageType", "OBD")
                        )
                    }
                    ObdResponseBlockController(
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        name = blockContent.optString("name", "Send OBD"),
                        text = blockContent.optString("text", ""),
                        interpretEscapes = blockContent.optBoolean("interpret_esc", false),
                        customSignal = config,
                        signalValue = blockContent.optDouble("signalValue", config?.min ?: 0.0),
                        id = id
                    )
                }

                BlockController.Type.DEFINE_SIGNAL -> {
                    val config = blockContent.optJSONObject("customSignal")?.let {
                        CustomSignalConfig(
                            name = it.optString("name", "Signal"),
                            unit = it.optString("unit", ""),
                            min = it.optDouble("min", 0.0),
                            max = it.optDouble("max", 255.0),
                            step = it.optDouble("step", 1.0),
                            byteOffset = it.optInt("byteOffset", 2),
                            bitOffset = it.optInt("bitOffset", 0),
                            bitLength = it.optInt("bitLength", 8),
                            factor = it.optDouble("factor", 1.0),
                            offset = it.optDouble("offset", 0.0),
                            messageType = "OBD"
                        )
                    } ?: CustomSignalConfig()
                    DefineSignalBlockController(
                        name = blockContent.optString("name", "Custom Vehicle Signal"),
                        text = blockContent.optString("text", "410000"),
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        customSignal = config,
                        signalValue = blockContent.optDouble("signalValue", config.min),
                        id = id
                    )
                }

                BlockController.Type.SIGNAL_MULTIPLEXER -> {
                    SignalMultiplexerBlockController(
                        name = blockContent.optString("name", "Signal multiplexer"),
                        text = blockContent.optString("text", ""),
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        id = id
                    )
                }

                BlockController.Type.SEND_SIGNAL -> {
                    SignalSendBlockController(
                        name = blockContent.optString("name", "Send signal"),
                        signalPath = blockContent.optString("signalPath", ""),
                        signalValue = blockContent.optDouble("signalValue", 0.0),
                        signalMinOverride = if (blockContent.has("signalMin")) blockContent.optDouble("signalMin") else null,
                        signalMaxOverride = if (blockContent.has("signalMax")) blockContent.optDouble("signalMax") else null,
                        id = id
                    )
                }

                BlockController.Type.CONTAINER -> {
                    val children =
                        mutableListOf<Int>()

                    val jsonChildren =
                        blockContent.optJSONArray(
                            "blocks"
                        )

                    if (jsonChildren != null) {
                        for (
                            j in 0 until jsonChildren.length()
                        ) {
                            children.add(
                                jsonChildren.getInt(j)
                            )
                        }
                    }

                    BlockController(
                        type = type,
                        name =
                            blockContent.optString(
                                "name",
                                ""
                            ),
                        children = children,
                        id = id
                    )
                }

                BlockController.Type.AND,
                BlockController.Type.OR,
                BlockController.Type.XOR,
                BlockController.Type.NOT -> {
                    BlockController(
                        type = type,
                        name =
                            blockContent.optString(
                                "name",
                                type.name
                            ),
                        id = id
                    )
                }
            }
        }
    }

    fun resolveShadowTarget(): BlockController? {
        if (type != Type.SHADOW) return null
        val targetId = shadowTargetId ?: return null
        return view?.parentView?.model?.blocks?.find {
            it.id == targetId && it.type != Type.SHADOW
        }
    }

    fun contentBlock(): BlockController {
        return resolveShadowTarget() ?: this
    }

    fun resetState() {
        state = State.IDLE
    }

    fun onDataChanged() {
        view!!.parentView.model!!.onDataChanged()
    }

    fun viewRefresh() {
        view!!.parentView.refresh()
    }

    fun recvMatches(
        received: ByteArray,
        expectedText: String = text
    ): Boolean {
        val expected =
            if (interpretEscapes) {
                parseEscapedBytes(expectedText)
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
                            parseEscapedBytes(expectedText)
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

    public fun logDebug(
        message: String
    ) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "sim.serial.BlockController",
                message
            )
        }
    }

    fun toJson(): JSONObject {
        val jsonBlock =
            JSONObject()

        jsonBlock.put(
            "id",
            id
        )

        when (type) {
            BlockController.Type.SHADOW -> {
                jsonBlock.put("type", "shadow")
                val value = JSONObject()
                value.put("targetId", shadowTargetId)
                jsonBlock.put("content", value)
            }
            BlockController.Type.START -> {
                jsonBlock.put("type", "start")

                val value = JSONObject()
                value.put("name", name)

                jsonBlock.put("content", value)
            }
            BlockController.Type.PATH_ROUTER -> {
                jsonBlock.put("type", "path_router")

                val value = JSONObject()
                value.put("name", name)
                val disabledPaths = JSONArray()
                disabledPathTargets.sorted().forEach(disabledPaths::put)
                value.put("disabledPaths", disabledPaths)
                val buttonLabels = JSONObject()
                pathButtonLabels.toSortedMap().forEach { (targetId, label) ->
                    buttonLabels.put(targetId.toString(), label)
                }
                value.put("buttonLabels", buttonLabels)

                jsonBlock.put("content", value)
            }

            BlockController.Type.AND,
            BlockController.Type.OR,
            BlockController.Type.XOR,
            BlockController.Type.NOT -> {
                jsonBlock.put(
                    "type",
                    type.name.lowercase()
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }
            BlockController.Type.LOG -> {
                jsonBlock.put("type", "log")

                val value = JSONObject()
                value.put("name", name)
                value.put("text", text)
                value.put("level", logLevel.name.lowercase())

                jsonBlock.put("content", value)
            }
            BlockController.Type.CLIENT_CONNECTED -> {
                jsonBlock.put("type", "client_connected")

                val value = JSONObject()
                value.put("name", name)
                value.put("timeoutMs", timeoutMs)

                jsonBlock.put("content", value)
            }
            BlockController.Type.CLIENT_DISCONNECTED -> {
                jsonBlock.put("type", "client_disconnected")

                val value = JSONObject()
                value.put("name", name)
                value.put("timeoutMs", timeoutMs)

                jsonBlock.put("content", value)
            }
            BlockController.Type.DELAY -> {
                jsonBlock.put(
                    "type",
                    "delay"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.RECV -> {
                jsonBlock.put(
                    "type",
                    "recv"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                value.put(
                    "match",
                    match
                )

                value.put(
                    "ignoreCase",
                    ignoreCase
                )

                value.put(
                    "text",
                    text
                )

                value.put(
                    "interpret_esc",
                    interpretEscapes
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.SEND,
            BlockController.Type.SEND_OBD,
            BlockController.Type.SIGNAL_MULTIPLEXER -> {
                jsonBlock.put(
                    "type",
                    when (type) {
                        BlockController.Type.SEND_OBD -> "send_obd"
                        BlockController.Type.SIGNAL_MULTIPLEXER -> "signal_multiplexer"
                        else -> "send"
                    }
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                value.put(
                    "text",
                    text
                )

                value.put(
                    "interpret_esc",
                    interpretEscapes
                )
                if (type == BlockController.Type.SEND_OBD && customSignal != null) {
                    val config = customSignal!!
                    value.put("signalValue", signalValue)
                    value.put("customSignal", JSONObject().apply {
                        put("name", config.name)
                        put("unit", config.unit)
                        put("min", config.min)
                        put("max", config.max)
                        put("step", config.step)
                        put("byteOffset", config.byteOffset)
                        put("bitOffset", config.bitOffset)
                        put("bitLength", config.bitLength)
                        put("factor", config.factor)
                        put("offset", config.offset)
                        put("messageType", config.messageType)
                    })
                }

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.SEND_SIGNAL -> {
                jsonBlock.put("type", "send_signal")

                val value = JSONObject()
                value.put("name", name)
                value.put("signalPath", signalPath)
                value.put("signalValue", signalValue)
                signalMinOverride?.let { value.put("signalMin", it) }
                signalMaxOverride?.let { value.put("signalMax", it) }

                jsonBlock.put("content", value)
            }

            BlockController.Type.DEFINE_SIGNAL -> {
                jsonBlock.put("type", "define_signal")
                val config = requireNotNull(customSignal)
                val value = JSONObject()
                value.put("name", name)
                value.put("text", text)
                value.put("timeoutMs", timeoutMs)
                value.put("signalValue", signalValue)
                value.put("customSignal", JSONObject().apply {
                    put("name", config.name)
                    put("unit", config.unit)
                    put("min", config.min)
                    put("max", config.max)
                    put("step", config.step)
                    put("byteOffset", config.byteOffset)
                    put("bitOffset", config.bitOffset)
                    put("bitLength", config.bitLength)
                    put("factor", config.factor)
                    put("offset", config.offset)
                    put("messageType", "OBD")
                })
                jsonBlock.put("content", value)
            }

            BlockController.Type.VARIABLE_WRITE -> {
                jsonBlock.put("type", "variable_write")

                val value = JSONObject()
                value.put("name", name)
                value.put("variable", variableName)
                value.put("value", valueExpression)

                jsonBlock.put("content", value)
            }

            BlockController.Type.CONTAINER -> {
                jsonBlock.put(
                    "type",
                    "container"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                val childrenJson =
                    JSONArray()

                for (child in children) {
                    childrenJson.put(child)
                }

                value.put(
                    "blocks",
                    childrenJson
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }
        }

        /*
         * View position.
         *
         * x/y remain in the block's current coordinate system:
         * root blocks use world coordinates,
         * child blocks use coordinates relative to their container.
         */
        val blockView =
            view

        if (blockView != null) {
            val view =
                JSONObject()

            view.put(
                "x",
                blockView.x
            )

            view.put(
                "y",
                blockView.y
            )

            jsonBlock.put(
                "view",
                view
            )
        }

        jsonBlock.put(
            "type",
            when (type) {
                Type.PATH_ROUTER -> "path_router"
                Type.SHADOW -> "shadow"
                else -> type.name.lowercase()
            }
        )

        return jsonBlock
    }
    
    private fun editLog() {
        val layout = android.view.LayoutInflater
            .from(view!!.context)
            .inflate(
                R.layout.sim_customserial_edit_log,
                null
            )

        val level = layout.findViewById<Spinner>(
            R.id.sim_customserial_edit_log_level
        )

        val message = layout.findViewById<EditText>(
            R.id.sim_customserial_edit_log_text
        )

        val levels = LogLevel.entries

        level.setSelection(
            levels.indexOf(logLevel).coerceAtLeast(0)
        )

        message.setText(text)

        android.app.AlertDialog.Builder(view!!.context)
            .setTitle(name.ifBlank { "Log" })
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                logLevel = levels[level.selectedItemPosition]
                text = message.text.toString()
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    public fun edit() {
        if (type == Type.SHADOW) {
            resolveShadowTarget()?.edit()
            return
        }
        when (type) {
            Type.START -> {
            }
            Type.DELAY ->
                editDelay()

            Type.LOG -> editLog()
            Type.RECV ->
                editReceive()

            Type.SEND,
            Type.SEND_OBD ->
                editSend()

            Type.DEFINE_SIGNAL -> editDefineSignal()
            Type.SIGNAL_MULTIPLEXER -> editSignalMultiplexer()

            Type.SEND_SIGNAL ->
                editSignal()

            Type.VARIABLE_WRITE ->
                editVariableWrite()

            Type.CONTAINER ->
                editContainer()
            Type.CLIENT_CONNECTED,
            Type.CLIENT_DISCONNECTED ->
                editClientConnectionState()
            Type.PATH_ROUTER ->
                editPathRouter()
            Type.SHADOW,
            Type.AND,
            Type.OR,
            Type.XOR,
            Type.NOT -> {

            }
        }
    }

    private fun editPathRouter() {
        val context = view!!.context
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(name)
        }
        layout.addView(
            input,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val buttonInputs = view!!.getPathRouterTargets().mapIndexed { index, target ->
            val buttonInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setSingleLine(true)
                hint = "Button " + (index + 1)
                setText(pathButtonLabels[target.id] ?: (index + 1).toString())
            }
            layout.addView(TextView(context).apply { text = "Outgoing path " + (index + 1) })
            layout.addView(
                buttonInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            target.id to buttonInput
        }

        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_path_router)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                name = input.text.toString()
                pathButtonLabels.clear()
                buttonInputs.forEachIndexed { index, (targetId, buttonInput) ->
                    val label = buttonInput.text.toString().trim()
                    if (label.isNotEmpty() && label != (index + 1).toString()) {
                        pathButtonLabels[targetId] = label
                    }
                }
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editClientConnectionState() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_client_connection_state,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_client_connection_state_timeout
            )

        input.setText(
            timeoutMs.toString()
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_client_connection_state
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                timeoutMs =
                    input.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }
    private fun editDelay() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_delay,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_delay_timeout
            )

        input.setText(
            timeoutMs.toString()
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_delay
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                timeoutMs =
                    input.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    private fun editReceive() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_recv,
                    null
                )

        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_recv_timeout
            )

        timeout.setText(
            this@BlockController.timeoutMs
                .toString()
        )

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

        initial_text.setText(
            this@BlockController.text
        )

        val ignore_case =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_ignore_case
            )

        ignore_case.isChecked =
            this@BlockController.ignoreCase

        val escapes =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_interpret_escapes
            )

        escapes.isChecked =
            interpretEscapes
        if (type == Type.SEND_OBD) {
            escapes.visibility = android.view.View.GONE
        }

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
                timeoutMs =
                    timeout.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                match =
                    if (
                        mode.selectedItemPosition == 1
                    ) {
                        "regex"
                    } else {
                        "exact"
                    }

                text =
                    initial_text.text.toString()

                ignoreCase =
                    ignore_case.isChecked

                interpretEscapes =
                    escapes.isChecked

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    fun isGate(): Boolean {
        return when (type) {
            BlockController.Type.AND,
            BlockController.Type.OR,
            BlockController.Type.XOR,
            BlockController.Type.NOT,
            BlockController.Type.SIGNAL_MULTIPLEXER -> true

            else -> false
        }
    }
    
    fun getSignal(): SimSignal? {
        return try {
            libautodiag.getSimSignals().firstOrNull { it.path == signalPath }
        } catch (_: Exception) {
            null
        }
    }

    fun hasSignalSlider(): Boolean =
        (type == Type.SEND_SIGNAL && getSignal() != null) ||
            (type == Type.SEND_OBD && customSignal != null) ||
            (type == Type.DEFINE_SIGNAL && customSignal != null)

    fun getSignalMin(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.min
        else getSignal()?.let { signalMinOverride ?: it.min }
    fun getSignalMax(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.max
        else getSignal()?.let { signalMaxOverride ?: it.max }
    fun getSignalStep(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.step else getSignal()?.step
    fun getSignalUnit(): String? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.unit else getSignal()?.unit

    fun getSignalDisplayName(context: Context): String {
        customSignal?.let { return it.name }
        val signal = getSignal() ?: return signalPath
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }

    fun setSignalRange(min: Double, max: Double) {
        require(min.isFinite() && max.isFinite() && min <= max) {
            "Signal minimum and maximum must be finite and minimum must not exceed maximum."
        }
        signalMinOverride = min
        signalMaxOverride = max
        updateSignalValue(signalValue)
    }

    fun updateSignalValue(value: Double) {
        val min = getSignalMin() ?: return
        val max = getSignalMax() ?: return
        val step = getSignalStep()?.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
        val clamped = value.coerceIn(min, max)
        signalValue = (min + kotlin.math.round((clamped - min) / step) * step).coerceIn(min, max)
        view?.parentView?.refresh()
    }

    private fun editSignal() {
        val signals = try {
            libautodiag.getSimSignals().sortedBy { it.name.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }

        if (signals.isEmpty()) {
            android.app.AlertDialog.Builder(view!!.context)
                .setTitle(R.string.sim_custom_serial_script_block_name_send_signal)
                .setMessage(R.string.sim_custom_serial_script_signal_unavailable)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val context = view!!.context
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val choices = Spinner(context)
        choices.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_item,
            signals.map {
                val label = getSignalDisplayNameFor(context, it)
                if (it.unit.isNullOrBlank()) label else "$label (${it.unit})"
            }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        val rangeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val minInput = EditText(context).apply {
            hint = "Minimum"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
        }
        val maxInput = EditText(context).apply {
            hint = "Maximum"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
        }
        rangeRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Minimum" })
            addView(minInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rangeRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Maximum" })
            addView(maxInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val rangeError = TextView(context)
        val valueText = TextView(context)
        val slider = SeekBar(context)
        layout.addView(choices)
        layout.addView(rangeRow)
        layout.addView(rangeError)
        layout.addView(valueText)
        layout.addView(slider)

        var selectedSignal = signals.firstOrNull { it.path == signalPath } ?: signals.first()
        var selectedValue = signalValue
        var selectedMin = signalMinOverride ?: selectedSignal.min
        var selectedMax = signalMaxOverride ?: selectedSignal.max
        var configuringSignal = false
        var updatingSlider = false

        fun formatNumber(value: Double): String =
            if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

        fun refreshRange(): Boolean {
            val min = minInput.text.toString().trim().toDoubleOrNull()
            val max = maxInput.text.toString().trim().toDoubleOrNull()
            minInput.error = null
            maxInput.error = null
            rangeError.text = ""

            if (min == null || !min.isFinite()) {
                minInput.error = "Enter a valid minimum"
                slider.isEnabled = false
                return false
            }
            if (max == null || !max.isFinite()) {
                maxInput.error = "Enter a valid maximum"
                slider.isEnabled = false
                return false
            }
            if (min > max) {
                rangeError.text = "Minimum must not exceed maximum"
                slider.isEnabled = false
                return false
            }

            selectedMin = min
            selectedMax = max
            selectedValue = selectedValue.coerceIn(selectedMin, selectedMax)
            val step = selectedSignal.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
            val stepCount = kotlin.math.ceil((selectedMax - selectedMin) / step)
                .coerceIn(0.0, 100000.0).toInt()
            updatingSlider = true
            slider.isEnabled = true
            slider.max = stepCount
            slider.progress = kotlin.math.round((selectedValue - selectedMin) / step)
                .toInt().coerceIn(0, stepCount)
            selectedValue = (selectedMin + slider.progress * step).coerceAtMost(selectedMax)
            updatingSlider = false
            valueText.text = formatSignalValue(selectedSignal, selectedValue)
            return true
        }

        fun configureSignal(signal: SimSignal) {
            configuringSignal = true
            val isCurrentSignal = signal.path == signalPath
            selectedSignal = signal
            selectedMin = if (isCurrentSignal) signalMinOverride ?: signal.min else signal.min
            selectedMax = if (isCurrentSignal) signalMaxOverride ?: signal.max else signal.max
            selectedValue = if (isCurrentSignal) {
                signalValue
            } else {
                val current = try {
                    SimGeneratorGuiManager.getSignalValue(signal.path)
                } catch (_: Exception) {
                    Double.NaN
                }
                if (current.isNaN()) signal.min else current
            }
            minInput.setText(formatNumber(selectedMin))
            maxInput.setText(formatNumber(selectedMax))
            configuringSignal = false
            refreshRange()
        }

        minInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!configuringSignal) refreshRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        maxInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!configuringSignal) refreshRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider || !slider.isEnabled) return
                val step = selectedSignal.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
                selectedValue = (selectedMin + progress * step).coerceAtMost(selectedMax)
                valueText.text = formatSignalValue(selectedSignal, selectedValue)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })

        choices.setSelection(signals.indexOf(selectedSignal).coerceAtLeast(0))
        choices.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, item: android.view.View?, position: Int, id: Long) {
                if (position in signals.indices && signals[position].path != selectedSignal.path) {
                    configureSignal(signals[position])
                }
            }
        }
        configureSignal(selectedSignal)

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_send_signal)
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshRange()) return@setOnClickListener
                signalPath = selectedSignal.path
                setSignalRange(selectedMin, selectedMax)
                updateSignalValue(selectedValue)
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun getSignalDisplayNameFor(context: Context, signal: SimSignal): String {
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }

    private fun formatSignalValue(signal: SimSignal, value: Double): String {
        val shown = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
        return if (signal.unit.isNullOrBlank()) shown else "$shown ${signal.unit}"
    }

    private fun editSend() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_send,
                    null
                )

        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_timeout
            )

        timeout.setText(
            this@BlockController.timeoutMs
                .toString()
        )

        val initial_text_label =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_send_text_label
            )

        val initial_text =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_text
            )

        initial_text.setText(
            this@BlockController.text
        )

        val hexValidationError = TextView(view!!.context).apply {
            setTextColor(0xffb00020.toInt())
            textSize = 12f
            visibility = android.view.View.GONE
        }

        if (type == Type.SEND_OBD) {
            initial_text_label.setText(R.string.sim_customserial_edit_send_hex_text_label)
            layout.addView(hexValidationError, layout.indexOfChild(initial_text) + 1)

            fun updateHexValidation() {
                val error = validateObdHexAscii(initial_text.text.toString(), allowExpressions = true)
                hexValidationError.text = when (error) {
                    HexAsciiValidationError.EMPTY ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_empty)
                    HexAsciiValidationError.INVALID_CHARACTERS ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_invalid_characters)
                    HexAsciiValidationError.ODD_LENGTH ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_odd_length)
                    null -> ""
                }
                hexValidationError.visibility =
                    if (error == null) android.view.View.GONE else android.view.View.VISIBLE
            }

            initial_text.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateHexValidation()
                }

                override fun afterTextChanged(s: Editable?) {}
            })
            updateHexValidation()
        }

        val escapes =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_send_interpret_escapes
            )

        escapes.isChecked =
            interpretEscapes
        if (type == Type.SIGNAL_MULTIPLEXER) {
            timeout.visibility = android.view.View.GONE
        }
        if (type == Type.SEND_OBD || type == Type.SIGNAL_MULTIPLEXER) {
            escapes.visibility = android.view.View.GONE
        }
        if (type == Type.SIGNAL_MULTIPLEXER) {
            initial_text.visibility = android.view.View.GONE
        }

        val dialog = android.app.AlertDialog.Builder(view!!.context)
            .setTitle(
                when (type) {
                    Type.SEND_OBD -> R.string.sim_custom_serial_script_block_name_send_obd
                    Type.SIGNAL_MULTIPLEXER -> R.string.sim_custom_serial_script_block_name_signal_multiplexer
                    else -> R.string.sim_custom_serial_script_send
                }
            )
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (type == Type.SEND_OBD && validateObdHexAscii(initial_text.text.toString(), allowExpressions = true) != null) {
                    val error = validateObdHexAscii(initial_text.text.toString(), allowExpressions = true)
                    hexValidationError.text = when (error) {
                        HexAsciiValidationError.EMPTY ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_empty)
                        HexAsciiValidationError.INVALID_CHARACTERS ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_invalid_characters)
                        HexAsciiValidationError.ODD_LENGTH ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_odd_length)
                        null -> ""
                    }
                    hexValidationError.visibility = android.view.View.VISIBLE
                    return@setOnClickListener
                }

                timeoutMs =
                    timeout.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                text = initial_text.text.toString()
                interpretEscapes = escapes.isChecked
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun editCustomSignal() {
        val context = view!!.context
        val previousConfig = customSignal
        val current = previousConfig ?: CustomSignalConfig()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val enabled = CheckBox(context).apply {
            text = "Enable custom signal"
            isChecked = true
        }
        layout.addView(enabled)
        val fields = linkedMapOf<String, EditText>()
        fun addField(key: String, label: String, value: String, numeric: Boolean = true) {
            layout.addView(TextView(context).apply { text = label })
            val input = EditText(context).apply {
                inputType = if (numeric) {
                    InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                }
                setSingleLine(true)
                setText(value)
            }
            fields[key] = input
            layout.addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        addField("name", "Signal name", current.name, false)
        addField("unit", "Unit", current.unit, false)
        addField("min", "Minimum", current.min.toString())
        addField("max", "Maximum", current.max.toString())
        addField("step", "Slider step", current.step.toString())
        addField("byteOffset", "Response byte offset (0-based)", current.byteOffset.toString())
        addField("bitOffset", "Bit offset (LSB first, 0-7)", current.bitOffset.toString())
        addField("bitLength", "Bit length (1-32)", current.bitLength.toString())
        addField("factor", "Physical value = raw × factor + offset", current.factor.toString())
        addField("offset", "Physical value offset", current.offset.toString())

        android.app.AlertDialog.Builder(context)
            .setTitle("Custom OBD signal")
            .setView(android.widget.ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!enabled.isChecked) {
                    customSignal = null
                    signalValue = 0.0
                } else {
                    try {
                        val config = CustomSignalConfig(
                            name = fields.getValue("name").text.toString().trim().ifBlank { "Signal" },
                            unit = fields.getValue("unit").text.toString().trim(),
                            min = fields.getValue("min").text.toString().toDouble(),
                            max = fields.getValue("max").text.toString().toDouble(),
                            step = fields.getValue("step").text.toString().toDouble(),
                            byteOffset = fields.getValue("byteOffset").text.toString().toInt(),
                            bitOffset = fields.getValue("bitOffset").text.toString().toInt(),
                            bitLength = fields.getValue("bitLength").text.toString().toInt(),
                            factor = fields.getValue("factor").text.toString().toDouble(),
                            offset = fields.getValue("offset").text.toString().toDouble()
                        )
                        require(config.min.isFinite() && config.max.isFinite() && config.min <= config.max) {
                            "Minimum and maximum must be finite and minimum must not exceed maximum."
                        }
                        require(config.step > 0.0 && config.step.isFinite()) { "Slider step must be positive." }
                        require(config.factor != 0.0 && config.factor.isFinite() && config.offset.isFinite()) {
                            "Factor must be finite and non-zero; offset must be finite."
                        }
                        require(config.byteOffset >= 0 && config.bitOffset in 0..7 && config.bitLength in 1..32) {
                            "Response byte offset must be non-negative, bit offset 0-7 and bit length 1-32."
                        }
                        customSignal = config
                        updateSignalValue(if (previousConfig != null) signalValue else config.min)
                        onDataChanged()
                    } catch (error: Exception) {
                        android.app.AlertDialog.Builder(context)
                            .setTitle("Invalid custom signal")
                            .setMessage(error.message ?: "Invalid signal configuration.")
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                }
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editSignalMultiplexer() {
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
            hint = "Name"
        }
        val timeoutInput = EditText(context).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(timeoutMs.toString())
            hint = "Timeout (ms)"
        }
        val targetsLabel = TextView(context).apply {
            text = "Targets"
        }
        val targets = TextView(context).apply {
            text = sources.takeIf { it.isNotEmpty() }?.joinToString("\n") { it.name.ifBlank { it.type.name } }
                ?: "No linked signals"
        }
        val error = TextView(context).apply {
            text = linkValidationError.orEmpty()
            setTextColor(android.graphics.Color.RED)
            visibility = if (text.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
        }
        layout.addView(nameInput)
        layout.addView(TextView(context).apply { text = "Timeout (ms)" })
        layout.addView(timeoutInput)
        layout.addView(targetsLabel)
        layout.addView(targets)
        layout.addView(error)
        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_signal_multiplexer)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                name = nameInput.text.toString().trim().ifBlank { "Signal multiplexer" }
                timeoutMs = timeoutInput.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                linkValidationError = null
                linkValidationErrorFromAttempt = false
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editDefineSignal() {
        val context = view!!.context
        val current = customSignal ?: CustomSignalConfig()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18)
        }
        val fields = linkedMapOf<String, EditText>()
        val errors = linkedMapOf<String, TextView>()

        fun addFieldRow(vararg definitions: Triple<String, String, String>) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for ((key, label, value) in definitions) {
                val column = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(4)
                }
                column.addView(TextView(context).apply {
                    text = label
                    textSize = 12f
                })
                val input = EditText(context).apply {
                    setSingleLine(true)
                    inputType = if (key == "name" || key == "unit" || key == "example") {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    } else {
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                    }
                    setText(value)
                }
                val error = TextView(context).apply {
                    setTextColor(android.graphics.Color.RED)
                    textSize = 10f
                }
                fields[key] = input
                errors[key] = error
                column.addView(input)
                column.addView(error)
                row.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            layout.addView(row)
        }

        addFieldRow(
            Triple("name", "Name", current.name),
            Triple("unit", "Unit", current.unit)
        )
        addFieldRow(Triple("timeout", "Timeout (ms)", timeoutMs.toString()))
        addFieldRow(Triple("example", "Example response", text.ifBlank { "410000" }))
        val valueLabel = TextView(context).apply {
            textSize = 14f
        }
        val slider = SeekBar(context)
        val preview = TextView(context).apply {
            textSize = 13f
        }
        layout.addView(valueLabel)
        layout.addView(slider)
        layout.addView(TextView(context).apply {
            text = "Preview"
            textSize = 12f
        })
        layout.addView(preview)

        addFieldRow(
            Triple("min", "Minimum", current.min.toString()),
            Triple("max", "Maximum", current.max.toString())
        )
        addFieldRow(
            Triple("step", "Slider step", current.step.toString()),
            Triple("factor", "Factor", current.factor.toString())
        )
        addFieldRow(
            Triple("offset", "Physical offset", current.offset.toString()),
            Triple("byteOffset", "Byte offset", current.byteOffset.toString())
        )
        addFieldRow(
            Triple("bitOffset", "Bit offset", current.bitOffset.toString()),
            Triple("bitLength", "Bit span", current.bitLength.toString())
        )

        var selectedValue = signalValue
        var activeConfig: CustomSignalConfig? = null
        var activeBase: ByteArray? = null
        var updatingSlider = false

        fun parsedConfig(): Pair<CustomSignalConfig?, MutableMap<String, String>> {
            val validation = mutableMapOf<String, String>()
            fun number(key: String): Double? = fields[key]?.text?.toString()?.trim()?.toDoubleOrNull()
                ?.takeIf { it.isFinite() } ?: run {
                    validation[key] = "Enter a valid number"
                    null
                }
            fun integer(key: String): Int? = fields[key]?.text?.toString()?.trim()?.toIntOrNull()
                ?: run {
                    validation[key] = "Enter an integer"
                    null
                }
            val min = number("min")
            val max = number("max")
            val step = number("step")
            val factor = number("factor")
            val offset = number("offset")
            val byteOffset = integer("byteOffset")
            val bitOffset = integer("bitOffset")
            val bitLength = integer("bitLength")
            if (min == null || max == null || step == null || factor == null || offset == null ||
                byteOffset == null || bitOffset == null || bitLength == null
            ) return Pair(null, validation)
            val config = CustomSignalConfig(
                name = fields.getValue("name").text.toString().trim().ifBlank { "Signal" },
                unit = fields.getValue("unit").text.toString().trim(),
                min = min,
                max = max,
                step = step,
                byteOffset = byteOffset,
                bitOffset = bitOffset,
                bitLength = bitLength,
                factor = factor,
                offset = offset,
                messageType = "OBD"
            )
            if (min > max) validation["max"] = "Maximum must be greater than or equal to minimum"
            if (step <= 0.0) validation["step"] = "Step must be greater than zero"
            if (factor == 0.0) validation["factor"] = "Factor must not be zero"
            if (byteOffset < 0) validation["byteOffset"] = "Byte offset must be non-negative"
            if (bitOffset !in 0..7) validation["bitOffset"] = "Bit offset must be between 0 and 7"
            if (bitLength !in 1..32) validation["bitLength"] = "Bit span must be between 1 and 32"
            if (bitLength in 1..32 && factor != 0.0) {
                val rawLimit = (1L shl bitLength) - 1L
                val minRaw = (min - offset) / factor
                val maxRaw = (max - offset) / factor
                if (minRaw < 0.0 || minRaw > rawLimit.toDouble()) {
                    validation["min"] = "Minimum is outside the 0–$rawLimit raw range"
                }
                if (maxRaw < 0.0 || maxRaw > rawLimit.toDouble()) {
                    validation["max"] = "Maximum exceeds the $bitLength-bit raw limit of $rawLimit"
                }
            }
            return Pair(config, validation)
        }

        fun parseExample(): ByteArray? {
            val input = fields.getValue("example").text.toString()
                .replace("0x", "", ignoreCase = true)
                .replace(Regex("[\\s,;:_-]"), "")
            if (input.isEmpty() || input.length % 2 != 0 ||
                !input.all { it in "0123456789abcdefABCDEF" }
            ) return null
            return ByteArray(input.length / 2) { index ->
                input.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        }

        fun refreshPreview(): Boolean {
            val (config, validation) = parsedConfig()
            val base = parseExample()
            if (base == null) validation["example"] = "Enter an even number of hexadecimal digits"
            if (config != null && validation.isEmpty() && base != null) {
                try {
                    config.mask(base.size)
                    if (config.mask(base.size).take(2).any { it.toInt() != 0 }) {
                        validation["byteOffset"] = "OBD service and PID bytes cannot be modified"
                    }
                } catch (error: Exception) {
                    val message = error.message ?: "Bit range exceeds the example response"
                    val field = if (message.contains("exceeds")) "byteOffset" else "bitLength"
                    validation[field] = message
                }
            }
            for ((key, label) in errors) {
                label.text = validation[key].orEmpty()
            }
            val valid = validation.isEmpty() && config != null && base != null
            if (!valid) {
                activeConfig = null
                activeBase = null
                slider.isEnabled = false
                valueLabel.text = "Invalid signal configuration"
                preview.text = "Unavailable"
                return false
            }
            val validConfig = config ?: return false
            val validBase = base ?: return false
            activeConfig = validConfig
            activeBase = validBase
            val count = kotlin.math.floor((validConfig.max - validConfig.min) / validConfig.step + 1e-9)
                .toInt().coerceIn(0, 100000)
            val clamped = selectedValue.coerceIn(validConfig.min, validConfig.max)
            selectedValue = (validConfig.min + kotlin.math.round((clamped - validConfig.min) / validConfig.step) * validConfig.step)
                .coerceIn(validConfig.min, validConfig.max)
            updatingSlider = true
            slider.max = count
            slider.progress = kotlin.math.round((selectedValue - validConfig.min) / validConfig.step)
                .toInt().coerceIn(0, count)
            slider.isEnabled = count > 0
            updatingSlider = false
            val shown = if (selectedValue == selectedValue.toLong().toDouble()) selectedValue.toLong().toString() else selectedValue.toString()
            valueLabel.text = "Value: $shown" + validConfig.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            preview.text = try {
                validConfig.apply(validBase, selectedValue).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            } catch (error: Exception) {
                "Invalid: " + (error.message ?: "Cannot build response")
            }
            return true
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshPreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        fields.values.forEach { it.addTextChangedListener(watcher) }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider) return
                val config = activeConfig ?: return
                selectedValue = (config.min + progress * config.step).coerceAtMost(config.max)
                val shown = if (selectedValue == selectedValue.toLong().toDouble()) selectedValue.toLong().toString() else selectedValue.toString()
                valueLabel.text = "Value: $shown" + config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                preview.text = try {
                    config.apply(activeBase ?: return, selectedValue)
                        .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                } catch (error: Exception) {
                    "Invalid: " + (error.message ?: "Cannot build response")
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        refreshPreview()

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle("Custom Vehicle Signal")
            .setView(android.widget.ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshPreview()) return@setOnClickListener
                val config = activeConfig ?: return@setOnClickListener
                text = fields.getValue("example").text.toString()
                timeoutMs = fields.getValue("timeout").text.toString().toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                customSignal = config.copy(messageType = "OBD")
                updateSignalValue(selectedValue)
                linkValidationError = null
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun editVariableWrite() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_variable_write,
                    null
                )

        val variable =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_variable_write_name
            )

        variable.setText(variableName)

        val warning =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_variable_write_warning
            )

        fun updateWarning() {
            warning.visibility = if (
                SerialExpressionEngine.isManagedSpecialVariable(variable.text.toString())
            ) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }
        }

        variable.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateWarning()
            }

            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        updateWarning()

        val value =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_variable_write_value
            )

        value.setText(valueExpression)

        android.app.AlertDialog.Builder(view!!.context)
            .setTitle(R.string.sim_custom_serial_script_block_name_variable_write)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                variableName = variable.text.toString().trim()
                valueExpression = value.text.toString()
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editContainer() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_container,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_container_name
            )

        input.setText(
            this@BlockController.name
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_container
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                name =
                    input.text.toString()

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    // TEMP area
    fun dp(
        amount: Int
    ): Int {
        return view!!
            .parentView!!
            .model!!
            .dp(amount)
    }
    // End TEMP area
}

open class ObdResponseBlockController(
    type: BlockController.Type = BlockController.Type.SEND_OBD,
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    text: String = "",
    interpretEscapes: Boolean = false,
    name: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalPath: String = "",
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig? = null,
    signalMinOverride: Double? = null,
    signalMaxOverride: Double? = null
) : BlockController(
    type = type,
    timeoutMs = timeoutMs,
    text = text,
    interpretEscapes = interpretEscapes,
    name = name,
    view = view,
    parent = parent,
    id = id,
    signalPath = signalPath,
    signalValue = signalValue,
    customSignal = customSignal,
    signalMinOverride = signalMinOverride,
    signalMaxOverride = signalMaxOverride
) {
    fun buildBaseResponsePayload(interpolate: (String) -> String): ByteArray {
        val interpolated = interpolate(text)
        val validationError = validateObdHexAscii(interpolated)
        require(validationError == null) {
            when (validationError) {
                HexAsciiValidationError.EMPTY -> "OBD data must not be empty"
                HexAsciiValidationError.INVALID_CHARACTERS -> "OBD data must contain only hexadecimal ASCII characters"
                HexAsciiValidationError.ODD_LENGTH -> "OBD data must contain complete byte pairs"
                null -> ""
            }
        }
        val input = interpolated
            .replace("0x", "", ignoreCase = true)
            .replace(Regex("[\\s,;:_-]"), "")
        return ByteArray(input.length / 2) { index ->
            input.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    open fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController> = emptyList()
    ): ByteArray {
        val base = buildBaseResponsePayload(interpolate)
        val config = customSignal ?: return base
        updateSignalValue(signalValue)
        return config.apply(base, signalValue)
    }
}

class SignalSendBlockController(
    name: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalPath: String = "",
    signalValue: Double = 0.0,
    signalMinOverride: Double? = null,
    signalMaxOverride: Double? = null
) : ObdResponseBlockController(
    type = BlockController.Type.SEND_SIGNAL,
    name = name,
    view = view,
    parent = parent,
    id = id,
    signalPath = signalPath,
    signalValue = signalValue,
    signalMinOverride = signalMinOverride,
    signalMaxOverride = signalMaxOverride
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        require(getSignal() != null) {
            "Unknown signal: " + signalPath
        }
        updateSignalValue(signalValue)
        return requireNotNull(libautodiag.getObdSignalResponse(signalPath, signalValue)) {
            "Signal has no supported OBD response: " + signalPath
        }
    }
}

class DefineSignalBlockController(
    name: String = "Custom Vehicle Signal",
    text: String = "410000",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig = CustomSignalConfig()
) : ObdResponseBlockController(
    type = BlockController.Type.DEFINE_SIGNAL,
    timeoutMs = timeoutMs,
    name = name,
    text = text,
    view = view,
    parent = parent,
    id = id,
    signalValue = signalValue,
    customSignal = customSignal
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        val config = requireNotNull(customSignal) {
            "Configure the signal before sending its response."
        }
        updateSignalValue(signalValue)
        return config.apply(buildBaseResponsePayload(interpolate), signalValue)
    }
}

class SignalMultiplexerBlockController(
    name: String = "",
    text: String = "",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : ObdResponseBlockController(
    type = BlockController.Type.SIGNAL_MULTIPLEXER,
    timeoutMs = timeoutMs,
    name = name,
    text = text,
    view = view,
    parent = parent,
    id = id
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        return SignalResponseMerger.merge(signalSources.map { it.toSignalMergeSource(interpolate) })
    }
}
) {
                index++
                continue
            }
            if (index + 1 < value.length && value[index + 1] == '

open class BlockController(
    var type: BlockController.Type,
    var timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    var text: String = "",
    var match: String = "regex",
    var ignoreCase: Boolean = true,
    var interpretEscapes: Boolean = true,
    var name: String = "",
    view: BlockView? = null,
    val children: MutableList<Int> = mutableListOf(),
    var parent: BlockController? = null,
    id: Int? = null,
    var state: State = State.IDLE,
    var logLevel: LogLevel = LogLevel.DEBUG,
    var variableName: String = "",
    var valueExpression: String = "",
    var signalPath: String = "",
    var signalValue: Double = 0.0,
    val disabledPathTargets: MutableSet<Int> = mutableSetOf(),
    val pathButtonLabels: MutableMap<Int, String> = mutableMapOf(),
    var shadowTargetId: Int? = null,
    var customSignal: CustomSignalConfig? = null,
    var linkValidationError: String? = null,
    var linkValidationErrorFromAttempt: Boolean = false,
    var signalMinOverride: Double? = null,
    var signalMaxOverride: Double? = null
) : ElementController<BlockView>(
    view = view,
    id = id
) {
    enum class State {
        IDLE,
        IN_PROGRESS,
        SUCCESS,
        FAILED
    }

    enum class Type {
        DELAY,
        RECV,
        SEND,
        CONTAINER,
        AND,
        OR,
        XOR,
        LOG,
        NOT,
        CLIENT_CONNECTED,
        CLIENT_DISCONNECTED,
        START,
        PATH_ROUTER,
        SHADOW,
        VARIABLE_WRITE,
        SEND_OBD,
        SEND_SIGNAL,
        DEFINE_SIGNAL,
        SIGNAL_MULTIPLEXER
    }

    companion object {
        fun parseEscapedBytes(
            text: String
        ): ByteArray {
            val output =
                java.io.ByteArrayOutputStream()

            var i = 0

            while (i < text.length) {
                val c = text[i]

                if (c != '\\') {
                    output.write(c.code)
                    i++
                    continue
                }

                if (i + 1 >= text.length) {
                    output.write('\\'.code)
                    i++
                    continue
                }

                when (text[i + 1]) {
                    'r' -> {
                        output.write('\r'.code)
                        i += 2
                    }

                    'n' -> {
                        output.write('\n'.code)
                        i += 2
                    }

                    't' -> {
                        output.write('\t'.code)
                        i += 2
                    }

                    '\\' -> {
                        output.write('\\'.code)
                        i += 2
                    }

                    '0' -> {
                        output.write(0)
                        i += 2
                    }

                    'x' -> {
                        if (i + 3 < text.length) {
                            val hex =
                                text.substring(
                                    i + 2,
                                    i + 4
                                )

                            val value =
                                hex.toIntOrNull(16)

                            if (value != null) {
                                output.write(value)
                                i += 4
                            } else {
                                output.write('\\'.code)
                                i++
                            }
                        } else {
                            output.write('\\'.code)
                            i++
                        }
                    }

                    else -> {
                        /*
                         * Preserve unknown escapes.
                         * Example: "\q" remains "\q".
                         */
                        output.write('\\'.code)
                        i++
                    }
                }
            }

            return output.toByteArray()
        }

        fun fromJson(
            jsonBlock: JSONObject,
            id: Int,
            parseErrorHandler: ((String) -> Unit)?
        ): BlockController? {
            val typeString =
                jsonBlock.getString("type")

            val type =
                when (typeString) {
                    "delay" -> Type.DELAY
                    "recv" -> Type.RECV
                    "send" -> Type.SEND
                    "send_obd" -> Type.SEND_OBD
                    "send_signal" -> Type.SEND_SIGNAL
                    "define_signal" -> Type.DEFINE_SIGNAL
                    "signal_multiplexer" -> Type.SIGNAL_MULTIPLEXER
                    "container" -> Type.CONTAINER
                    "and" -> Type.AND
                    "or" -> Type.OR
                    "xor" -> Type.XOR
                    "not" -> Type.NOT
                    "log" -> Type.LOG
                    "client_connected" -> Type.CLIENT_CONNECTED
                    "client_disconnected" -> Type.CLIENT_DISCONNECTED
                    "start" -> Type.START
                    "path_router" -> Type.PATH_ROUTER
                    "shadow" -> Type.SHADOW
                    "variable_write" -> Type.VARIABLE_WRITE
                    else -> {
                        parseErrorHandler?.invoke(
                            "Unknown block type: $typeString"
                        )
                        return null
                    }
                }

            val blockContent =
                jsonBlock.getJSONObject("content")

            return when (type) {
                BlockController.Type.SHADOW -> {
                    BlockController(
                        type = type,
                        shadowTargetId = blockContent.optInt("targetId", -1).takeIf { it > 0 },
                        id = id
                    )
                }
                BlockController.Type.START -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString(
                            "name",
                            "Start"
                        ),
                        id = id
                    )
                }
                BlockController.Type.PATH_ROUTER -> {
                    val disabledPaths = blockContent.optJSONArray("disabledPaths")
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Path router"),
                        disabledPathTargets = mutableSetOf<Int>().apply {
                            if (disabledPaths != null) {
                                for (index in 0 until disabledPaths.length()) {
                                    add(disabledPaths.optInt(index))
                                }
                            }
                        },
                        pathButtonLabels = mutableMapOf<Int, String>().apply {
                            val labels = blockContent.optJSONObject("buttonLabels")
                            if (labels != null) {
                                val keys = labels.keys()
                                while (keys.hasNext()) {
                                    val key = keys.next()
                                    key.toIntOrNull()?.let { put(it, labels.optString(key)) }
                                }
                            }
                        },
                        id = id
                    )
                }
                BlockController.Type.DELAY -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                10
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Delay"
                            ),
                        id = id
                    )
                }
                BlockController.Type.LOG -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Log"),
                        text = blockContent.optString("text", ""),
                        logLevel = LogLevel.valueOf(blockContent.optString("level", "DEBUG").uppercase()),
                        id = id
                    )
                }
                BlockController.Type.CLIENT_CONNECTED -> {
                    BlockController(
                        type = type,
                        timeoutMs = blockContent.optInt(
                            "timeoutMs",
                            DEFAULT_TIMEOUT_MS
                        ),
                        name = blockContent.optString(
                            "name",
                            "Client connected"
                        ),
                        id = id
                    )
                }
                BlockController.Type.CLIENT_DISCONNECTED -> {
                    BlockController(
                        type = type,
                        timeoutMs = blockContent.optInt(
                            "timeoutMs",
                            DEFAULT_TIMEOUT_MS
                        ),
                        name = blockContent.optString(
                            "name",
                            "Client disconnected"
                        ),
                        id = id
                    )
                }
                BlockController.Type.RECV -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                DEFAULT_TIMEOUT_MS
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Recv"
                            ),
                        match =
                            blockContent.optString(
                                "match",
                                "regex"
                            ),
                        ignoreCase = blockContent.optBoolean("ignoreCase", false),
                        text =
                            blockContent.optString(
                                "text",
                                ""
                            ),
                        interpretEscapes =
                            blockContent.optBoolean(
                                "interpret_esc",
                                true
                            ),
                        id = id
                    )
                }

                BlockController.Type.SEND -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                DEFAULT_TIMEOUT_MS
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Send"
                            ),
                        text =
                            blockContent.optString(
                                "text",
                                ""
                            ),
                        interpretEscapes =
                            blockContent.optBoolean(
                                "interpret_esc",
                                true
                            ),
                        id = id
                    )
                }

                BlockController.Type.VARIABLE_WRITE -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Write variable"),
                        variableName = blockContent.optString("variable", ""),
                        valueExpression = blockContent.optString("value", ""),
                        id = id
                    )
                }

                BlockController.Type.SEND_OBD -> {
                    val config = blockContent.optJSONObject("customSignal")?.let {
                        CustomSignalConfig(
                            name = it.optString("name", "Signal"),
                            unit = it.optString("unit", ""),
                            min = it.optDouble("min", 0.0),
                            max = it.optDouble("max", 255.0),
                            step = it.optDouble("step", 1.0),
                            byteOffset = it.optInt("byteOffset", 2),
                            bitOffset = it.optInt("bitOffset", 0),
                            bitLength = it.optInt("bitLength", 8),
                            factor = it.optDouble("factor", 1.0),
                            offset = it.optDouble("offset", 0.0),
                            messageType = it.optString("messageType", "OBD")
                        )
                    }
                    ObdResponseBlockController(
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        name = blockContent.optString("name", "Send OBD"),
                        text = blockContent.optString("text", ""),
                        interpretEscapes = blockContent.optBoolean("interpret_esc", false),
                        customSignal = config,
                        signalValue = blockContent.optDouble("signalValue", config?.min ?: 0.0),
                        id = id
                    )
                }

                BlockController.Type.DEFINE_SIGNAL -> {
                    val config = blockContent.optJSONObject("customSignal")?.let {
                        CustomSignalConfig(
                            name = it.optString("name", "Signal"),
                            unit = it.optString("unit", ""),
                            min = it.optDouble("min", 0.0),
                            max = it.optDouble("max", 255.0),
                            step = it.optDouble("step", 1.0),
                            byteOffset = it.optInt("byteOffset", 2),
                            bitOffset = it.optInt("bitOffset", 0),
                            bitLength = it.optInt("bitLength", 8),
                            factor = it.optDouble("factor", 1.0),
                            offset = it.optDouble("offset", 0.0),
                            messageType = "OBD"
                        )
                    } ?: CustomSignalConfig()
                    DefineSignalBlockController(
                        name = blockContent.optString("name", "Custom Vehicle Signal"),
                        text = blockContent.optString("text", "410000"),
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        customSignal = config,
                        signalValue = blockContent.optDouble("signalValue", config.min),
                        id = id
                    )
                }

                BlockController.Type.SIGNAL_MULTIPLEXER -> {
                    SignalMultiplexerBlockController(
                        name = blockContent.optString("name", "Signal multiplexer"),
                        text = blockContent.optString("text", ""),
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        id = id
                    )
                }

                BlockController.Type.SEND_SIGNAL -> {
                    SignalSendBlockController(
                        name = blockContent.optString("name", "Send signal"),
                        signalPath = blockContent.optString("signalPath", ""),
                        signalValue = blockContent.optDouble("signalValue", 0.0),
                        signalMinOverride = if (blockContent.has("signalMin")) blockContent.optDouble("signalMin") else null,
                        signalMaxOverride = if (blockContent.has("signalMax")) blockContent.optDouble("signalMax") else null,
                        id = id
                    )
                }

                BlockController.Type.CONTAINER -> {
                    val children =
                        mutableListOf<Int>()

                    val jsonChildren =
                        blockContent.optJSONArray(
                            "blocks"
                        )

                    if (jsonChildren != null) {
                        for (
                            j in 0 until jsonChildren.length()
                        ) {
                            children.add(
                                jsonChildren.getInt(j)
                            )
                        }
                    }

                    BlockController(
                        type = type,
                        name =
                            blockContent.optString(
                                "name",
                                ""
                            ),
                        children = children,
                        id = id
                    )
                }

                BlockController.Type.AND,
                BlockController.Type.OR,
                BlockController.Type.XOR,
                BlockController.Type.NOT -> {
                    BlockController(
                        type = type,
                        name =
                            blockContent.optString(
                                "name",
                                type.name
                            ),
                        id = id
                    )
                }
            }
        }
    }

    fun resolveShadowTarget(): BlockController? {
        if (type != Type.SHADOW) return null
        val targetId = shadowTargetId ?: return null
        return view?.parentView?.model?.blocks?.find {
            it.id == targetId && it.type != Type.SHADOW
        }
    }

    fun contentBlock(): BlockController {
        return resolveShadowTarget() ?: this
    }

    fun resetState() {
        state = State.IDLE
    }

    fun onDataChanged() {
        view!!.parentView.model!!.onDataChanged()
    }

    fun viewRefresh() {
        view!!.parentView.refresh()
    }

    fun recvMatches(
        received: ByteArray,
        expectedText: String = text
    ): Boolean {
        val expected =
            if (interpretEscapes) {
                parseEscapedBytes(expectedText)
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
                            parseEscapedBytes(expectedText)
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

    public fun logDebug(
        message: String
    ) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "sim.serial.BlockController",
                message
            )
        }
    }

    fun toJson(): JSONObject {
        val jsonBlock =
            JSONObject()

        jsonBlock.put(
            "id",
            id
        )

        when (type) {
            BlockController.Type.SHADOW -> {
                jsonBlock.put("type", "shadow")
                val value = JSONObject()
                value.put("targetId", shadowTargetId)
                jsonBlock.put("content", value)
            }
            BlockController.Type.START -> {
                jsonBlock.put("type", "start")

                val value = JSONObject()
                value.put("name", name)

                jsonBlock.put("content", value)
            }
            BlockController.Type.PATH_ROUTER -> {
                jsonBlock.put("type", "path_router")

                val value = JSONObject()
                value.put("name", name)
                val disabledPaths = JSONArray()
                disabledPathTargets.sorted().forEach(disabledPaths::put)
                value.put("disabledPaths", disabledPaths)
                val buttonLabels = JSONObject()
                pathButtonLabels.toSortedMap().forEach { (targetId, label) ->
                    buttonLabels.put(targetId.toString(), label)
                }
                value.put("buttonLabels", buttonLabels)

                jsonBlock.put("content", value)
            }

            BlockController.Type.AND,
            BlockController.Type.OR,
            BlockController.Type.XOR,
            BlockController.Type.NOT -> {
                jsonBlock.put(
                    "type",
                    type.name.lowercase()
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }
            BlockController.Type.LOG -> {
                jsonBlock.put("type", "log")

                val value = JSONObject()
                value.put("name", name)
                value.put("text", text)
                value.put("level", logLevel.name.lowercase())

                jsonBlock.put("content", value)
            }
            BlockController.Type.CLIENT_CONNECTED -> {
                jsonBlock.put("type", "client_connected")

                val value = JSONObject()
                value.put("name", name)
                value.put("timeoutMs", timeoutMs)

                jsonBlock.put("content", value)
            }
            BlockController.Type.CLIENT_DISCONNECTED -> {
                jsonBlock.put("type", "client_disconnected")

                val value = JSONObject()
                value.put("name", name)
                value.put("timeoutMs", timeoutMs)

                jsonBlock.put("content", value)
            }
            BlockController.Type.DELAY -> {
                jsonBlock.put(
                    "type",
                    "delay"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.RECV -> {
                jsonBlock.put(
                    "type",
                    "recv"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                value.put(
                    "match",
                    match
                )

                value.put(
                    "ignoreCase",
                    ignoreCase
                )

                value.put(
                    "text",
                    text
                )

                value.put(
                    "interpret_esc",
                    interpretEscapes
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.SEND,
            BlockController.Type.SEND_OBD,
            BlockController.Type.SIGNAL_MULTIPLEXER -> {
                jsonBlock.put(
                    "type",
                    when (type) {
                        BlockController.Type.SEND_OBD -> "send_obd"
                        BlockController.Type.SIGNAL_MULTIPLEXER -> "signal_multiplexer"
                        else -> "send"
                    }
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                value.put(
                    "text",
                    text
                )

                value.put(
                    "interpret_esc",
                    interpretEscapes
                )
                if (type == BlockController.Type.SEND_OBD && customSignal != null) {
                    val config = customSignal!!
                    value.put("signalValue", signalValue)
                    value.put("customSignal", JSONObject().apply {
                        put("name", config.name)
                        put("unit", config.unit)
                        put("min", config.min)
                        put("max", config.max)
                        put("step", config.step)
                        put("byteOffset", config.byteOffset)
                        put("bitOffset", config.bitOffset)
                        put("bitLength", config.bitLength)
                        put("factor", config.factor)
                        put("offset", config.offset)
                        put("messageType", config.messageType)
                    })
                }

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.SEND_SIGNAL -> {
                jsonBlock.put("type", "send_signal")

                val value = JSONObject()
                value.put("name", name)
                value.put("signalPath", signalPath)
                value.put("signalValue", signalValue)
                signalMinOverride?.let { value.put("signalMin", it) }
                signalMaxOverride?.let { value.put("signalMax", it) }

                jsonBlock.put("content", value)
            }

            BlockController.Type.DEFINE_SIGNAL -> {
                jsonBlock.put("type", "define_signal")
                val config = requireNotNull(customSignal)
                val value = JSONObject()
                value.put("name", name)
                value.put("text", text)
                value.put("timeoutMs", timeoutMs)
                value.put("signalValue", signalValue)
                value.put("customSignal", JSONObject().apply {
                    put("name", config.name)
                    put("unit", config.unit)
                    put("min", config.min)
                    put("max", config.max)
                    put("step", config.step)
                    put("byteOffset", config.byteOffset)
                    put("bitOffset", config.bitOffset)
                    put("bitLength", config.bitLength)
                    put("factor", config.factor)
                    put("offset", config.offset)
                    put("messageType", "OBD")
                })
                jsonBlock.put("content", value)
            }

            BlockController.Type.VARIABLE_WRITE -> {
                jsonBlock.put("type", "variable_write")

                val value = JSONObject()
                value.put("name", name)
                value.put("variable", variableName)
                value.put("value", valueExpression)

                jsonBlock.put("content", value)
            }

            BlockController.Type.CONTAINER -> {
                jsonBlock.put(
                    "type",
                    "container"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                val childrenJson =
                    JSONArray()

                for (child in children) {
                    childrenJson.put(child)
                }

                value.put(
                    "blocks",
                    childrenJson
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }
        }

        /*
         * View position.
         *
         * x/y remain in the block's current coordinate system:
         * root blocks use world coordinates,
         * child blocks use coordinates relative to their container.
         */
        val blockView =
            view

        if (blockView != null) {
            val view =
                JSONObject()

            view.put(
                "x",
                blockView.x
            )

            view.put(
                "y",
                blockView.y
            )

            jsonBlock.put(
                "view",
                view
            )
        }

        jsonBlock.put(
            "type",
            when (type) {
                Type.PATH_ROUTER -> "path_router"
                Type.SHADOW -> "shadow"
                else -> type.name.lowercase()
            }
        )

        return jsonBlock
    }
    
    private fun editLog() {
        val layout = android.view.LayoutInflater
            .from(view!!.context)
            .inflate(
                R.layout.sim_customserial_edit_log,
                null
            )

        val level = layout.findViewById<Spinner>(
            R.id.sim_customserial_edit_log_level
        )

        val message = layout.findViewById<EditText>(
            R.id.sim_customserial_edit_log_text
        )

        val levels = LogLevel.entries

        level.setSelection(
            levels.indexOf(logLevel).coerceAtLeast(0)
        )

        message.setText(text)

        android.app.AlertDialog.Builder(view!!.context)
            .setTitle(name.ifBlank { "Log" })
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                logLevel = levels[level.selectedItemPosition]
                text = message.text.toString()
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    public fun edit() {
        if (type == Type.SHADOW) {
            resolveShadowTarget()?.edit()
            return
        }
        when (type) {
            Type.START -> {
            }
            Type.DELAY ->
                editDelay()

            Type.LOG -> editLog()
            Type.RECV ->
                editReceive()

            Type.SEND,
            Type.SEND_OBD ->
                editSend()

            Type.DEFINE_SIGNAL -> editDefineSignal()
            Type.SIGNAL_MULTIPLEXER -> editSignalMultiplexer()

            Type.SEND_SIGNAL ->
                editSignal()

            Type.VARIABLE_WRITE ->
                editVariableWrite()

            Type.CONTAINER ->
                editContainer()
            Type.CLIENT_CONNECTED,
            Type.CLIENT_DISCONNECTED ->
                editClientConnectionState()
            Type.PATH_ROUTER ->
                editPathRouter()
            Type.SHADOW,
            Type.AND,
            Type.OR,
            Type.XOR,
            Type.NOT -> {

            }
        }
    }

    private fun editPathRouter() {
        val context = view!!.context
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(name)
        }
        layout.addView(
            input,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val buttonInputs = view!!.getPathRouterTargets().mapIndexed { index, target ->
            val buttonInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setSingleLine(true)
                hint = "Button " + (index + 1)
                setText(pathButtonLabels[target.id] ?: (index + 1).toString())
            }
            layout.addView(TextView(context).apply { text = "Outgoing path " + (index + 1) })
            layout.addView(
                buttonInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            target.id to buttonInput
        }

        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_path_router)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                name = input.text.toString()
                pathButtonLabels.clear()
                buttonInputs.forEachIndexed { index, (targetId, buttonInput) ->
                    val label = buttonInput.text.toString().trim()
                    if (label.isNotEmpty() && label != (index + 1).toString()) {
                        pathButtonLabels[targetId] = label
                    }
                }
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editClientConnectionState() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_client_connection_state,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_client_connection_state_timeout
            )

        input.setText(
            timeoutMs.toString()
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_client_connection_state
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                timeoutMs =
                    input.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }
    private fun editDelay() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_delay,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_delay_timeout
            )

        input.setText(
            timeoutMs.toString()
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_delay
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                timeoutMs =
                    input.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    private fun editReceive() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_recv,
                    null
                )

        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_recv_timeout
            )

        timeout.setText(
            this@BlockController.timeoutMs
                .toString()
        )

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

        initial_text.setText(
            this@BlockController.text
        )

        val ignore_case =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_ignore_case
            )

        ignore_case.isChecked =
            this@BlockController.ignoreCase

        val escapes =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_interpret_escapes
            )

        escapes.isChecked =
            interpretEscapes
        if (type == Type.SEND_OBD) {
            escapes.visibility = android.view.View.GONE
        }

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
                timeoutMs =
                    timeout.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                match =
                    if (
                        mode.selectedItemPosition == 1
                    ) {
                        "regex"
                    } else {
                        "exact"
                    }

                text =
                    initial_text.text.toString()

                ignoreCase =
                    ignore_case.isChecked

                interpretEscapes =
                    escapes.isChecked

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    fun isGate(): Boolean {
        return when (type) {
            BlockController.Type.AND,
            BlockController.Type.OR,
            BlockController.Type.XOR,
            BlockController.Type.NOT,
            BlockController.Type.SIGNAL_MULTIPLEXER -> true

            else -> false
        }
    }
    
    fun getSignal(): SimSignal? {
        return try {
            libautodiag.getSimSignals().firstOrNull { it.path == signalPath }
        } catch (_: Exception) {
            null
        }
    }

    fun hasSignalSlider(): Boolean =
        (type == Type.SEND_SIGNAL && getSignal() != null) ||
            (type == Type.SEND_OBD && customSignal != null) ||
            (type == Type.DEFINE_SIGNAL && customSignal != null)

    fun getSignalMin(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.min
        else getSignal()?.let { signalMinOverride ?: it.min }
    fun getSignalMax(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.max
        else getSignal()?.let { signalMaxOverride ?: it.max }
    fun getSignalStep(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.step else getSignal()?.step
    fun getSignalUnit(): String? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.unit else getSignal()?.unit

    fun getSignalDisplayName(context: Context): String {
        customSignal?.let { return it.name }
        val signal = getSignal() ?: return signalPath
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }

    fun setSignalRange(min: Double, max: Double) {
        require(min.isFinite() && max.isFinite() && min <= max) {
            "Signal minimum and maximum must be finite and minimum must not exceed maximum."
        }
        signalMinOverride = min
        signalMaxOverride = max
        updateSignalValue(signalValue)
    }

    fun updateSignalValue(value: Double) {
        val min = getSignalMin() ?: return
        val max = getSignalMax() ?: return
        val step = getSignalStep()?.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
        val clamped = value.coerceIn(min, max)
        signalValue = (min + kotlin.math.round((clamped - min) / step) * step).coerceIn(min, max)
        view?.parentView?.refresh()
    }

    private fun editSignal() {
        val signals = try {
            libautodiag.getSimSignals().sortedBy { it.name.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }

        if (signals.isEmpty()) {
            android.app.AlertDialog.Builder(view!!.context)
                .setTitle(R.string.sim_custom_serial_script_block_name_send_signal)
                .setMessage(R.string.sim_custom_serial_script_signal_unavailable)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val context = view!!.context
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val choices = Spinner(context)
        choices.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_item,
            signals.map {
                val label = getSignalDisplayNameFor(context, it)
                if (it.unit.isNullOrBlank()) label else "$label (${it.unit})"
            }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        val rangeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val minInput = EditText(context).apply {
            hint = "Minimum"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
        }
        val maxInput = EditText(context).apply {
            hint = "Maximum"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
        }
        rangeRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Minimum" })
            addView(minInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rangeRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Maximum" })
            addView(maxInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val rangeError = TextView(context)
        val valueText = TextView(context)
        val slider = SeekBar(context)
        layout.addView(choices)
        layout.addView(rangeRow)
        layout.addView(rangeError)
        layout.addView(valueText)
        layout.addView(slider)

        var selectedSignal = signals.firstOrNull { it.path == signalPath } ?: signals.first()
        var selectedValue = signalValue
        var selectedMin = signalMinOverride ?: selectedSignal.min
        var selectedMax = signalMaxOverride ?: selectedSignal.max
        var configuringSignal = false
        var updatingSlider = false

        fun formatNumber(value: Double): String =
            if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

        fun refreshRange(): Boolean {
            val min = minInput.text.toString().trim().toDoubleOrNull()
            val max = maxInput.text.toString().trim().toDoubleOrNull()
            minInput.error = null
            maxInput.error = null
            rangeError.text = ""

            if (min == null || !min.isFinite()) {
                minInput.error = "Enter a valid minimum"
                slider.isEnabled = false
                return false
            }
            if (max == null || !max.isFinite()) {
                maxInput.error = "Enter a valid maximum"
                slider.isEnabled = false
                return false
            }
            if (min > max) {
                rangeError.text = "Minimum must not exceed maximum"
                slider.isEnabled = false
                return false
            }

            selectedMin = min
            selectedMax = max
            selectedValue = selectedValue.coerceIn(selectedMin, selectedMax)
            val step = selectedSignal.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
            val stepCount = kotlin.math.ceil((selectedMax - selectedMin) / step)
                .coerceIn(0.0, 100000.0).toInt()
            updatingSlider = true
            slider.isEnabled = true
            slider.max = stepCount
            slider.progress = kotlin.math.round((selectedValue - selectedMin) / step)
                .toInt().coerceIn(0, stepCount)
            selectedValue = (selectedMin + slider.progress * step).coerceAtMost(selectedMax)
            updatingSlider = false
            valueText.text = formatSignalValue(selectedSignal, selectedValue)
            return true
        }

        fun configureSignal(signal: SimSignal) {
            configuringSignal = true
            val isCurrentSignal = signal.path == signalPath
            selectedSignal = signal
            selectedMin = if (isCurrentSignal) signalMinOverride ?: signal.min else signal.min
            selectedMax = if (isCurrentSignal) signalMaxOverride ?: signal.max else signal.max
            selectedValue = if (isCurrentSignal) {
                signalValue
            } else {
                val current = try {
                    SimGeneratorGuiManager.getSignalValue(signal.path)
                } catch (_: Exception) {
                    Double.NaN
                }
                if (current.isNaN()) signal.min else current
            }
            minInput.setText(formatNumber(selectedMin))
            maxInput.setText(formatNumber(selectedMax))
            configuringSignal = false
            refreshRange()
        }

        minInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!configuringSignal) refreshRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        maxInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!configuringSignal) refreshRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider || !slider.isEnabled) return
                val step = selectedSignal.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
                selectedValue = (selectedMin + progress * step).coerceAtMost(selectedMax)
                valueText.text = formatSignalValue(selectedSignal, selectedValue)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })

        choices.setSelection(signals.indexOf(selectedSignal).coerceAtLeast(0))
        choices.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, item: android.view.View?, position: Int, id: Long) {
                if (position in signals.indices && signals[position].path != selectedSignal.path) {
                    configureSignal(signals[position])
                }
            }
        }
        configureSignal(selectedSignal)

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_send_signal)
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshRange()) return@setOnClickListener
                signalPath = selectedSignal.path
                setSignalRange(selectedMin, selectedMax)
                updateSignalValue(selectedValue)
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun getSignalDisplayNameFor(context: Context, signal: SimSignal): String {
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }

    private fun formatSignalValue(signal: SimSignal, value: Double): String {
        val shown = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
        return if (signal.unit.isNullOrBlank()) shown else "$shown ${signal.unit}"
    }

    private fun editSend() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_send,
                    null
                )

        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_timeout
            )

        timeout.setText(
            this@BlockController.timeoutMs
                .toString()
        )

        val initial_text_label =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_send_text_label
            )

        val initial_text =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_text
            )

        initial_text.setText(
            this@BlockController.text
        )

        val hexValidationError = TextView(view!!.context).apply {
            setTextColor(0xffb00020.toInt())
            textSize = 12f
            visibility = android.view.View.GONE
        }

        if (type == Type.SEND_OBD) {
            initial_text_label.setText(R.string.sim_customserial_edit_send_hex_text_label)
            layout.addView(hexValidationError, layout.indexOfChild(initial_text) + 1)

            fun updateHexValidation() {
                val error = validateObdHexAscii(initial_text.text.toString(), allowExpressions = true)
                hexValidationError.text = when (error) {
                    HexAsciiValidationError.EMPTY ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_empty)
                    HexAsciiValidationError.INVALID_CHARACTERS ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_invalid_characters)
                    HexAsciiValidationError.ODD_LENGTH ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_odd_length)
                    null -> ""
                }
                hexValidationError.visibility =
                    if (error == null) android.view.View.GONE else android.view.View.VISIBLE
            }

            initial_text.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateHexValidation()
                }

                override fun afterTextChanged(s: Editable?) {}
            })
            updateHexValidation()
        }

        val escapes =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_send_interpret_escapes
            )

        escapes.isChecked =
            interpretEscapes
        if (type == Type.SIGNAL_MULTIPLEXER) {
            timeout.visibility = android.view.View.GONE
        }
        if (type == Type.SEND_OBD || type == Type.SIGNAL_MULTIPLEXER) {
            escapes.visibility = android.view.View.GONE
        }
        if (type == Type.SIGNAL_MULTIPLEXER) {
            initial_text.visibility = android.view.View.GONE
        }

        val dialog = android.app.AlertDialog.Builder(view!!.context)
            .setTitle(
                when (type) {
                    Type.SEND_OBD -> R.string.sim_custom_serial_script_block_name_send_obd
                    Type.SIGNAL_MULTIPLEXER -> R.string.sim_custom_serial_script_block_name_signal_multiplexer
                    else -> R.string.sim_custom_serial_script_send
                }
            )
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (type == Type.SEND_OBD && validateObdHexAscii(initial_text.text.toString(), allowExpressions = true) != null) {
                    val error = validateObdHexAscii(initial_text.text.toString(), allowExpressions = true)
                    hexValidationError.text = when (error) {
                        HexAsciiValidationError.EMPTY ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_empty)
                        HexAsciiValidationError.INVALID_CHARACTERS ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_invalid_characters)
                        HexAsciiValidationError.ODD_LENGTH ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_odd_length)
                        null -> ""
                    }
                    hexValidationError.visibility = android.view.View.VISIBLE
                    return@setOnClickListener
                }

                timeoutMs =
                    timeout.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                text = initial_text.text.toString()
                interpretEscapes = escapes.isChecked
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun editCustomSignal() {
        val context = view!!.context
        val previousConfig = customSignal
        val current = previousConfig ?: CustomSignalConfig()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val enabled = CheckBox(context).apply {
            text = "Enable custom signal"
            isChecked = true
        }
        layout.addView(enabled)
        val fields = linkedMapOf<String, EditText>()
        fun addField(key: String, label: String, value: String, numeric: Boolean = true) {
            layout.addView(TextView(context).apply { text = label })
            val input = EditText(context).apply {
                inputType = if (numeric) {
                    InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                }
                setSingleLine(true)
                setText(value)
            }
            fields[key] = input
            layout.addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        addField("name", "Signal name", current.name, false)
        addField("unit", "Unit", current.unit, false)
        addField("min", "Minimum", current.min.toString())
        addField("max", "Maximum", current.max.toString())
        addField("step", "Slider step", current.step.toString())
        addField("byteOffset", "Response byte offset (0-based)", current.byteOffset.toString())
        addField("bitOffset", "Bit offset (LSB first, 0-7)", current.bitOffset.toString())
        addField("bitLength", "Bit length (1-32)", current.bitLength.toString())
        addField("factor", "Physical value = raw × factor + offset", current.factor.toString())
        addField("offset", "Physical value offset", current.offset.toString())

        android.app.AlertDialog.Builder(context)
            .setTitle("Custom OBD signal")
            .setView(android.widget.ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!enabled.isChecked) {
                    customSignal = null
                    signalValue = 0.0
                } else {
                    try {
                        val config = CustomSignalConfig(
                            name = fields.getValue("name").text.toString().trim().ifBlank { "Signal" },
                            unit = fields.getValue("unit").text.toString().trim(),
                            min = fields.getValue("min").text.toString().toDouble(),
                            max = fields.getValue("max").text.toString().toDouble(),
                            step = fields.getValue("step").text.toString().toDouble(),
                            byteOffset = fields.getValue("byteOffset").text.toString().toInt(),
                            bitOffset = fields.getValue("bitOffset").text.toString().toInt(),
                            bitLength = fields.getValue("bitLength").text.toString().toInt(),
                            factor = fields.getValue("factor").text.toString().toDouble(),
                            offset = fields.getValue("offset").text.toString().toDouble()
                        )
                        require(config.min.isFinite() && config.max.isFinite() && config.min <= config.max) {
                            "Minimum and maximum must be finite and minimum must not exceed maximum."
                        }
                        require(config.step > 0.0 && config.step.isFinite()) { "Slider step must be positive." }
                        require(config.factor != 0.0 && config.factor.isFinite() && config.offset.isFinite()) {
                            "Factor must be finite and non-zero; offset must be finite."
                        }
                        require(config.byteOffset >= 0 && config.bitOffset in 0..7 && config.bitLength in 1..32) {
                            "Response byte offset must be non-negative, bit offset 0-7 and bit length 1-32."
                        }
                        customSignal = config
                        updateSignalValue(if (previousConfig != null) signalValue else config.min)
                        onDataChanged()
                    } catch (error: Exception) {
                        android.app.AlertDialog.Builder(context)
                            .setTitle("Invalid custom signal")
                            .setMessage(error.message ?: "Invalid signal configuration.")
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                }
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editSignalMultiplexer() {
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
            hint = "Name"
        }
        val timeoutInput = EditText(context).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(timeoutMs.toString())
            hint = "Timeout (ms)"
        }
        val targetsLabel = TextView(context).apply {
            text = "Targets"
        }
        val targets = TextView(context).apply {
            text = sources.takeIf { it.isNotEmpty() }?.joinToString("\n") { it.name.ifBlank { it.type.name } }
                ?: "No linked signals"
        }
        val error = TextView(context).apply {
            text = linkValidationError.orEmpty()
            setTextColor(android.graphics.Color.RED)
            visibility = if (text.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
        }
        layout.addView(nameInput)
        layout.addView(TextView(context).apply { text = "Timeout (ms)" })
        layout.addView(timeoutInput)
        layout.addView(targetsLabel)
        layout.addView(targets)
        layout.addView(error)
        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_signal_multiplexer)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                name = nameInput.text.toString().trim().ifBlank { "Signal multiplexer" }
                timeoutMs = timeoutInput.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                linkValidationError = null
                linkValidationErrorFromAttempt = false
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editDefineSignal() {
        val context = view!!.context
        val current = customSignal ?: CustomSignalConfig()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18)
        }
        val fields = linkedMapOf<String, EditText>()
        val errors = linkedMapOf<String, TextView>()

        fun addFieldRow(vararg definitions: Triple<String, String, String>) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for ((key, label, value) in definitions) {
                val column = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(4)
                }
                column.addView(TextView(context).apply {
                    text = label
                    textSize = 12f
                })
                val input = EditText(context).apply {
                    setSingleLine(true)
                    inputType = if (key == "name" || key == "unit" || key == "example") {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    } else {
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                    }
                    setText(value)
                }
                val error = TextView(context).apply {
                    setTextColor(android.graphics.Color.RED)
                    textSize = 10f
                }
                fields[key] = input
                errors[key] = error
                column.addView(input)
                column.addView(error)
                row.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            layout.addView(row)
        }

        addFieldRow(
            Triple("name", "Name", current.name),
            Triple("unit", "Unit", current.unit)
        )
        addFieldRow(Triple("timeout", "Timeout (ms)", timeoutMs.toString()))
        addFieldRow(Triple("example", "Example response", text.ifBlank { "410000" }))
        val valueLabel = TextView(context).apply {
            textSize = 14f
        }
        val slider = SeekBar(context)
        val preview = TextView(context).apply {
            textSize = 13f
        }
        layout.addView(valueLabel)
        layout.addView(slider)
        layout.addView(TextView(context).apply {
            text = "Preview"
            textSize = 12f
        })
        layout.addView(preview)

        addFieldRow(
            Triple("min", "Minimum", current.min.toString()),
            Triple("max", "Maximum", current.max.toString())
        )
        addFieldRow(
            Triple("step", "Slider step", current.step.toString()),
            Triple("factor", "Factor", current.factor.toString())
        )
        addFieldRow(
            Triple("offset", "Physical offset", current.offset.toString()),
            Triple("byteOffset", "Byte offset", current.byteOffset.toString())
        )
        addFieldRow(
            Triple("bitOffset", "Bit offset", current.bitOffset.toString()),
            Triple("bitLength", "Bit span", current.bitLength.toString())
        )

        var selectedValue = signalValue
        var activeConfig: CustomSignalConfig? = null
        var activeBase: ByteArray? = null
        var updatingSlider = false

        fun parsedConfig(): Pair<CustomSignalConfig?, MutableMap<String, String>> {
            val validation = mutableMapOf<String, String>()
            fun number(key: String): Double? = fields[key]?.text?.toString()?.trim()?.toDoubleOrNull()
                ?.takeIf { it.isFinite() } ?: run {
                    validation[key] = "Enter a valid number"
                    null
                }
            fun integer(key: String): Int? = fields[key]?.text?.toString()?.trim()?.toIntOrNull()
                ?: run {
                    validation[key] = "Enter an integer"
                    null
                }
            val min = number("min")
            val max = number("max")
            val step = number("step")
            val factor = number("factor")
            val offset = number("offset")
            val byteOffset = integer("byteOffset")
            val bitOffset = integer("bitOffset")
            val bitLength = integer("bitLength")
            if (min == null || max == null || step == null || factor == null || offset == null ||
                byteOffset == null || bitOffset == null || bitLength == null
            ) return Pair(null, validation)
            val config = CustomSignalConfig(
                name = fields.getValue("name").text.toString().trim().ifBlank { "Signal" },
                unit = fields.getValue("unit").text.toString().trim(),
                min = min,
                max = max,
                step = step,
                byteOffset = byteOffset,
                bitOffset = bitOffset,
                bitLength = bitLength,
                factor = factor,
                offset = offset,
                messageType = "OBD"
            )
            if (min > max) validation["max"] = "Maximum must be greater than or equal to minimum"
            if (step <= 0.0) validation["step"] = "Step must be greater than zero"
            if (factor == 0.0) validation["factor"] = "Factor must not be zero"
            if (byteOffset < 0) validation["byteOffset"] = "Byte offset must be non-negative"
            if (bitOffset !in 0..7) validation["bitOffset"] = "Bit offset must be between 0 and 7"
            if (bitLength !in 1..32) validation["bitLength"] = "Bit span must be between 1 and 32"
            if (bitLength in 1..32 && factor != 0.0) {
                val rawLimit = (1L shl bitLength) - 1L
                val minRaw = (min - offset) / factor
                val maxRaw = (max - offset) / factor
                if (minRaw < 0.0 || minRaw > rawLimit.toDouble()) {
                    validation["min"] = "Minimum is outside the 0–$rawLimit raw range"
                }
                if (maxRaw < 0.0 || maxRaw > rawLimit.toDouble()) {
                    validation["max"] = "Maximum exceeds the $bitLength-bit raw limit of $rawLimit"
                }
            }
            return Pair(config, validation)
        }

        fun parseExample(): ByteArray? {
            val input = fields.getValue("example").text.toString()
                .replace("0x", "", ignoreCase = true)
                .replace(Regex("[\\s,;:_-]"), "")
            if (input.isEmpty() || input.length % 2 != 0 ||
                !input.all { it in "0123456789abcdefABCDEF" }
            ) return null
            return ByteArray(input.length / 2) { index ->
                input.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        }

        fun refreshPreview(): Boolean {
            val (config, validation) = parsedConfig()
            val base = parseExample()
            if (base == null) validation["example"] = "Enter an even number of hexadecimal digits"
            if (config != null && validation.isEmpty() && base != null) {
                try {
                    config.mask(base.size)
                    if (config.mask(base.size).take(2).any { it.toInt() != 0 }) {
                        validation["byteOffset"] = "OBD service and PID bytes cannot be modified"
                    }
                } catch (error: Exception) {
                    val message = error.message ?: "Bit range exceeds the example response"
                    val field = if (message.contains("exceeds")) "byteOffset" else "bitLength"
                    validation[field] = message
                }
            }
            for ((key, label) in errors) {
                label.text = validation[key].orEmpty()
            }
            val valid = validation.isEmpty() && config != null && base != null
            if (!valid) {
                activeConfig = null
                activeBase = null
                slider.isEnabled = false
                valueLabel.text = "Invalid signal configuration"
                preview.text = "Unavailable"
                return false
            }
            val validConfig = config ?: return false
            val validBase = base ?: return false
            activeConfig = validConfig
            activeBase = validBase
            val count = kotlin.math.floor((validConfig.max - validConfig.min) / validConfig.step + 1e-9)
                .toInt().coerceIn(0, 100000)
            val clamped = selectedValue.coerceIn(validConfig.min, validConfig.max)
            selectedValue = (validConfig.min + kotlin.math.round((clamped - validConfig.min) / validConfig.step) * validConfig.step)
                .coerceIn(validConfig.min, validConfig.max)
            updatingSlider = true
            slider.max = count
            slider.progress = kotlin.math.round((selectedValue - validConfig.min) / validConfig.step)
                .toInt().coerceIn(0, count)
            slider.isEnabled = count > 0
            updatingSlider = false
            val shown = if (selectedValue == selectedValue.toLong().toDouble()) selectedValue.toLong().toString() else selectedValue.toString()
            valueLabel.text = "Value: $shown" + validConfig.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            preview.text = try {
                validConfig.apply(validBase, selectedValue).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            } catch (error: Exception) {
                "Invalid: " + (error.message ?: "Cannot build response")
            }
            return true
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshPreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        fields.values.forEach { it.addTextChangedListener(watcher) }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider) return
                val config = activeConfig ?: return
                selectedValue = (config.min + progress * config.step).coerceAtMost(config.max)
                val shown = if (selectedValue == selectedValue.toLong().toDouble()) selectedValue.toLong().toString() else selectedValue.toString()
                valueLabel.text = "Value: $shown" + config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                preview.text = try {
                    config.apply(activeBase ?: return, selectedValue)
                        .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                } catch (error: Exception) {
                    "Invalid: " + (error.message ?: "Cannot build response")
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        refreshPreview()

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle("Custom Vehicle Signal")
            .setView(android.widget.ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshPreview()) return@setOnClickListener
                val config = activeConfig ?: return@setOnClickListener
                text = fields.getValue("example").text.toString()
                timeoutMs = fields.getValue("timeout").text.toString().toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                customSignal = config.copy(messageType = "OBD")
                updateSignalValue(selectedValue)
                linkValidationError = null
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun editVariableWrite() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_variable_write,
                    null
                )

        val variable =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_variable_write_name
            )

        variable.setText(variableName)

        val warning =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_variable_write_warning
            )

        fun updateWarning() {
            warning.visibility = if (
                SerialExpressionEngine.isManagedSpecialVariable(variable.text.toString())
            ) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }
        }

        variable.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateWarning()
            }

            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        updateWarning()

        val value =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_variable_write_value
            )

        value.setText(valueExpression)

        android.app.AlertDialog.Builder(view!!.context)
            .setTitle(R.string.sim_custom_serial_script_block_name_variable_write)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                variableName = variable.text.toString().trim()
                valueExpression = value.text.toString()
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editContainer() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_container,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_container_name
            )

        input.setText(
            this@BlockController.name
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_container
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                name =
                    input.text.toString()

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    // TEMP area
    fun dp(
        amount: Int
    ): Int {
        return view!!
            .parentView!!
            .model!!
            .dp(amount)
    }
    // End TEMP area
}

open class ObdResponseBlockController(
    type: BlockController.Type = BlockController.Type.SEND_OBD,
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    text: String = "",
    interpretEscapes: Boolean = false,
    name: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalPath: String = "",
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig? = null,
    signalMinOverride: Double? = null,
    signalMaxOverride: Double? = null
) : BlockController(
    type = type,
    timeoutMs = timeoutMs,
    text = text,
    interpretEscapes = interpretEscapes,
    name = name,
    view = view,
    parent = parent,
    id = id,
    signalPath = signalPath,
    signalValue = signalValue,
    customSignal = customSignal,
    signalMinOverride = signalMinOverride,
    signalMaxOverride = signalMaxOverride
) {
    fun buildBaseResponsePayload(interpolate: (String) -> String): ByteArray {
        val interpolated = interpolate(text)
        val validationError = validateObdHexAscii(interpolated)
        require(validationError == null) {
            when (validationError) {
                HexAsciiValidationError.EMPTY -> "OBD data must not be empty"
                HexAsciiValidationError.INVALID_CHARACTERS -> "OBD data must contain only hexadecimal ASCII characters"
                HexAsciiValidationError.ODD_LENGTH -> "OBD data must contain complete byte pairs"
                null -> ""
            }
        }
        val input = interpolated
            .replace("0x", "", ignoreCase = true)
            .replace(Regex("[\\s,;:_-]"), "")
        return ByteArray(input.length / 2) { index ->
            input.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    open fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController> = emptyList()
    ): ByteArray {
        val base = buildBaseResponsePayload(interpolate)
        val config = customSignal ?: return base
        updateSignalValue(signalValue)
        return config.apply(base, signalValue)
    }
}

class SignalSendBlockController(
    name: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalPath: String = "",
    signalValue: Double = 0.0,
    signalMinOverride: Double? = null,
    signalMaxOverride: Double? = null
) : ObdResponseBlockController(
    type = BlockController.Type.SEND_SIGNAL,
    name = name,
    view = view,
    parent = parent,
    id = id,
    signalPath = signalPath,
    signalValue = signalValue,
    signalMinOverride = signalMinOverride,
    signalMaxOverride = signalMaxOverride
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        require(getSignal() != null) {
            "Unknown signal: " + signalPath
        }
        updateSignalValue(signalValue)
        return requireNotNull(libautodiag.getObdSignalResponse(signalPath, signalValue)) {
            "Signal has no supported OBD response: " + signalPath
        }
    }
}

class DefineSignalBlockController(
    name: String = "Custom Vehicle Signal",
    text: String = "410000",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig = CustomSignalConfig()
) : ObdResponseBlockController(
    type = BlockController.Type.DEFINE_SIGNAL,
    timeoutMs = timeoutMs,
    name = name,
    text = text,
    view = view,
    parent = parent,
    id = id,
    signalValue = signalValue,
    customSignal = customSignal
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        val config = requireNotNull(customSignal) {
            "Configure the signal before sending its response."
        }
        updateSignalValue(signalValue)
        return config.apply(buildBaseResponsePayload(interpolate), signalValue)
    }
}

class SignalMultiplexerBlockController(
    name: String = "",
    text: String = "",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : ObdResponseBlockController(
    type = BlockController.Type.SIGNAL_MULTIPLEXER,
    timeoutMs = timeoutMs,
    name = name,
    text = text,
    view = view,
    parent = parent,
    id = id
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        return SignalResponseMerger.merge(signalSources.map { it.toSignalMergeSource(interpolate) })
    }
}
) {
                index += 2
                continue
            }
            if (index + 1 < value.length &&
                (value[index + 1] == '{' || value[index + 1] == '_' || value[index + 1].isLetter())
            ) {
                return null
            }
            index++
        }
    }

    val normalized = value
        .replace("0x", "", ignoreCase = true)
        .replace(Regex("[\\s,;:_-]"), "")
    return when {
        normalized.isEmpty() -> HexAsciiValidationError.EMPTY
        normalized.any { it !in "0123456789abcdefABCDEF" } -> HexAsciiValidationError.INVALID_CHARACTERS
        normalized.length % 2 != 0 -> HexAsciiValidationError.ODD_LENGTH
        else -> null
    }
}

open class BlockController(
    var type: BlockController.Type,
    var timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    var text: String = "",
    var match: String = "regex",
    var ignoreCase: Boolean = true,
    var interpretEscapes: Boolean = true,
    var name: String = "",
    view: BlockView? = null,
    val children: MutableList<Int> = mutableListOf(),
    var parent: BlockController? = null,
    id: Int? = null,
    var state: State = State.IDLE,
    var logLevel: LogLevel = LogLevel.DEBUG,
    var variableName: String = "",
    var valueExpression: String = "",
    var signalPath: String = "",
    var signalValue: Double = 0.0,
    val disabledPathTargets: MutableSet<Int> = mutableSetOf(),
    val pathButtonLabels: MutableMap<Int, String> = mutableMapOf(),
    var shadowTargetId: Int? = null,
    var customSignal: CustomSignalConfig? = null,
    var linkValidationError: String? = null,
    var linkValidationErrorFromAttempt: Boolean = false,
    var signalMinOverride: Double? = null,
    var signalMaxOverride: Double? = null
) : ElementController<BlockView>(
    view = view,
    id = id
) {
    enum class State {
        IDLE,
        IN_PROGRESS,
        SUCCESS,
        FAILED
    }

    enum class Type {
        DELAY,
        RECV,
        SEND,
        CONTAINER,
        AND,
        OR,
        XOR,
        LOG,
        NOT,
        CLIENT_CONNECTED,
        CLIENT_DISCONNECTED,
        START,
        PATH_ROUTER,
        SHADOW,
        VARIABLE_WRITE,
        SEND_OBD,
        SEND_SIGNAL,
        DEFINE_SIGNAL,
        SIGNAL_MULTIPLEXER
    }

    companion object {
        fun parseEscapedBytes(
            text: String
        ): ByteArray {
            val output =
                java.io.ByteArrayOutputStream()

            var i = 0

            while (i < text.length) {
                val c = text[i]

                if (c != '\\') {
                    output.write(c.code)
                    i++
                    continue
                }

                if (i + 1 >= text.length) {
                    output.write('\\'.code)
                    i++
                    continue
                }

                when (text[i + 1]) {
                    'r' -> {
                        output.write('\r'.code)
                        i += 2
                    }

                    'n' -> {
                        output.write('\n'.code)
                        i += 2
                    }

                    't' -> {
                        output.write('\t'.code)
                        i += 2
                    }

                    '\\' -> {
                        output.write('\\'.code)
                        i += 2
                    }

                    '0' -> {
                        output.write(0)
                        i += 2
                    }

                    'x' -> {
                        if (i + 3 < text.length) {
                            val hex =
                                text.substring(
                                    i + 2,
                                    i + 4
                                )

                            val value =
                                hex.toIntOrNull(16)

                            if (value != null) {
                                output.write(value)
                                i += 4
                            } else {
                                output.write('\\'.code)
                                i++
                            }
                        } else {
                            output.write('\\'.code)
                            i++
                        }
                    }

                    else -> {
                        /*
                         * Preserve unknown escapes.
                         * Example: "\q" remains "\q".
                         */
                        output.write('\\'.code)
                        i++
                    }
                }
            }

            return output.toByteArray()
        }

        fun fromJson(
            jsonBlock: JSONObject,
            id: Int,
            parseErrorHandler: ((String) -> Unit)?
        ): BlockController? {
            val typeString =
                jsonBlock.getString("type")

            val type =
                when (typeString) {
                    "delay" -> Type.DELAY
                    "recv" -> Type.RECV
                    "send" -> Type.SEND
                    "send_obd" -> Type.SEND_OBD
                    "send_signal" -> Type.SEND_SIGNAL
                    "define_signal" -> Type.DEFINE_SIGNAL
                    "signal_multiplexer" -> Type.SIGNAL_MULTIPLEXER
                    "container" -> Type.CONTAINER
                    "and" -> Type.AND
                    "or" -> Type.OR
                    "xor" -> Type.XOR
                    "not" -> Type.NOT
                    "log" -> Type.LOG
                    "client_connected" -> Type.CLIENT_CONNECTED
                    "client_disconnected" -> Type.CLIENT_DISCONNECTED
                    "start" -> Type.START
                    "path_router" -> Type.PATH_ROUTER
                    "shadow" -> Type.SHADOW
                    "variable_write" -> Type.VARIABLE_WRITE
                    else -> {
                        parseErrorHandler?.invoke(
                            "Unknown block type: $typeString"
                        )
                        return null
                    }
                }

            val blockContent =
                jsonBlock.getJSONObject("content")

            return when (type) {
                BlockController.Type.SHADOW -> {
                    BlockController(
                        type = type,
                        shadowTargetId = blockContent.optInt("targetId", -1).takeIf { it > 0 },
                        id = id
                    )
                }
                BlockController.Type.START -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString(
                            "name",
                            "Start"
                        ),
                        id = id
                    )
                }
                BlockController.Type.PATH_ROUTER -> {
                    val disabledPaths = blockContent.optJSONArray("disabledPaths")
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Path router"),
                        disabledPathTargets = mutableSetOf<Int>().apply {
                            if (disabledPaths != null) {
                                for (index in 0 until disabledPaths.length()) {
                                    add(disabledPaths.optInt(index))
                                }
                            }
                        },
                        pathButtonLabels = mutableMapOf<Int, String>().apply {
                            val labels = blockContent.optJSONObject("buttonLabels")
                            if (labels != null) {
                                val keys = labels.keys()
                                while (keys.hasNext()) {
                                    val key = keys.next()
                                    key.toIntOrNull()?.let { put(it, labels.optString(key)) }
                                }
                            }
                        },
                        id = id
                    )
                }
                BlockController.Type.DELAY -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                10
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Delay"
                            ),
                        id = id
                    )
                }
                BlockController.Type.LOG -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Log"),
                        text = blockContent.optString("text", ""),
                        logLevel = LogLevel.valueOf(blockContent.optString("level", "DEBUG").uppercase()),
                        id = id
                    )
                }
                BlockController.Type.CLIENT_CONNECTED -> {
                    BlockController(
                        type = type,
                        timeoutMs = blockContent.optInt(
                            "timeoutMs",
                            DEFAULT_TIMEOUT_MS
                        ),
                        name = blockContent.optString(
                            "name",
                            "Client connected"
                        ),
                        id = id
                    )
                }
                BlockController.Type.CLIENT_DISCONNECTED -> {
                    BlockController(
                        type = type,
                        timeoutMs = blockContent.optInt(
                            "timeoutMs",
                            DEFAULT_TIMEOUT_MS
                        ),
                        name = blockContent.optString(
                            "name",
                            "Client disconnected"
                        ),
                        id = id
                    )
                }
                BlockController.Type.RECV -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                DEFAULT_TIMEOUT_MS
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Recv"
                            ),
                        match =
                            blockContent.optString(
                                "match",
                                "regex"
                            ),
                        ignoreCase = blockContent.optBoolean("ignoreCase", false),
                        text =
                            blockContent.optString(
                                "text",
                                ""
                            ),
                        interpretEscapes =
                            blockContent.optBoolean(
                                "interpret_esc",
                                true
                            ),
                        id = id
                    )
                }

                BlockController.Type.SEND -> {
                    BlockController(
                        type = type,
                        timeoutMs =
                            blockContent.optInt(
                                "timeoutMs",
                                DEFAULT_TIMEOUT_MS
                            ),
                        name =
                            blockContent.optString(
                                "name",
                                "Send"
                            ),
                        text =
                            blockContent.optString(
                                "text",
                                ""
                            ),
                        interpretEscapes =
                            blockContent.optBoolean(
                                "interpret_esc",
                                true
                            ),
                        id = id
                    )
                }

                BlockController.Type.VARIABLE_WRITE -> {
                    BlockController(
                        type = type,
                        name = blockContent.optString("name", "Write variable"),
                        variableName = blockContent.optString("variable", ""),
                        valueExpression = blockContent.optString("value", ""),
                        id = id
                    )
                }

                BlockController.Type.SEND_OBD -> {
                    val config = blockContent.optJSONObject("customSignal")?.let {
                        CustomSignalConfig(
                            name = it.optString("name", "Signal"),
                            unit = it.optString("unit", ""),
                            min = it.optDouble("min", 0.0),
                            max = it.optDouble("max", 255.0),
                            step = it.optDouble("step", 1.0),
                            byteOffset = it.optInt("byteOffset", 2),
                            bitOffset = it.optInt("bitOffset", 0),
                            bitLength = it.optInt("bitLength", 8),
                            factor = it.optDouble("factor", 1.0),
                            offset = it.optDouble("offset", 0.0),
                            messageType = it.optString("messageType", "OBD")
                        )
                    }
                    ObdResponseBlockController(
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        name = blockContent.optString("name", "Send OBD"),
                        text = blockContent.optString("text", ""),
                        interpretEscapes = blockContent.optBoolean("interpret_esc", false),
                        customSignal = config,
                        signalValue = blockContent.optDouble("signalValue", config?.min ?: 0.0),
                        id = id
                    )
                }

                BlockController.Type.DEFINE_SIGNAL -> {
                    val config = blockContent.optJSONObject("customSignal")?.let {
                        CustomSignalConfig(
                            name = it.optString("name", "Signal"),
                            unit = it.optString("unit", ""),
                            min = it.optDouble("min", 0.0),
                            max = it.optDouble("max", 255.0),
                            step = it.optDouble("step", 1.0),
                            byteOffset = it.optInt("byteOffset", 2),
                            bitOffset = it.optInt("bitOffset", 0),
                            bitLength = it.optInt("bitLength", 8),
                            factor = it.optDouble("factor", 1.0),
                            offset = it.optDouble("offset", 0.0),
                            messageType = "OBD"
                        )
                    } ?: CustomSignalConfig()
                    DefineSignalBlockController(
                        name = blockContent.optString("name", "Custom Vehicle Signal"),
                        text = blockContent.optString("text", "410000"),
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        customSignal = config,
                        signalValue = blockContent.optDouble("signalValue", config.min),
                        id = id
                    )
                }

                BlockController.Type.SIGNAL_MULTIPLEXER -> {
                    SignalMultiplexerBlockController(
                        name = blockContent.optString("name", "Signal multiplexer"),
                        text = blockContent.optString("text", ""),
                        timeoutMs = blockContent.optInt("timeoutMs", DEFAULT_TIMEOUT_MS),
                        id = id
                    )
                }

                BlockController.Type.SEND_SIGNAL -> {
                    SignalSendBlockController(
                        name = blockContent.optString("name", "Send signal"),
                        signalPath = blockContent.optString("signalPath", ""),
                        signalValue = blockContent.optDouble("signalValue", 0.0),
                        signalMinOverride = if (blockContent.has("signalMin")) blockContent.optDouble("signalMin") else null,
                        signalMaxOverride = if (blockContent.has("signalMax")) blockContent.optDouble("signalMax") else null,
                        id = id
                    )
                }

                BlockController.Type.CONTAINER -> {
                    val children =
                        mutableListOf<Int>()

                    val jsonChildren =
                        blockContent.optJSONArray(
                            "blocks"
                        )

                    if (jsonChildren != null) {
                        for (
                            j in 0 until jsonChildren.length()
                        ) {
                            children.add(
                                jsonChildren.getInt(j)
                            )
                        }
                    }

                    BlockController(
                        type = type,
                        name =
                            blockContent.optString(
                                "name",
                                ""
                            ),
                        children = children,
                        id = id
                    )
                }

                BlockController.Type.AND,
                BlockController.Type.OR,
                BlockController.Type.XOR,
                BlockController.Type.NOT -> {
                    BlockController(
                        type = type,
                        name =
                            blockContent.optString(
                                "name",
                                type.name
                            ),
                        id = id
                    )
                }
            }
        }
    }

    fun resolveShadowTarget(): BlockController? {
        if (type != Type.SHADOW) return null
        val targetId = shadowTargetId ?: return null
        return view?.parentView?.model?.blocks?.find {
            it.id == targetId && it.type != Type.SHADOW
        }
    }

    fun contentBlock(): BlockController {
        return resolveShadowTarget() ?: this
    }

    fun resetState() {
        state = State.IDLE
    }

    fun onDataChanged() {
        view!!.parentView.model!!.onDataChanged()
    }

    fun viewRefresh() {
        view!!.parentView.refresh()
    }

    fun recvMatches(
        received: ByteArray,
        expectedText: String = text
    ): Boolean {
        val expected =
            if (interpretEscapes) {
                parseEscapedBytes(expectedText)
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
                            parseEscapedBytes(expectedText)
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

    public fun logDebug(
        message: String
    ) {
        if (BuildConfig.DEBUG) {
            Log.d(
                "sim.serial.BlockController",
                message
            )
        }
    }

    fun toJson(): JSONObject {
        val jsonBlock =
            JSONObject()

        jsonBlock.put(
            "id",
            id
        )

        when (type) {
            BlockController.Type.SHADOW -> {
                jsonBlock.put("type", "shadow")
                val value = JSONObject()
                value.put("targetId", shadowTargetId)
                jsonBlock.put("content", value)
            }
            BlockController.Type.START -> {
                jsonBlock.put("type", "start")

                val value = JSONObject()
                value.put("name", name)

                jsonBlock.put("content", value)
            }
            BlockController.Type.PATH_ROUTER -> {
                jsonBlock.put("type", "path_router")

                val value = JSONObject()
                value.put("name", name)
                val disabledPaths = JSONArray()
                disabledPathTargets.sorted().forEach(disabledPaths::put)
                value.put("disabledPaths", disabledPaths)
                val buttonLabels = JSONObject()
                pathButtonLabels.toSortedMap().forEach { (targetId, label) ->
                    buttonLabels.put(targetId.toString(), label)
                }
                value.put("buttonLabels", buttonLabels)

                jsonBlock.put("content", value)
            }

            BlockController.Type.AND,
            BlockController.Type.OR,
            BlockController.Type.XOR,
            BlockController.Type.NOT -> {
                jsonBlock.put(
                    "type",
                    type.name.lowercase()
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }
            BlockController.Type.LOG -> {
                jsonBlock.put("type", "log")

                val value = JSONObject()
                value.put("name", name)
                value.put("text", text)
                value.put("level", logLevel.name.lowercase())

                jsonBlock.put("content", value)
            }
            BlockController.Type.CLIENT_CONNECTED -> {
                jsonBlock.put("type", "client_connected")

                val value = JSONObject()
                value.put("name", name)
                value.put("timeoutMs", timeoutMs)

                jsonBlock.put("content", value)
            }
            BlockController.Type.CLIENT_DISCONNECTED -> {
                jsonBlock.put("type", "client_disconnected")

                val value = JSONObject()
                value.put("name", name)
                value.put("timeoutMs", timeoutMs)

                jsonBlock.put("content", value)
            }
            BlockController.Type.DELAY -> {
                jsonBlock.put(
                    "type",
                    "delay"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.RECV -> {
                jsonBlock.put(
                    "type",
                    "recv"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                value.put(
                    "match",
                    match
                )

                value.put(
                    "ignoreCase",
                    ignoreCase
                )

                value.put(
                    "text",
                    text
                )

                value.put(
                    "interpret_esc",
                    interpretEscapes
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.SEND,
            BlockController.Type.SEND_OBD,
            BlockController.Type.SIGNAL_MULTIPLEXER -> {
                jsonBlock.put(
                    "type",
                    when (type) {
                        BlockController.Type.SEND_OBD -> "send_obd"
                        BlockController.Type.SIGNAL_MULTIPLEXER -> "signal_multiplexer"
                        else -> "send"
                    }
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                value.put(
                    "timeoutMs",
                    timeoutMs
                )

                value.put(
                    "text",
                    text
                )

                value.put(
                    "interpret_esc",
                    interpretEscapes
                )
                if (type == BlockController.Type.SEND_OBD && customSignal != null) {
                    val config = customSignal!!
                    value.put("signalValue", signalValue)
                    value.put("customSignal", JSONObject().apply {
                        put("name", config.name)
                        put("unit", config.unit)
                        put("min", config.min)
                        put("max", config.max)
                        put("step", config.step)
                        put("byteOffset", config.byteOffset)
                        put("bitOffset", config.bitOffset)
                        put("bitLength", config.bitLength)
                        put("factor", config.factor)
                        put("offset", config.offset)
                        put("messageType", config.messageType)
                    })
                }

                jsonBlock.put(
                    "content",
                    value
                )
            }

            BlockController.Type.SEND_SIGNAL -> {
                jsonBlock.put("type", "send_signal")

                val value = JSONObject()
                value.put("name", name)
                value.put("signalPath", signalPath)
                value.put("signalValue", signalValue)
                signalMinOverride?.let { value.put("signalMin", it) }
                signalMaxOverride?.let { value.put("signalMax", it) }

                jsonBlock.put("content", value)
            }

            BlockController.Type.DEFINE_SIGNAL -> {
                jsonBlock.put("type", "define_signal")
                val config = requireNotNull(customSignal)
                val value = JSONObject()
                value.put("name", name)
                value.put("text", text)
                value.put("timeoutMs", timeoutMs)
                value.put("signalValue", signalValue)
                value.put("customSignal", JSONObject().apply {
                    put("name", config.name)
                    put("unit", config.unit)
                    put("min", config.min)
                    put("max", config.max)
                    put("step", config.step)
                    put("byteOffset", config.byteOffset)
                    put("bitOffset", config.bitOffset)
                    put("bitLength", config.bitLength)
                    put("factor", config.factor)
                    put("offset", config.offset)
                    put("messageType", "OBD")
                })
                jsonBlock.put("content", value)
            }

            BlockController.Type.VARIABLE_WRITE -> {
                jsonBlock.put("type", "variable_write")

                val value = JSONObject()
                value.put("name", name)
                value.put("variable", variableName)
                value.put("value", valueExpression)

                jsonBlock.put("content", value)
            }

            BlockController.Type.CONTAINER -> {
                jsonBlock.put(
                    "type",
                    "container"
                )

                val value =
                    JSONObject()

                value.put(
                    "name",
                    name
                )

                val childrenJson =
                    JSONArray()

                for (child in children) {
                    childrenJson.put(child)
                }

                value.put(
                    "blocks",
                    childrenJson
                )

                jsonBlock.put(
                    "content",
                    value
                )
            }
        }

        /*
         * View position.
         *
         * x/y remain in the block's current coordinate system:
         * root blocks use world coordinates,
         * child blocks use coordinates relative to their container.
         */
        val blockView =
            view

        if (blockView != null) {
            val view =
                JSONObject()

            view.put(
                "x",
                blockView.x
            )

            view.put(
                "y",
                blockView.y
            )

            jsonBlock.put(
                "view",
                view
            )
        }

        jsonBlock.put(
            "type",
            when (type) {
                Type.PATH_ROUTER -> "path_router"
                Type.SHADOW -> "shadow"
                else -> type.name.lowercase()
            }
        )

        return jsonBlock
    }
    
    private fun editLog() {
        val layout = android.view.LayoutInflater
            .from(view!!.context)
            .inflate(
                R.layout.sim_customserial_edit_log,
                null
            )

        val level = layout.findViewById<Spinner>(
            R.id.sim_customserial_edit_log_level
        )

        val message = layout.findViewById<EditText>(
            R.id.sim_customserial_edit_log_text
        )

        val levels = LogLevel.entries

        level.setSelection(
            levels.indexOf(logLevel).coerceAtLeast(0)
        )

        message.setText(text)

        android.app.AlertDialog.Builder(view!!.context)
            .setTitle(name.ifBlank { "Log" })
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                logLevel = levels[level.selectedItemPosition]
                text = message.text.toString()
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    public fun edit() {
        if (type == Type.SHADOW) {
            resolveShadowTarget()?.edit()
            return
        }
        when (type) {
            Type.START -> {
            }
            Type.DELAY ->
                editDelay()

            Type.LOG -> editLog()
            Type.RECV ->
                editReceive()

            Type.SEND,
            Type.SEND_OBD ->
                editSend()

            Type.DEFINE_SIGNAL -> editDefineSignal()
            Type.SIGNAL_MULTIPLEXER -> editSignalMultiplexer()

            Type.SEND_SIGNAL ->
                editSignal()

            Type.VARIABLE_WRITE ->
                editVariableWrite()

            Type.CONTAINER ->
                editContainer()
            Type.CLIENT_CONNECTED,
            Type.CLIENT_DISCONNECTED ->
                editClientConnectionState()
            Type.PATH_ROUTER ->
                editPathRouter()
            Type.SHADOW,
            Type.AND,
            Type.OR,
            Type.XOR,
            Type.NOT -> {

            }
        }
    }

    private fun editPathRouter() {
        val context = view!!.context
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(name)
        }
        layout.addView(
            input,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )
        val buttonInputs = view!!.getPathRouterTargets().mapIndexed { index, target ->
            val buttonInput = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setSingleLine(true)
                hint = "Button " + (index + 1)
                setText(pathButtonLabels[target.id] ?: (index + 1).toString())
            }
            layout.addView(TextView(context).apply { text = "Outgoing path " + (index + 1) })
            layout.addView(
                buttonInput,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            target.id to buttonInput
        }

        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_path_router)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                name = input.text.toString()
                pathButtonLabels.clear()
                buttonInputs.forEachIndexed { index, (targetId, buttonInput) ->
                    val label = buttonInput.text.toString().trim()
                    if (label.isNotEmpty() && label != (index + 1).toString()) {
                        pathButtonLabels[targetId] = label
                    }
                }
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editClientConnectionState() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_client_connection_state,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_client_connection_state_timeout
            )

        input.setText(
            timeoutMs.toString()
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_client_connection_state
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                timeoutMs =
                    input.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }
    private fun editDelay() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_delay,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_delay_timeout
            )

        input.setText(
            timeoutMs.toString()
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_delay
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                timeoutMs =
                    input.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    private fun editReceive() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_recv,
                    null
                )

        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_recv_timeout
            )

        timeout.setText(
            this@BlockController.timeoutMs
                .toString()
        )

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

        initial_text.setText(
            this@BlockController.text
        )

        val ignore_case =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_ignore_case
            )

        ignore_case.isChecked =
            this@BlockController.ignoreCase

        val escapes =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_recv_interpret_escapes
            )

        escapes.isChecked =
            interpretEscapes
        if (type == Type.SEND_OBD) {
            escapes.visibility = android.view.View.GONE
        }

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
                timeoutMs =
                    timeout.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                match =
                    if (
                        mode.selectedItemPosition == 1
                    ) {
                        "regex"
                    } else {
                        "exact"
                    }

                text =
                    initial_text.text.toString()

                ignoreCase =
                    ignore_case.isChecked

                interpretEscapes =
                    escapes.isChecked

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    fun isGate(): Boolean {
        return when (type) {
            BlockController.Type.AND,
            BlockController.Type.OR,
            BlockController.Type.XOR,
            BlockController.Type.NOT,
            BlockController.Type.SIGNAL_MULTIPLEXER -> true

            else -> false
        }
    }
    
    fun getSignal(): SimSignal? {
        return try {
            libautodiag.getSimSignals().firstOrNull { it.path == signalPath }
        } catch (_: Exception) {
            null
        }
    }

    fun hasSignalSlider(): Boolean =
        (type == Type.SEND_SIGNAL && getSignal() != null) ||
            (type == Type.SEND_OBD && customSignal != null) ||
            (type == Type.DEFINE_SIGNAL && customSignal != null)

    fun getSignalMin(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.min
        else getSignal()?.let { signalMinOverride ?: it.min }
    fun getSignalMax(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.max
        else getSignal()?.let { signalMaxOverride ?: it.max }
    fun getSignalStep(): Double? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.step else getSignal()?.step
    fun getSignalUnit(): String? =
        if (type == Type.SEND_OBD || type == Type.DEFINE_SIGNAL) customSignal?.unit else getSignal()?.unit

    fun getSignalDisplayName(context: Context): String {
        customSignal?.let { return it.name }
        val signal = getSignal() ?: return signalPath
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }

    fun setSignalRange(min: Double, max: Double) {
        require(min.isFinite() && max.isFinite() && min <= max) {
            "Signal minimum and maximum must be finite and minimum must not exceed maximum."
        }
        signalMinOverride = min
        signalMaxOverride = max
        updateSignalValue(signalValue)
    }

    fun updateSignalValue(value: Double) {
        val min = getSignalMin() ?: return
        val max = getSignalMax() ?: return
        val step = getSignalStep()?.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
        val clamped = value.coerceIn(min, max)
        signalValue = (min + kotlin.math.round((clamped - min) / step) * step).coerceIn(min, max)
        view?.parentView?.refresh()
    }

    private fun editSignal() {
        val signals = try {
            libautodiag.getSimSignals().sortedBy { it.name.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }

        if (signals.isEmpty()) {
            android.app.AlertDialog.Builder(view!!.context)
                .setTitle(R.string.sim_custom_serial_script_block_name_send_signal)
                .setMessage(R.string.sim_custom_serial_script_signal_unavailable)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val context = view!!.context
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val choices = Spinner(context)
        choices.adapter = ArrayAdapter(
            context,
            android.R.layout.simple_spinner_item,
            signals.map {
                val label = getSignalDisplayNameFor(context, it)
                if (it.unit.isNullOrBlank()) label else "$label (${it.unit})"
            }
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }

        val rangeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val minInput = EditText(context).apply {
            hint = "Minimum"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
        }
        val maxInput = EditText(context).apply {
            hint = "Maximum"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setSingleLine(true)
        }
        rangeRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Minimum" })
            addView(minInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rangeRow.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply { text = "Maximum" })
            addView(maxInput, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val rangeError = TextView(context)
        val valueText = TextView(context)
        val slider = SeekBar(context)
        layout.addView(choices)
        layout.addView(rangeRow)
        layout.addView(rangeError)
        layout.addView(valueText)
        layout.addView(slider)

        var selectedSignal = signals.firstOrNull { it.path == signalPath } ?: signals.first()
        var selectedValue = signalValue
        var selectedMin = signalMinOverride ?: selectedSignal.min
        var selectedMax = signalMaxOverride ?: selectedSignal.max
        var configuringSignal = false
        var updatingSlider = false

        fun formatNumber(value: Double): String =
            if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

        fun refreshRange(): Boolean {
            val min = minInput.text.toString().trim().toDoubleOrNull()
            val max = maxInput.text.toString().trim().toDoubleOrNull()
            minInput.error = null
            maxInput.error = null
            rangeError.text = ""

            if (min == null || !min.isFinite()) {
                minInput.error = "Enter a valid minimum"
                slider.isEnabled = false
                return false
            }
            if (max == null || !max.isFinite()) {
                maxInput.error = "Enter a valid maximum"
                slider.isEnabled = false
                return false
            }
            if (min > max) {
                rangeError.text = "Minimum must not exceed maximum"
                slider.isEnabled = false
                return false
            }

            selectedMin = min
            selectedMax = max
            selectedValue = selectedValue.coerceIn(selectedMin, selectedMax)
            val step = selectedSignal.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
            val stepCount = kotlin.math.ceil((selectedMax - selectedMin) / step)
                .coerceIn(0.0, 100000.0).toInt()
            updatingSlider = true
            slider.isEnabled = true
            slider.max = stepCount
            slider.progress = kotlin.math.round((selectedValue - selectedMin) / step)
                .toInt().coerceIn(0, stepCount)
            selectedValue = (selectedMin + slider.progress * step).coerceAtMost(selectedMax)
            updatingSlider = false
            valueText.text = formatSignalValue(selectedSignal, selectedValue)
            return true
        }

        fun configureSignal(signal: SimSignal) {
            configuringSignal = true
            val isCurrentSignal = signal.path == signalPath
            selectedSignal = signal
            selectedMin = if (isCurrentSignal) signalMinOverride ?: signal.min else signal.min
            selectedMax = if (isCurrentSignal) signalMaxOverride ?: signal.max else signal.max
            selectedValue = if (isCurrentSignal) {
                signalValue
            } else {
                val current = try {
                    SimGeneratorGuiManager.getSignalValue(signal.path)
                } catch (_: Exception) {
                    Double.NaN
                }
                if (current.isNaN()) signal.min else current
            }
            minInput.setText(formatNumber(selectedMin))
            maxInput.setText(formatNumber(selectedMax))
            configuringSignal = false
            refreshRange()
        }

        minInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!configuringSignal) refreshRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        maxInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!configuringSignal) refreshRange()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider || !slider.isEnabled) return
                val step = selectedSignal.step.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
                selectedValue = (selectedMin + progress * step).coerceAtMost(selectedMax)
                valueText.text = formatSignalValue(selectedSignal, selectedValue)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })

        choices.setSelection(signals.indexOf(selectedSignal).coerceAtLeast(0))
        choices.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, item: android.view.View?, position: Int, id: Long) {
                if (position in signals.indices && signals[position].path != selectedSignal.path) {
                    configureSignal(signals[position])
                }
            }
        }
        configureSignal(selectedSignal)

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_send_signal)
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshRange()) return@setOnClickListener
                signalPath = selectedSignal.path
                setSignalRange(selectedMin, selectedMax)
                updateSignalValue(selectedValue)
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun getSignalDisplayNameFor(context: Context, signal: SimSignal): String {
        val resourceName = "signal_" + signal.path.replace(".", "_")
        val resourceId = context.resources.getIdentifier(resourceName, "string", context.packageName)
        return if (resourceId != 0) context.getString(resourceId) else signal.name.ifBlank { signal.path }
    }

    private fun formatSignalValue(signal: SimSignal, value: Double): String {
        val shown = if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
        return if (signal.unit.isNullOrBlank()) shown else "$shown ${signal.unit}"
    }

    private fun editSend() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_send,
                    null
                )

        val timeout =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_timeout
            )

        timeout.setText(
            this@BlockController.timeoutMs
                .toString()
        )

        val initial_text_label =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_send_text_label
            )

        val initial_text =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_send_text
            )

        initial_text.setText(
            this@BlockController.text
        )

        val hexValidationError = TextView(view!!.context).apply {
            setTextColor(0xffb00020.toInt())
            textSize = 12f
            visibility = android.view.View.GONE
        }

        if (type == Type.SEND_OBD) {
            initial_text_label.setText(R.string.sim_customserial_edit_send_hex_text_label)
            layout.addView(hexValidationError, layout.indexOfChild(initial_text) + 1)

            fun updateHexValidation() {
                val error = validateObdHexAscii(initial_text.text.toString(), allowExpressions = true)
                hexValidationError.text = when (error) {
                    HexAsciiValidationError.EMPTY ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_empty)
                    HexAsciiValidationError.INVALID_CHARACTERS ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_invalid_characters)
                    HexAsciiValidationError.ODD_LENGTH ->
                        view!!.context.getString(R.string.sim_customserial_edit_send_hex_odd_length)
                    null -> ""
                }
                hexValidationError.visibility =
                    if (error == null) android.view.View.GONE else android.view.View.VISIBLE
            }

            initial_text.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateHexValidation()
                }

                override fun afterTextChanged(s: Editable?) {}
            })
            updateHexValidation()
        }

        val escapes =
            layout.findViewById<CheckBox>(
                R.id.sim_customserial_edit_send_interpret_escapes
            )

        escapes.isChecked =
            interpretEscapes
        if (type == Type.SIGNAL_MULTIPLEXER) {
            timeout.visibility = android.view.View.GONE
        }
        if (type == Type.SEND_OBD || type == Type.SIGNAL_MULTIPLEXER) {
            escapes.visibility = android.view.View.GONE
        }
        if (type == Type.SIGNAL_MULTIPLEXER) {
            initial_text.visibility = android.view.View.GONE
        }

        val dialog = android.app.AlertDialog.Builder(view!!.context)
            .setTitle(
                when (type) {
                    Type.SEND_OBD -> R.string.sim_custom_serial_script_block_name_send_obd
                    Type.SIGNAL_MULTIPLEXER -> R.string.sim_custom_serial_script_block_name_signal_multiplexer
                    else -> R.string.sim_custom_serial_script_send
                }
            )
            .setView(layout)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (type == Type.SEND_OBD && validateObdHexAscii(initial_text.text.toString(), allowExpressions = true) != null) {
                    val error = validateObdHexAscii(initial_text.text.toString(), allowExpressions = true)
                    hexValidationError.text = when (error) {
                        HexAsciiValidationError.EMPTY ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_empty)
                        HexAsciiValidationError.INVALID_CHARACTERS ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_invalid_characters)
                        HexAsciiValidationError.ODD_LENGTH ->
                            view!!.context.getString(R.string.sim_customserial_edit_send_hex_odd_length)
                        null -> ""
                    }
                    hexValidationError.visibility = android.view.View.VISIBLE
                    return@setOnClickListener
                }

                timeoutMs =
                    timeout.text
                        .toString()
                        .toIntOrNull()
                        ?.coerceAtLeast(0)
                        ?: DEFAULT_TIMEOUT_MS

                text = initial_text.text.toString()
                interpretEscapes = escapes.isChecked
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun editCustomSignal() {
        val context = view!!.context
        val previousConfig = customSignal
        val current = previousConfig ?: CustomSignalConfig()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val enabled = CheckBox(context).apply {
            text = "Enable custom signal"
            isChecked = true
        }
        layout.addView(enabled)
        val fields = linkedMapOf<String, EditText>()
        fun addField(key: String, label: String, value: String, numeric: Boolean = true) {
            layout.addView(TextView(context).apply { text = label })
            val input = EditText(context).apply {
                inputType = if (numeric) {
                    InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                }
                setSingleLine(true)
                setText(value)
            }
            fields[key] = input
            layout.addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        addField("name", "Signal name", current.name, false)
        addField("unit", "Unit", current.unit, false)
        addField("min", "Minimum", current.min.toString())
        addField("max", "Maximum", current.max.toString())
        addField("step", "Slider step", current.step.toString())
        addField("byteOffset", "Response byte offset (0-based)", current.byteOffset.toString())
        addField("bitOffset", "Bit offset (LSB first, 0-7)", current.bitOffset.toString())
        addField("bitLength", "Bit length (1-32)", current.bitLength.toString())
        addField("factor", "Physical value = raw × factor + offset", current.factor.toString())
        addField("offset", "Physical value offset", current.offset.toString())

        android.app.AlertDialog.Builder(context)
            .setTitle("Custom OBD signal")
            .setView(android.widget.ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (!enabled.isChecked) {
                    customSignal = null
                    signalValue = 0.0
                } else {
                    try {
                        val config = CustomSignalConfig(
                            name = fields.getValue("name").text.toString().trim().ifBlank { "Signal" },
                            unit = fields.getValue("unit").text.toString().trim(),
                            min = fields.getValue("min").text.toString().toDouble(),
                            max = fields.getValue("max").text.toString().toDouble(),
                            step = fields.getValue("step").text.toString().toDouble(),
                            byteOffset = fields.getValue("byteOffset").text.toString().toInt(),
                            bitOffset = fields.getValue("bitOffset").text.toString().toInt(),
                            bitLength = fields.getValue("bitLength").text.toString().toInt(),
                            factor = fields.getValue("factor").text.toString().toDouble(),
                            offset = fields.getValue("offset").text.toString().toDouble()
                        )
                        require(config.min.isFinite() && config.max.isFinite() && config.min <= config.max) {
                            "Minimum and maximum must be finite and minimum must not exceed maximum."
                        }
                        require(config.step > 0.0 && config.step.isFinite()) { "Slider step must be positive." }
                        require(config.factor != 0.0 && config.factor.isFinite() && config.offset.isFinite()) {
                            "Factor must be finite and non-zero; offset must be finite."
                        }
                        require(config.byteOffset >= 0 && config.bitOffset in 0..7 && config.bitLength in 1..32) {
                            "Response byte offset must be non-negative, bit offset 0-7 and bit length 1-32."
                        }
                        customSignal = config
                        updateSignalValue(if (previousConfig != null) signalValue else config.min)
                        onDataChanged()
                    } catch (error: Exception) {
                        android.app.AlertDialog.Builder(context)
                            .setTitle("Invalid custom signal")
                            .setMessage(error.message ?: "Invalid signal configuration.")
                            .setPositiveButton(android.R.string.ok, null)
                            .show()
                    }
                }
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editSignalMultiplexer() {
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
            hint = "Name"
        }
        val timeoutInput = EditText(context).apply {
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(timeoutMs.toString())
            hint = "Timeout (ms)"
        }
        val targetsLabel = TextView(context).apply {
            text = "Targets"
        }
        val targets = TextView(context).apply {
            text = sources.takeIf { it.isNotEmpty() }?.joinToString("\n") { it.name.ifBlank { it.type.name } }
                ?: "No linked signals"
        }
        val error = TextView(context).apply {
            text = linkValidationError.orEmpty()
            setTextColor(android.graphics.Color.RED)
            visibility = if (text.isBlank()) android.view.View.GONE else android.view.View.VISIBLE
        }
        layout.addView(nameInput)
        layout.addView(TextView(context).apply { text = "Timeout (ms)" })
        layout.addView(timeoutInput)
        layout.addView(targetsLabel)
        layout.addView(targets)
        layout.addView(error)
        android.app.AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_block_name_signal_multiplexer)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                name = nameInput.text.toString().trim().ifBlank { "Signal multiplexer" }
                timeoutMs = timeoutInput.text.toString().toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                linkValidationError = null
                linkValidationErrorFromAttempt = false
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editDefineSignal() {
        val context = view!!.context
        val current = customSignal ?: CustomSignalConfig()
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18)
        }
        val fields = linkedMapOf<String, EditText>()
        val errors = linkedMapOf<String, TextView>()

        fun addFieldRow(vararg definitions: Triple<String, String, String>) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            for ((key, label, value) in definitions) {
                val column = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(4)
                }
                column.addView(TextView(context).apply {
                    text = label
                    textSize = 12f
                })
                val input = EditText(context).apply {
                    setSingleLine(true)
                    inputType = if (key == "name" || key == "unit" || key == "example") {
                        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    } else {
                        InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
                    }
                    setText(value)
                }
                val error = TextView(context).apply {
                    setTextColor(android.graphics.Color.RED)
                    textSize = 10f
                }
                fields[key] = input
                errors[key] = error
                column.addView(input)
                column.addView(error)
                row.addView(column, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            layout.addView(row)
        }

        addFieldRow(
            Triple("name", "Name", current.name),
            Triple("unit", "Unit", current.unit)
        )
        addFieldRow(Triple("timeout", "Timeout (ms)", timeoutMs.toString()))
        addFieldRow(Triple("example", "Example response", text.ifBlank { "410000" }))
        val valueLabel = TextView(context).apply {
            textSize = 14f
        }
        val slider = SeekBar(context)
        val preview = TextView(context).apply {
            textSize = 13f
        }
        layout.addView(valueLabel)
        layout.addView(slider)
        layout.addView(TextView(context).apply {
            text = "Preview"
            textSize = 12f
        })
        layout.addView(preview)

        addFieldRow(
            Triple("min", "Minimum", current.min.toString()),
            Triple("max", "Maximum", current.max.toString())
        )
        addFieldRow(
            Triple("step", "Slider step", current.step.toString()),
            Triple("factor", "Factor", current.factor.toString())
        )
        addFieldRow(
            Triple("offset", "Physical offset", current.offset.toString()),
            Triple("byteOffset", "Byte offset", current.byteOffset.toString())
        )
        addFieldRow(
            Triple("bitOffset", "Bit offset", current.bitOffset.toString()),
            Triple("bitLength", "Bit span", current.bitLength.toString())
        )

        var selectedValue = signalValue
        var activeConfig: CustomSignalConfig? = null
        var activeBase: ByteArray? = null
        var updatingSlider = false

        fun parsedConfig(): Pair<CustomSignalConfig?, MutableMap<String, String>> {
            val validation = mutableMapOf<String, String>()
            fun number(key: String): Double? = fields[key]?.text?.toString()?.trim()?.toDoubleOrNull()
                ?.takeIf { it.isFinite() } ?: run {
                    validation[key] = "Enter a valid number"
                    null
                }
            fun integer(key: String): Int? = fields[key]?.text?.toString()?.trim()?.toIntOrNull()
                ?: run {
                    validation[key] = "Enter an integer"
                    null
                }
            val min = number("min")
            val max = number("max")
            val step = number("step")
            val factor = number("factor")
            val offset = number("offset")
            val byteOffset = integer("byteOffset")
            val bitOffset = integer("bitOffset")
            val bitLength = integer("bitLength")
            if (min == null || max == null || step == null || factor == null || offset == null ||
                byteOffset == null || bitOffset == null || bitLength == null
            ) return Pair(null, validation)
            val config = CustomSignalConfig(
                name = fields.getValue("name").text.toString().trim().ifBlank { "Signal" },
                unit = fields.getValue("unit").text.toString().trim(),
                min = min,
                max = max,
                step = step,
                byteOffset = byteOffset,
                bitOffset = bitOffset,
                bitLength = bitLength,
                factor = factor,
                offset = offset,
                messageType = "OBD"
            )
            if (min > max) validation["max"] = "Maximum must be greater than or equal to minimum"
            if (step <= 0.0) validation["step"] = "Step must be greater than zero"
            if (factor == 0.0) validation["factor"] = "Factor must not be zero"
            if (byteOffset < 0) validation["byteOffset"] = "Byte offset must be non-negative"
            if (bitOffset !in 0..7) validation["bitOffset"] = "Bit offset must be between 0 and 7"
            if (bitLength !in 1..32) validation["bitLength"] = "Bit span must be between 1 and 32"
            if (bitLength in 1..32 && factor != 0.0) {
                val rawLimit = (1L shl bitLength) - 1L
                val minRaw = (min - offset) / factor
                val maxRaw = (max - offset) / factor
                if (minRaw < 0.0 || minRaw > rawLimit.toDouble()) {
                    validation["min"] = "Minimum is outside the 0–$rawLimit raw range"
                }
                if (maxRaw < 0.0 || maxRaw > rawLimit.toDouble()) {
                    validation["max"] = "Maximum exceeds the $bitLength-bit raw limit of $rawLimit"
                }
            }
            return Pair(config, validation)
        }

        fun parseExample(): ByteArray? {
            val input = fields.getValue("example").text.toString()
                .replace("0x", "", ignoreCase = true)
                .replace(Regex("[\\s,;:_-]"), "")
            if (input.isEmpty() || input.length % 2 != 0 ||
                !input.all { it in "0123456789abcdefABCDEF" }
            ) return null
            return ByteArray(input.length / 2) { index ->
                input.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        }

        fun refreshPreview(): Boolean {
            val (config, validation) = parsedConfig()
            val base = parseExample()
            if (base == null) validation["example"] = "Enter an even number of hexadecimal digits"
            if (config != null && validation.isEmpty() && base != null) {
                try {
                    config.mask(base.size)
                    if (config.mask(base.size).take(2).any { it.toInt() != 0 }) {
                        validation["byteOffset"] = "OBD service and PID bytes cannot be modified"
                    }
                } catch (error: Exception) {
                    val message = error.message ?: "Bit range exceeds the example response"
                    val field = if (message.contains("exceeds")) "byteOffset" else "bitLength"
                    validation[field] = message
                }
            }
            for ((key, label) in errors) {
                label.text = validation[key].orEmpty()
            }
            val valid = validation.isEmpty() && config != null && base != null
            if (!valid) {
                activeConfig = null
                activeBase = null
                slider.isEnabled = false
                valueLabel.text = "Invalid signal configuration"
                preview.text = "Unavailable"
                return false
            }
            val validConfig = config ?: return false
            val validBase = base ?: return false
            activeConfig = validConfig
            activeBase = validBase
            val count = kotlin.math.floor((validConfig.max - validConfig.min) / validConfig.step + 1e-9)
                .toInt().coerceIn(0, 100000)
            val clamped = selectedValue.coerceIn(validConfig.min, validConfig.max)
            selectedValue = (validConfig.min + kotlin.math.round((clamped - validConfig.min) / validConfig.step) * validConfig.step)
                .coerceIn(validConfig.min, validConfig.max)
            updatingSlider = true
            slider.max = count
            slider.progress = kotlin.math.round((selectedValue - validConfig.min) / validConfig.step)
                .toInt().coerceIn(0, count)
            slider.isEnabled = count > 0
            updatingSlider = false
            val shown = if (selectedValue == selectedValue.toLong().toDouble()) selectedValue.toLong().toString() else selectedValue.toString()
            valueLabel.text = "Value: $shown" + validConfig.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            preview.text = try {
                validConfig.apply(validBase, selectedValue).joinToString("") { "%02X".format(it.toInt() and 0xFF) }
            } catch (error: Exception) {
                "Invalid: " + (error.message ?: "Cannot build response")
            }
            return true
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                refreshPreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        }
        fields.values.forEach { it.addTextChangedListener(watcher) }
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                if (updatingSlider) return
                val config = activeConfig ?: return
                selectedValue = (config.min + progress * config.step).coerceAtMost(config.max)
                val shown = if (selectedValue == selectedValue.toLong().toDouble()) selectedValue.toLong().toString() else selectedValue.toString()
                valueLabel.text = "Value: $shown" + config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                preview.text = try {
                    config.apply(activeBase ?: return, selectedValue)
                        .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
                } catch (error: Exception) {
                    "Invalid: " + (error.message ?: "Cannot build response")
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        refreshPreview()

        val dialog = android.app.AlertDialog.Builder(context)
            .setTitle("Custom Vehicle Signal")
            .setView(android.widget.ScrollView(context).apply { addView(layout) })
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (!refreshPreview()) return@setOnClickListener
                val config = activeConfig ?: return@setOnClickListener
                text = fields.getValue("example").text.toString()
                timeoutMs = fields.getValue("timeout").text.toString().toIntOrNull()?.coerceAtLeast(0) ?: DEFAULT_TIMEOUT_MS
                customSignal = config.copy(messageType = "OBD")
                updateSignalValue(selectedValue)
                linkValidationError = null
                onDataChanged()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun editVariableWrite() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_variable_write,
                    null
                )

        val variable =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_variable_write_name
            )

        variable.setText(variableName)

        val warning =
            layout.findViewById<TextView>(
                R.id.sim_customserial_edit_variable_write_warning
            )

        fun updateWarning() {
            warning.visibility = if (
                SerialExpressionEngine.isManagedSpecialVariable(variable.text.toString())
            ) {
                android.view.View.VISIBLE
            } else {
                android.view.View.GONE
            }
        }

        variable.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updateWarning()
            }

            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        updateWarning()

        val value =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_variable_write_value
            )

        value.setText(valueExpression)

        android.app.AlertDialog.Builder(view!!.context)
            .setTitle(R.string.sim_custom_serial_script_block_name_variable_write)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                variableName = variable.text.toString().trim()
                valueExpression = value.text.toString()
                onDataChanged()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun editContainer() {
        val layout =
            android.view.LayoutInflater
                .from(view!!.context)
                .inflate(
                    R.layout.sim_customserial_edit_container,
                    null
                )

        val input =
            layout.findViewById<EditText>(
                R.id.sim_customserial_edit_container_name
            )

        input.setText(
            this@BlockController.name
        )

        android.app.AlertDialog.Builder(
            view!!.context
        )
            .setTitle(
                R.string.sim_custom_serial_script_container
            )
            .setView(layout)
            .setPositiveButton(
                android.R.string.ok
            ) { _, _ ->
                name =
                    input.text.toString()

                onDataChanged()
            }
            .setNegativeButton(
                android.R.string.cancel,
                null
            )
            .show()
    }

    // TEMP area
    fun dp(
        amount: Int
    ): Int {
        return view!!
            .parentView!!
            .model!!
            .dp(amount)
    }
    // End TEMP area
}

open class ObdResponseBlockController(
    type: BlockController.Type = BlockController.Type.SEND_OBD,
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    text: String = "",
    interpretEscapes: Boolean = false,
    name: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalPath: String = "",
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig? = null,
    signalMinOverride: Double? = null,
    signalMaxOverride: Double? = null
) : BlockController(
    type = type,
    timeoutMs = timeoutMs,
    text = text,
    interpretEscapes = interpretEscapes,
    name = name,
    view = view,
    parent = parent,
    id = id,
    signalPath = signalPath,
    signalValue = signalValue,
    customSignal = customSignal,
    signalMinOverride = signalMinOverride,
    signalMaxOverride = signalMaxOverride
) {
    fun buildBaseResponsePayload(interpolate: (String) -> String): ByteArray {
        val interpolated = interpolate(text)
        val validationError = validateObdHexAscii(interpolated)
        require(validationError == null) {
            when (validationError) {
                HexAsciiValidationError.EMPTY -> "OBD data must not be empty"
                HexAsciiValidationError.INVALID_CHARACTERS -> "OBD data must contain only hexadecimal ASCII characters"
                HexAsciiValidationError.ODD_LENGTH -> "OBD data must contain complete byte pairs"
                null -> ""
            }
        }
        val input = interpolated
            .replace("0x", "", ignoreCase = true)
            .replace(Regex("[\\s,;:_-]"), "")
        return ByteArray(input.length / 2) { index ->
            input.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }

    open fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController> = emptyList()
    ): ByteArray {
        val base = buildBaseResponsePayload(interpolate)
        val config = customSignal ?: return base
        updateSignalValue(signalValue)
        return config.apply(base, signalValue)
    }
}

class SignalSendBlockController(
    name: String = "",
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalPath: String = "",
    signalValue: Double = 0.0,
    signalMinOverride: Double? = null,
    signalMaxOverride: Double? = null
) : ObdResponseBlockController(
    type = BlockController.Type.SEND_SIGNAL,
    name = name,
    view = view,
    parent = parent,
    id = id,
    signalPath = signalPath,
    signalValue = signalValue,
    signalMinOverride = signalMinOverride,
    signalMaxOverride = signalMaxOverride
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        require(getSignal() != null) {
            "Unknown signal: " + signalPath
        }
        updateSignalValue(signalValue)
        return requireNotNull(libautodiag.getObdSignalResponse(signalPath, signalValue)) {
            "Signal has no supported OBD response: " + signalPath
        }
    }
}

class DefineSignalBlockController(
    name: String = "Custom Vehicle Signal",
    text: String = "410000",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null,
    signalValue: Double = 0.0,
    customSignal: CustomSignalConfig = CustomSignalConfig()
) : ObdResponseBlockController(
    type = BlockController.Type.DEFINE_SIGNAL,
    timeoutMs = timeoutMs,
    name = name,
    text = text,
    view = view,
    parent = parent,
    id = id,
    signalValue = signalValue,
    customSignal = customSignal
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        val config = requireNotNull(customSignal) {
            "Configure the signal before sending its response."
        }
        updateSignalValue(signalValue)
        return config.apply(buildBaseResponsePayload(interpolate), signalValue)
    }
}

class SignalMultiplexerBlockController(
    name: String = "",
    text: String = "",
    timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    view: BlockView? = null,
    parent: BlockController? = null,
    id: Int? = null
) : ObdResponseBlockController(
    type = BlockController.Type.SIGNAL_MULTIPLEXER,
    timeoutMs = timeoutMs,
    name = name,
    text = text,
    view = view,
    parent = parent,
    id = id
) {
    override fun buildResponsePayload(
        interpolate: (String) -> String,
        signalSources: List<BlockController>
    ): ByteArray {
        return SignalResponseMerger.merge(signalSources.map { it.toSignalMergeSource(interpolate) })
    }
}
