package com.github.autodiag2.elm327emu.sim.serial.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlockAutoLayoutTest {
    @Test
    fun centersStartAboveItsChildrenAndKeepsEdgeAndBlockPadding() {
        val nodes = listOf(
            BlockAutoLayoutNode(1, 80f, 40f),
            BlockAutoLayoutNode(2, 60f, 30f),
            BlockAutoLayoutNode(3, 60f, 30f),
            BlockAutoLayoutNode(4, 60f, 30f),
            BlockAutoLayoutNode(5, 60f, 30f)
        )
        val positions = BlockAutoLayout.arrange(
            nodes,
            listOf(1 to 2, 1 to 3, 1 to 4, 1 to 5),
            startIds = listOf(1)
        ).associateBy { it.id }

        val start = positions.getValue(1)
        val children = nodes.drop(1).map { positions.getValue(it.id) }
        val childGridCenter = (children.minOf { it.x } + children.maxOf { it.x + 60f }) / 2f

        assertEquals(childGridCenter, start.x + 40f, 0.001f)
        assertEquals(BlockAutoLayout.EDGE_PADDING, start.y, 0.001f)
        assertEquals(start.y + 40f + BlockAutoLayout.BLOCK_GAP, children.first().y, 0.001f)
        assertEquals(BlockAutoLayout.EDGE_PADDING, children.minOf { it.x }, 0.001f)
        assertEquals(
            BlockAutoLayout.BLOCK_GAP,
            children[1].x - (children[0].x + 60f),
            0.001f
        )
        assertNoOverlaps(nodes, positions)
    }

    @Test
    fun limitsEachLevelToFourBlocksPerRow() {
        val nodes = listOf(BlockAutoLayoutNode(1, 80f, 40f)) +
            (2..10).map { BlockAutoLayoutNode(it, 100f, 50f) }
        val links = (2..10).map { 1 to it }
        val positions = BlockAutoLayout.arrange(nodes, links, startIds = listOf(1)).associateBy { it.id }

        assertEquals(BlockAutoLayout.EDGE_PADDING, positions.getValue(2).x, 0.001f)
        assertEquals(positions.getValue(2).y, positions.getValue(5).y, 0.001f)
        assertEquals(positions.getValue(6).y, positions.getValue(9).y, 0.001f)
        assertEquals(
            BlockAutoLayout.BLOCK_GAP,
            positions.getValue(6).y - (positions.getValue(2).y + 50f),
            0.001f
        )
        assertTrue(positions.getValue(2).y < positions.getValue(6).y)
        assertTrue(positions.getValue(6).y < positions.getValue(10).y)
        assertEquals(3, (2..10).map { positions.getValue(it).y }.distinct().size)
        assertNoOverlaps(nodes, positions)
    }

    @Test
    fun laysOutCyclesAndDisconnectedBlocksWithoutDuplicatesOrOverlaps() {
        val nodes = (1..5).map { BlockAutoLayoutNode(it, 80f, 40f) }
        val positions = BlockAutoLayout.arrange(
            nodes,
            listOf(1 to 2, 2 to 3, 3 to 1, 4 to 5)
        )

        assertEquals(nodes.map { it.id }.toSet(), positions.map { it.id }.toSet())
        assertNoOverlaps(nodes, positions.associateBy { it.id })
    }

    private fun assertNoOverlaps(
        nodes: List<BlockAutoLayoutNode>,
        positions: Map<Int, BlockAutoLayoutPosition>
    ) {
        for (firstIndex in nodes.indices) {
            val first = nodes[firstIndex]
            val firstPosition = positions.getValue(first.id)
            for (secondIndex in firstIndex + 1 until nodes.size) {
                val second = nodes[secondIndex]
                val secondPosition = positions.getValue(second.id)
                val overlapX = firstPosition.x < secondPosition.x + second.width &&
                    secondPosition.x < firstPosition.x + first.width
                val overlapY = firstPosition.y < secondPosition.y + second.height &&
                    secondPosition.y < firstPosition.y + first.height
                assertTrue(!(overlapX && overlapY))
            }
        }
    }
}
