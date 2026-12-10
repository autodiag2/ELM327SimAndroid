package com.github.autodiag2.elm327emu.sim.serial

import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.view.setPadding
import com.github.autodiag2.elm327emu.R
import kotlin.math.sqrt

open class LinkController(
    val from: Int,
    val to: Int,
    view: LinkView? = null,
    id: Int? = null,
    var routeSide: LinkRouter.Side = LinkRouter.Side.RIGHT,
    var force: Float = 1f
) : ElementController<LinkView>(
    view = view,
    id = id
)

open class LinkView(
    context: Context,
    model: LinkController? = null,
    public var parentView: CustomView
) : ElementView<LinkController>(model = model, context = context) {

    companion object {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 4f
            strokeCap = Paint.Cap.SQUARE
            strokeJoin = Paint.Join.MITER
        }
        private val paintSelected = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 7f
            strokeCap = Paint.Cap.SQUARE
            strokeJoin = Paint.Join.MITER
        }
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private const val ARROW_SIZE = 12f
    }

    public fun isSelected(): Boolean {
        return parentView.model!!.isLinkSelected(model!!)
    }

    public fun draw(
        canvas: Canvas,
        route: List<LinkRouter.Point>,
        alpha: Int = 255
    ) {
        if (route.size < 2) return
        val selected = isSelected()
        val pathPaint = if (selected) paintSelected else paint
        pathPaint.color = if (selected) {
            getThemeColor(androidx.appcompat.R.attr.colorAccent)
        } else {
            getThemeColor(R.attr.colorAccentInactive)
        }
        pathPaint.alpha = alpha

        val path = Path().apply {
            moveTo(route.first().x, route.first().y)
            for (point in route.drop(1)) {
                lineTo(point.x, point.y)
            }
        }
        canvas.drawPath(path, pathPaint)
        pathPaint.alpha = 255
        drawArrow(canvas, route, alpha)
    }

    public fun distanceToRoute(
        x: Float,
        y: Float,
        route: List<LinkRouter.Point>
    ): Float {
        if (route.size < 2) return Float.MAX_VALUE
        var closest = Float.MAX_VALUE
        for (index in 0 until route.lastIndex) {
            closest = minOf(
                closest,
                distanceToSegment(
                    x,
                    y,
                    route[index].x,
                    route[index].y,
                    route[index + 1].x,
                    route[index + 1].y
                )
            )
        }
        return closest
    }

    public fun isPointNearLink(
        x: Float,
        y: Float,
        route: List<LinkRouter.Point>,
        sensitivity: Float = 30f
    ): Boolean {
        return distanceToRoute(x, y, route) <= sensitivity
    }

    public fun showRoutingDialog() {
        val link = model ?: return
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24)
        }
        val sides = RadioGroup(context).apply {
            orientation = RadioGroup.HORIZONTAL
        }
        val left = RadioButton(context).apply {
            id = View.generateViewId()
            text = context.getString(R.string.sim_custom_serial_script_edge_left)
        }
        val right = RadioButton(context).apply {
            id = View.generateViewId()
            text = context.getString(R.string.sim_custom_serial_script_edge_right)
        }
        sides.addView(left)
        sides.addView(right)
        sides.check(if (link.routeSide == LinkRouter.Side.LEFT) left.id else right.id)

        val forceLabel = TextView(context)
        val forceSlider = SeekBar(context).apply {
            max = 100
            progress = (
                (link.force.coerceIn(0.1f, 8f) - 0.1f) / 7.9f * 100f
            ).toInt()
        }
        fun updateForceLabel(progress: Int) {
            val value = 0.1f + progress / 100f * 7.9f
            forceLabel.text = context.getString(
                R.string.sim_custom_serial_script_edge_force,
                value
            )
        }
        updateForceLabel(forceSlider.progress)
        forceSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                updateForceLabel(progress)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar) {}
            override fun onStopTrackingTouch(seekBar: SeekBar) {}
        })
        layout.addView(sides)
        layout.addView(forceLabel)
        layout.addView(forceSlider)

        AlertDialog.Builder(context)
            .setTitle(R.string.sim_custom_serial_script_edge_routing)
            .setView(layout)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                link.routeSide = if (sides.checkedRadioButtonId == left.id) {
                    LinkRouter.Side.LEFT
                } else {
                    LinkRouter.Side.RIGHT
                }
                link.force = 0.1f + forceSlider.progress / 100f * 7.9f
                parentView.model?.onDataChanged()
                parentView.refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun drawArrow(
        canvas: Canvas,
        route: List<LinkRouter.Point>,
        alpha: Int
    ) {
        var totalLength = 0f
        for (index in 0 until route.lastIndex) {
            val dx = route[index + 1].x - route[index].x
            val dy = route[index + 1].y - route[index].y
            totalLength += sqrt(dx * dx + dy * dy)
        }
        var remaining = totalLength / 2f
        for (index in 0 until route.lastIndex) {
            val start = route[index]
            val end = route[index + 1]
            val dx = end.x - start.x
            val dy = end.y - start.y
            val length = sqrt(dx * dx + dy * dy)
            if (length <= 0.01f) continue
            if (remaining <= length) {
                val ratio = remaining / length
                val tipX = start.x + dx * ratio
                val tipY = start.y + dy * ratio
                drawArrowTip(canvas, tipX, tipY, dx / length, dy / length, alpha)
                return
            }
            remaining -= length
        }
    }

    private fun drawArrowTip(
        canvas: Canvas,
        tipX: Float,
        tipY: Float,
        directionX: Float,
        directionY: Float,
        alpha: Int
    ) {
        val baseX = tipX - directionX * ARROW_SIZE
        val baseY = tipY - directionY * ARROW_SIZE
        val perpendicularX = -directionY * ARROW_SIZE * 0.7f
        val perpendicularY = directionX * ARROW_SIZE * 0.7f
        val arrow = Path().apply {
            moveTo(tipX, tipY)
            lineTo(baseX + perpendicularX, baseY + perpendicularY)
            lineTo(baseX - perpendicularX, baseY - perpendicularY)
            close()
        }
        arrowPaint.color = if (isSelected()) {
            getThemeColor(androidx.appcompat.R.attr.colorAccent)
        } else {
            getThemeColor(R.attr.colorAccentInactive)
        }
        arrowPaint.alpha = alpha
        canvas.drawPath(arrow, arrowPaint)
        arrowPaint.alpha = 255
    }

    private fun distanceToSegment(
        x: Float,
        y: Float,
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float
    ): Float {
        val dx = endX - startX
        val dy = endY - startY
        if (dx == 0f && dy == 0f) {
            return sqrt(
                (x - startX) * (x - startX) +
                    (y - startY) * (y - startY)
            )
        }
        val projection = (
            ((x - startX) * dx + (y - startY) * dy) /
                (dx * dx + dy * dy)
            ).coerceIn(0f, 1f)
        val closestX = startX + projection * dx
        val closestY = startY + projection * dy
        return sqrt(
            (x - closestX) * (x - closestX) +
                (y - closestY) * (y - closestY)
        )
    }
}
