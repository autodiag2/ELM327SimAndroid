package com.github.autodiag2.elm327emu.sim.script

import android.view.MotionEvent
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import kotlin.math.sqrt

/** Handles long-pressing a source port and dragging a link to a destination. */
internal class ScriptLinkGesture(
    private val view: ScriptView,
    private val autoScroller: ScriptAutoScroller
) {
    private var pendingSource: BlockView? = null
    private var downX = 0f
    private var downY = 0f

    val isPending: Boolean get() = pendingSource != null
    val isActive: Boolean get() = view.linkingFrom != null

    fun prepare(source: BlockView, x: Float, y: Float) {
        pendingSource = source
        downX = x
        downY = y
    }

    fun handleActive(event: MotionEvent, scaling: Boolean): Boolean {
        if (!isActive) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (!scaling) {
                autoScroller.update(event.x, event.y)
                view.updateLinkPointer(event.x, event.y)
                view.invalidate()
            }
            MotionEvent.ACTION_UP -> {
                autoScroller.stop()
                val target = view.findDestinationPort(event.x, event.y)
                val source = view.linkingFrom
                view.clearLinkPreview()
                if (source != null && target != null) view.model?.onLinkToBlock(source, target)
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    fun handlePending(event: MotionEvent, touchSlop: Float): Boolean {
        val source = pendingSource ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (sqrt(dx * dx + dy * dy) > touchSlop) {
                    pendingSource = null
                    view.linkingFrom = source
                    autoScroller.update(event.x, event.y)
                    view.model?.onUnselectAll()
                    view.updateLinkPointer(event.x, event.y)
                    view.invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> pendingSource = null
        }
        return false
    }

    fun cancel() {
        pendingSource = null
        if (isActive) {
            autoScroller.stop()
            view.clearLinkPreview()
        }
    }
}
