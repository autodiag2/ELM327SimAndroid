package com.github.autodiag2.elm327emu.sim.serial

import org.junit.Assert.assertEquals
import org.junit.Test

class BlockAlignmentTest {

    @Test
    fun horizontalAlignmentCentersEachRowAndSpacesBlocksEvenly() {
        val positions = BlockAlignment.horizontally(
            listOf(
                BlockAlignmentItem(1, 0f, 0f, 100f, 40f),
                BlockAlignmentItem(2, 50f, 100f, 60f, 40f),
                BlockAlignmentItem(3, 150f, 100f, 80f, 40f),
                BlockAlignmentItem(4, 10f, 200f, 100f, 40f)
            )
        ).associateBy { it.id }

        assertEquals(115f, positions.getValue(1).x + 50f, 0.001f)
        assertEquals(115f, positions.getValue(4).x + 50f, 0.001f)
        assertEquals(120f, positions.getValue(2).y + 20f, 0.001f)
        assertEquals(120f, positions.getValue(3).y + 20f, 0.001f)
        assertEquals(32f, positions.getValue(3).x - (positions.getValue(2).x + 60f), 0.001f)
    }

    @Test
    fun horizontalAlignmentUsesEqualGapsForThreeBlocksInOneRow() {
        val positions = BlockAlignment.horizontally(
            listOf(
                BlockAlignmentItem(1, 0f, 0f, 40f, 40f),
                BlockAlignmentItem(2, 100f, 0f, 60f, 40f),
                BlockAlignmentItem(3, 200f, 0f, 80f, 40f)
            )
        ).associateBy { it.id }

        val firstGap = positions.getValue(2).x - (positions.getValue(1).x + 40f)
        val secondGap = positions.getValue(3).x - (positions.getValue(2).x + 60f)

        assertEquals(BlockAlignment.DEFAULT_GAP, firstGap, 0.001f)
        assertEquals(firstGap, secondGap, 0.001f)
    }

    @Test
    fun verticalAlignmentCentersEachColumnAndSpacesBlocksEvenly() {
        val positions = BlockAlignment.vertically(
            listOf(
                BlockAlignmentItem(1, 0f, 0f, 40f, 60f),
                BlockAlignmentItem(2, 100f, 50f, 40f, 80f),
                BlockAlignmentItem(3, 100f, 150f, 40f, 40f),
                BlockAlignmentItem(4, 200f, 10f, 40f, 60f)
            )
        ).associateBy { it.id }

        assertEquals(95f, positions.getValue(1).y + 30f, 0.001f)
        assertEquals(95f, positions.getValue(4).y + 30f, 0.001f)
        assertEquals(120f, positions.getValue(2).x + 20f, 0.001f)
        assertEquals(120f, positions.getValue(3).x + 20f, 0.001f)
        assertEquals(32f, positions.getValue(3).y - (positions.getValue(2).y + 80f), 0.001f)
    }

    @Test
    fun verticalAlignmentUsesEqualGapsForThreeBlocksInOneColumn() {
        val positions = BlockAlignment.vertically(
            listOf(
                BlockAlignmentItem(1, 0f, 0f, 40f, 40f),
                BlockAlignmentItem(2, 0f, 100f, 40f, 60f),
                BlockAlignmentItem(3, 0f, 200f, 40f, 80f)
            )
        ).associateBy { it.id }

        val firstGap = positions.getValue(2).y - (positions.getValue(1).y + 40f)
        val secondGap = positions.getValue(3).y - (positions.getValue(2).y + 60f)

        assertEquals(BlockAlignment.DEFAULT_GAP, firstGap, 0.001f)
        assertEquals(firstGap, secondGap, 0.001f)
    }
}
