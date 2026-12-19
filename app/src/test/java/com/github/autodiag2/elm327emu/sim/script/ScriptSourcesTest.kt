package com.github.autodiag2.elm327emu.sim.script

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScriptSourcesTest {

    @Test
    fun parsesCommonSourceFieldsAndKeepsAdditionalMetadata() {
        val sources = JSONArray().put(
            JSONObject()
                .put("title", "Nissan Leaf Service Manual")
                .put("url", "https://example.com/manual")
                .put("date", "2024-06-01")
                .put("authors", JSONArray().put("Author One").put("Author Two"))
                .put("description", "Battery control unit commands")
                .put("documentId", "LEAF-SM-01")
        )

        val parsed = parseScriptSources(sources)

        assertEquals(1, parsed.size)
        assertEquals("Nissan Leaf Service Manual", parsed[0].title)
        assertEquals(
            listOf("Url", "Date", "Authors", "Description", "Document Id"),
            parsed[0].fields.map { it.first }
        )
        assertEquals("https://example.com/manual", parsed[0].fields[0].second)
        assertTrue(parsed[0].fields[2].second.contains("Author One"))
        assertTrue(parsed[0].fields[2].second.contains("Author Two"))
    }

    @Test
    fun givesUntitledSourcesStableNames() {
        val sources = JSONArray()
            .put(JSONObject().put("url", "https://example.com/one"))
            .put(JSONObject().put("url", "https://example.com/two"))

        val parsed = parseScriptSources(sources)

        assertEquals(listOf("Source 1", "Source 2"), parsed.map { it.title })
    }

    @Test
    fun copiesSourcesWithoutSharingTheOriginalJsonArray() {
        val original = JSONArray().put(JSONObject().put("url", "https://example.com"))
        val copied = copyScriptSources(original)

        assertEquals(1, copied.length())
        copied.getJSONObject(0).put("url", "https://changed.example")
        assertTrue(original.getJSONObject(0).getString("url") == "https://example.com")
    }
}
