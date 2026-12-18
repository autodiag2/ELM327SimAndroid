package com.github.autodiag2.elm327emu.sim.ecu

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Places the value below a wrapping label, aligned to the trailing edge. */
class SignalValueHeader(
    context: Context,
    private val title: TextView,
    private val value: TextView,
    private val gap: Int
) : LinearLayout(context) {
    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(value, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = View.MeasureSpec.getMode(widthMeasureSpec)
        val available = (View.MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
        val unspecified = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        var stacked = false
        if (widthMode != View.MeasureSpec.UNSPECIFIED) {
            value.measure(View.MeasureSpec.makeMeasureSpec(available, View.MeasureSpec.AT_MOST), unspecified)
            val titleWidth = available - value.measuredWidth - gap
            if (titleWidth <= 0) {
                stacked = true
            } else {
                title.measure(View.MeasureSpec.makeMeasureSpec(titleWidth, View.MeasureSpec.EXACTLY), unspecified)
                stacked = title.measuredHeight > value.measuredHeight
            }
        }

        val desiredOrientation = if (stacked) VERTICAL else HORIZONTAL
        if (orientation != desiredOrientation) orientation = desiredOrientation
        (title.layoutParams as LayoutParams).apply {
            width = if (stacked) LayoutParams.MATCH_PARENT else 0
            weight = if (stacked) 0f else 1f
            gravity = if (stacked) Gravity.START else Gravity.CENTER_VERTICAL
        }
        (value.layoutParams as LayoutParams).apply {
            marginStart = if (stacked) 0 else gap
            topMargin = if (stacked) gap / 2 else 0
            gravity = if (stacked) Gravity.END else Gravity.CENTER_VERTICAL
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
