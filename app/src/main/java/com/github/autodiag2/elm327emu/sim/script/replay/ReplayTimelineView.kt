package com.github.autodiag2.elm327emu.sim.script.replay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.log.LogEntry
import com.github.autodiag2.elm327emu.log.LogEntryType

class ReplayTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
    }

    private val emptyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        textAlign = Paint.Align.CENTER
        textSize = dp(14f)
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }

    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
    }

    private val positionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }

    private var rates = FloatArray(0)
    private var timestamps = LongArray(0)

    private var playedEntries = 0
    private var positionProvider: (() -> Long)? = null
    private var replayRunning = false
    private var replayPositionMs = 0L
    private var cachedCurve: Path? = null

    /**
     * Exponential decay time in milliseconds.
     *
     * 1000 ms means that the interaction activity falls
     * to about 37% of its value after one second without
     * another interaction.
     */
    var decayTimeMs = 100.0
        set(value) {
            field = value.coerceAtLeast(1.0)
        }

    private var playedColor = 0
    private var unplayedColor = 0
    private val updateRunnable = object : Runnable {
        override fun run() {
            if (!replayRunning) return
            updatePosition()
            invalidate()
            postDelayed(this, 16L)
        }
    }

    init {
        val attributes = context.theme.obtainStyledAttributes(
            intArrayOf(android.R.attr.textColor, android.R.attr.textColorSecondary,
                androidx.appcompat.R.attr.colorAccent)
        )
        val textColor = attributes.getColor(0, 0xff000000.toInt())
        unplayedColor = attributes.getColor(1, textColor)
        val colorAccent = attributes.getColor(2, 0xff009688.toInt())
        attributes.recycle()
        playedColor = androidx.core.content.ContextCompat.getColor(context, R.color.sol_blue)
        curvePaint.color = unplayedColor
        borderPaint.color = textColor
        positionPaint.color = colorAccent
        axisPaint.color = textColor
        emptyTextPaint.color = textColor
    }

    fun setEntries(entries: List<LogEntry>) {

        replayPositionMs = 0L
        positionProvider = null
        timestamps = replayOffsets(entries.map { it.ts })
        cachedCurve = null

        rates =
            FloatArray(timestamps.size)

        /*
         * The rate is an exponentially decaying interaction
         * activity measured in interactions/second.
         *
         * Every SENT/RECV interaction adds:
         *
         *     1000 / decayTimeMs
         *
         * interactions/second.
         *
         * Between interactions:
         *
         *     rate(t) = rate(t0) * exp(-dt / decayTime)
         */
        var activity = 0.0

        for (index in timestamps.indices) {

            if (index > 0) {

                val elapsed =
                    (
                        timestamps[index] -
                            timestamps[index - 1]
                        ).coerceAtLeast(0L)

                activity *=
                    Math.exp(
                        -elapsed /
                            decayTimeMs
                    )
            }

            if (
                entries[index].type ==
                    LogEntryType.SENT ||
                entries[index].type ==
                    LogEntryType.RECV
            ) {

                activity +=
                    1000.0 /
                        decayTimeMs
            }

            rates[index] =
                activity.toFloat()
        }

        playedEntries = 0


        replayRunning = false

        removeCallbacks(updateRunnable)

        refresh()
    }

    fun setPlayedEntries(count: Int) {
        playedEntries = count.coerceIn(0, timestamps.size)
        if (!replayRunning && timestamps.isNotEmpty()) {
            replayPositionMs = if (playedEntries == 0) 0L else
                (timestamps[playedEntries - 1] - timestamps.first()).coerceAtLeast(0L)
        }
        invalidate()
    }

    fun startPlayback(positionProvider: () -> Long, paused: Boolean = false) {
        if (timestamps.isEmpty()) return
        this.positionProvider = positionProvider
        updatePosition()
        replayRunning = !paused
        removeCallbacks(updateRunnable)
        if (replayRunning) post(updateRunnable)
        invalidate()
    }

    private fun updatePosition() {
        replayPositionMs = positionProvider?.invoke()?.coerceAtLeast(0L) ?: replayPositionMs
    }

    fun stopPlayback() {
        if (replayRunning) updatePosition()
        replayRunning = false
        positionProvider = null
        removeCallbacks(updateRunnable)
        invalidate()
    }

    fun refresh() {
        post { invalidate() }
    }

    private fun calculateMonotonicTangents(
        x: FloatArray,
        y: FloatArray
    ): FloatArray {

        val count = x.size

        val tangents =
            FloatArray(count)

        if (count < 2) {
            return tangents
        }

        val slopes =
            FloatArray(count - 1)

        for (index in 0 until count - 1) {

            val dx =
                x[index + 1] -
                    x[index]

            slopes[index] =
                if (dx <= 0f) {
                    0f
                } else {
                    (
                        y[index + 1] -
                            y[index]
                        ) / dx
                }
        }

        tangents[0] =
            slopes[0]

        tangents[count - 1] =
            slopes[count - 2]

        for (index in 1 until count - 1) {

            val previousSlope =
                slopes[index - 1]

            val nextSlope =
                slopes[index]

            if (
                previousSlope == 0f ||
                nextSlope == 0f ||
                previousSlope * nextSlope < 0f
            ) {

                tangents[index] = 0f

            } else {

                tangents[index] =
                    (
                        previousSlope +
                            nextSlope
                        ) / 2f
            }
        }

        for (index in 0 until count - 1) {

            val slope =
                slopes[index]

            if (slope == 0f) {

                tangents[index] = 0f
                tangents[index + 1] = 0f

                continue
            }

            val a =
                tangents[index] /
                    slope

            val b =
                tangents[index + 1] /
                    slope

            val magnitude =
                a * a +
                    b * b

            if (magnitude > 9f) {

                val scale =
                    3f /
                        Math.sqrt(
                            magnitude.toDouble()
                        ).toFloat()

                tangents[index] =
                    scale *
                        a *
                        slope

                tangents[index + 1] =
                    scale *
                        b *
                        slope
            }
        }

        return tangents
    }

    override fun onDraw(canvas: Canvas) {

        super.onDraw(canvas)

        val borderWidth = dp(2f)

        val borderHalfWidth = dp(2f) / 2f

        val borderRect =
            RectF(
                borderHalfWidth,
                borderHalfWidth,
                width.toFloat() - borderHalfWidth,
                height.toFloat() - borderHalfWidth
            )

        borderPaint.alpha = 255

        canvas.drawRect(
            borderRect,
            borderPaint
        )

        if (rates.isEmpty()) {

            emptyTextPaint.alpha = 255

            val centerX =
                width.toFloat() / 2f

            val centerY =
                height.toFloat() / 2f -
                (
                    emptyTextPaint.ascent() +
                        emptyTextPaint.descent()
                    ) / 2f

            canvas.drawText(
                if (replayRunning) {
                    context.getString(
                        R.string.custom_serial_replay_log_empty
                    )
                } else {
                    context.getString(
                        R.string.custom_serial_replay_tap_start
                    )
                },
                centerX,
                centerY,
                emptyTextPaint
            )

            return
        }

        val left = borderWidth
        val right = width.toFloat() - borderWidth
        val top = borderWidth
        val bottom = height.toFloat() - borderWidth

        val chartWidth =
            right - left

        val chartHeight =
            bottom - top

        if (
            chartWidth <= 0f ||
            chartHeight <= 0f
        ) {
            return
        }

        val timestampRange = timestamps.last() - timestamps.first()
        val path = cachedCurve ?: buildCurve(left, chartWidth, chartHeight, bottom)
            ?.also { cachedCurve = it } ?: return

        val indicatorX = if (timestampRange <= 0L) left else
            left + chartWidth * replayPositionMs.toFloat() / timestampRange.toFloat()

        val clippedIndicatorX =
            indicatorX.coerceIn(
                left,
                right
            )

        canvas.save()

        curvePaint.alpha = 255

        canvas.clipRect(
            left,
            top,
            clippedIndicatorX,
            bottom
        )

        curvePaint.color = playedColor
        curvePaint.strokeWidth = dp(3f)

        canvas.drawPath(
            path,
            curvePaint
        )

        canvas.restore()

        canvas.save()

        canvas.clipRect(
            clippedIndicatorX,
            top,
            right,
            bottom
        )

        curvePaint.color = unplayedColor
        curvePaint.strokeWidth = dp(1.5f)

        canvas.drawPath(
            path,
            curvePaint
        )

        canvas.restore()

        positionPaint.alpha = 220

        canvas.drawLine(
            clippedIndicatorX,
            top,
            clippedIndicatorX,
            bottom,
            positionPaint
        )
    }

    private fun buildCurve(
        left: Float, chartWidth: Float, chartHeight: Float, bottom: Float
    ): Path? {
        val maxValue =
            rates.maxOrNull() ?: 0f

        if (maxValue <= 0f) return null

        val firstTimestamp =
            timestamps.first()

        val lastTimestamp =
            timestamps.last()

        val timestampRange =
            lastTimestamp -
                firstTimestamp

        val curveX =
            FloatArray(rates.size)

        val curveY =
            FloatArray(rates.size)

        rates.forEachIndexed { index, rate ->

            curveX[index] =
                if (timestampRange <= 0L) {
                    left
                } else {
                    left +
                        chartWidth *
                        (
                            timestamps[index] -
                                firstTimestamp
                        ).toFloat() /
                        timestampRange.toFloat()
                }

            curveY[index] =
                bottom -
                    chartHeight *
                    rate /
                    maxValue
        }

        val path = Path()

        path.moveTo(
            curveX[0],
            curveY[0]
        )

        if (rates.size > 1) {

            val tangents =
                calculateMonotonicTangents(
                    curveX,
                    curveY
                )

            for (
                index in
                    0 until rates.lastIndex
            ) {

                val x1 =
                    curveX[index]

                val y1 =
                    curveY[index]

                val x2 =
                    curveX[index + 1]

                val y2 =
                    curveY[index + 1]

                val dx =
                    x2 - x1

                if (dx <= 0f) {

                    path.lineTo(
                        x2,
                        y2
                    )

                    continue
                }

                val control1X =
                    x1 +
                        dx / 3f

                val control1Y =
                    y1 +
                        tangents[index] *
                        dx / 3f

                val control2X =
                    x2 -
                        dx / 3f

                val control2Y =
                    y2 -
                        tangents[index + 1] *
                        dx / 3f

                path.cubicTo(
                    control1X,
                    control1Y,
                    control2X,
                    control2Y,
                    x2,
                    y2
                )
            }
        }

        return path
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cachedCurve = null
    }

    override fun onDetachedFromWindow() {

        replayRunning = false
        positionProvider = null
        removeCallbacks(updateRunnable)

        super.onDetachedFromWindow()
    }

    private fun dp(value: Float): Float {

        return value *
            resources.displayMetrics.density
    }
}
