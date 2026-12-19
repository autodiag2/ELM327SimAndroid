package com.github.autodiag2.elm327emu.sim.script.block.logic

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.github.autodiag2.elm327emu.R
import java.text.DecimalFormat

internal class VariableCurveGraphView(context: Context) : View(context) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.LTGRAY
        strokeWidth = 1f
        style = Paint.Style.STROKE
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.DKGRAY
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 11f, resources.displayMetrics)
    }
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sol_blue)
        strokeWidth = 3f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.sol_blue)
        style = Paint.Style.FILL
    }
    private var points = emptyList<VariableCurvePoint>()
    private var xUnit = ""
    private var yUnit = ""
    private var xAxisLabel = context.getString(R.string.sim_custom_serial_script_variable_controller_input_axis_label)
    private var yAxisLabel = context.getString(R.string.sim_custom_serial_script_variable_controller_target_axis_label)
    private var xMinimum = 0.0
    private var xMaximum = 100.0
    private var yMinimum = 0.0
    private var yMaximum = 100.0
    private var selectedPointIndex = -1
    private var gestureActive = false
    private var gestureXMinimum = 0.0
    private var gestureXMaximum = 100.0
    private var gestureYMinimum = 0.0
    private var gestureYMaximum = 1.0
    var onPointsChanged: ((List<VariableCurvePoint>) -> Unit)? = null

    private data class PlotBounds(
        val left: Float,
        val right: Float,
        val top: Float,
        val bottom: Float
    )

    fun updateCurve(
        points: List<VariableCurvePoint>,
        xUnit: String = this.xUnit,
        yUnit: String = this.yUnit,
        xMinimum: Double = this.xMinimum,
        xMaximum: Double = this.xMaximum,
        yMinimum: Double = this.yMinimum,
        yMaximum: Double = this.yMaximum,
        xAxisLabel: String = this.xAxisLabel,
        yAxisLabel: String = this.yAxisLabel
    ) {
        this.xMinimum = minOf(xMinimum, xMaximum)
        this.xMaximum = maxOf(xMinimum, xMaximum)
        this.points = filterCurvePointsToRange(points, this.xMinimum, this.xMaximum)
        this.xUnit = xUnit.trim()
        this.yUnit = yUnit.trim()
        this.yMinimum = yMinimum
        this.yMaximum = yMaximum
        this.xAxisLabel = xAxisLabel
        this.yAxisLabel = yAxisLabel
        selectedPointIndex = selectedPointIndex.coerceIn(-1, this.points.lastIndex)
        invalidate()
    }

    private fun plotBounds(): PlotBounds {
        val density = resources.displayMetrics.density
        return PlotBounds(
            left = 54f * density,
            right = width - 16f * density,
            top = 24f * density,
            bottom = height - 46f * density
        )
    }

    private fun xRange(): Pair<Double, Double> {
        val minimum = minOf(xMinimum, xMaximum)
        val maximum = maxOf(xMinimum, xMaximum)
        return if (maximum <= minimum) {
            (minimum - 0.5) to (maximum + 0.5)
        } else {
            minimum to maximum
        }
    }

    private fun yRange(): Pair<Double, Double> = 0.0 to 1.0

    private fun formatAxisValue(value: Double): String =
        DecimalFormat("0.##").format(value)

    private fun xToCanvas(value: Double, range: Pair<Double, Double>, bounds: PlotBounds): Float =
        bounds.left + ((value - range.first) / (range.second - range.first)).toFloat() *
            (bounds.right - bounds.left)

    private fun yToCanvas(value: Double, range: Pair<Double, Double>, bounds: PlotBounds): Float =
        bounds.bottom - ((value - range.first) / (range.second - range.first)).toFloat() *
            (bounds.bottom - bounds.top)

    private fun canvasToX(value: Float, range: Pair<Double, Double>, bounds: PlotBounds): Double =
        range.first + (value - bounds.left) / (bounds.right - bounds.left) *
            (range.second - range.first)

    private fun canvasToY(value: Float, range: Pair<Double, Double>, bounds: PlotBounds): Double =
        range.first + (bounds.bottom - value) / (bounds.bottom - bounds.top) *
            (range.second - range.first)

    private fun mapTouchToPoint(x: Float, y: Float, bounds: PlotBounds): VariableCurvePoint {
        val mappedX = canvasToX(x, gestureXMinimum to gestureXMaximum, bounds)
            .coerceIn(gestureXMinimum, gestureXMaximum)
        val mappedY = canvasToY(y, gestureYMinimum to gestureYMaximum, bounds)
            .coerceIn(gestureYMinimum, gestureYMaximum)
        return VariableCurvePoint(mappedX, mappedY)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bounds = plotBounds()
        if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return
        canvas.drawColor(Color.WHITE)

        val xScale = if (gestureActive) gestureXMinimum to gestureXMaximum else xRange()
        val yScale = if (gestureActive) gestureYMinimum to gestureYMaximum else yRange()
        val tickCount = 4
        for (index in 0..tickCount) {
            val fraction = index.toDouble() / tickCount
            val y = bounds.top + (bounds.bottom - bounds.top) * fraction.toFloat()
            val xValue = xScale.first + (xScale.second - xScale.first) * fraction
            val yValue = yMinimum + (yMaximum - yMinimum) * (1.0 - fraction)
            canvas.drawLine(bounds.left, y, bounds.right, y, gridPaint)
            canvas.drawText(
                formatAxisValue(yValue),
                4f * resources.displayMetrics.density,
                y + axisPaint.textSize / 3f,
                axisPaint
            )
            val x = bounds.left + (bounds.right - bounds.left) * fraction.toFloat()
            canvas.drawLine(x, bounds.top, x, bounds.bottom, gridPaint)
            val label = formatAxisValue(xValue)
            canvas.drawText(
                label,
                x - axisPaint.measureText(label) / 2f,
                bounds.bottom + 16f * resources.displayMetrics.density,
                axisPaint
            )
        }

        val xLabel = xAxisLabel +
            xUnit.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        val yLabel = yAxisLabel +
            yUnit.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
        canvas.drawText(
            yLabel,
            bounds.left,
            14f * resources.displayMetrics.density,
            axisPaint
        )
        canvas.drawText(
            xLabel,
            bounds.right - axisPaint.measureText(xLabel),
            height - 4f * resources.displayMetrics.density,
            axisPaint
        )

        if (points.isEmpty()) return
        val path = Path()
        points.forEachIndexed { index, point ->
            val x = xToCanvas(point.x, xScale, bounds)
            val y = yToCanvas(point.y.coerceIn(0.0, 1.0), yScale, bounds)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, curvePaint)
        points.forEach { point ->
            val x = xToCanvas(point.x, xScale, bounds)
            val y = yToCanvas(point.y.coerceIn(0.0, 1.0), yScale, bounds)
            canvas.drawCircle(x, y, 5f * resources.displayMetrics.density, pointPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bounds = plotBounds()
        if (bounds.right <= bounds.left || bounds.bottom <= bounds.top) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < bounds.left || event.x > bounds.right ||
                    event.y < bounds.top || event.y > bounds.bottom
                ) {
                    return false
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                val xScale = xRange()
                val yScale = yRange()
                gestureXMinimum = xScale.first
                gestureXMaximum = xScale.second
                gestureYMinimum = yScale.first
                gestureYMaximum = yScale.second
                gestureActive = true
                val density = resources.displayMetrics.density
                val hitRadius = 20f * density
                var closestIndex = -1
                var closestDistance = Float.MAX_VALUE
                points.forEachIndexed { index, point ->
                    val pointX = xToCanvas(point.x, xScale, bounds)
                    val pointY = yToCanvas(
                        point.y.coerceIn(0.0, 1.0),
                        yScale,
                        bounds
                    )
                    val dx = event.x - pointX
                    val dy = event.y - pointY
                    val distance = dx * dx + dy * dy
                    if (distance <= hitRadius * hitRadius && distance < closestDistance) {
                        closestIndex = index
                        closestDistance = distance
                    }
                }
                if (closestIndex >= 0) {
                    selectedPointIndex = closestIndex
                } else {
                    val newPoint = mapTouchToPoint(event.x, event.y, bounds)
                    val sorted = points.toMutableList()
                    val insertionIndex = sorted.indexOfFirst { it.x > newPoint.x }.let {
                        if (it < 0) sorted.size else it
                    }
                    val epsilon = maxOf((gestureXMaximum - gestureXMinimum) * 0.0001, 0.000001)
                    val minimumX = sorted.getOrNull(insertionIndex - 1)?.x?.plus(epsilon)
                        ?: gestureXMinimum
                    val maximumX = sorted.getOrNull(insertionIndex)?.x?.minus(epsilon)
                        ?: gestureXMaximum
                    if (minimumX > maximumX) {
                        selectedPointIndex = closestIndex
                        gestureActive = false
                        return closestIndex >= 0
                    }
                    val x = newPoint.x.coerceIn(minimumX, maximumX)
                    sorted.add(insertionIndex, VariableCurvePoint(x, newPoint.y))
                    points = sorted
                    selectedPointIndex = insertionIndex
                    onPointsChanged?.invoke(points)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (selectedPointIndex !in points.indices) return true
                val newPoint = mapTouchToPoint(event.x, event.y, bounds)
                val sorted = points.toMutableList()
                val epsilon = maxOf((gestureXMaximum - gestureXMinimum) * 0.0001, 0.000001)
                val minimumX = sorted.getOrNull(selectedPointIndex - 1)?.x?.plus(epsilon)
                    ?: gestureXMinimum
                val maximumX = sorted.getOrNull(selectedPointIndex + 1)?.x?.minus(epsilon)
                    ?: gestureXMaximum
                if (minimumX > maximumX) return true
                sorted[selectedPointIndex] = VariableCurvePoint(
                    newPoint.x.coerceIn(minimumX, maximumX),
                    newPoint.y
                )
                points = sorted
                onPointsChanged?.invoke(points)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                selectedPointIndex = -1
                gestureActive = false
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                selectedPointIndex = -1
                gestureActive = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
