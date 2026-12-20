package com.github.autodiag2.elm327emu.sim.script.block

import kotlin.math.max

/** Geometry shared by choice-button measurement, drawing and hit testing. */
internal class ButtonGridLayout private constructor(
    val cells: List<Cell>,
    val contentHeight: Float
) {
    data class Cell(
        val index: Int,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val lines: List<String>
    ) {
        fun contains(x: Float, y: Float): Boolean =
            x >= left && x < right && y >= top && y < bottom
    }

    fun cellAt(x: Float, y: Float): Cell? = cells.firstOrNull { it.contains(x, y) }

    companion object {
        const val BUTTON_SCALE = 1.5f
        const val TITLE_GAP = 24f
        private const val GAP = 18f
        private const val MIN_BLOCK_WIDTH = 260f
        const val MAX_COLUMNS = 4
        private const val BUTTON_HORIZONTAL_PADDING = 24f * BUTTON_SCALE

        private fun columns(count: Int, maxColumns: Int): Int = count.coerceIn(1, maxColumns)

        fun preferredWidth(
            labels: List<String>,
            titleWidth: Float,
            maxWidth: Float,
            padding: Float,
            minTextWidth: Float = 0f,
            maxColumns: Int = MAX_COLUMNS,
            measureText: (String) -> Float
        ): Float {
            if (labels.isEmpty()) return MIN_BLOCK_WIDTH
            val columns = columns(labels.size, maxColumns)
            val buttonWidth = if (minTextWidth > 0f) {
                max(minTextWidth, labels.maxOf(measureText)) + BUTTON_HORIZONTAL_PADDING
            } else {
                labels.maxOf { (measureText(it) + 24f) * BUTTON_SCALE }
            }
            val buttonsWidth = buttonWidth * columns + GAP * (columns - 1)
            // Text sizes scale with density and font settings. Allow the block to grow
            // enough to fit the minimum readable width of each requested column.
            val minimumGridWidth = padding * 2f + columns * (minTextWidth + BUTTON_HORIZONTAL_PADDING) +
                GAP * (columns - 1)
            val widthLimit = if (minTextWidth > 0f) max(maxWidth, minimumGridWidth) else maxWidth
            return max(MIN_BLOCK_WIDTH, minOf(widthLimit, max(titleWidth, buttonsWidth + padding * 2f)))
        }

        /** Cell coordinates are relative to the block's left edge and the grid's top. */
        fun create(
            labels: List<String>,
            blockWidth: Float,
            padding: Float,
            lineHeight: Float,
            minTextWidth: Float = 0f,
            maxColumns: Int = MAX_COLUMNS,
            wrap: (String, Float) -> List<String>
        ): ButtonGridLayout {
            if (labels.isEmpty()) return ButtonGridLayout(emptyList(), 0f)
            var columns = columns(labels.size, maxColumns)
            while (columns > 1 &&
                (blockWidth - padding * 2f - GAP * (columns - 1)) / columns -
                    BUTTON_HORIZONTAL_PADDING < minTextWidth - 0.01f
            ) {
                columns--
            }
            val cellWidth = (blockWidth - padding * 2f - GAP * (columns - 1)) / columns
            val wrapped = labels.map { wrap(it, (cellWidth - BUTTON_HORIZONTAL_PADDING).coerceAtLeast(1f)) }
            val cells = ArrayList<Cell>(labels.size)
            var top = 0f
            for (rowStart in labels.indices step columns) {
                val rowCount = minOf(columns, labels.size - rowStart)
                val rowWidth = rowCount * cellWidth + GAP * (rowCount - 1)
                val rowLeft = (blockWidth - rowWidth) / 2f
                val rowHeight = max(
                    44f * BUTTON_SCALE,
                    (rowStart until rowStart + rowCount).maxOf { wrapped[it].size } * lineHeight +
                        16f * BUTTON_SCALE
                )
                for (column in 0 until rowCount) {
                    val index = rowStart + column
                    val left = rowLeft + column * (cellWidth + GAP)
                    cells.add(Cell(index, left, top, left + cellWidth, top + rowHeight, wrapped[index]))
                }
                top += rowHeight + GAP
            }
            return ButtonGridLayout(cells, top - GAP)
        }
    }
}
