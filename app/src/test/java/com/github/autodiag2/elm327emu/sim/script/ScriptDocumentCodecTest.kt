package com.github.autodiag2.elm327emu.sim.script

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.BlockControllerFactory
import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockController
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ScriptDocumentCodecTest {
    private fun block(id: Int, type: String, content: JSONObject = JSONObject()): JSONObject =
        JSONObject().put("id", id).put("type", type).put("content", content)

    private fun document(
        blocks: List<JSONObject> = emptyList(),
        links: List<Pair<Int, Int>> = emptyList()
    ): JSONObject = JSONObject()
        .put("schema", SCHEMA)
        .put("version", VERSION)
        .put("content", JSONObject()
            .put("block", JSONArray().apply { blocks.forEach { put(it) } })
            .put("flow", JSONArray().apply {
                links.forEach { (from, to) -> put(JSONObject().put("from", from).put("to", to)) }
            }))

    private fun assertError(resource: Int, json: JSONObject) {
        val error = assertThrows(ScriptDocumentException::class.java) { ScriptDocumentCodec.decode(json) }
        assertEquals(resource, error.resourceId)
    }

    @Test
    fun roundTripPreservesGraphPositionsAndSources() {
        val start = block(1, "start", JSONObject().put("name", "Start"))
            .put("view", JSONObject().put("x", 12.5).put("y", -6.0))
        val log = block(2, "log", JSONObject().put("name", "Log").put("text", "Hello").put("level", "debug"))
        val container = block(3, "container", JSONObject().put("name", "Group").put("blocks", JSONArray().put(4)))
        val shadow = block(4, "shadow", JSONObject().put("targetId", 2))
            .put("view", JSONObject().put("x", 4.0).put("y", 8.0))
        val json = document(listOf(start, log, container, shadow), listOf(1 to 2))
            .put("sources", JSONArray().put(JSONObject().put("title", "Reference")))

        val decoded = ScriptDocumentCodec.decode(json)
        assertEquals(3, decoded.blocks.first { it.id == 4 }.parent?.id)
        assertEquals(2, (decoded.blocks.first { it.id == 4 } as ShadowBlockController).shadowTargetId)
        assertEquals(listOf(1 to 2), decoded.links)
        assertEquals(ScriptBlockPosition(12.5f, -6f), decoded.positions[1])

        val encoded = ScriptDocumentCodec.encode(decoded)
        val restored = ScriptDocumentCodec.decode(encoded)
        assertEquals(decoded.blocks.map { it.id }, restored.blocks.map { it.id })
        assertEquals(decoded.links, restored.links)
        assertEquals(decoded.positions, restored.positions)
        assertEquals("Reference", restored.sources.getJSONObject(0).getString("title"))
        encoded.getJSONArray("sources").getJSONObject(0).put("title", "Changed")
        assertEquals("Reference", decoded.sources.getJSONObject(0).getString("title"))
    }

    @Test
    fun rejectsUnsupportedHeadersAndMalformedContent() {
        assertError(R.string.sim_custom_serial_script_import_unsupported_schema, document().put("schema", "other"))
        for (version in listOf(0.9, 2.0)) {
            assertError(R.string.sim_custom_serial_script_import_unsupported_version, document().put("version", version))
        }
        assertError(R.string.sim_custom_serial_script_import_unsupported_version, document().apply { remove("version") })
        assertError(R.string.sim_custom_serial_script_import_missing_content, document().apply { remove("content") })
        assertError(
            R.string.sim_custom_serial_script_import_invalid_document,
            document().put("content", JSONObject().put("block", "wrong"))
        )
        for (missing in listOf("block", "flow")) {
            val incomplete = document()
            incomplete.getJSONObject("content").remove(missing)
            assertError(R.string.sim_custom_serial_script_import_invalid_document, incomplete)
        }
    }

    @Test
    fun rejectsUnknownBlocksEvenWhenTheyHaveNoLinks() {
        val json = document(listOf(block(1, "start"), block(2, "future_block")))
        val error = assertThrows(ScriptDocumentException::class.java) { ScriptDocumentCodec.decode(json) }
        assertEquals(R.string.sim_custom_serial_script_import_unknown_block_type, error.resourceId)
        assertEquals("future_block", error.arguments.single())
    }

    @Test
    fun rejectsDuplicateIdsAndInvalidReferences() {
        assertError(R.string.sim_custom_serial_script_import_duplicate_block_id,
            document(listOf(block(1, "start"), block(1, "log"))))
        assertError(R.string.sim_custom_serial_script_import_invalid_shadow_target,
            document(listOf(block(1, "shadow", JSONObject().put("targetId", 99)))))
        assertError(R.string.sim_custom_serial_script_import_missing_link_source,
            document(listOf(block(1, "start")), listOf(9 to 1)))
        assertError(R.string.sim_custom_serial_script_import_missing_link_destination,
            document(listOf(block(1, "start")), listOf(1 to 9)))
        assertError(R.string.sim_custom_serial_script_import_duplicate_link,
            document(listOf(block(1, "start"), block(2, "log")), listOf(1 to 2, 1 to 2)))
    }

    @Test
    fun validatesContainerAndControlsRelationships() {
        fun container(id: Int, child: Int) =
            block(id, "container", JSONObject().put("blocks", JSONArray().put(child)))
        assertError(R.string.sim_custom_serial_script_import_container_cycle,
            document(listOf(container(1, 2), container(2, 1))))
        assertError(R.string.sim_custom_serial_script_import_container_self_reference,
            document(listOf(container(1, 1))))
        assertError(R.string.sim_custom_serial_script_import_missing_container_child,
            document(listOf(container(1, 9))))
        assertError(R.string.sim_custom_serial_script_import_multiple_parents,
            document(listOf(container(1, 3), container(2, 3), block(3, "log"))))
        assertError(R.string.sim_custom_serial_script_controls_child_error_message,
            document(listOf(block(1, "controls", JSONObject().put("blocks", JSONArray().put(2))), block(2, "log"))))
        assertError(R.string.sim_custom_serial_script_import_shadow_link,
            document(listOf(block(1, "start"), block(2, "shadow", JSONObject().put("targetId", 1))), listOf(1 to 2)))
        assertError(R.string.sim_custom_serial_script_import_controls_link,
            document(listOf(block(1, "start"), block(2, "controls")), listOf(1 to 2)))
    }

    @Test
    fun validationDoesNotAttachParentsWhenItFails() {
        val container = ContainerBlockController(children = mutableListOf(2, 99), id = 1)
        val child = BlockController.fromJson(block(2, "log"), 2, null)!!
        assertThrows(ScriptDocumentException::class.java) {
            ScriptDocumentValidator.validateGraph(listOf(container, child), emptyList())
        }
        assertFalse(child.parent != null)
    }

    @Test
    fun legacyTypeNamesStillResolve() {
        assertEquals(BlockController.Type.VEHICLE_COMMAND_SEND, BlockControllerFactory.typeForName("send_obd"))
        assertEquals(BlockController.Type.CUSTOM_SIGNAL, BlockControllerFactory.typeForName("define_signal"))
    }
}
