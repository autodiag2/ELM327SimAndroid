package com.github.autodiag2.elm327emu.log

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.roundToInt

internal class LogFastScroller(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.GRAY
        alpha = 75
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val value = TypedValue()
        color = if (context.theme.resolveAttribute(android.R.attr.colorAccent, value, true)) {
            value.data
        } else {
            Color.GRAY
        }
        alpha = 190
    }
    private val trackBounds = RectF()
    private val thumbBounds = RectF()
    private val minimumThumbHeight = 44f * density
    private var recyclerView: RecyclerView? = null
    private var dragging = false
    private var touchOffset = 0f

    var onDragStart: (() -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    private data class ScrollMetrics(
        val range: Int,
        val extent: Int,
        val offset: Int,
        val maxOffset: Int,
        val thumbHeight: Float
    )

    fun attachTo(recyclerView: RecyclerView) {
        this.recyclerView = recyclerView
        updateVisibility()
        invalidate()
    }

    fun updateVisibility() {
        val shouldShow = scrollMetrics() != null
        if (!shouldShow && dragging) {
            dragging = false
            parent?.requestDisallowInterceptTouchEvent(false)
            onDragEnd?.invoke()
        }
        visibility = if (shouldShow) View.VISIBLE else View.GONE
        if (shouldShow) invalidate()
    }

    private fun updateBounds(metrics: ScrollMetrics): Boolean {
        val top = 8f * density
        val bottom = height - 8f * density
        val trackHeight = bottom - top
        if (trackHeight <= 0f) return false

        val thumbHeight = metrics.thumbHeight.coerceAtMost(trackHeight)
        val travel = trackHeight - thumbHeight
        val fraction = if (metrics.maxOffset > 0) {
            metrics.offset.toFloat() / metrics.maxOffset
        } else {
            0f
        }
        val thumbTop = top + travel * fraction.coerceIn(0f, 1f)
        val centerX = width - 3f * density
        trackBounds.set(centerX - 1f * density, top, centerX + 1f * density, bottom)
        thumbBounds.set(
            centerX - 3.5f * density,
            thumbTop,
            centerX + 3.5f * density,
            thumbTop + thumbHeight
        )
        return true
    }

    private fun scrollMetrics(): ScrollMetrics? {
        val rv = recyclerView ?: return null
        if ((rv.adapter?.itemCount ?: 0) == 0) return null
        val range = rv.computeVerticalScrollRange()
        val extent = rv.computeVerticalScrollExtent()
        val maxOffset = range - extent
        if (maxOffset <= 0 || height <= 16f * density) return null

        val top = 8f * density
        val trackHeight = height - 16f * density
        val thumbHeight = (trackHeight * extent.toFloat() / range)
            .coerceAtLeast(minimumThumbHeight)
            .coerceAtMost(trackHeight)
        return ScrollMetrics(
            range = range,
            extent = extent,
            offset = rv.computeVerticalScrollOffset().coerceIn(0, maxOffset),
            maxOffset = maxOffset,
            thumbHeight = thumbHeight
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val metrics = scrollMetrics() ?: return
        if (!updateBounds(metrics)) return

        trackPaint.alpha = 65
        thumbPaint.alpha = if (dragging) 255 else 190
        canvas.drawRoundRect(trackBounds, trackBounds.width() / 2f, trackBounds.width() / 2f, trackPaint)

        val thumbWidth = if (dragging) 11f * density else 7f * density
        val centerX = width - 3f * density
        thumbBounds.left = centerX - thumbWidth / 2f
        thumbBounds.right = centerX + thumbWidth / 2f
        canvas.drawRoundRect(
            thumbBounds,
            thumbWidth / 2f,
            thumbWidth / 2f,
            thumbPaint
        )
    }

    private fun scrollToTouchPosition(y: Float) {
        val rv = recyclerView ?: return
        val metrics = scrollMetrics() ?: return
        if (!updateBounds(metrics)) return

        val trackTop = trackBounds.top
        val trackBottom = trackBounds.bottom
        val travel = trackBottom - trackTop - metrics.thumbHeight
        if (travel <= 0f) return

        val thumbTop = (y - touchOffset).coerceIn(trackTop, trackBottom - metrics.thumbHeight)
        val fraction = (thumbTop - trackTop) / travel
        val targetOffset = (fraction * metrics.maxOffset).roundToInt()
        val currentOffset = rv.computeVerticalScrollOffset()
        rv.scrollBy(0, targetOffset - currentOffset)
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val metrics = scrollMetrics() ?: return false
                if (!updateBounds(metrics)) return false
                dragging = true
                touchOffset = if (thumbBounds.contains(event.x, event.y)) {
                    event.y - thumbBounds.top
                } else {
                    metrics.thumbHeight / 2f
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                onDragStart?.invoke()
                scrollToTouchPosition(event.y)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                scrollToTouchPosition(event.y)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                onDragEnd?.invoke()
                invalidate()
                performClick()
                return true
            }
        }
        return dragging
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
