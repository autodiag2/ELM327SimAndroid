package com.github.autodiag2.elm327emu.sim.script

import java.util.ArrayDeque

internal data class ScriptAutoLayoutNode(
    val id: Int,
    val width: Float,
    val height: Float
)

internal data class ScriptAutoLayoutPosition(
    val id: Int,
    val x: Float,
    val y: Float
)

internal object ScriptAutoLayout {
    const val MAX_BLOCKS_PER_ROW = 4
    const val EDGE_PADDING = 40f
    const val CONTAINER_CONTENT_TOP = 80f
    const val BLOCK_GAP = 64f

    fun arrange(
        nodes: List<ScriptAutoLayoutNode>,
        links: List<Pair<Int, Int>>,
        startIds: Collection<Int> = emptyList(),
        top: Float = EDGE_PADDING,
        edgePadding: Float = EDGE_PADDING,
        gap: Float = BLOCK_GAP,
        maxBlocksPerRow: Int = MAX_BLOCKS_PER_ROW
    ): List<ScriptAutoLayoutPosition> {
        val uniqueNodes = nodes.distinctBy { it.id }
        if (uniqueNodes.isEmpty()) return emptyList()
        require(maxBlocksPerRow > 0)

        val nodeIds = uniqueNodes.map { it.id }.toSet()
        val nodesById = uniqueNodes.associateBy { it.id }
        val outgoing = uniqueNodes.associate { it.id to mutableListOf<Int>() }
        val indegree = uniqueNodes.associate { it.id to 0 }.toMutableMap()
        val edges = mutableSetOf<Pair<Int, Int>>()

        links.forEach { (from, to) ->
            if (from !in nodeIds || to !in nodeIds || !edges.add(from to to)) return@forEach
            outgoing.getValue(from).add(to)
            indegree[to] = indegree.getValue(to) + 1
        }

        val depths = linkedMapOf<Int, Int>()
        val queued = mutableSetOf<Int>()
        val queue = ArrayDeque<Pair<Int, Int>>()

        fun enqueue(id: Int, depth: Int = 0) {
            if (id !in depths && queued.add(id)) queue.addLast(id to depth)
        }

        fun visitQueuedNodes() {
            while (queue.isNotEmpty()) {
                val (id, depth) = queue.removeFirst()
                if (id in depths) continue
                depths[id] = depth
                outgoing.getValue(id).forEach { target ->
                    enqueue(target, depth + 1)
                }
            }
        }

        startIds.filter { it in nodeIds }.distinct().forEach { enqueue(it) }
        uniqueNodes.filter { indegree.getValue(it.id) == 0 }.forEach { enqueue(it.id) }
        visitQueuedNodes()

        uniqueNodes.forEach { node ->
            if (node.id !in depths) {
                enqueue(node.id)
                visitQueuedNodes()
            }
        }

        val visitOrder = depths.keys.toList()
        val rows = mutableListOf<List<ScriptAutoLayoutNode>>()
        depths.values.distinct().sorted().forEach { depth ->
            val level = visitOrder.mapNotNull { id ->
                if (depths[id] == depth) nodesById[id] else null
            }
            level.chunked(maxBlocksPerRow).forEach { rows.add(it) }
        }

        val rowWidths = rows.map { row ->
            row.sumOf { it.width.toDouble() }.toFloat() + gap * (row.size - 1).coerceAtLeast(0)
        }
        val contentWidth = rowWidths.maxOrNull() ?: 0f
        val positions = mutableMapOf<Int, ScriptAutoLayoutPosition>()
        var nextY = top

        rows.forEachIndexed { index, row ->
            val rowWidth = rowWidths[index]
            var nextX = (contentWidth - rowWidth) / 2f
            val rowHeight = row.maxOf { it.height }

            row.forEach { node ->
                positions[node.id] = ScriptAutoLayoutPosition(
                    node.id,
                    edgePadding + nextX,
                    nextY
                )
                nextX += node.width + gap
            }

            nextY += rowHeight + gap
        }

        return uniqueNodes.mapNotNull { positions[it.id] }
    }
}
