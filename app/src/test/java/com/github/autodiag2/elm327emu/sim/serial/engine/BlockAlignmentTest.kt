package com.github.autodiag2.elm327emu.sim.serial.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class BlockAlignmentTest {
    private val items = listOf(
        BlockAlignmentItem(1, 0f, 10f, 40f, 60f),
        BlockAlignmentItem(2, 100f, 100f, 80f, 20f),
        BlockAlignmentItem(3, 200f, 50f, 20f, 40f)
    )

    @Test
    fun horizontalAlignmentChangesOnlyXAndCentersOnVerticalGuide() {
        val positions = BlockAlignment.alignCenters(items, BlockAlignment.Axis.HORIZONTAL)

        // The selection spans x=0 to x=220.
        assertEquals(listOf(90f, 70f, 100f), positions.map { it.x })
        assertEquals(items.map { it.y }, positions.map { it.y })
        assertEquals(items.map { it.id }, positions.map { it.id })
    }

    @Test
    fun verticalAlignmentChangesOnlyYAndCentersOnHorizontalGuide() {
        val positions = BlockAlignment.alignCenters(items, BlockAlignment.Axis.VERTICAL)

        // The selection spans y=10 to y=120.
        assertEquals(listOf(35f, 55f, 45f), positions.map { it.y })
        assertEquals(items.map { it.x }, positions.map { it.x })
        assertEquals(items.map { it.id }, positions.map { it.id })
    }

    @Test
    fun alignmentIsIdempotentAndHandlesEmptyOrSingleSelections() {
        for (axis in BlockAlignment.Axis.entries) {
            assertEquals(emptyList<BlockAlignmentPosition>(), BlockAlignment.alignCenters(emptyList(), axis))
            val single = items.first()
            assertEquals(listOf(BlockAlignmentPosition(single.id, single.x, single.y)),
                BlockAlignment.alignCenters(listOf(single), axis))

            val aligned = BlockAlignment.alignCenters(items, axis)
            val alignedItems = items.zip(aligned) { item, position ->
                item.copy(x = position.x, y = position.y)
            }
            assertEquals(aligned, BlockAlignment.alignCenters(alignedItems, axis))
        }
    }
}
