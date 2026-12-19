package com.github.autodiag2.elm327emu.sim.script.block

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ButtonGridLayoutTest {
    @Test
    fun measuresRowsOnceAndCentersIncompleteRows() {
        var wraps = 0
        val grid = ButtonGridLayout.create(
            listOf("a", "b", "long", "d", "e"), blockWidth = 420f,
            padding = 40f, lineHeight = 20f
        ) { label, _ ->
            wraps++
            if (label == "long") listOf("1", "2", "3", "4") else listOf(label)
        }

        assertEquals(5, wraps)
        assertEquals(188f, grid.contentHeight, 0f)
        assertEquals(40f, grid.cells[0].left, 0f)
        assertEquals(104f, grid.cells[0].bottom, 0f)
        assertEquals(174.25f, grid.cells[4].left, 0f)
        assertEquals(122f, grid.cells[4].top, 0f)
        assertEquals(listOf("1", "2", "3", "4"), grid.cells[2].lines)
    }

    @Test
    fun hitTestingUsesTheSameBoundsAndExcludesGaps() {
        val grid = ButtonGridLayout.create(listOf("a", "b"), 420f, 40f, 20f) { label, _ -> listOf(label) }
        val first = grid.cells[0]
        val second = grid.cells[1]
        assertEquals(0, grid.cellAt(first.left, first.top)?.index)
        assertNull(grid.cellAt(first.right, first.top))
        assertNull(grid.cellAt((first.right + second.left) / 2f, first.top))
        assertEquals(1, grid.cellAt(second.left, second.top)?.index)
        assertNull(grid.cellAt(second.left, second.bottom))
    }

    @Test
    fun preferredWidthRespectsMinimumAndMaximum() {
        assertEquals(260f, ButtonGridLayout.preferredWidth(emptyList(), 500f, 420f, 40f) { 0f }, 0f)
        assertEquals(420f, ButtonGridLayout.preferredWidth(listOf("a", "b"), 100f, 420f, 40f) { 100f }, 0f)
        val empty = ButtonGridLayout.create(emptyList(), 260f, 40f, 20f) { label, _ -> listOf(label) }
        assertEquals(0f, empty.contentHeight, 0f)
        assertNull(empty.cellAt(0f, 0f))
    }
}
