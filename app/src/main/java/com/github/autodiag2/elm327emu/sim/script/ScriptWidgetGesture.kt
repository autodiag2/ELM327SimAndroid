package com.github.autodiag2.elm327emu.sim.script

import android.view.MotionEvent
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import kotlin.math.abs

/** Routes touches to the signal sliders and path-router buttons inside blocks. */
internal class ScriptWidgetGesture(private val view: ScriptView) {
    private var slider: BlockView? = null
    private var downX = 0f
    private var downY = 0f
    private var sliderMoved = false
    private var buttonBlock: BlockView? = null
    private var buttonIndex = -1

    val isSliding: Boolean get() = slider != null

    fun begin(event: MotionEvent): Boolean {
        val (x, y) = view.screenToWorld(event.x, event.y)
        val blocks = view.model?.blocks.orEmpty().asReversed()
        val button = blocks.firstNotNullOfOrNull { block ->
            if (view.isBlockHidden(block)) null
            else block.view?.findPathRouterButtonIndex(x, y)?.let { block.view!! to it }
        }
        if (button != null) {
            buttonBlock = button.first
            buttonIndex = button.second
            return true
        }

        val block = blocks.firstOrNull {
            !view.isBlockHidden(it) && it.view?.containsSignalSlider(x, y) == true
        }?.view ?: return false
        slider = block
        downX = event.x
        downY = event.y
        sliderMoved = false
        if (!block.hasBinarySignalSlider()) block.setSignalValueFromWorldX(x)
        view.invalidate()
        return true
    }

    fun handleActive(event: MotionEvent, touchSlop: Float): Boolean {
        val block = slider
        if (block != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                        sliderMoved = true
                    }
                    if (sliderMoved) {
                        block.setSignalValueFromWorldX(view.screenToWorld(event.x, event.y).first)
                    }
                    view.invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (block.hasBinarySignalSlider() && !sliderMoved) {
                            block.toggleBinarySignalValue()
                        } else {
                            block.setSignalValueFromWorldX(view.screenToWorld(event.x, event.y).first)
                        }
                        block.model?.onDataChanged()
                    }
                    reset()
                    view.invalidate()
                }
            }
            return true
        }

        val button = buttonBlock ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_UP -> {
                val (x, y) = view.screenToWorld(event.x, event.y)
                if (button.findPathRouterButtonIndex(x, y) == buttonIndex) {
                    button.togglePathRouterButton(buttonIndex)
                }
                reset()
                view.invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                reset()
                view.invalidate()
            }
        }
        return true
    }

    fun reset() {
        slider = null
        sliderMoved = false
        buttonBlock = null
        buttonIndex = -1
    }
}
