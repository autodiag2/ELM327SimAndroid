package com.github.autodiag2.elm327emu.sim.serial

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal data class BlockAlignmentItem(
    val id: Int,
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float
)

internal data class BlockAlignmentPosition(
    val id: Int,
    val x: Float,
    val y: Float
)

internal object BlockAlignment {
    const val DEFAULT_GAP = 32f

    fun horizontally(items: List<BlockAlignmentItem>, gap: Float = DEFAULT_GAP): List<BlockAlignmentPosition> {
        if (items.size < 2) return items.map { BlockAlignmentPosition(it.id, it.x, it.y) }

        val centerX = (items.minOf { it.x } + items.maxOf { it.x + it.width }) / 2f
        val rows = groupByLine(items, horizontal = true)
        return rows.flatMap { row ->
            val ordered = row.sortedBy { it.x + it.width / 2f }
            val rowCenterY = row.map { it.y + it.height / 2f }.average().toFloat()
            val rowWidth = ordered.sumOf { it.width.toDouble() }.toFloat() +
                gap * (ordered.size - 1)
            var nextX = centerX - rowWidth / 2f

            ordered.map { item ->
                val position = BlockAlignmentPosition(
                    item.id,
                    nextX,
                    rowCenterY - item.height / 2f
                )
                nextX += item.width + gap
                position
            }
        }
    }

    fun vertically(items: List<BlockAlignmentItem>, gap: Float = DEFAULT_GAP): List<BlockAlignmentPosition> {
        if (items.size < 2) return items.map { BlockAlignmentPosition(it.id, it.x, it.y) }

        val centerY = (items.minOf { it.y } + items.maxOf { it.y + it.height }) / 2f
        val columns = groupByLine(items, horizontal = false)
        return columns.flatMap { column ->
            val ordered = column.sortedBy { it.y + it.height / 2f }
            val columnCenterX = column.map { it.x + it.width / 2f }.average().toFloat()
            val columnHeight = ordered.sumOf { it.height.toDouble() }.toFloat() +
                gap * (ordered.size - 1)
            var nextY = centerY - columnHeight / 2f

            ordered.map { item ->
                val position = BlockAlignmentPosition(
                    item.id,
                    columnCenterX - item.width / 2f,
                    nextY
                )
                nextY += item.height + gap
                position
            }
        }
    }

    private fun groupByLine(
        items: List<BlockAlignmentItem>,
        horizontal: Boolean
    ): List<List<BlockAlignmentItem>> {
        val ordered = items.sortedBy {
            if (horizontal) it.y + it.height / 2f else it.x + it.width / 2f
        }
        val groups = mutableListOf<MutableList<BlockAlignmentItem>>()

        for (item in ordered) {
            val current = groups.lastOrNull()
            if (current == null) {
                groups.add(mutableListOf(item))
                continue
            }

            val lineCenter = current.map {
                if (horizontal) it.y + it.height / 2f else it.x + it.width / 2f
            }.average().toFloat()
            val currentThickness = if (horizontal) item.height else item.width
            val groupThickness = current.minOf {
                if (horizontal) it.height else it.width
            }
            val tolerance = max(24f, min(48f, min(currentThickness, groupThickness) * 0.35f))

            if (abs(
                    (if (horizontal) item.y + item.height / 2f else item.x + item.width / 2f) -
                        lineCenter
                ) <= tolerance
            ) {
                current.add(item)
            } else {
                groups.add(mutableListOf(item))
            }
        }

        return groups
    }
}
