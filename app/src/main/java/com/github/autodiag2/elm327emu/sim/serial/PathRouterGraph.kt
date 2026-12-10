package com.github.autodiag2.elm327emu.sim.serial

internal object PathRouterGraph {
    data class Node(
        val id: Int,
        val parentId: Int?,
        val isStart: Boolean = false,
        val isContainer: Boolean = false,
        val isShadow: Boolean = false
    )

    data class Edge(
        val from: Int,
        val to: Int,
        val disabled: Boolean = false
    )

    data class State(
        val inactiveBlocks: Set<Int>,
        val inactiveLinks: Set<Pair<Int, Int>>
    ) {
        fun isBlockInactive(blockId: Int): Boolean = blockId in inactiveBlocks

        fun isLinkInactive(from: Int, to: Int): Boolean {
            return Pair(from, to) in inactiveLinks
        }
    }

    fun evaluate(
        nodes: List<Node>,
        edges: List<Edge>
    ): State {
        val executionNodes = nodes.filterNot { it.isShadow }
        val executionIds = executionNodes.map { it.id }.toSet()
        val executionEdges = edges.filter {
            it.from in executionIds && it.to in executionIds
        }
        val nodesByParent = executionNodes.groupBy { it.parentId }
        val inactiveBlocks = mutableSetOf<Int>()

        fun markSubtreeInactive(parentId: Int) {
            for (child in nodesByParent[parentId].orEmpty()) {
                if (inactiveBlocks.add(child.id) && child.isContainer) {
                    markSubtreeInactive(child.id)
                }
            }
        }

        fun evaluateScope(parentId: Int?) {
            val scopeNodes = nodesByParent[parentId].orEmpty()
            if (scopeNodes.isEmpty()) return

            val scopeIds = scopeNodes.map { it.id }.toSet()
            val scopeEdges = edges.filter {
                it.from in scopeIds && it.to in scopeIds
            }
            val startNodes = scopeNodes.filter { it.isStart }
            val incomingIds = scopeEdges.map { it.to }.toSet()
            val roots = if (startNodes.isNotEmpty()) {
                startNodes
            } else {
                scopeNodes.filter { it.id !in incomingIds }
            }
            val outgoing = scopeEdges
                .filterNot { it.disabled }
                .groupBy { it.from }
            val reached = mutableSetOf<Int>()
            val queue = ArrayDeque<Int>()

            for (root in roots) {
                if (reached.add(root.id)) {
                    queue.addLast(root.id)
                }
            }

            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                for (edge in outgoing[current].orEmpty()) {
                    if (reached.add(edge.to)) {
                        queue.addLast(edge.to)
                    }
                }
            }

            inactiveBlocks.addAll(scopeIds - reached)

            for (container in scopeNodes.filter { it.isContainer }) {
                if (container.id in reached) {
                    evaluateScope(container.id)
                } else {
                    markSubtreeInactive(container.id)
                }
            }
        }

        evaluateScope(null)

        val inactiveLinks = executionEdges
            .filter {
                it.disabled ||
                    it.from in inactiveBlocks ||
                    it.to in inactiveBlocks
            }
            .map { Pair(it.from, it.to) }
            .toSet()

        return State(
            inactiveBlocks = inactiveBlocks,
            inactiveLinks = inactiveLinks
        )
    }
}
