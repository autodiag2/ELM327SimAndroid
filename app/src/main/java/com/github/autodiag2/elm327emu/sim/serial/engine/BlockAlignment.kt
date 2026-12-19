package com.github.autodiag2.elm327emu.sim.serial.engine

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
    /** The axis on which block positions change. */
    enum class Axis { HORIZONTAL, VERTICAL }

    /** Align block centers on the selection's center line, preserving the other coordinate. */
    fun alignCenters(items: List<BlockAlignmentItem>, axis: Axis): List<BlockAlignmentPosition> {
        if (items.isEmpty()) return emptyList()

        return when (axis) {
            Axis.HORIZONTAL -> {
                // A vertical guide through the center of the selection.
                val centerX = (items.minOf { it.x } + items.maxOf { it.x + it.width }) / 2f
                items.map { BlockAlignmentPosition(it.id, centerX - it.width / 2f, it.y) }
            }
            Axis.VERTICAL -> {
                // A horizontal guide through the center of the selection.
                val centerY = (items.minOf { it.y } + items.maxOf { it.y + it.height }) / 2f
                items.map { BlockAlignmentPosition(it.id, it.x, centerY - it.height / 2f) }
            }
        }
    }
}
