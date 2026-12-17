package com.github.autodiag2.elm327emu

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.ScrollView

/** Keeps a gesture that starts inside the embedded log in that log, including at its edges. */
class StatsScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : ScrollView(context, attrs, defStyleAttr) {
    private var logGesture = false
    private val logLocation = IntArray(2)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val log = findViewById<android.view.View>(R.id.stats_recent_log)
            logGesture = if (log != null && log.isShown) {
                log.getLocationOnScreen(logLocation)
                event.rawX >= logLocation[0] && event.rawX < logLocation[0] + log.width &&
                    event.rawY >= logLocation[1] && event.rawY < logLocation[1] + log.height
            } else {
                false
            }
            if (logGesture) fling(0)
        }
        val handled = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            logGesture = false
        }
        return handled
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
        if (logGesture) false else super.onInterceptTouchEvent(event)

    override fun onTouchEvent(event: MotionEvent): Boolean =
        if (logGesture) true else super.onTouchEvent(event)
}
