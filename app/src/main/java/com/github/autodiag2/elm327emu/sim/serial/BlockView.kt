package com.github.autodiag2.elm327emu.sim.serial

import com.github.autodiag2.elm327emu.R
import com.github.autodiag2.elm327emu.sim.serial.CustomView.Coordinates
import com.github.autodiag2.elm327emu.sim.serial.block.misc.EcuContainerBlockController

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.InputType
import android.text.TextPaint
import android.text.TextUtils
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner

import kotlin.math.max

import android.util.Log
import androidx.core.view.setPadding

open class BlockView(
    /**
     * Relative to container
     */
    var x: Float,

    /**
     * Relative to container
     */
    var y: Float,

    context: Context,
    var width: Float = 260f,
    var height: Float = 100f,
    model: BlockController? = null,
    public var parentView: CustomView
) : ElementView<BlockController>(model = model, context = context) {

    companion object {
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val containerTitleHeight = 40f
        private val blockStandardContentPadding: Float = 40f
        public val blockBorderWidthSelected: Float = 10f
        public val blockBorderWidth: Float = 3f
        private val portRadius = 20f
        private val rect = RectF()
        private val portPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val executionIndicatorRadius = 7f
        private val executionIndicatorPadding = 10f
        private val executionIndicatorFlashPeriod = 500L
        private val executionIndicatorFlashOnTime = 250L
        private val summaryMaxLines = 10
        private val foldIndicatorSize = 10f
        private const val PATH_ROUTER_BUTTON_SCALE = 1.5f
        private const val PATH_ROUTER_BUTTON_GAP = 18f
        private const val PATH_ROUTER_TITLE_BUTTON_GAP = 24f
        private const val SIGNAL_SLIDER_SCALE = 1.5f

        init {
            paint.style = Paint.Style.FILL
            portPaint.style = Paint.Style.FILL
        }
    }

    init {
        textPaint.textSize = getTextSize()
    }

    private fun getExecutionColor(
        block: BlockController
    ): Int? {
        return when (block.state) {
            BlockController.State.IDLE ->
                null

            BlockController.State.IN_PROGRESS ->
                getThemeColor(
                    R.attr.colorAccentInProgress
                )

            BlockController.State.SUCCESS ->
                getThemeColor(
                    R.attr.colorAccentSuccess
                )

            BlockController.State.FAILED ->
                getThemeColor(
                    R.attr.colorAccentFailed
                )
        }
    }

    // ----- Temp region -----

    private fun getTextSize(): Float {
        return android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP,
            16f,
            parentView.resources.displayMetrics
        )
    }

    public fun logDebug(message: String) {
        parentView.logDebug(message)
    }

    private fun containerResolveChilds(): List<BlockController> {
        val container = model as? ContainerBlockController ?: return emptyList()
        return container.children.mapNotNull { childId ->
            containerResolveChild(childId)
        }
    }

    private fun containerResolveChild(childId: Int): BlockController? {
        return parentView.model!!.blocks.find {
            it.id == childId
        }
    }

    private fun portIsDestination(): Boolean {
        return parentView.hoveredDestination?.model?.id == model!!.id
    }

    private fun portIsSource(): Boolean {
        return parentView.linkingFrom?.model?.id == model!!.id
    }

    // ----- End Temp region -----

    public fun updateContainerBounds() {
        val children = containerResolveChilds()

        /*
         * Update nested containers first.
         */
        for (childBlock in children) {
            if (
                childBlock is ContainerBlockController
            ) {
                childBlock.view!!.updateContainerBounds()
            }
        }

        /*
         * ------------------------------------------------------------
         * Minimum size required by the container title.
         * ------------------------------------------------------------
         */

        val titleWidth =
            getTextWidth(
                getDisplayTitle()
            )

        val titleHeight =
            textPaint.fontMetrics.bottom -
            textPaint.fontMetrics.top

        val titleRequiredWidth =
            titleWidth +
            blockStandardContentPadding * 2f

        val titleRequiredHeight =
            titleHeight +
            blockStandardContentPadding * 2f

        /*
         * A folded container only needs enough room for its title
         * and fold indicator. Its children retain their positions.
         */
        if (isFolded) {
            width = max(
                260f,
                titleRequiredWidth + 48f
            )

            height = max(
                140f,
                titleRequiredHeight + containerTitleHeight
            )

            return
        }

        /*
         * ------------------------------------------------------------
         * Size required by children.
         * ------------------------------------------------------------
         */

        var childrenRequiredWidth = 0f
        var childrenRequiredHeight = 0f

        for (childBlock in children) {
            val child = childBlock.view!!

            childrenRequiredWidth =
                max(
                    childrenRequiredWidth,
                    child.x + child.width
                )

            childrenRequiredHeight =
                max(
                    childrenRequiredHeight,
                    child.y + child.height
                )
        }

        /*
         * Children are positioned in the container's local
         * coordinate system. Keep the existing container padding
         * around them and reserve the title area.
         */
        val childrenWidth =
            childrenRequiredWidth +
            blockStandardContentPadding

        val childrenHeight =
            childrenRequiredHeight +
            blockStandardContentPadding +
            containerTitleHeight

        /*
         * ------------------------------------------------------------
         * Final container size.
         * ------------------------------------------------------------
         */

        width =
            max(
                260f,
                max(
                    titleRequiredWidth,
                    childrenWidth
                )
            )

        height =
            max(
                140f,
                max(
                    titleRequiredHeight + containerTitleHeight,
                    childrenHeight
                )
            )
    }

    private fun getWorldCoordsRecurse(blockView: BlockView): Coordinates {
        if (blockView.model!!.parent == null) {
            return Coordinates(blockView.x, blockView.y)
        } else {
            val coords = getWorldCoordsRecurse(blockView.model!!.parent!!.view!!)
            coords.x += blockView.x
            coords.y += blockView.y
            return coords
        }
    }

    private fun getTextWidth(
        text: String
    ): Float {
        return textPaint.measureText(text)
    }

    /**
     * Get absolute position from the node contained relative ones
     */
    public fun getWorldCoords(): Coordinates {
        return getWorldCoordsRecurse(this)
    }

    private fun contentModel(): BlockController {
        return model!!.contentBlock()
    }

    private fun getDisplayTitle(): String {
        val block = model ?: return ""
        val ecu = block as? EcuContainerBlockController ?: return block.name
        val responseAddressExpression = ecu.configurationExpressions["responseAddress"]?.expression
            ?.takeIf { it.isNotBlank() }
        val responseAddress = responseAddressExpression ?: ecu.responseAddress.uppercase()
        return responseAddress.trim().takeIf { it.isNotEmpty() }
            ?.let { block.name + " - " + it } ?: block.name
    }

    private fun isBinarySignalSlider(content: BlockController): Boolean {
        if (content !is CustomSignalBlockController && content !is SignalSendBlockController) return false
        val minimum = content.getSignalMin() ?: return false
        val maximum = content.getSignalMax() ?: return false
        val step = content.getSignalStep() ?: return false
        return minimum == 0.0 && maximum == 1.0 && step >= maximum - minimum
    }

    private fun getSummary(maxLines: Int = summaryMaxLines): List<String> {
        val content = contentModel()
        val summary = when (content) {
            is StartBlockController -> ""
            is DelayBlockController -> {
                val timeoutExpression = content.configurationExpressions["timeoutMs"]?.expression
                    ?.takeIf { it.isNotBlank() }
                context.getString(
                    R.string.sim_custom_serial_script_delay_summary,
                    timeoutExpression ?: content.timeoutMs.toString()
                )
            }
            is SendBlockController -> content.text
            is SignalSendBlockController -> {
                val signal = content.getSignal()
                if (signal == null) {
                    content.signalPath
                } else {
                    if (isBinarySignalSlider(content)) {
                        content.getSignalDisplayName(context)
                    } else {
                        val unit = signal.unit?.takeIf { it.isNotBlank() }?.let { " $it" } ?: ""
                        val value = content.signalValue.let {
                            if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
                        }
                        content.getSignalDisplayName(context) + "\n" + value + unit
                    }
                }
            }
            is CustomSignalBlockController -> {
                val config = content.customSignal
                if (config == null) {
                    ""
                } else if (isBinarySignalSlider(content)) {
                    ""
                } else {
                    val value = content.signalValue.let {
                        if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
                    }
                    value + config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                }
            }
            is ObdResponseBlockController -> {
                val config = content.customSignal
                if (config == null) {
                    content.text
                } else {
                    val value = content.signalValue.let {
                        if (it == it.toLong().toDouble()) it.toLong().toString() else it.toString()
                    }
                    content.text + "\n" + config.name + "\n" + value +
                        config.unit.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                }
            }
            is ReceiveBlockController -> content.text
            is LogBlockController -> content.text
            is VariableWriteBlockController -> content.variableName + " = " + content.valueExpression
            is SignalMultiplexerBlockController ->
                if (content.linkValidationError.isNullOrBlank()) {
                    context.getString(
                        R.string.sim_custom_serial_script_signal_multiplexer_summary,
                        parentView.model?.links?.count { it.to == content.id } ?: 0
                    )
                } else {
                    context.getString(R.string.sim_custom_serial_script_signal_multiplexer_invalid_links)
                }
            else -> ""
        }

        return if (summary.isBlank()) emptyList() else summary
            .split(Regex("\\\\\\r\\\\\\n|\\\\\\r|\\\\\\n|\\r\\n|\\r|\\n"))
            .take(maxLines.coerceAtLeast(0))
    }

    private fun updateBlockContentSize() {
        val block = model!!
        val content = contentModel()
        if (block is ContainerBlockController) {
            return
        }

        if (content is PathRouterBlockController) {
            val buttonWidths = getPathRouterButtonWidths()
            val buttonTotalWidth = buttonWidths.sum() +
                (buttonWidths.size - 1).coerceAtLeast(0) * PATH_ROUTER_BUTTON_GAP
            width = max(
                260f,
                max(
                    getTextWidth(content.name) + blockStandardContentPadding * 2f,
                    buttonTotalWidth + blockStandardContentPadding * 2f
                )
            )
            val buttonHeight = getPathRouterButtonHeight()
            height = max(
                164f,
                48f + PATH_ROUTER_TITLE_BUTTON_GAP + buttonHeight + 24f
            )
            return
        }

        val title = if (content is CustomSignalBlockController) {
            content.customSignal?.name?.takeIf { it.isNotBlank() } ?: content.name
        } else {
            content.name
        }
        val summary = getSummary()

        val titlePaint = TextPaint(textPaint)
        val summaryPaint = TextPaint(textPaint)

        val titleBounds = android.graphics.Rect()
        titlePaint.getTextBounds(
            title,
            0,
            title.length,
            titleBounds
        )

        val summaryBounds = summary.map { line ->
            android.graphics.Rect().also { bounds ->
                summaryPaint.getTextBounds(
                    line,
                    0,
                    line.length,
                    bounds
                )
            }
        }

        val lineSpacing = 4f

        val requiredWidth =
            max(
                titleBounds.width(),
                summaryBounds.maxOfOrNull { it.width() } ?: 0
            ) +
            blockStandardContentPadding * 2f

        val signalSliderHeight =
            if (content.hasSignalSlider()) 64f * SIGNAL_SLIDER_SCALE else 0f

        val requiredHeight =
            titleBounds.height() +
            lineSpacing +
            summaryBounds.sumOf { it.height() }.toFloat() +
            lineSpacing * (summary.size - 1).coerceAtLeast(0) +
            blockStandardContentPadding * 2f +
            signalSliderHeight

        width =
            max(
                if (content.hasSignalSlider()) 300f else 260f,
                requiredWidth
            )

        height =
            max(
                if (content.hasSignalSlider()) 180f + 32f else 100f,
                requiredHeight
            )
    }

    public fun isSelected(): Boolean {
        return parentView.model!!.isBlockSelected(model!!)
    }

    fun isRunning(): Boolean {
        return parentView.model!!.isRunning()
    }

    private fun drawExecutionIndicator(
        canvas: Canvas,
        nodeWorldPos: Coordinates
    ) {
        val state = contentModel().state
        if (state == BlockController.State.IDLE) {
            return
        }

        if (
            state == BlockController.State.IN_PROGRESS &&
            isRunning()
        ) {
            val phase =
                System.currentTimeMillis() % executionIndicatorFlashPeriod

            if (phase >= executionIndicatorFlashOnTime) {
                return
            }
        }

        val color =
            when (state) {
                BlockController.State.IDLE ->
                    return

                BlockController.State.IN_PROGRESS -> {
                    getThemeColor(
                        R.attr.colorAccentInProgress
                    )
                }

                BlockController.State.SUCCESS ->
                    getThemeColor(
                        R.attr.colorAccentSuccess
                    )

                BlockController.State.FAILED ->
                    getThemeColor(
                        R.attr.colorAccentFailed
                    )
            }

        paint.style = Paint.Style.FILL
        paint.color = color

        canvas.drawCircle(
            nodeWorldPos.x +
                executionIndicatorPadding +
                executionIndicatorRadius,
            nodeWorldPos.y +
                executionIndicatorPadding +
                executionIndicatorRadius,
            executionIndicatorRadius,
            paint
        )
    }

    public fun draw(
        canvas: Canvas,
        drawn: MutableSet<Int>
    ) {
        if (!drawn.add(model!!.id)) {
            return
        }

        updateBlockContentSize()
        val nodeWorldPos = getWorldCoords()

        rect.set(
            nodeWorldPos.x,
            nodeWorldPos.y,
            nodeWorldPos.x + width,
            nodeWorldPos.y + height
        )

        logDebug(
            "DRAW BLOCK ${model!!.id} at ${rect}"
        )

        val selected = isSelected()
        val colorPrimaryDark =
            getThemeColor(
                androidx.appcompat.R.attr.colorPrimaryDark
            )

        val textColor =
            getThemeColor(
                android.R.attr.textColor
            )

        val accentColor =
            getThemeColor(
                androidx.appcompat.R.attr.colorAccent
            )

        val isContainer =
            model is ContainerBlockController

        /*
         * ------------------------------------------------------------
         * Block background
         * ------------------------------------------------------------
         */

        paint.style = Paint.Style.FILL
        paint.color = colorPrimaryDark
        paint.alpha = 0

        val cornerRadius =
            if (isContainer) 18f else 14f

        val blockLayer = if (parentView.isBlockInactive(model!!)) {
            val inactiveBounds = RectF(rect).apply {
                inset(-portRadius, -portRadius)
            }
            canvas.saveLayerAlpha(inactiveBounds, 88)
        } else {
            -1
        }

        canvas.drawRoundRect(
            rect,
            cornerRadius,
            cornerRadius,
            paint
        )
        paint.alpha = 255

        drawExecutionIndicator(
            canvas,
            nodeWorldPos
        )

        /*
         * ------------------------------------------------------------
         * Block border
         * ------------------------------------------------------------
         */

        paint.style = Paint.Style.STROKE

        paint.strokeWidth =
            if (selected) {
                blockBorderWidthSelected
            } else {
                blockBorderWidth
            }

        paint.color = if (selected) {
            accentColor
        } else {
            textColor
        }

        canvas.drawRoundRect(
            rect,
            cornerRadius,
            cornerRadius,
            paint
        )

        /*
         * ------------------------------------------------------------
         * Block text
         * ------------------------------------------------------------
         */

        textPaint.color = textColor

        if (isContainer) {
            /*
             * Containers have their title near the top.
             */
            val fontMetrics =
                textPaint.fontMetrics

            val textX =
                nodeWorldPos.x +
                blockStandardContentPadding

            val textY =
                nodeWorldPos.y +
                blockStandardContentPadding -
                (fontMetrics.ascent + fontMetrics.descent) / 2f

            canvas.drawText(
                getDisplayTitle(),
                textX,
                textY,
                textPaint
            )

            /*
             * Draw the fold indicator at the top-right.
             */
            val size = foldIndicatorSize
            val centerX = nodeWorldPos.x + width - 28f
            val centerY = nodeWorldPos.y + blockStandardContentPadding

            val path = Path()

            if (isFolded) {
                path.moveTo(centerX - size * 0.7f, centerY - size)
                path.lineTo(centerX - size * 0.7f, centerY + size)
                path.lineTo(centerX + size * 0.7f, centerY)
            } else {
                path.moveTo(centerX - size, centerY - size * 0.7f)
                path.lineTo(centerX + size, centerY - size * 0.7f)
                path.lineTo(centerX, centerY + size * 0.7f)
            }

            path.close()
            paint.style = Paint.Style.FILL
            paint.color = textColor
            canvas.drawPath(path, paint)
        } else {
            /*
             * Non-container blocks have a title and multiple summary lines.
             */

            if (contentModel() is PathRouterBlockController) {
                drawPathRouterContent(canvas, nodeWorldPos, textColor)
            } else {
                val content = contentModel()
                val title = if (content is CustomSignalBlockController) {
                    content.customSignal?.name?.takeIf { it.isNotBlank() } ?: content.name
                } else {
                    content.name
                }
                val summaryLines = getSummary()

            logDebug(
                "Block ${model!!.id} summary lines: ${summaryLines}"
            )

            val contentLeft =
                nodeWorldPos.x + blockStandardContentPadding

            val contentRight =
                nodeWorldPos.x +
                    width -
                    blockStandardContentPadding

            val contentTop =
                nodeWorldPos.y + blockStandardContentPadding

            val contentBottom =
                nodeWorldPos.y +
                    height -
                    blockStandardContentPadding -
                    if (content.hasSignalSlider()) 64f else 0f

            val contentWidth =
                max(
                    0f,
                    contentRight - contentLeft
                )

            val contentHeight =
                max(
                    0f,
                    contentBottom - contentTop
                )

            val titlePaint =
                TextPaint(textPaint).apply {
                    color = textColor
                }

            val summaryPaint =
                TextPaint(textPaint).apply {
                    color =
                        getThemeColor(
                            android.R.attr.textColorSecondary
                        )
                }

            val titleText =
                TextUtils.ellipsize(
                    title,
                    titlePaint,
                    contentWidth,
                    TextUtils.TruncateAt.END
                ).toString()

            val titleBounds =
                android.graphics.Rect()

            titlePaint.getTextBounds(
                titleText,
                0,
                titleText.length,
                titleBounds
            )

            val summaryItems = summaryLines.map { line ->
                val text =
                    TextUtils.ellipsize(
                        line,
                        summaryPaint,
                        contentWidth,
                        TextUtils.TruncateAt.END
                    ).toString()

                val bounds =
                    android.graphics.Rect()

                summaryPaint.getTextBounds(
                    text,
                    0,
                    text.length,
                    bounds
                )

                Triple(
                    text,
                    bounds,
                    summaryPaint.measureText(text)
                )
            }

            val lineSpacing = 4f

            val summaryHeight =
                summaryItems.sumOf {
                    it.second.height()
                }.toFloat() +
                lineSpacing * (summaryItems.size - 1).coerceAtLeast(0)

            val totalHeight =
                titleBounds.height() +
                lineSpacing +
                summaryHeight

            var currentTop =
                contentTop +
                max(
                    0f,
                    (contentHeight - totalHeight) / 2f
                )

            val titleBaseline =
                currentTop - titleBounds.top

            canvas.drawText(
                titleText,
                (contentLeft + contentRight - titlePaint.measureText(titleText)) / 2f,
                titleBaseline,
                titlePaint
            )

            currentTop +=
                titleBounds.height() + lineSpacing

            for ((text, bounds, textWidth) in summaryItems) {
                val baseline =
                    currentTop - bounds.top

                canvas.drawText(
                    text,
                    (contentLeft + contentRight - textWidth) / 2f,
                    baseline,
                    summaryPaint
                )

                currentTop +=
                    bounds.height() + lineSpacing
            }

                if (content.hasSignalSlider()) {
                    drawSignalSlider(canvas, nodeWorldPos)
                }
            }
        }

        /*
         * ------------------------------------------------------------
         * Ports
         * ------------------------------------------------------------
         */

        drawPorts(
            canvas
        )

        if (blockLayer >= 0) {
            canvas.restoreToCount(blockLayer)
        }

        /*
         * ------------------------------------------------------------
         * Children
         * ------------------------------------------------------------
         */

        if (isContainer && isFolded) {
            parentView.markDescendantsDrawn(
                model!!,
                drawn
            )
        } else {
            for (childId in (model as? ContainerBlockController)?.children.orEmpty()) {
                val child = containerResolveChild(childId)
                child?.view?.draw(
                    canvas,
                    drawn
                )
            }
        }
    }

    fun getPathRouterTargets(): List<BlockController> {
        val router = model?.contentBlock() ?: return emptyList()
        if (router !is PathRouterBlockController) return emptyList()
        val controller = parentView.model ?: return emptyList()

        return controller.links
            .filter { it.from == router.id }
            .mapNotNull { link ->
                val target = controller.blocks.find { it.id == link.to } ?: return@mapNotNull null
                val targetView = target.view ?: return@mapNotNull null
                val position = targetView.getWorldCoords()
                Triple(
                    target,
                    position.x + targetView.width / 2f,
                    position.y + targetView.height / 2f
                )
            }
            .sortedWith(
                compareBy<Triple<BlockController, Float, Float>> { it.second }
                    .thenBy { it.third }
                    .thenBy { it.first.id }
            )
            .map { it.first }
    }

    private fun pathRouterButtonLabel(target: BlockController, index: Int): String {
        val router = contentModel() as? PathRouterBlockController ?: return ""
        return router.pathButtonLabels[target.id] ?: (index + 1).toString()
    }

    private fun pathRouterLabelPaint(): TextPaint = TextPaint(textPaint).apply {
        textSize = getTextSize() * 1.15f * PATH_ROUTER_BUTTON_SCALE
    }

    private fun wrapPathRouterLabel(label: String, paint: TextPaint, maxWidth: Float): List<String> {
        val lines = mutableListOf<String>()
        val value = label.replace('\n', ' ').trim()
        var start = 0
        while (start < value.length) {
            val count = paint.breakText(value, start, value.length, true, maxWidth, null).coerceAtLeast(1)
            var end = (start + count).coerceAtMost(value.length)
            if (end < value.length) {
                val space = value.lastIndexOf(' ', end - 1)
                if (space >= start) end = space
            }
            lines.add(value.substring(start, end).trim())
            start = end
            while (start < value.length && value[start].isWhitespace()) start++
        }
        return lines.ifEmpty { listOf("") }
    }

    private fun getPathRouterButtonWidths(): List<Float> {
        val targets = getPathRouterTargets()
        val paint = pathRouterLabelPaint()
        return targets.mapIndexed { index, target ->
            ((paint.measureText(pathRouterButtonLabel(target, index)) + 24f) * PATH_ROUTER_BUTTON_SCALE)
                .coerceIn(56f * PATH_ROUTER_BUTTON_SCALE, 144f * PATH_ROUTER_BUTTON_SCALE)
        }
    }

    private fun getPathRouterButtonHeight(): Float {
        val targets = getPathRouterTargets()
        if (targets.isEmpty()) return 44f
        val paint = pathRouterLabelPaint()
        val maxLines = targets.mapIndexed { index, target ->
            wrapPathRouterLabel(
                pathRouterButtonLabel(target, index),
                paint,
                120f * PATH_ROUTER_BUTTON_SCALE
            ).size
        }.maxOrNull() ?: 1
        val lineHeight = paint.fontMetrics.descent - paint.fontMetrics.ascent + 2f
        return max(
            44f * PATH_ROUTER_BUTTON_SCALE,
            maxLines * lineHeight + 16f * PATH_ROUTER_BUTTON_SCALE
        )
    }

    private fun getPathRouterButtonBounds(index: Int): RectF? {
        val targets = getPathRouterTargets()
        if (model?.contentBlock() !is PathRouterBlockController || index !in targets.indices) {
            return null
        }

        val nodeWorldPos = getWorldCoords()
        val gap = PATH_ROUTER_BUTTON_GAP
        val widths = getPathRouterButtonWidths()
        val totalWidth = widths.sum() + gap * (widths.size - 1).coerceAtLeast(0)
        val left = nodeWorldPos.x + (width - totalWidth) / 2f +
            widths.take(index).sum() + gap * index
        val buttonHeight = getPathRouterButtonHeight()
        val centerY = nodeWorldPos.y + height - buttonHeight / 2f - 24f

        return RectF(left, centerY - buttonHeight / 2f, left + widths[index], centerY + buttonHeight / 2f)
    }

    fun findPathRouterButtonIndex(worldX: Float, worldY: Float): Int? {
        if (model?.contentBlock() !is PathRouterBlockController) return null
        for (index in getPathRouterTargets().indices) {
            if (getPathRouterButtonBounds(index)?.contains(worldX, worldY) == true) {
                return index
            }
        }
        return null
    }

    fun togglePathRouterButton(index: Int) {
        val target = getPathRouterTargets().getOrNull(index) ?: return
        val router = model?.contentBlock() ?: return
        parentView.model?.togglePathRouterPath(router, target.id)
    }

    private fun drawPathRouterContent(
        canvas: Canvas,
        nodeWorldPos: Coordinates,
        textColor: Int
    ) {
        val router = contentModel() as? PathRouterBlockController ?: return
        val routerTextPaint = TextPaint(textPaint).apply {
            color = textColor
            textSize = getTextSize()
        }
        val title = TextUtils.ellipsize(
            router.name,
            routerTextPaint,
            width - blockStandardContentPadding * 2f,
            TextUtils.TruncateAt.END
        ).toString()
        val titleY = nodeWorldPos.y + 48f - (
            routerTextPaint.fontMetrics.ascent + routerTextPaint.fontMetrics.descent
        ) / 2f
        canvas.drawText(
            title,
            nodeWorldPos.x + (width - routerTextPaint.measureText(title)) / 2f,
            titleY,
            routerTextPaint
        )

        val accentColor = getThemeColor(androidx.appcompat.R.attr.colorAccent)
        val secondaryColor = getThemeColor(android.R.attr.textColorSecondary)
        for ((index, target) in getPathRouterTargets().withIndex()) {
            val bounds = getPathRouterButtonBounds(index) ?: continue
            val enabled = target.id !in router.disabledPathTargets
            paint.style = Paint.Style.FILL
            paint.color = if (enabled) accentColor else secondaryColor
            paint.alpha = if (enabled) 255 else 110
            canvas.drawRoundRect(bounds, 12f, 12f, paint)
            paint.alpha = 255

            val label = pathRouterButtonLabel(target, index)
            routerTextPaint.color = if (enabled) 0xffffffff.toInt() else textColor
            routerTextPaint.textSize = getTextSize() * 1.15f * PATH_ROUTER_BUTTON_SCALE
            val lines = wrapPathRouterLabel(
                label,
                routerTextPaint,
                bounds.width() - 24f * PATH_ROUTER_BUTTON_SCALE
            )
            val metrics = routerTextPaint.fontMetrics
            val lineHeight = metrics.descent - metrics.ascent + 2f
            val totalTextHeight = lineHeight * lines.size
            val firstBaseline = bounds.centerY() - totalTextHeight / 2f - metrics.ascent
            lines.forEachIndexed { lineIndex, line ->
                canvas.drawText(
                    line,
                    bounds.centerX() - routerTextPaint.measureText(line) / 2f,
                    firstBaseline + lineIndex * lineHeight,
                    routerTextPaint
                )
            }
        }
    }

    private fun getSignalSliderBounds(nodeWorldPos: Coordinates = getWorldCoords()): RectF {
        val left = nodeWorldPos.x + blockStandardContentPadding + 12f
        val right = nodeWorldPos.x + width - blockStandardContentPadding - 12f
        val centerY = nodeWorldPos.y + height - blockStandardContentPadding - 12f
        val halfHeight = 18f * SIGNAL_SLIDER_SCALE
        return RectF(left, centerY - halfHeight, right, centerY + halfHeight)
    }

    private fun getBinarySwitchBounds(nodeWorldPos: Coordinates = getWorldCoords()): RectF {
        val bounds = getSignalSliderBounds(nodeWorldPos)
        val switchWidth = minOf(96f, bounds.width() * 0.42f)
        val switchHeight = 48f
        return RectF(
            bounds.centerX() - switchWidth / 2f,
            bounds.centerY() - switchHeight / 2f,
            bounds.centerX() + switchWidth / 2f,
            bounds.centerY() + switchHeight / 2f
        )
    }

    fun hasBinarySignalSlider(): Boolean =
        model?.contentBlock()?.let(::isBinarySignalSlider) == true

    fun containsSignalSlider(worldX: Float, worldY: Float): Boolean {
        val content = model?.contentBlock() ?: return false
        if (!content.hasSignalSlider()) return false
        val bounds = if (isBinarySignalSlider(content)) {
            getBinarySwitchBounds()
        } else {
            getSignalSliderBounds()
        }
        return bounds.contains(worldX, worldY)
    }

    fun toggleBinarySignalValue() {
        val content = model?.contentBlock() ?: return
        if (!isBinarySignalSlider(content)) return
        val current = (content as? SignalSliderController)?.signalValue ?: 0.0
        content.updateSignalValue(if (current >= 0.5) 0.0 else 1.0)
        if (content is VariableControllerBlockController) {
            parentView.model?.updateVariableControllerValue(content)
        }
        parentView.refresh()
    }

    fun setSignalValueFromWorldX(worldX: Float) {
        val content = model?.contentBlock() ?: return
        val minValue = content.getSignalMin() ?: return
        val maxValue = content.getSignalMax() ?: return
        val bounds = if (isBinarySignalSlider(content)) {
            getBinarySwitchBounds()
        } else {
            getSignalSliderBounds()
        }
        val fraction = ((worldX - bounds.left) / bounds.width()).coerceIn(0f, 1f)
        if (isBinarySignalSlider(content)) {
            content.updateSignalValue(if (fraction >= 0.5f) 1.0 else 0.0)
        } else {
            content.updateSignalValue(minValue + (maxValue - minValue) * fraction)
        }
        if (content is VariableControllerBlockController) {
            parentView.model?.updateVariableControllerValue(content)
        }
        parentView.refresh()
    }

    private fun drawSignalSlider(canvas: Canvas, nodeWorldPos: Coordinates) {
        val content = model?.contentBlock() ?: return
        val minValue = content.getSignalMin() ?: return
        val maxValue = content.getSignalMax() ?: return
        val bounds = getSignalSliderBounds(nodeWorldPos)
        val centerY = bounds.centerY()
        val signalValue = (content as? SignalSliderController)?.signalValue ?: return
        val fraction = if (maxValue > minValue) {
            ((signalValue - minValue) / (maxValue - minValue)).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        val thumbX = bounds.left + bounds.width() * fraction
        val secondaryColor = getThemeColor(android.R.attr.textColorSecondary)
        val accentColor = getThemeColor(androidx.appcompat.R.attr.colorAccent)

        if (isBinarySignalSlider(content)) {
            val track = getBinarySwitchBounds(nodeWorldPos)
            paint.style = Paint.Style.FILL
            paint.color = if (signalValue >= 0.5) accentColor else secondaryColor
            canvas.drawRoundRect(track, track.height() / 2f, track.height() / 2f, paint)
            paint.color = 0xffffffff.toInt()
            val thumbRadius = track.height() * 0.38f
            val thumbCenterX = if (signalValue >= 0.5) {
                track.right - track.height() / 2f
            } else {
                track.left + track.height() / 2f
            }
            canvas.drawCircle(thumbCenterX, centerY, thumbRadius, paint)
            return
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 10f * SIGNAL_SLIDER_SCALE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = secondaryColor
        canvas.drawLine(bounds.left, centerY, bounds.right, centerY, paint)

        paint.color = accentColor
        canvas.drawLine(bounds.left, centerY, thumbX, centerY, paint)

        paint.style = Paint.Style.FILL
        canvas.drawCircle(thumbX, centerY, 12f * SIGNAL_SLIDER_SCALE, paint)

    }

    private fun drawPorts(
        canvas: Canvas
    ) {
        if (model is ShadowBlockController) return
        val selected = isSelected()
        val colorAccent = getThemeColor(
            androidx.appcompat.R.attr.colorAccent
        )
        val nodeWorldPos = getWorldCoords()
        val centerX = nodeWorldPos.x + width / 2f

        if (model !is StartBlockController) {
            portPaint.color = if (portIsDestination() || selected) {
                colorAccent
            } else {
                0xff555555.toInt()
            }
            canvas.drawCircle(
                centerX,
                nodeWorldPos.y,
                portRadius,
                portPaint
            )
        }

        portPaint.color = if (portIsSource() || selected) {
            colorAccent
        } else {
            0xff555555.toInt()
        }
        canvas.drawCircle(
            centerX,
            nodeWorldPos.y + height,
            portRadius,
            portPaint
        )
    }

    private fun containerGetUsableArea(
        container: BlockView
    ): RectF {
        return RectF(
            blockStandardContentPadding,
            containerTitleHeight + blockStandardContentPadding,
            container.width - blockStandardContentPadding,
            container.height - blockStandardContentPadding
        )
    }

    var isFolded: Boolean = false
        private set

    fun toggleFold() {
        if (model !is ContainerBlockController) {
            return
        }

        isFolded = !isFolded
        updateContainerBounds()
        parentView.refresh()
    }

    fun containsFoldToggle(x: Float, y: Float): Boolean {
        if (
            model !is ContainerBlockController
        ) {
            return false
        }

        val pos = getWorldCoords()

        return x >= pos.x + width - 56f &&
            x <= pos.x + width &&
            y >= pos.y &&
            y <= pos.y + blockStandardContentPadding * 2f
    }
}