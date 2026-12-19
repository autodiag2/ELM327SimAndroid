package com.github.autodiag2.elm327emu.sim.script

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ControlsContainerBlockController
import org.json.JSONObject

/** A localized import error. No editor state has been changed when this is thrown. */
internal class ScriptDocumentException(
    val resourceId: Int,
    val arguments: Array<out Any?> = emptyArray(),
    cause: Throwable? = null
) : IllegalArgumentException("Invalid script document", cause)

internal fun invalidScriptDocument(resourceId: Int, vararg arguments: Any?): Nothing =
    throw ScriptDocumentException(resourceId, arguments)

/** Validates the document header and graph before the editor replaces its current script. */
internal object ScriptDocumentValidator {
    fun validateHeader(root: JSONObject) {
        val schema = root.optString("schema", "")
        if (schema != SCHEMA) {
            invalidScriptDocument(R.string.sim_custom_serial_script_import_unsupported_schema, schema)
        }
        val version = root.optDouble("version", -VERSION)
        if (version != VERSION) {
            invalidScriptDocument(R.string.sim_custom_serial_script_import_unsupported_version, version)
        }
        if (root.optJSONObject("content") == null) {
            invalidScriptDocument(R.string.sim_custom_serial_script_import_missing_content)
        }
    }

    /** Returns the parent IDs after checking every reference. The blocks remain untouched. */
    fun validateGraph(
        blocks: List<BlockController>,
        links: List<Pair<Int, Int>>
    ): Map<Int, Int> {
        val byId = mutableMapOf<Int, BlockController>()
        for (block in blocks) {
            if (byId.put(block.id, block) != null) {
                invalidScriptDocument(R.string.sim_custom_serial_script_import_duplicate_block_id, block.id)
            }
        }

        for (shadow in blocks.filterIsInstance<ShadowBlockController>()) {
            val target = byId[shadow.shadowTargetId]
            if (target == null || target is ShadowBlockController) {
                invalidScriptDocument(R.string.sim_custom_serial_script_import_invalid_shadow_target, shadow.id)
            }
        }

        val parents = mutableMapOf<Int, Int>()
        for (parent in blocks.filterIsInstance<ContainerBlockController>()) {
            for (childId in parent.children) {
                val child = byId[childId] ?: invalidScriptDocument(
                    R.string.sim_custom_serial_script_import_missing_container_child, childId, parent.id
                )
                if (child === parent) {
                    invalidScriptDocument(R.string.sim_custom_serial_script_import_container_self_reference, parent.id)
                }
                if (parent is ControlsContainerBlockController && child !is ShadowBlockController) {
                    invalidScriptDocument(R.string.sim_custom_serial_script_controls_child_error_message)
                }
                val previousParent = parents.put(childId, parent.id)
                if (previousParent != null && previousParent != parent.id) {
                    invalidScriptDocument(R.string.sim_custom_serial_script_import_multiple_parents, childId)
                }
            }
        }

        val checked = mutableSetOf<Int>()
        for (id in parents.keys) {
            val path = mutableSetOf<Int>()
            var current: Int? = id
            while (current != null && current !in checked) {
                if (!path.add(current)) {
                    invalidScriptDocument(R.string.sim_custom_serial_script_import_container_cycle, current)
                }
                current = parents[current]
            }
            checked.addAll(path)
        }

        val seenLinks = mutableSetOf<Pair<Int, Int>>()
        for ((from, to) in links) {
            val source = byId[from] ?: invalidScriptDocument(
                R.string.sim_custom_serial_script_import_missing_link_source, from
            )
            val destination = byId[to] ?: invalidScriptDocument(
                R.string.sim_custom_serial_script_import_missing_link_destination, to
            )
            if (source is ShadowBlockController || destination is ShadowBlockController) {
                invalidScriptDocument(R.string.sim_custom_serial_script_import_shadow_link)
            }
            if (source is ControlsContainerBlockController || destination is ControlsContainerBlockController) {
                invalidScriptDocument(R.string.sim_custom_serial_script_import_controls_link)
            }
            if (!seenLinks.add(from to to)) {
                invalidScriptDocument(R.string.sim_custom_serial_script_import_duplicate_link, from, to)
            }
        }
        return parents
    }
}
