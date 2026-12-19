package com.github.autodiag2.elm327emu.sim.script

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.BlockControllerFactory
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

const val SCHEMA = "autodiag/sim/elm327/serialscript"
const val VERSION = 1.0

internal data class ScriptBlockPosition(val x: Float?, val y: Float?)

internal data class ScriptDocument(
    val blocks: List<BlockController>,
    val links: List<Pair<Int, Int>>,
    val positions: Map<Int, ScriptBlockPosition>,
    val sources: JSONArray
)

/** Reads and writes the script format without changing the editor. */
internal object ScriptDocumentCodec {
    fun encode(document: ScriptDocument): JSONObject {
        val blocks = JSONArray()
        for (block in document.blocks) {
            val json = block.toJson(includeView = false)
            document.positions[block.id]?.let { position ->
                json.put("view", JSONObject().apply {
                    position.x?.let { put("x", it) }
                    position.y?.let { put("y", it) }
                })
            }
            blocks.put(json)
        }
        val flow = JSONArray()
        for ((from, to) in document.links) {
            flow.put(JSONObject().put("from", from).put("to", to))
        }
        return JSONObject()
            .put("schema", SCHEMA)
            .put("version", VERSION)
            .put("sources", copyScriptSources(document.sources))
            .put("content", JSONObject().put("block", blocks).put("flow", flow))
    }

    fun decode(
        root: JSONObject,
        stringResolver: ((Int, Array<out Any?>) -> String)? = null
    ): ScriptDocument {
        try {
            ScriptDocumentValidator.validateHeader(root)
            val content = root.getJSONObject("content")
            val jsonBlocks = requiredArray(content, "block")
            val jsonFlow = requiredArray(content, "flow")
            val blocks = mutableListOf<BlockController>()
            val positions = mutableMapOf<Int, ScriptBlockPosition>()
            val ids = mutableSetOf<Int>()
            for (index in 0 until jsonBlocks.length()) {
                val json = jsonBlocks.getJSONObject(index)
                val id = json.getInt("id")
                if (!ids.add(id)) {
                    invalidScriptDocument(R.string.sim_custom_serial_script_import_duplicate_block_id, id)
                }
                val type = json.getString("type")
                if (BlockControllerFactory.typeForName(type) == null) {
                    invalidScriptDocument(R.string.sim_custom_serial_script_import_unknown_block_type, type)
                }
                val block = BlockController.fromJson(json, id, null, stringResolver)
                    ?: invalidScriptDocument(R.string.sim_custom_serial_script_import_unknown_block_type, type)
                blocks.add(block)
                json.optJSONObject("view")?.let { view ->
                    positions[id] = ScriptBlockPosition(view.finiteFloat("x"), view.finiteFloat("y"))
                }
            }

            val links = (0 until jsonFlow.length()).map { index ->
                val link = jsonFlow.getJSONObject(index)
                link.getInt("from") to link.getInt("to")
            }
            val parents = ScriptDocumentValidator.validateGraph(blocks, links)
            val byId = blocks.associateBy { it.id }
            for ((child, parent) in parents) {
                byId.getValue(child).parent = byId.getValue(parent)
            }
            return ScriptDocument(blocks, links, positions, copyScriptSources(root.optJSONArray("sources")))
        } catch (error: ScriptDocumentException) {
            throw error
        } catch (error: Exception) {
            throw ScriptDocumentException(
                R.string.sim_custom_serial_script_import_invalid_document,
                arrayOf(error.message ?: error.javaClass.simpleName),
                error
            )
        }
    }

    private fun requiredArray(content: JSONObject, key: String): JSONArray =
        content.optJSONArray(key) ?: throw JSONException("Expected an array for $key")

    private fun JSONObject.finiteFloat(key: String): Float? =
        optDouble(key, Double.NaN).toFloat().takeIf { it.isFinite() }
}
