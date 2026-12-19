package com.github.autodiag2.elm327emu.sim.script

import org.json.JSONArray
import org.json.JSONObject

internal data class ScriptSourceDisplay(
    val title: String,
    val fields: List<Pair<String, String>>
)

internal fun copyScriptSources(sources: JSONArray?): JSONArray {
    if (sources == null) return JSONArray()
    return runCatching { JSONArray(sources.toString()) }.getOrElse { JSONArray() }
}

internal fun parseScriptSources(sources: JSONArray): List<ScriptSourceDisplay> {
    return (0 until sources.length()).mapNotNull { index ->
        val source = sources.optJSONObject(index) ?: return@mapNotNull null
        val title = sequenceOf("title", "name", "label")
            .map { source.optString(it).trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: "Source ${index + 1}"
        val titleKeys = setOf("title", "name", "label")
        val orderedKeys = listOf(
            "url",
            "date",
            "published",
            "accessed",
            "author",
            "authors",
            "publisher",
            "version",
            "type",
            "vehicle",
            "description"
        )
        val keys = source.keys().asSequence().toList()
        val sortedKeys = orderedKeys.filter { it in keys } +
            keys.filter { it !in orderedKeys && it !in titleKeys }.sorted()
        val fields = sortedKeys.mapNotNull { key ->
            val value = source.opt(key)
            if (value == null || value === JSONObject.NULL) return@mapNotNull null
            val text = when (value) {
                is JSONObject -> value.toString(2)
                is JSONArray -> value.toString(2)
                else -> value.toString()
            }.trim()
            if (text.isEmpty()) null else key.toSourceLabel() to text
        }
        ScriptSourceDisplay(title, fields)
    }
}

private fun String.toSourceLabel(): String {
    return replace(Regex("([a-z])([A-Z])"), "$1 $2")
        .replace('_', ' ')
        .split(Regex("\\s+"))
        .filter { it.isNotBlank() }
        .joinToString(" ") { word ->
            word.replaceFirstChar { it.uppercase() }
        }
}
