package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.script.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.script.link.LinkController

/**
 * A structural snapshot of the script graph. Block state and router settings
 * remain live on the controllers. Rebuild after structural edits.
 */
internal class ScriptGraphIndex(
    blocks: List<BlockController>,
    links: List<LinkController>
) {
    val blocks = blocks.toList()
    val blocksById: Map<Int, BlockController> = buildMap {
        for (block in this@ScriptGraphIndex.blocks) {
            // Match List.find if a malformed graph contains duplicate IDs.
            if (block.id !in this) put(block.id, block)
        }
    }

    private val links = links.toList()
    private val outgoingLinks = this.links.groupBy { it.from }
    private val incomingLinks = this.links.groupBy { it.to }
    private val edges = this.links.mapTo(mutableSetOf()) { it.from to it.to }

    fun block(id: Int): BlockController? = blocksById[id]

    fun executableBlock(id: Int): BlockController? = block(id)?.takeUnless { it is ShadowBlockController }

    fun outgoing(id: Int): List<LinkController> = outgoingLinks[id].orEmpty()

    fun incoming(id: Int): List<LinkController> = incomingLinks[id].orEmpty()

    fun hasLink(from: Int, to: Int): Boolean = (from to to) in edges

    fun enabledOutgoing(id: Int): List<LinkController> {
        val router = block(id) as? PathRouterBlockController ?: return outgoing(id)
        return outgoing(id).filterNot { it.to in router.disabledPathTargets }
    }

    /** Breadth-first distances over enabled links, including the seed blocks. */
    fun distancesFrom(
        seeds: Iterable<Int>,
        executableTargetsOnly: Boolean = false
    ): Map<Int, Int> {
        val distances = mutableMapOf<Int, Int>()
        val pending = ArrayDeque<Int>()
        for (seed in seeds) {
            if (seed !in distances) {
                distances[seed] = 0
                pending.addLast(seed)
            }
        }
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (block(current) == null) continue
            val distance = distances.getValue(current)
            for (link in enabledOutgoing(current)) {
                if (executableTargetsOnly && executableBlock(link.to) == null) continue
                if (link.to !in distances) {
                    distances[link.to] = distance + 1
                    pending.addLast(link.to)
                }
            }
        }
        return distances
    }
}
