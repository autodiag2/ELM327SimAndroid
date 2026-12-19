package com.github.autodiag2.elm327emu.sim.script

import android.os.SystemClock
import com.github.autodiag2.elm327emu.sim.script.block.BlockView
import kotlin.math.min

/** Scrolls the viewport while a block or link is dragged near an edge. */
internal class ScriptAutoScroller(
    private val view: ScriptView,
    private val draggedBlocks: () -> List<BlockView>
) : Runnable {
    private var pointerX = 0f
    private var pointerY = 0f
    private var lastFrameTime = 0L
    private var running = false

    fun update(x: Float, y: Float) {
        pointerX = x
        pointerY = y
        if ((view.linkingFrom == null && draggedBlocks().isEmpty()) || !ScriptAutoScrollPolicy.isNearEdge(x, y, view.width, view.height)) {
            stop()
            return
        }
        if (!running) {
            running = true
            lastFrameTime = SystemClock.uptimeMillis()
            view.postOnAnimation(this)
        }
    }

    fun stop() {
        running = false
        view.removeCallbacks(this)
    }

    override fun run() {
        if (!running) return
        val now = SystemClock.uptimeMillis()
        val elapsedSeconds = (now - lastFrameTime).coerceIn(0L, 50L) / 1000f
        lastFrameTime = now
        if (!ScriptAutoScrollPolicy.isNearEdge(pointerX, pointerY, view.width, view.height)) {
            stop()
            return
        }

        val dx = ScriptAutoScrollPolicy.axisDelta(pointerX, view.width, elapsedSeconds)
        val dy = ScriptAutoScrollPolicy.axisDelta(pointerY, view.height, elapsedSeconds)
        if (dx != 0f || dy != 0f) {
            view.panViewportBy(dx, dy)
            val blocks = draggedBlocks()
            if (blocks.isNotEmpty()) view.moveBlocks(blocks, -dx, -dy)
            if (view.linkingFrom != null) view.updateLinkPointer(pointerX, pointerY)
            view.invalidate()
        }
        view.postOnAnimation(this)
    }
}

internal object ScriptAutoScrollPolicy {
    private const val EDGE_SENSITIVITY_PX = 200f
    private const val MAX_SPEED_PX_PER_SECOND = 900f

    fun isNearEdge(x: Float, y: Float, width: Int, height: Int): Boolean {
        val horizontal = min(EDGE_SENSITIVITY_PX, width / 2f)
        val vertical = min(EDGE_SENSITIVITY_PX, height / 2f)
        return x < horizontal || x > width - horizontal ||
            y < vertical || y > height - vertical
    }

    fun axisDelta(position: Float, size: Int, elapsedSeconds: Float): Float {
        val sensitivity = min(EDGE_SENSITIVITY_PX, size / 2f)
        if (sensitivity <= 0f) return 0f
        val direction = when {
            position < sensitivity -> -((sensitivity - position) / sensitivity).coerceIn(0f, 1f)
            position > size - sensitivity ->
                ((position - (size - sensitivity)) / sensitivity).coerceIn(0f, 1f)
            else -> 0f
        }
        return -direction * MAX_SPEED_PX_PER_SECOND * elapsedSeconds
    }
}
