package com.github.autodiag2.elm327emu.sim.script

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.ViewConfiguration
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import kotlin.math.abs

/** Coordinates selection, dragging, panning and the gestures inside the script canvas. */
internal class ScriptTouchController(private val view: ScriptView) {
    private var draggingBlock: BlockView? = null
    private var draggingBlocks: List<BlockView> = emptyList()
    private var lastX = 0f
    private var lastY = 0f
    private var lastPointerCount = 0
    private var movedDuringGesture = false
    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private val autoScroller = ScriptAutoScroller(view) { draggingBlocks }
    private val links = ScriptLinkGesture(view, autoScroller)
    private val widgets = ScriptWidgetGesture(view)

    private val gestures = GestureDetector(view.context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean = true

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            if (movedDuringGesture || links.isActive || links.isPending || widgets.isSliding) return true
            if (view.toggleFoldAt(event.x, event.y)) {
                view.invalidate()
                return true
            }
            val link = view.findLink(event.x, event.y)
            if (link != null) {
                view.model?.onElementClicked(link)
                view.invalidate()
                return true
            }
            val block = view.findBlock(event.x, event.y)
            if (block != null) {
                view.bringBlockToFront(block)
                view.model?.onElementClicked(block)
            } else {
                view.model?.onUnselectAll()
            }
            view.invalidate()
            return true
        }

        override fun onLongPress(event: MotionEvent) {
            if (widgets.isSliding || links.isPending) return
            val (x, y) = view.screenToWorld(event.x, event.y)
            if (view.model?.blocks.orEmpty().asReversed().any {
                    !view.isBlockHidden(it) && it.view?.containsInteractiveWidget(x, y) == true
                }
            ) return

            val source = view.findSourcePort(event.x, event.y)
            if (source != null) {
                links.prepare(source, event.x, event.y)
                return
            }
            val link = view.findLink(event.x, event.y)
            if (link != null) {
                view.model?.onElementLongPress(link)
                view.invalidate()
                return
            }
            val block = view.findBlock(event.x, event.y)
            if (block != null) {
                view.bringBlockToFront(block)
                view.model?.onElementLongPress(block)
            } else {
                view.model?.onUnselectAll()
            }
            view.invalidate()
        }
    })

    private val scaling = ScaleGestureDetector(view.context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            view.zoomViewportAt(detector.focusX, detector.focusY, detector.scaleFactor)
            return true
        }
    })

    fun onTouchEvent(event: MotionEvent): Boolean {
        scaling.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            view.persistViewport()
        }

        if (event.pointerCount != lastPointerCount) {
            lastPointerCount = event.pointerCount
            lastX = event.x
            lastY = event.y
            if (event.pointerCount > 1) {
                autoScroller.stop()
                clearDrag()
                widgets.reset()
                links.cancel()
                movedDuringGesture = true
                return true
            }
            if (event.actionMasked != MotionEvent.ACTION_DOWN) return true
        }

        if (links.handleActive(event, scaling.isInProgress)) return true
        if (widgets.handleActive(event, touchSlop)) return true
        if (event.actionMasked == MotionEvent.ACTION_DOWN && widgets.begin(event)) {
            clearDrag()
            movedDuringGesture = !widgets.isSliding
            return true
        }

        gestures.onTouchEvent(event)
        if (links.handlePending(event, touchSlop)) {
            clearDrag()
            return true
        }
        if (links.isActive) return true

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginDrag(event)
            MotionEvent.ACTION_MOVE -> if (event.pointerCount <= 1) moveDragOrViewport(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> finishDrag(event.actionMasked == MotionEvent.ACTION_UP)
        }
        return true
    }

    private fun beginDrag(event: MotionEvent) {
        lastX = event.x
        lastY = event.y
        movedDuringGesture = false
        val block = view.findBlock(event.x, event.y)
        if (block != null) view.bringBlockToFront(block)
        view.logDebug("DOWN x=${event.x} y=${event.y} block=${block?.model?.id} type=${block?.model?.type}")
        draggingBlock = block
        draggingBlocks = block?.let { listOf(it) } ?: emptyList()
    }

    private fun moveDragOrViewport(event: MotionEvent) {
        val dx = event.x - lastX
        val dy = event.y - lastY
        view.logDebug("MOVE dx=$dx dy=$dy block=${draggingBlock?.model?.id} scaleInProgress=${scaling.isInProgress}")
        if (abs(dx) > 3f || abs(dy) > 3f) movedDuringGesture = true
        if (scaling.isInProgress) return

        val block = draggingBlock
        if (block != null) {
            if (view.model?.isBlockSelected(block.model) == true) {
                draggingBlocks = view.getDraggedBlocks(block)
            }
            autoScroller.update(event.x, event.y)
            view.moveBlocks(draggingBlocks.ifEmpty { listOf(block) }, dx, dy)
        } else {
            view.panViewportBy(dx, dy)
        }
        lastX = event.x
        lastY = event.y
    }

    private fun finishDrag(released: Boolean) {
        autoScroller.stop()
        val block = draggingBlock
        if (released && block != null && movedDuringGesture) {
            // Validate controls containment only on release, after the final position is known.
            view.notifyInvalidControlsDropIfNeeded(draggingBlocks.ifEmpty { listOf(block) })
            view.model?.onDataChanged()
        }
        clearDrag()
    }

    private fun clearDrag() {
        draggingBlock = null
        draggingBlocks = emptyList()
    }

    fun stopAutoScroll() = autoScroller.stop()
}
