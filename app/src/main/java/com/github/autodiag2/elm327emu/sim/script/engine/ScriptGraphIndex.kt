package com.github.autodiag2.elm327emu.sim.script.engine

import com.github.autodiag2.elm327emu.sim.script.block.BlockController
import com.github.autodiag2.elm327emu.sim.script.block.ShadowBlockController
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
}
