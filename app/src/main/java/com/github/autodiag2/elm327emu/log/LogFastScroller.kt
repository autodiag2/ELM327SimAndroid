package com.github.autodiag2.elm327emu.log

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.recyclerview.widget.LinearLayoutManager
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
    private var observedAdapter: RecyclerView.Adapter<*>? = null
    private var dragging = false
    private var touchOffset = 0f

    var onDragStart: (() -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    private data class ScrollMetrics(
        val maxPosition: Int,
        val positionFraction: Float,
        val thumbHeight: Float
    )

    private val adapterObserver = object : RecyclerView.AdapterDataObserver() {
        override fun onChanged() = scheduleVisibilityUpdate()

        override fun onItemRangeInserted(positionStart: Int, itemCount: Int) =
            scheduleVisibilityUpdate()

        override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) =
            scheduleVisibilityUpdate()

        override fun onItemRangeChanged(positionStart: Int, itemCount: Int) =
            scheduleVisibilityUpdate()
    }

    fun attachTo(recyclerView: RecyclerView) {
        this.recyclerView = recyclerView
        observedAdapter?.unregisterAdapterDataObserver(adapterObserver)
        observedAdapter = recyclerView.adapter
        observedAdapter?.registerAdapterDataObserver(adapterObserver)
        updateVisibility()
        invalidate()
    }

    private fun scheduleVisibilityUpdate() {
        post {
            updateVisibility()
            invalidate()
        }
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
        val thumbTop = top + travel * metrics.positionFraction
        val centerX = width - 6f * density
        trackBounds.set(centerX - 1f * density, top, centerX + 1f * density, bottom)
        thumbBounds.set(
            centerX - 4f * density,
            thumbTop,
            centerX + 4f * density,
            thumbTop + thumbHeight
        )
        return true
    }

    private fun scrollMetrics(): ScrollMetrics? {
        val rv = recyclerView ?: return null
        val adapter = rv.adapter ?: return null
        val layoutManager = rv.layoutManager as? LinearLayoutManager ?: return null
        val itemCount = adapter.itemCount
        if (itemCount == 0 || (!rv.canScrollVertically(-1) && !rv.canScrollVertically(1))) {
            return null
        }

        val firstPosition = layoutManager.findFirstVisibleItemPosition()
        val lastPosition = layoutManager.findLastVisibleItemPosition()
        if (firstPosition == RecyclerView.NO_POSITION || lastPosition < firstPosition) {
            return null
        }

        val visibleCount = (lastPosition - firstPosition + 1).coerceAtLeast(1)
        val maxPosition = (itemCount - visibleCount).coerceAtLeast(1)
        val firstView = layoutManager.findViewByPosition(firstPosition)
        val firstViewHeight = firstView?.height ?: 0
        val firstViewProgress = if (firstViewHeight > 0) {
            (-firstView.top).coerceIn(0, firstViewHeight).toFloat() / firstViewHeight
        } else {
            0f
        }
        val positionFraction = (
            (firstPosition + firstViewProgress) / maxPosition.toFloat()
        ).coerceIn(0f, 1f)

        val trackHeight = rv.height - 16f * density
        if (trackHeight <= 0f) return null
        val thumbHeight = (trackHeight * visibleCount.toFloat() / itemCount)
            .coerceAtLeast(minimumThumbHeight)
            .coerceAtMost(trackHeight)

        return ScrollMetrics(
            maxPosition = maxPosition,
            positionFraction = positionFraction,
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

        val thumbWidth = if (dragging) 12f * density else 8f * density
        val centerX = width - 6f * density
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
        val layoutManager = rv.layoutManager as? LinearLayoutManager ?: return
        val metrics = scrollMetrics() ?: return
        if (!updateBounds(metrics)) return

        val trackTop = trackBounds.top
        val trackBottom = trackBounds.bottom
        val travel = trackBottom - trackTop - metrics.thumbHeight
        if (travel <= 0f) return

        val thumbTop = (y - touchOffset).coerceIn(trackTop, trackBottom - metrics.thumbHeight)
        val fraction = ((thumbTop - trackTop) / travel).coerceIn(0f, 1f)
        val targetPosition = (fraction * metrics.maxPosition).roundToInt()
        layoutManager.scrollToPositionWithOffset(targetPosition, 0)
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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val rv = recyclerView ?: return
        observedAdapter?.unregisterAdapterDataObserver(adapterObserver)
        observedAdapter = rv.adapter
        observedAdapter?.registerAdapterDataObserver(adapterObserver)
        post {
            updateVisibility()
            invalidate()
        }
    }

    override fun onDetachedFromWindow() {
        observedAdapter?.unregisterAdapterDataObserver(adapterObserver)
        observedAdapter = null
        super.onDetachedFromWindow()
    }
}
