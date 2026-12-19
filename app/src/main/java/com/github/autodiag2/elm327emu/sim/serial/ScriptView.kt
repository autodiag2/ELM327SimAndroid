package com.github.autodiag2.elm327emu.sim.serial

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.Log
import android.util.TypedValue
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import com.github.autodiag2.elm327emu.MainActivity
import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.serial.block.BlockController
import com.github.autodiag2.elm327emu.sim.serial.block.BlockView
import com.github.autodiag2.elm327emu.sim.serial.block.ShadowBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.hasIncomingPort
import com.github.autodiag2.elm327emu.sim.serial.block.logic.PathRouterBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.logic.PathRouterGraph
import com.github.autodiag2.elm327emu.sim.serial.block.logic.StartBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.misc.ControlsContainerBlockController
import com.github.autodiag2.elm327emu.sim.serial.block.network.receive.VehicleCommandsReceiveBlockController
import com.github.autodiag2.elm327emu.sim.serial.link.LinkController
import com.github.autodiag2.elm327emu.sim.serial.link.LinkRouteExecutor
import com.github.autodiag2.elm327emu.sim.serial.link.LinkRouter
import com.github.autodiag2.elm327emu.sim.serial.link.LinkView
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

class ScriptViewContainer(context: Context) : FrameLayout(context) {
    var scriptView: ScriptView

    init {
        LayoutInflater.from(context).inflate(
            R.layout.sim_custom_serial_screen,
            this,
            true
        )
        scriptView = findViewById<ScriptView>(R.id.custom_serial_view)
        scriptView.parentView = this
        setWillNotDraw(false)
    }

    fun setScriptRunState(running: Boolean) {
        val button = findViewById<android.widget.ImageButton>(R.id.custom_serial_script_toggle)
        button.setImageResource(
            if (running) R.drawable.ic_stop else R.drawable.ic_play
        )
        button.contentDescription = context.getString(
            if (running) R.string.sim_custom_serial_script_stop
            else R.string.sim_custom_serial_script_start
        )
    }

    fun setManagedResponsesOverlayEnabled(enabled: Boolean) {
        val button = findViewById<android.widget.ImageButton>(R.id.custom_serial_managed_overlay_toggle)
        button.alpha = if (enabled) 1f else 0.45f
        button.contentDescription = context.getString(
            if (enabled) R.string.sim_custom_serial_overlay_enabled
            else R.string.sim_custom_serial_overlay_disabled
        )
    }

}

class ScriptView(
    context: Context,
    attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {

    public lateinit var parentView: ScriptViewContainer

    data class Coordinates(
        public var x: Float = 0f,
        public var y: Float = 0f
    )

    interface Listener {
        fun onElementClicked(element: ElementView<*>)
        fun onElementLongPress(element: ElementView<*>)
        fun onLinkToBlock(from: BlockView, to: BlockView)
        fun onBlockIncluded(parent: BlockView, child: BlockView)
        fun onBlockExcluded(parent: BlockView, child: BlockView)
        fun onUnselectAll()
    }

    var model: ScriptController? = null

    // --------- Customization settings ---------
    private var scale = 1f
    private val portHitRadius = 48f
    public val blockStandardContentPadding: Float = 40f
    private val autoPlacementMargin: Float = 80f
    private val linkSelectionSensitivity = 60f
    private val autoScrollSensitivityPx = 200f
    private val autoScrollMaxSpeedPxPerSecond = 900f
    // --------- End Customization settings ---------

    private val linkPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val containerRect = RectF()
    private val drawnBlockIds = mutableSetOf<Int>()
    private val blocksById = mutableMapOf<Int, BlockController>()
    private val viewportRect = RectF()
    private val blockBoundsRect = RectF()
    private var blockIndexDirty = true
    private var layoutDirty = true
    private var linkRoutesDirty = true
    private var pathRouterStateDirty = true
    private var linkRoutesCalculating = false
    private var linkRouteVersion = 0
    private data class CachedLinkRoute(
        val points: List<LinkRouter.Point>,
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float
    )
    private var cachedLinkRoutes: Map<Pair<Int, Int>, CachedLinkRoute> = emptyMap()
    private var linkPreviewFromId: Int? = null
    private var linkPreviewToId: Int? = null
    private var linkPreviewGeometryVersion = -1
    private var linkPreviewRequestVersion = 0
    private var linkPreviewCalculating = false
    private var cachedLinkPreviewRoute: List<LinkRouter.Point>? = null
    private val linkPreviewPath = Path()

    private val gestureDetector: GestureDetector
    private val scaleDetector: ScaleGestureDetector

    private var offsetX = 0f
    private var offsetY = 0f
    private var pendingFocusBlock: BlockController? = null
    private data class Viewport(val centerX: Float, val centerY: Float, val scale: Float)
    private var pendingViewport: Viewport? = null
    private var viewportInitialized = false
    private val viewportPreferences by lazy {
        context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
    }

    private var draggingBlock: BlockView? = null
    private var draggingBlocks: List<BlockView> = emptyList()
    private var autoScrollPointerX = 0f
    private var autoScrollPointerY = 0f
    private var autoScrollLastFrameTime = 0L
    private var autoScrollRunning = false
    private var signalSliderBlock: BlockView? = null
    private var signalSliderDownX = 0f
    private var signalSliderDownY = 0f
    private var signalSliderMoved = false
    private var pendingLinkFrom: BlockView? = null
    private var pendingLinkDownX = 0f
    private var pendingLinkDownY = 0f
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var pathRouterButtonBlock: BlockView? = null
    private var pathRouterButtonIndex = -1
    private var pathRouterState = PathRouterGraph.State(emptySet(), emptySet())
    public var linkingFrom: BlockView? = null
    public var hoveredDestination: BlockView? = null

    private var linkX = 0f
    private var linkY = 0f

    private var lastX = 0f
    private var lastY = 0f
    private var lastPointerCount = 0

    private var movedDuringGesture = false
    private val activity: MainActivity
    init {

        setWillNotDraw(false)
        activity = context as MainActivity
        orientation = VERTICAL

        linkPreviewPaint.style = Paint.Style.STROKE
        linkPreviewPaint.strokeWidth = 5f
        linkPreviewPaint.strokeCap = Paint.Cap.ROUND

        gestureDetector = GestureDetector(
            context,
            object : GestureDetector.SimpleOnGestureListener() {

                override fun onDown(
                    event: MotionEvent
                ): Boolean {
                    return true
                }

                override fun onSingleTapUp(
                    event: MotionEvent
                ): Boolean {
                    if (movedDuringGesture ||
                        linkingFrom != null ||
                        pendingLinkFrom != null ||
                        signalSliderBlock != null
                    ) {
                        return true
                    }
                    if (toggleFoldAt(event.x, event.y)) {
                        invalidate()
                        return true
                    }

                    val link = findLink(
                        event.x,
                        event.y
                    )

                    if (link != null) {
                        model?.onElementClicked(link)

                        invalidate()
                        return true
                    }

                    val block = findBlock(
                        event.x,
                        event.y
                    )

                    if (block != null) {
                        bringBlockToFront(block)
                        model?.onElementClicked(block)

                        invalidate()
                        return true
                    }

                    model?.onUnselectAll()

                    invalidate()

                    return true
                }

                override fun onLongPress(
                    event: MotionEvent
                ) {
                    if (signalSliderBlock != null || pendingLinkFrom != null) return

                    val point = screenToWorld(event.x, event.y)
                    if (model?.blocks.orEmpty().asReversed().any { block ->
                            !isBlockHidden(block) && block.view?.containsInteractiveWidget(point.first, point.second) == true
                        }
                    ) return

                    val source = findSourcePort(event.x, event.y)
                    if (source != null) {
                        pendingLinkFrom = source
                        pendingLinkDownX = event.x
                        pendingLinkDownY = event.y
                        return
                    }

                    val link = findLink(
                        event.x,
                        event.y
                    )

                    if (link != null) {
                        model?.onElementLongPress(link)

                        invalidate()
                        return
                    }

                    val block = findBlock(
                        event.x,
                        event.y
                    )

                    if (block != null) {
                        bringBlockToFront(block)
                        model?.onElementLongPress(block)

                        invalidate()
                        return
                    }

                    model?.onUnselectAll()

                    invalidate()
                }
            }
        )

        scaleDetector = ScaleGestureDetector(
            context,
            object :
                ScaleGestureDetector.SimpleOnScaleGestureListener() {

                override fun onScale(
                    detector: ScaleGestureDetector
                ): Boolean {
                    val oldScale = scale

                    val newScale =
                        (scale * detector.scaleFactor)
                            .coerceIn(0.35f, 2.5f)

                    val focusX = detector.focusX
                    val focusY = detector.focusY

                    val worldX =
                        (focusX - offsetX) / oldScale

                    val worldY =
                        (focusY - offsetY) / oldScale

                    scale = newScale

                    offsetX =
                        focusX - worldX * newScale

                    offsetY =
                        focusY - worldY * newScale

                    viewportInitialized = true
                    invalidate()

                    return true
                }
            }
        )
    }
    
    public fun dp(
        value: Int
    ): Int {
        return (
            value *
                resources.displayMetrics.density
            ).toInt()
    }

    private fun bringBlockToFront(block: BlockView) {

        val blockModel = block.model ?: return
        val parent = blockModel.parent

        if (parent == null) {

            val index = model!!.blocks.indexOf(blockModel)

            if (index >= 0 && index != model!!.blocks.lastIndex) {
                model!!.blocks.removeAt(index)
                model!!.blocks.add(blockModel)
            }

        } else {

            (parent as? ContainerBlockController)?.let { container ->
                val index = container.children.indexOf(blockModel.id)
                if (index >= 0 && index != container.children.lastIndex) {
                    container.children.removeAt(index)
                    container.children.add(blockModel.id)
                }
            }

            parent.view?.let {
                bringBlockToFront(it)
            }
        }

        invalidate()
    }

    private fun updateContainerMembership(
        block: BlockView
    ) {
        val currentContainer = block.model!!.parent
        val target = findOverlappingContainer(block, currentContainer)

        if (target != null) {
            if (target.model is ControlsContainerBlockController && block.model !is ShadowBlockController) {
                return
            }
            val blockWorldPos = block.getWorldCoords()

            if (currentContainer != null) {
                model!!.onBlockExcluded(
                    currentContainer.view!!,
                    block
                )

                currentContainer.view!!.updateContainerBounds()
            }

            val targetWorldPos = target.getWorldCoords()

            block.x =
                blockWorldPos.x - targetWorldPos.x

            block.y =
                blockWorldPos.y - targetWorldPos.y

            model!!.onBlockIncluded(
                target,
                block
            )

            target.updateContainerBounds()

            return
        }

        if (
            currentContainer != null &&
            !isBlockOverContainer(
                block,
                currentContainer.view!!
            )
        ) {
            /*
            * block.x / block.y are currently relative to the
            * current container. Preserve the absolute position
            * before removing the parent.
            */
            val blockWorldPos =
                block.getWorldCoords()

            model?.onBlockExcluded(
                currentContainer.view!!,
                block
            )

            /*
            * The block is now a root block, so its local coordinates
            * are its world coordinates.
            */
            block.x =
                blockWorldPos.x

            block.y =
                blockWorldPos.y

            currentContainer.view!!.updateContainerBounds()
        }
    }

    private fun findOverlappingContainer(
        block: BlockView,
        currentContainer: BlockController? = block.model?.parent
    ): BlockView? {
        for (container in model?.blocks.orEmpty()) {
            if (container !is ContainerBlockController || container == currentContainer) continue
            val containerView = container.view ?: continue
            if (block === containerView ||
                isDescendant(block, containerView) ||
                isAncestor(containerView, block)
            ) {
                continue
            }

            containerView.updateContainerBounds()
            if (isBlockOverContainer(block, containerView)) return containerView
        }
        return null
    }

    private fun notifyInvalidControlsDropIfNeeded(blocks: List<BlockView>) {
        val invalidDrop = blocks.firstNotNullOfOrNull { block ->
            val target = findOverlappingContainer(block)
            if (target?.model is ControlsContainerBlockController &&
                block.model !is ShadowBlockController
            ) {
                target to block
            } else {
                null
            }
        } ?: return

        model?.onBlockIncluded(invalidDrop.first, invalidDrop.second)
    }

    private fun isBlockOverContainer(
        block: BlockView,
        container: BlockView
    ): Boolean {
        if ( block == container ) {
            return false
        }
        val blockWorldPos = block.getWorldCoords()
        val containerWorldPos = container.getWorldCoords()
        val centerX =
            blockWorldPos.x + block.width / 2f

        val centerY =
            blockWorldPos.y + block.height / 2f

        containerRect.set(
            containerWorldPos.x,
            containerWorldPos.y,
            containerWorldPos.x + container.width,
            containerWorldPos.y + container.height
        )

        val result = containerRect.contains(
            centerX,
            centerY
        )
        if ( result ) {
            logDebug("OVER CONTAINER block=${block.model!!.id} container=${container.model!!.id}")
        } else {
            logDebug("NOT OVER CONTAINER block=${block.model!!.id} (${centerX},${centerY}) container=${container.model!!.id} (${containerWorldPos.x},${containerWorldPos.y})")
        }
        return result
    }

    public fun logDebug(message: String) {
        model!!.logDebug(message)
    }

    private fun screenToWorld(
        screenX: Float,
        screenY: Float
    ): Pair<Float, Float> {
        return Pair(
            (screenX - offsetX) / scale,
            (screenY - offsetY) / scale
        )
    }

    private fun getThemeColor(
        attr: Int
    ): Int {
        val typedValue = TypedValue()

        context.theme.resolveAttribute(
            attr,
            typedValue,
            true
        )

        return typedValue.data
    }

    private fun isAncestor(
        ancestor: BlockView,
        block: BlockView
    ): Boolean {
        var current = block.model?.parent

        while (current != null) {
            if (current === ancestor.model) {
                return true
            }

            current = current.parent
        }

        return false
    }

    private fun isDescendant(
        block: BlockView,
        possibleDescendant: BlockView
    ): Boolean {
        var current = possibleDescendant.model?.parent

        while (current != null) {
            if (current === block.model) {
                return true
            }

            current = current.parent
        }

        return false
    }

    public fun refresh() {
        post {
            invalidate()
        }
    }

    private fun invalidateLinkRoutes() {
        linkRouteVersion++
        linkRoutesDirty = true
    }

    public fun refreshLayoutBounds() {
        blockIndexDirty = true
        layoutDirty = true
        invalidateLinkRoutes()
        pathRouterStateDirty = true
        postInvalidate()
    }

    internal fun refreshBlockLayout(block: BlockView) {
        block.updateBlockContentSize()
        var parent = block.model?.parent
        var rootContainer: ContainerBlockController? = null
        while (parent != null) {
            if (parent is ContainerBlockController) rootContainer = parent
            parent = parent.parent
        }
        rootContainer?.view?.updateContainerBounds()
        invalidateLinkRoutes()
        invalidate()
    }

    internal fun blockById(id: Int): BlockController? =
        if (blockIndexDirty) {
            model?.blocks?.firstOrNull { it.id == id }
        } else {
            blocksById[id] ?: model?.blocks?.firstOrNull { it.id == id }
        }

    internal fun intersectsViewport(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): Boolean =
        left < viewportRect.right &&
            right > viewportRect.left &&
            top < viewportRect.bottom &&
            bottom > viewportRect.top

    public fun addBlock(
        model: BlockController
    ): BlockView {
        val block = BlockView(
            0f,
            0f,
            model = model,
            context = context,
            parentView = this
        )

        val worldCenterX =
            (width / 2f - offsetX) / scale

        val worldCenterY =
            (height / 2f - offsetY) / scale

        val strength = 1f

        val position =
            findFreeBlockPosition(
                block,
                worldCenterX,
                worldCenterY,
                strength
            )

        val parent = model.parent?.view
        if (parent == null) {
            block.x = position.x
            block.y = position.y
        } else {
            val parentWorldPos = parent.getWorldCoords()

            block.x =
                position.x - parentWorldPos.x

            block.y =
                position.y - parentWorldPos.y
        }

        return block
    }

    private fun findFreeBlockPosition(
        block: BlockView,
        centerX: Float,
        centerY: Float,
        strength: Float
    ): Coordinates {
        val minimumDistance = 20f
        val step = max(
            20f,
            min(block.width, block.height) * 0.25f
        )

        val maxRadius =
            max(width, height).toFloat() / scale

        var best =
            Coordinates(
                centerX - block.width / 2f,
                centerY - block.height / 2f
            )

        var bestScore = Float.MAX_VALUE

        var radius = 0f

        while (radius <= maxRadius) {
            val circumference =
                max(
                    1f,
                    2f * Math.PI.toFloat() * radius
                )

            val count =
                max(
                    1,
                    (circumference / step).toInt()
                )

            for (i in 0 until count) {
                val angle =
                    2f *
                    Math.PI.toFloat() *
                    i.toFloat() /
                    count.toFloat()

                val x =
                    centerX +
                    kotlin.math.cos(angle) * radius -
                    block.width / 2f

                val y =
                    centerY +
                    kotlin.math.sin(angle) * radius -
                    block.height / 2f

                val overlap =
                    blockOverlapScore(
                        x,
                        y,
                        block.width,
                        block.height,
                        strength
                    )

                val distance =
                    sqrt(
                        (x + block.width / 2f - centerX) *
                        (x + block.width / 2f - centerX) +
                        (y + block.height / 2f - centerY) *
                        (y + block.height / 2f - centerY)
                    )

                val score =
                    overlap * 100000f +
                    distance

                if (score < bestScore) {
                    bestScore = score

                    best =
                        Coordinates(
                            x,
                            y
                        )
                }

                if (overlap == 0f) {
                    return Coordinates(
                        x,
                        y
                    )
                }
            }

            radius += step
        }

        return best
    }

    private fun blockOverlapScore(
        x: Float,
        y: Float,
        width: Float,
        height: Float,
        strength: Float
    ): Float {
        var score = 0f

        for (other in model!!.blocks) {
            val block = other.view!!
            val otherPos = block.getWorldCoords()

            val otherLeft =
                otherPos.x - autoPlacementMargin

            val otherTop =
                otherPos.y - autoPlacementMargin

            val otherRight =
                otherPos.x +
                block.width +
                autoPlacementMargin

            val otherBottom =
                otherPos.y +
                block.height +
                autoPlacementMargin

            val overlapX =
                max(
                    0f,
                    min(
                        x + width,
                        otherRight
                    ) -
                    max(
                        x,
                        otherLeft
                    )
                )

            val overlapY =
                max(
                    0f,
                    min(
                        y + height,
                        otherBottom
                    ) -
                    max(
                        y,
                        otherTop
                    )
                )

            val overlap =
                overlapX * overlapY

            val area =
                width * height

            if (area > 0f) {
                score +=
                    (overlap / area) * strength
            }
        }

        return score
    }

    public fun addLink(model: LinkController): LinkView {
        return LinkView(model = model, context = context, parentView = this)
    }

    private fun rebuildBlockIndex() {
        blocksById.clear()
        model?.blocks?.forEach { block ->
            blocksById[block.id] = block
        }
        blockIndexDirty = false
    }

    override fun onDraw(
        canvas: Canvas
    ) {
        super.onDraw(canvas)
        if (model == null) return
        if (blockIndexDirty) rebuildBlockIndex()

        viewportRect.set(
            -offsetX / scale,
            -offsetY / scale,
            (width - offsetX) / scale,
            (height - offsetY) / scale
        )

        if (layoutDirty) {
            updateAllLayoutBounds()
            layoutDirty = false
            linkRoutesDirty = true
        }
        if (pathRouterStateDirty) {
            pathRouterState = calculatePathRouterGraphState()
            pathRouterStateDirty = false
        }

        canvas.save()

        canvas.translate(
            offsetX,
            offsetY
        )

        canvas.scale(
            scale,
            scale
        )

        canvas.clipRect(viewportRect)

        drawLinks(canvas)
        drawBlocks(canvas)
        drawLinkPreview(canvas)

        canvas.restore()

        if (isExecutionAnimating() && hasInProgressBlock()) {
            postInvalidateDelayed(250L)
        }
    }

    internal fun isExecutionAnimating(): Boolean =
        model?.let { it.isRunning() || it.logReplay.isPlaying() } == true

    private fun hasInProgressBlock(): Boolean {
        return model!!.blocks.any {
            blockExecutionState(it) ==
                BlockController.State.IN_PROGRESS
        }
    }

    internal fun blockExecutionState(block: BlockController): BlockController.State =
        model?.logReplay?.blockState(block.id) ?: block.state

    private fun updateAllContainerBounds() {
        for (block in model!!.blocks) {
            if (block is ContainerBlockController && block.parent !is ContainerBlockController) {
                block.view?.updateContainerBounds()
            }
        }
    }

    private fun updateAllLayoutBounds() {
        val blocks = model?.blocks.orEmpty()
        blocks.forEach { block ->
            if (block !is ContainerBlockController) {
                block.view?.updateBlockContentSize()
            }
        }
        updateAllContainerBounds()
    }

    private fun drawBlocks(
        canvas: Canvas
    ) {
        drawnBlockIds.clear()

        for (block in model!!.blocks) {
            if (block.parent != null) {
                continue
            }

            val blockView = block.view!!
            val pos = blockView.getWorldCoords()
            blockBoundsRect.set(
                pos.x,
                pos.y,
                pos.x + blockView.width,
                pos.y + blockView.height
            )

            if (!blockBoundsRect.intersects(
                    viewportRect.left,
                    viewportRect.top,
                    viewportRect.right,
                    viewportRect.bottom
                )
            ) {
                markDescendantsDrawn(block, drawnBlockIds)
                continue
            }

            blockView.draw(canvas, drawnBlockIds)
        }

        for (block in model!!.blocks) {
            if (!drawnBlockIds.contains(block.id)) {
                if (isBlockHidden(block)) {
                    drawnBlockIds.add(block.id)
                    continue
                }
                val blockView = block.view!!
                val pos = blockView.getWorldCoords()

                if (
                    pos.x + blockView.width >= viewportRect.left &&
                    pos.x <= viewportRect.right &&
                    pos.y + blockView.height >= viewportRect.top &&
                    pos.y <= viewportRect.bottom
                ) {
                    blockView.draw(canvas, drawnBlockIds)
                } else {
                    markDescendantsDrawn(block, drawnBlockIds)
                }
            }
        }
    }

    private fun drawLinks(
        canvas: Canvas
    ) {
        val routes = getLinkRoutes()
        for (link in model!!.links) {
            val route = routes[Pair(link.from, link.to)] ?: continue
            if (route.points.size < 2) continue
            if (!intersectsViewport(
                    route.left - 40f,
                    route.top - 40f,
                    route.right + 40f,
                    route.bottom + 40f
                )
            ) {
                continue
            }

            val alpha = if (pathRouterState.isLinkInactive(link.from, link.to)) 76 else 255
            link.view?.draw(canvas, route.points, alpha)
        }
    }

    fun isBlockInactive(block: BlockController): Boolean {
        if (pathRouterStateDirty) {
            pathRouterState = calculatePathRouterGraphState()
            pathRouterStateDirty = false
        }
        if (block is ShadowBlockController) {
            if (block.parent is ControlsContainerBlockController) return false
            val target = model?.blocks?.find {
                it.id == block.shadowTargetId && it !is ShadowBlockController
            } ?: return true
            return pathRouterState.isBlockInactive(target.id)
        }
        return pathRouterState.isBlockInactive(block.id)
    }

    private fun calculatePathRouterGraphState(): PathRouterGraph.State {
        val currentModel = model ?: return PathRouterGraph.State(emptySet(), emptySet())
        val blocksById = currentModel.blocks.associateBy { it.id }
        val nodes = currentModel.blocks.map { block ->
            PathRouterGraph.Node(
                id = block.id,
                parentId = block.parent?.id,
                isStart = block is StartBlockController,
                isContainer = block is ContainerBlockController,
                isShadow = block is ShadowBlockController,
                isControls = block is ControlsContainerBlockController
            )
        }
        val edges = currentModel.links.map { link ->
            val from = blocksById[link.from]
            val disabled = when (from) {
                is PathRouterBlockController ->
                    link.to in from.disabledPathTargets
                is VehicleCommandsReceiveBlockController ->
                    from.commands.size > 1 && from.commands.none { it.targetId == link.to && it.enabled }
                else -> false
            }
            PathRouterGraph.Edge(
                from = link.from,
                to = link.to,
                disabled = disabled
            )
        }
        return PathRouterGraph.evaluate(nodes, edges)
    }

    private fun getLinkRouterNodes(): List<LinkRouter.Node> {
        return model?.blocks.orEmpty().mapNotNull { block ->
            if (isBlockHidden(block)) return@mapNotNull null
            val blockView = block.view ?: return@mapNotNull null
            val position = blockView.getWorldCoords()
            LinkRouter.Node(
                block.id,
                position.x,
                position.y,
                blockView.width,
                blockView.height,
                true,
                block.parent?.id,
                block is ContainerBlockController
            )
        }
    }

    private fun getLinkRoutes(): Map<Pair<Int, Int>, CachedLinkRoute> {
        if (linkRoutesDirty && !linkRoutesCalculating) {
            val nodes = getLinkRouterNodes()
            val visibleIds = nodes.map { it.id }.toSet()
            val edges = model?.links.orEmpty()
                .filter { it.from in visibleIds && it.to in visibleIds }
                .map { LinkRouter.Edge(it.from, it.to) }
            val requestVersion = linkRouteVersion
            linkRoutesCalculating = true
            LinkRouteExecutor.executor.execute {
                val routes = try {
                    LinkRouter.route(nodes, edges).mapValues { (_, points) ->
                        var left = Float.POSITIVE_INFINITY
                        var top = Float.POSITIVE_INFINITY
                        var right = Float.NEGATIVE_INFINITY
                        var bottom = Float.NEGATIVE_INFINITY
                        for (point in points) {
                            left = min(left, point.x)
                            top = min(top, point.y)
                            right = max(right, point.x)
                            bottom = max(bottom, point.y)
                        }
                        CachedLinkRoute(points, left, top, right, bottom)
                    }
                } catch (error: Exception) {
                    Log.e("sim.serial.ScriptView", "Failed to route script links", error)
                    emptyMap()
                }
                LinkRouteExecutor.mainHandler.post {
                    if (requestVersion == linkRouteVersion) {
                        cachedLinkRoutes = routes
                        linkRoutesDirty = false
                    }
                    linkRoutesCalculating = false
                    postInvalidate()
                }
            }
        }
        return cachedLinkRoutes
    }

    private fun drawLinkPreview(
        canvas: Canvas
    ) {
        val from = linkingFrom
        if (from == null) {
            clearLinkPreviewRequest()
            return
        }
        val fromModel = from.model ?: return
        val fromPosition = from.getWorldCoords()
        val start = LinkRouter.Point(
            fromPosition.x + from.width / 2f,
            fromPosition.y + from.height
        )
        val target = hoveredDestination
        val targetModel = target?.model
        val end = if (target != null) {
            val position = target.getWorldCoords()
            LinkRouter.Point(position.x + target.width / 2f, position.y)
        } else {
            LinkRouter.Point(linkX, linkY)
        }

        val points = if (targetModel != null) {
            val geometryVersion = linkRouteVersion
            if (linkPreviewFromId != fromModel.id ||
                linkPreviewToId != targetModel.id ||
                linkPreviewGeometryVersion != geometryVersion
            ) {
                linkPreviewFromId = fromModel.id
                linkPreviewToId = targetModel.id
                linkPreviewGeometryVersion = geometryVersion
                linkPreviewRequestVersion++
                cachedLinkPreviewRoute = null
            }
            if (cachedLinkPreviewRoute == null && !linkPreviewCalculating) {
                scheduleLinkPreviewRoute(
                    fromModel.id,
                    targetModel.id,
                    geometryVersion,
                    start,
                    end
                )
            }
            cachedLinkPreviewRoute
        } else {
            clearLinkPreviewRequest()
            null
        }

        linkPreviewPath.rewind()
        if (points != null && points.size >= 2) {
            linkPreviewPath.moveTo(points[0].x, points[0].y)
            for (index in 1 until points.size) {
                linkPreviewPath.lineTo(points[index].x, points[index].y)
            }
        } else {
            drawDirectLinkPreview(start, end)
        }
        linkPreviewPaint.color = getThemeColor(androidx.appcompat.R.attr.colorAccent)
        canvas.drawPath(linkPreviewPath, linkPreviewPaint)
    }

    private fun clearLinkPreviewRequest() {
        if (linkPreviewFromId != null || linkPreviewToId != null) {
            linkPreviewRequestVersion++
        }
        linkPreviewFromId = null
        linkPreviewToId = null
        linkPreviewGeometryVersion = -1
        cachedLinkPreviewRoute = null
    }

    private fun drawDirectLinkPreview(
        start: LinkRouter.Point,
        end: LinkRouter.Point
    ) {
        val startStubY = start.y + 18f
        val endStubY = end.y - 18f
        linkPreviewPath.moveTo(start.x, start.y)
        linkPreviewPath.lineTo(start.x, startStubY)
        if (startStubY <= endStubY) {
            linkPreviewPath.lineTo(start.x, endStubY)
            linkPreviewPath.lineTo(end.x, endStubY)
        } else {
            linkPreviewPath.lineTo(end.x, startStubY)
            linkPreviewPath.lineTo(end.x, endStubY)
        }
        linkPreviewPath.lineTo(end.x, end.y)
    }

    private fun scheduleLinkPreviewRoute(
        fromId: Int,
        toId: Int,
        geometryVersion: Int,
        start: LinkRouter.Point,
        end: LinkRouter.Point
    ) {
        if (linkPreviewCalculating) return
        val requestVersion = linkPreviewRequestVersion
        val nodes = getLinkRouterNodes()
        linkPreviewCalculating = true
        LinkRouteExecutor.executor.execute {
            val points = try {
                val edge = LinkRouter.Edge(fromId, toId)
                val route = LinkRouter.route(nodes, listOf(edge))[Pair(fromId, toId)]
                if (route != null) {
                    route
                } else {
                    val source = nodes.firstOrNull { it.id == fromId }
                    if (source != null) {
                        LinkRouter.preview(
                            start,
                            end,
                            nodes,
                            LinkRouter.ancestorContainerIds(source, nodes)
                        )
                    } else {
                        emptyList()
                    }
                }
            } catch (error: Exception) {
                Log.e("sim.serial.ScriptView", "Failed to preview script links", error)
                emptyList()
            }
            LinkRouteExecutor.mainHandler.post {
                if (requestVersion == linkPreviewRequestVersion &&
                    fromId == linkPreviewFromId &&
                    toId == linkPreviewToId &&
                    geometryVersion == linkPreviewGeometryVersion
                ) {
                    cachedLinkPreviewRoute = points
                }
                linkPreviewCalculating = false
                postInvalidate()
            }
        }
    }

    private fun findBlock(
        screenX: Float,
        screenY: Float
    ): BlockView? {
        val point = screenToWorld(screenX, screenY)
        val x = point.first
        val y = point.second

        val candidates = mutableListOf<BlockView>()

        for (block in model!!.blocks) {
            if (isBlockHidden(block)) {
                continue
            }
            val blockView = block.view!!

            val blockWorldPos = blockView.getWorldCoords()

            if (
                x >= blockWorldPos.x &&
                x <= blockWorldPos.x + blockView.width &&
                y >= blockWorldPos.y &&
                y <= blockWorldPos.y + blockView.height
            ) {
                candidates.add(blockView)
            }
        }

        if (candidates.isEmpty()) {
            return null
        }

        var candidate =
            candidates.firstOrNull {
                it.model!!.parent == null
            } ?: candidates.first()

        var higherPriority = candidates.firstOrNull {
                it.model!!.parent == null && it.model !is ContainerBlockController
            }

        while (true) {
            val child =
                candidates.firstOrNull {
                    it.model!!.parent?.id == candidate.model!!.id
                } ?: break

            candidate = child
        }

        if ( higherPriority == null ) {
            return candidate
        } else {
            return higherPriority
        }
    }

    private fun findSourcePort(
        screenX: Float,
        screenY: Float
    ): BlockView? {
        val point = screenToWorld(screenX, screenY)

        val x = point.first
        val y = point.second

        var closest: BlockView? = null
        var closestDistance = Float.MAX_VALUE

        for (block in model!!.blocks) {
            if (isBlockHidden(block) || block is ShadowBlockController) continue
            if (block is ControlsContainerBlockController) continue
            val blockView = block.view!!
            val blockWorldPos = blockView.getWorldCoords()

            val portX = blockWorldPos.x + blockView.width / 2f
            val portY = blockWorldPos.y + blockView.height

            val portDistance = distance(
                x,
                y,
                portX,
                portY
            )

            if (
                portDistance <= portHitRadius &&
                portDistance < closestDistance
            ) {
                closest = blockView
                closestDistance = portDistance
            }
        }

        return closest
    }

    private fun findDestinationPort(
        screenX: Float,
        screenY: Float
    ): BlockView? {
        val point = screenToWorld(screenX, screenY)

        val x = point.first
        val y = point.second

        var closest: BlockView? = null
        var closestDistance = Float.MAX_VALUE

        for (block in model!!.blocks) {
            if (isBlockHidden(block) ||
                block is ShadowBlockController ||
                block is ControlsContainerBlockController ||
                !block.hasIncomingPort()
            ) continue
            val blockView = block.view!!
            val blockWorldPos = blockView.getWorldCoords()

            val portX = blockWorldPos.x + blockView.width / 2f
            val portY = blockWorldPos.y

            val portDistance = distance(
                x,
                y,
                portX,
                portY
            )

            if (
                portDistance <= portHitRadius &&
                portDistance < closestDistance
            ) {
                closest = blockView
                closestDistance = portDistance
            }
        }

        return closest
    }

    private fun findLink(
        screenX: Float,
        screenY: Float
    ): LinkView? {
        val point = screenToWorld(screenX, screenY)
        val x = point.first
        val y = point.second
        val routes = getLinkRoutes()
        if (linkRoutesDirty || linkRoutesCalculating) return null
        val sensitivity = linkSelectionSensitivity / 2f
        var closest: LinkView? = null
        var closestDistance = Float.MAX_VALUE

        for (link in model!!.links) {
            val route = routes[Pair(link.from, link.to)] ?: continue
            if (x < route.left - sensitivity || x > route.right + sensitivity ||
                y < route.top - sensitivity || y > route.bottom + sensitivity
            ) {
                continue
            }
            val distance = link.view?.distanceToRoute(x, y, route.points) ?: continue
            if (distance <= sensitivity && distance < closestDistance) {
                closest = link.view
                closestDistance = distance
            }
        }

        return closest
    }

    private fun distanceToSegment(
        px: Float,
        py: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float
    ): Float {
        val dx = x2 - x1
        val dy = y2 - y1

        if (dx == 0f &&
            dy == 0f
        ) {
            return distance(
                px,
                py,
                x1,
                y1
            )
        }

        val t = (
            (px - x1) * dx +
            (py - y1) * dy
        ) / (
            dx * dx +
            dy * dy
        )

        val clamped =
            t.coerceIn(
                0f,
                1f
            )

        val closestX =
            x1 + clamped * dx

        val closestY =
            y1 + clamped * dy

        return distance(
            px,
            py,
            closestX,
            closestY
        )
    }

    private fun distance(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float
    ): Float {
        val dx = x1 - x2
        val dy = y1 - y2

        return sqrt(
            dx * dx +
            dy * dy
        )
    }

    private fun moveBlocks(
        blocks: List<BlockView>,
        dx: Float,
        dy: Float
    ) {
        val worldDx = dx / scale
        val worldDy = dy / scale

        blocks.forEach { block ->
            block.x += worldDx
            block.y += worldDy
        }
        blocks.forEach(::updateContainerMembership)
        invalidateLinkRoutes()

        invalidate()
    }

    private fun getDraggedBlocks(block: BlockView): List<BlockView> {
        val controller = model ?: return listOf(block)
        if (!controller.isBlockSelected(block.model)) return listOf(block)

        val selected = controller.selectedBlocks.mapNotNull { id ->
            controller.blocks.find { it.id == id }?.view
        }.filterNot { isBlockHidden(it.model!!) }
        if (selected.isEmpty()) return listOf(block)

        return selected.filter { candidate ->
            selected.none { possibleAncestor ->
                possibleAncestor !== candidate &&
                    isAncestor(possibleAncestor, candidate)
            }
        }.ifEmpty { listOf(block) }
    }

    private fun autoScrollAxisDelta(position: Float, size: Int, elapsedSeconds: Float): Float {
        val sensitivity = min(autoScrollSensitivityPx, size / 2f)
        if (sensitivity <= 0f) return 0f
        val direction = when {
            position < sensitivity -> -((sensitivity - position) / sensitivity).coerceIn(0f, 1f)
            position > size - sensitivity ->
                ((position - (size - sensitivity)) / sensitivity).coerceIn(0f, 1f)
            else -> 0f
        }
        return -direction * autoScrollMaxSpeedPxPerSecond * elapsedSeconds
    }

    private fun isNearAutoScrollEdge(x: Float, y: Float): Boolean {
        val horizontalSensitivity = min(autoScrollSensitivityPx, width / 2f)
        val verticalSensitivity = min(autoScrollSensitivityPx, height / 2f)
        return x < horizontalSensitivity ||
            x > width - horizontalSensitivity ||
            y < verticalSensitivity ||
            y > height - verticalSensitivity
    }

    private fun updateLinkPointer(x: Float, y: Float) {
        val point = screenToWorld(x, y)
        linkX = point.first
        linkY = point.second
        hoveredDestination = findDestinationPort(x, y)
    }

    private fun updateAutoScrollPointer(x: Float, y: Float) {
        autoScrollPointerX = x
        autoScrollPointerY = y
        if ((linkingFrom == null && draggingBlocks.isEmpty()) ||
            !isNearAutoScrollEdge(x, y)
        ) {
            stopAutoScroll()
            return
        }
        if (!autoScrollRunning) {
            autoScrollRunning = true
            autoScrollLastFrameTime = SystemClock.uptimeMillis()
            postOnAnimation(autoScrollRunnable)
        }
    }

    private fun stopAutoScroll() {
        autoScrollRunning = false
        removeCallbacks(autoScrollRunnable)
    }

    private val autoScrollRunnable = object : Runnable {
        override fun run() {
            if (!autoScrollRunning) return
            val now = SystemClock.uptimeMillis()
            val elapsedSeconds = ((now - autoScrollLastFrameTime).coerceIn(0L, 50L)) / 1000f
            autoScrollLastFrameTime = now
            if (!isNearAutoScrollEdge(autoScrollPointerX, autoScrollPointerY)) {
                stopAutoScroll()
                return
            }

            val dx = autoScrollAxisDelta(autoScrollPointerX, width, elapsedSeconds)
            val dy = autoScrollAxisDelta(autoScrollPointerY, height, elapsedSeconds)
            if (dx != 0f || dy != 0f) {
                offsetX += dx
                offsetY += dy
                viewportInitialized = true
                if (draggingBlocks.isNotEmpty()) {
                    moveBlocks(draggingBlocks, -dx, -dy)
                }
                if (linkingFrom != null) {
                    updateLinkPointer(autoScrollPointerX, autoScrollPointerY)
                }
                invalidate()
            }
            postOnAnimation(this)
        }
    }

    override fun onTouchEvent(
        event: MotionEvent
    ): Boolean {
        scaleDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            persistViewport()
        }

        val pointerCount = event.pointerCount

        if (pointerCount != lastPointerCount) {
            lastPointerCount = pointerCount

            lastX = event.x
            lastY = event.y

            if (pointerCount > 1) {
                stopAutoScroll()
                draggingBlock = null
                draggingBlocks = emptyList()
                signalSliderBlock = null
                signalSliderMoved = false
                pendingLinkFrom = null
                pathRouterButtonBlock = null
                pathRouterButtonIndex = -1
                movedDuringGesture = true
                return true
            }

            if (event.actionMasked != MotionEvent.ACTION_DOWN) {
                return true
            }
        }

        if (linkingFrom != null) {
            when (event.actionMasked) {

                MotionEvent.ACTION_MOVE -> {
                    if ( !scaleDetector.isInProgress ) {
                        updateAutoScrollPointer(event.x, event.y)
                        updateLinkPointer(event.x, event.y)
                        invalidate()
                        return true
                    }
                }

                MotionEvent.ACTION_UP -> {
                    stopAutoScroll()
                    val target =
                        findDestinationPort(
                            event.x,
                            event.y
                        )

                    val source =
                        linkingFrom

                    linkingFrom = null
                    hoveredDestination = null
                    if (source != null && target != null) {
                        model?.onLinkToBlock(
                            source,
                            target
                        )
                    }

                    invalidate()

                    return true
                }

                MotionEvent.ACTION_CANCEL -> {
                    stopAutoScroll()
                    linkingFrom = null
                    pendingLinkFrom = null
                    hoveredDestination = null
                    invalidate()
                    return true
                }
            }

            return true
        }

        if (signalSliderBlock != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (abs(event.x - signalSliderDownX) > touchSlop ||
                        abs(event.y - signalSliderDownY) > touchSlop
                    ) {
                        signalSliderMoved = true
                        movedDuringGesture = true
                    }
                    if (signalSliderMoved) {
                        val point = screenToWorld(event.x, event.y)
                        signalSliderBlock?.setSignalValueFromWorldX(point.first)
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> {
                    val block = signalSliderBlock
                    if (event.actionMasked == MotionEvent.ACTION_UP) {
                        if (block?.hasBinarySignalSlider() == true && !signalSliderMoved) {
                            block.toggleBinarySignalValue()
                        } else {
                            val point = screenToWorld(event.x, event.y)
                            block?.setSignalValueFromWorldX(point.first)
                        }
                        block?.model?.onDataChanged()
                    }
                    signalSliderBlock = null
                    signalSliderMoved = false
                    invalidate()
                    return true
                }
            }
        }

        if (pathRouterButtonBlock != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> return true
                MotionEvent.ACTION_UP -> {
                    val point = screenToWorld(event.x, event.y)
                    val block = pathRouterButtonBlock
                    if (block?.findPathRouterButtonIndex(point.first, point.second) == pathRouterButtonIndex) {
                        block.togglePathRouterButton(pathRouterButtonIndex)
                    }
                    pathRouterButtonBlock = null
                    pathRouterButtonIndex = -1
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    pathRouterButtonBlock = null
                    pathRouterButtonIndex = -1
                    invalidate()
                    return true
                }
            }
            return true
        }

        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val point = screenToWorld(event.x, event.y)
            val button = model?.blocks
                ?.asReversed()
                ?.firstNotNullOfOrNull { block ->
                    if (isBlockHidden(block)) null else block.view?.findPathRouterButtonIndex(point.first, point.second)
                        ?.let { index -> Pair(block.view!!, index) }
                }
            if (button != null) {
                pathRouterButtonBlock = button.first
                pathRouterButtonIndex = button.second
                draggingBlock = null
                movedDuringGesture = true
                return true
            }

            val widgetBlock = model?.blocks?.asReversed()?.firstOrNull { block ->
                !isBlockHidden(block) && block.view?.containsSignalSlider(point.first, point.second) == true
            }?.view
            if (widgetBlock != null) {
                signalSliderBlock = widgetBlock
                signalSliderDownX = event.x
                signalSliderDownY = event.y
                signalSliderMoved = false
                movedDuringGesture = false
                if (!widgetBlock.hasBinarySignalSlider()) widgetBlock.setSignalValueFromWorldX(point.first)
                draggingBlock = null
                draggingBlocks = emptyList()
                invalidate()
                return true
            }
        }

        gestureDetector.onTouchEvent(event)
        if (pendingLinkFrom != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = event.x - pendingLinkDownX
                    val deltaY = event.y - pendingLinkDownY
                    if (sqrt(deltaX * deltaX + deltaY * deltaY) > touchSlop) {
                        linkingFrom = pendingLinkFrom
                        pendingLinkFrom = null
                        draggingBlock = null
                        draggingBlocks = emptyList()
                        updateAutoScrollPointer(event.x, event.y)
                        model?.onUnselectAll()
                        updateLinkPointer(event.x, event.y)
                        invalidate()
                        return true
                    }
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> pendingLinkFrom = null
            }
        }
        if (linkingFrom != null) return true

        when (event.actionMasked) {

            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                movedDuringGesture = false

                val block =
                    findBlock(
                        event.x,
                        event.y
                    )

                if ( block != null ) {
                    bringBlockToFront(block)
                }

                logDebug(
                    "DOWN x=${event.x} y=${event.y} block=${block?.model?.id} type=${block?.model?.type}"
                )

                draggingBlock = block
                draggingBlocks = block?.let { listOf(it) } ?: emptyList()

                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) {
                    return true
                }
                val dx =
                    event.x - lastX

                val dy =
                    event.y - lastY

                logDebug(
                    "MOVE dx=$dx dy=$dy " +
                        "block=${draggingBlock?.model?.id} " +
                        "scaleInProgress=${scaleDetector.isInProgress}"
                )


                if (abs(dx) > 3f ||
                    abs(dy) > 3f
                ) {
                    movedDuringGesture = true
                }

                if (!scaleDetector.isInProgress) {
                    val block =
                        draggingBlock


                    if (block != null) {
                        if (model?.isBlockSelected(block.model) == true) {
                            draggingBlocks = getDraggedBlocks(block)
                        }
                        updateAutoScrollPointer(event.x, event.y)
                        moveBlocks(
                            draggingBlocks.ifEmpty { listOf(block) },
                            dx,
                            dy
                        )
                    } else {
                        offsetX += dx
                        offsetY += dy
                        viewportInitialized = true
                        invalidate()
                    }

                    lastX = event.x
                    lastY = event.y
                }

                return true
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                stopAutoScroll()
                if (event.actionMasked == MotionEvent.ACTION_UP &&
                    draggingBlock != null && movedDuringGesture
                ) {
                    notifyInvalidControlsDropIfNeeded(
                        draggingBlocks.ifEmpty { listOfNotNull(draggingBlock) }
                    )
                    model?.onDataChanged()
                }
                draggingBlock = null
                draggingBlocks = emptyList()

                return true
            }
        }

        return true
    }

    internal fun markDescendantsDrawn(
        block: BlockController,
        drawn: MutableSet<Int>
    ) {
        if (!drawn.add(block.id)) {
            return
        }

        val container = block as? ContainerBlockController ?: return
        for (childId in container.children) {
            val child = blocksById[childId] ?: continue
            markDescendantsDrawn(child, drawn)
        }
    }

    private fun isBlockHidden(
        block: BlockController
    ): Boolean {
        var parent = block.parent

        while (parent != null) {
            if (
                parent is ContainerBlockController &&
                parent.view?.isFolded == true
            ) {
                return true
            }

            parent = parent.parent
        }

        return false
    }

    private fun toggleFoldAt(
        screenX: Float,
        screenY: Float
    ): Boolean {
        val (x, y) = screenToWorld(screenX, screenY)

        for (block in model!!.blocks.asReversed()) {
            if (
                block !is ContainerBlockController ||
                isBlockHidden(block)
            ) {
                continue
            }

            val blockView = block.view!!

            if (blockView.containsFoldToggle(x, y)) {
                blockView.toggleFold()
                return true
            }
        }

        return false
    }

    fun focusBlock(block: BlockController?) {
        pendingViewport = null
        if (block == null) {
            resetView()
            return
        }

        var parent = block.parent
        while (parent != null) {
            if (parent is ContainerBlockController && parent.view?.isFolded == true) {
                parent.view?.toggleFold()
            }
            parent = parent.parent
        }

        pendingFocusBlock = block
        if (width > 0 && height > 0) {
            post { applyPendingFocus() }
        }
    }

    private fun applyPendingFocus() {
        val block = pendingFocusBlock ?: return
        if (width <= 0 || height <= 0) return

        val blockView = block.view ?: return
        if (blockIndexDirty) rebuildBlockIndex()
        if (layoutDirty) {
            updateAllLayoutBounds()
            layoutDirty = false
            linkRoutesDirty = true
        }

        val position = blockView.getWorldCoords()
        scale = 1f
        offsetX = width / 2f - (position.x + blockView.width / 2f)
        offsetY = height / 2f - (position.y + blockView.height / 2f)
        pendingFocusBlock = null
        viewportInitialized = true
        persistViewport()

        invalidate()
    }

    /** Save the world-space center so a different screen size can restore the same area. */
    fun persistViewport() {
        if (!viewportInitialized || width <= 0 || height <= 0 || pendingFocusBlock != null || pendingViewport != null) return
        viewportPreferences.edit()
            .putFloat("serial_viewport_center_x", (width / 2f - offsetX) / scale)
            .putFloat("serial_viewport_center_y", (height / 2f - offsetY) / scale)
            .putFloat("serial_viewport_scale", scale)
            .apply()
    }

    fun restoreViewport(): Boolean {
        val x = viewportPreferences.getFloat("serial_viewport_center_x", Float.NaN)
        val y = viewportPreferences.getFloat("serial_viewport_center_y", Float.NaN)
        val zoom = viewportPreferences.getFloat("serial_viewport_scale", Float.NaN)
        if (!x.isFinite() || !y.isFinite() || !zoom.isFinite() || zoom !in 0.35f..2.5f) return false
        pendingFocusBlock = null
        pendingViewport = Viewport(x, y, zoom)
        if (width > 0 && height > 0) post { applyPendingViewport() }
        return true
    }

    fun prepareForScriptLoad() {
        pendingViewport = null
        pendingFocusBlock = null
        viewportInitialized = false
        viewportPreferences.edit()
            .remove("serial_viewport_center_x")
            .remove("serial_viewport_center_y")
            .remove("serial_viewport_scale")
            .apply()
    }

    private fun applyPendingViewport() {
        val viewport = pendingViewport ?: return
        if (width <= 0 || height <= 0) return
        scale = viewport.scale
        offsetX = width / 2f - viewport.centerX * scale
        offsetY = height / 2f - viewport.centerY * scale
        pendingViewport = null
        viewportInitialized = true
        invalidate()
    }

    override fun onSizeChanged(
        width: Int,
        height: Int,
        oldWidth: Int,
        oldHeight: Int
    ) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width > 0 && height > 0) {
            if (pendingViewport != null) {
                post { applyPendingViewport() }
            } else if (pendingFocusBlock != null) {
                post { applyPendingFocus() }
            } else if (viewportInitialized && oldWidth > 0 && oldHeight > 0) {
                offsetX += (width - oldWidth) / 2f
                offsetY += (height - oldHeight) / 2f
            }
        }
    }

    override fun onDetachedFromWindow() {
        stopAutoScroll()
        persistViewport()
        super.onDetachedFromWindow()
    }

    fun resetView() {
        stopAutoScroll()
        pendingFocusBlock = null
        pendingViewport = null
        scale = 1f
        offsetX = 0f
        offsetY = 0f
        viewportInitialized = true
        persistViewport()

        invalidate()
    }
}
