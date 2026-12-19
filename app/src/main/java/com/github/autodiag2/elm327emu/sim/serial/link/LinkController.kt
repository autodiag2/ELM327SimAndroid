package com.github.autodiag2.elm327emu.sim.serial.link

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.serial.ElementController
import com.github.autodiag2.elm327emu.sim.serial.ElementView
import com.github.autodiag2.elm327emu.sim.serial.ScriptView
import kotlin.math.sqrt

open class LinkController(
    val from: Int,
    val to: Int,
    view: LinkView? = null,
    id: Int? = null
) : ElementController<LinkView>(
    view = view,
    id = id
)

open class LinkView(
    context: Context,
    model: LinkController? = null,
    public var parentView: ScriptView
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
        private const val ARROW_SIZE = 20f
    }

    private val routePath = Path()
    private val arrowPath = Path()
    private var cachedRoute: List<LinkRouter.Point>? = null
    private var hasArrow = false

    public fun isSelected(): Boolean {
        return parentView.model!!.isLinkSelected(model!!)
    }

    public fun draw(
        canvas: Canvas,
        route: List<LinkRouter.Point>,
        alpha: Int = 255
    ) {
        if (route.size < 2) return
        updateRouteGeometry(route)
        val selected = isSelected()
        val selectedColor = getThemeColor(androidx.appcompat.R.attr.colorAccent)
        val inactiveColor = getThemeColor(R.attr.colorAccentInactive)
        val pathPaint = if (selected) paintSelected else paint
        pathPaint.color = if (selected) selectedColor else inactiveColor
        pathPaint.alpha = alpha

        canvas.drawPath(routePath, pathPaint)
        pathPaint.alpha = 255
        if (hasArrow) {
            arrowPaint.color = if (selected) selectedColor else inactiveColor
            arrowPaint.alpha = alpha
            canvas.drawPath(arrowPath, arrowPaint)
            arrowPaint.alpha = 255
        }
    }

    private fun updateRouteGeometry(route: List<LinkRouter.Point>) {
        if (cachedRoute === route) return
        cachedRoute = route
        routePath.rewind()
        routePath.moveTo(route[0].x, route[0].y)
        for (index in 1 until route.size) {
            routePath.lineTo(route[index].x, route[index].y)
        }

        arrowPath.rewind()
        hasArrow = false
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
                val directionX = dx / length
                val directionY = dy / length
                val baseX = tipX - directionX * ARROW_SIZE
                val baseY = tipY - directionY * ARROW_SIZE
                val perpendicularX = -directionY * ARROW_SIZE * 0.8f
                val perpendicularY = directionX * ARROW_SIZE * 0.8f
                arrowPath.moveTo(tipX, tipY)
                arrowPath.lineTo(baseX + perpendicularX, baseY + perpendicularY)
                arrowPath.lineTo(baseX - perpendicularX, baseY - perpendicularY)
                arrowPath.close()
                hasArrow = true
                return
            }
            remaining -= length
        }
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
