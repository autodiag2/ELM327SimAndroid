package com.github.autodiag2.elm327emu.sim

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/** A small, dependency-free layout that moves whole controls onto another row when needed. */
class WrappingFlowLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        val availableWidth = if (widthMode == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE
        } else {
            (widthSize - paddingLeft - paddingRight).coerceAtLeast(0)
        }

        var lineWidth = 0
        var lineHeight = 0
        var contentWidth = 0
        var contentHeight = 0

        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == View.GONE) continue

            val params = child.layoutParams as MarginLayoutParams
            val childWidthSpec = getChildMeasureSpec(
                widthMeasureSpec,
                paddingLeft + paddingRight + params.leftMargin + params.rightMargin,
                params.width
            )
            val childHeightSpec = getChildMeasureSpec(
                heightMeasureSpec,
                paddingTop + paddingBottom + params.topMargin + params.bottomMargin,
                params.height
            )
            child.measure(childWidthSpec, childHeightSpec)

            val measuredWidth = child.measuredWidth + params.leftMargin + params.rightMargin
            val measuredHeight = child.measuredHeight + params.topMargin + params.bottomMargin
            if (lineWidth > 0 && lineWidth + measuredWidth > availableWidth) {
                contentWidth = maxOf(contentWidth, lineWidth)
                contentHeight += lineHeight
                lineWidth = measuredWidth
                lineHeight = measuredHeight
            } else {
                lineWidth += measuredWidth
                lineHeight = maxOf(lineHeight, measuredHeight)
            }
        }

        contentWidth = maxOf(contentWidth, lineWidth)
        contentHeight += lineHeight
        val desiredWidth = paddingLeft + contentWidth + paddingRight
        val desiredHeight = paddingTop + contentHeight + paddingBottom
        setMeasuredDimension(
            resolveSizeAndState(maxOf(desiredWidth, suggestedMinimumWidth), widthMeasureSpec, 0),
            resolveSizeAndState(maxOf(desiredHeight, suggestedMinimumHeight), heightMeasureSpec, 0)
        )
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val contentRight = right - left - paddingRight
        var x = paddingLeft
        var y = paddingTop
        var lineHeight = 0

        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == View.GONE) continue

            val params = child.layoutParams as MarginLayoutParams
            val childWidth = child.measuredWidth + params.leftMargin + params.rightMargin
            val childHeight = child.measuredHeight + params.topMargin + params.bottomMargin
            if (x > paddingLeft && x + childWidth > contentRight) {
                x = paddingLeft
                y += lineHeight
                lineHeight = 0
            }

            val childLeft = x + params.leftMargin
            val childTop = y + params.topMargin
            child.layout(
                childLeft,
                childTop,
                childLeft + child.measuredWidth,
                childTop + child.measuredHeight
            )
            x += childWidth
            lineHeight = maxOf(lineHeight, childHeight)
        }
    }

    override fun generateDefaultLayoutParams(): LayoutParams =
        MarginLayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet): LayoutParams =
        MarginLayoutParams(context, attrs)

    override fun generateLayoutParams(params: ViewGroup.LayoutParams): LayoutParams =
        MarginLayoutParams(params)

    override fun checkLayoutParams(params: ViewGroup.LayoutParams): Boolean =
        params is MarginLayoutParams
}
