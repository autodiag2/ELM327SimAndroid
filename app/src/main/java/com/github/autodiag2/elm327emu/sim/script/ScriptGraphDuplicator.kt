package com.github.autodiag2.elm327emu.sim.script

import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.script.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.script.link.LinkController

internal data class ScriptGraphDuplication(
    val blocksByOriginalId: Map<Int, BlockController>,
    val links: List<LinkController>
)

/** Copies selected subtrees and their internal links without modifying the source graph or editor. */
internal class ScriptGraphDuplicator(
    blocks: List<BlockController>,
    private val links: List<LinkController>,
    private val nextId: () -> Int = { ElementController.gen_id_track() }
) {
    private val blocksById = blocks.associateBy { it.id }

    fun duplicate(selectedIds: Collection<Int>): ScriptGraphDuplication {
        val selected = selectedIds.mapNotNull(blocksById::get).distinctBy { it.id }
        val selectedSet = selected.mapTo(mutableSetOf()) { it.id }
        val roots = selected.filter { block ->
            generateSequence(block.parent) { it.parent }.none { it.id in selectedSet }
        }
        val copies = linkedMapOf<Int, BlockController>()

        fun copyBlock(original: BlockController, parent: BlockController?) {
            if (original.id in copies) return
            val copy = BlockController.fromJson(original.toJson(includeView = false), nextId(), null)
                ?: error("Unable to duplicate block #${original.id}")
            copy.parent = parent
            copies[original.id] = copy
            (copy as? ContainerBlockController)?.children?.clear()
            for (childId in (original as? ContainerBlockController)?.children.orEmpty()) {
                val child = blocksById[childId] ?: continue
                copyBlock(child, copy)
                copies[childId]?.let { (copy as ContainerBlockController).children.add(it.id) }
            }
        }
        roots.forEach { copyBlock(it, null) }

        fun copiedId(id: Int): Int? = copies[id]?.id
        for ((originalId, copy) in copies) {
            when (val original = blocksById.getValue(originalId)) {
                is ShadowBlockController -> {
                    // A shadow still refers to the original when its target was not copied.
                    (copy as ShadowBlockController).shadowTargetId =
                        original.shadowTargetId?.let { copiedId(it) ?: it }
                }
                is PathRouterBlockController -> {
                    val router = copy as PathRouterBlockController
                    router.disabledPathTargets = original.disabledPathTargets.mapNotNull(::copiedId).toMutableSet()
                    router.pathButtonLabels = original.pathButtonLabels.mapNotNull { (id, label) ->
                        copiedId(id)?.let { it to label }
                    }.toMap().toMutableMap()
                    // Dynamic button labels use the destination ID in their configuration key.
                    val labelKeys = router.configurationExpressions.keys.filter { it.startsWith("pathButtonLabel.") }
                    for (key in labelKeys) {
                        val expression = router.configurationExpressions.remove(key) ?: continue
                        key.substringAfter("pathButtonLabel.").toIntOrNull()?.let(::copiedId)?.let {
                            router.configurationExpressions["pathButtonLabel.$it"] = expression
                        }
                    }
                }
                is VehicleCommandsReceiveBlockController -> {
                    (copy as VehicleCommandsReceiveBlockController).commands = original.commands.map { trigger ->
                        trigger.copy(targetId = trigger.targetId?.let(::copiedId))
                    }.toMutableList()
                }
                else -> Unit
            }
        }

        val copiedLinks = links.mapNotNull { link ->
            if (blocksById[link.from] is ShadowBlockController || blocksById[link.to] is ShadowBlockController) {
                return@mapNotNull null
            }
            val from = copiedId(link.from) ?: return@mapNotNull null
            val to = copiedId(link.to) ?: return@mapNotNull null
            LinkController(from = from, to = to, id = nextId())
        }
        return ScriptGraphDuplication(copies, copiedLinks)
    }
}
