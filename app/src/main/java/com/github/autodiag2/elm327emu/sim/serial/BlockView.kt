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
import android.text.Layout
import android.text.StaticLayout
import android.os.Build
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner

import kotlin.math.ceil
import kotlin.math.max

import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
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
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val containerTitleHeight = 40f
        private val blockStandardContentPadding: Float = 40f
        private const val blockCategoryIconSize = 40f
        private const val blockCategoryIconGap = 12f
        private const val blockCategoryIconSlot = blockCategoryIconSize + blockCategoryIconGap
        public val blockBorderWidthSelected: Float = 10f
        public val blockBorderWidth: Float = 3f
        private val portRadius = 20f
        private val rect = RectF()
        private val portPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val categoryIconPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val categoryIconPath = Path()
        private val executionIndicatorRadius = 7f
        private val executionIndicatorPadding = 10f
        private val executionIndicatorFlashPeriod = 500L
        private val executionIndicatorFlashOnTime = 250L
        private val blockTextMaxLines = 10
        private val maxBlockWidth = 420f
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

    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val titleTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val summaryTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val summaryBackgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ecuOverviewIcon = ContextCompat.getDrawable(context, R.drawable.ic_simulation_overview)?.mutate()
    private val containerTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private var cachedTitleLayout: StaticLayout? = null
    private var cachedSummaryLayout: StaticLayout? = null
    private var cachedContainerTitleLayout: StaticLayout? = null
    private val foldIndicatorPath = Path()

    init {
        updateTextPaint()
    }

    private fun updateTextPaint() {
        val textSize = getTextSize()
        if (textPaint.textSize != textSize) {
            textPaint.textSize = textSize
        }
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

    private fun drawCategoryIcon(
        canvas: Canvas,
        left: Float,
        top: Float,
        category: BlockController.Category,
        color: Int
    ) {
        val scale = blockCategoryIconSize / 32f
        val centerX = left + blockCategoryIconSize / 2f
        val iconBottom = top + blockCategoryIconSize
        categoryIconPaint.color = color
        categoryIconPaint.style = Paint.Style.STROKE
        categoryIconPaint.strokeWidth = 3.5f * scale
        categoryIconPaint.strokeCap = Paint.Cap.ROUND
        categoryIconPaint.strokeJoin = Paint.Join.ROUND
        categoryIconPath.rewind()

        when (category) {
            BlockController.Category.SEND -> {
                categoryIconPath.moveTo(centerX, top + 22f * scale)
                categoryIconPath.lineTo(centerX, top + 7f * scale)
                categoryIconPath.moveTo(centerX - 7f * scale, top + 14f * scale)
                categoryIconPath.lineTo(centerX, top + 7f * scale)
                categoryIconPath.lineTo(centerX + 7f * scale, top + 14f * scale)
                canvas.drawPath(categoryIconPath, categoryIconPaint)
                canvas.drawLine(left + 5f * scale, iconBottom - 5f * scale, left + 27f * scale, iconBottom - 5f * scale, categoryIconPaint)
                canvas.drawLine(left + 5f * scale, iconBottom - 5f * scale, left + 5f * scale, iconBottom - 11f * scale, categoryIconPaint)
                canvas.drawLine(left + 27f * scale, iconBottom - 5f * scale, left + 27f * scale, iconBottom - 11f * scale, categoryIconPaint)
            }
            BlockController.Category.RECEIVE -> {
                categoryIconPath.moveTo(centerX, top + 6f * scale)
                categoryIconPath.lineTo(centerX, top + 22f * scale)
                categoryIconPath.moveTo(centerX - 7f * scale, top + 15f * scale)
                categoryIconPath.lineTo(centerX, top + 22f * scale)
                categoryIconPath.lineTo(centerX + 7f * scale, top + 15f * scale)
                canvas.drawPath(categoryIconPath, categoryIconPaint)
                canvas.drawLine(left + 5f * scale, iconBottom - 5f * scale, left + 27f * scale, iconBottom - 5f * scale, categoryIconPaint)
                canvas.drawLine(left + 5f * scale, iconBottom - 5f * scale, left + 5f * scale, iconBottom - 11f * scale, categoryIconPaint)
                canvas.drawLine(left + 27f * scale, iconBottom - 5f * scale, left + 27f * scale, iconBottom - 11f * scale, categoryIconPaint)
            }
            BlockController.Category.MISC -> {
                for ((index, y) in listOf(7f, 16f, 25f).withIndex()) {
                    val lineY = top + y * scale
                    canvas.drawLine(left + 4f * scale, lineY, left + 28f * scale, lineY, categoryIconPaint)
                    categoryIconPaint.style = Paint.Style.FILL
                    val knobX = left + (if (index == 1) 12f else 21f) * scale
                    canvas.drawCircle(knobX, lineY, 3f * scale, categoryIconPaint)
                    categoryIconPaint.style = Paint.Style.STROKE
                }
            }
        }
    }

    private fun drawBlockIcon(canvas: Canvas, left: Float, top: Float, block: BlockController) {
        if (block is EcuContainerBlockController) {
            ecuOverviewIcon?.let { icon ->
                DrawableCompat.setTint(icon, getThemeColor(androidx.appcompat.R.attr.colorAccent))
                icon.setBounds(
                    left.toInt(),
                    top.toInt(),
                    (left + blockCategoryIconSize).toInt(),
                    (top + blockCategoryIconSize).toInt()
                )
                icon.draw(canvas)
            }
            return
        }
        if (block is StartBlockController) {
            val scale = blockCategoryIconSize / 32f
            categoryIconPath.rewind()
            categoryIconPath.moveTo(left + 9f * scale, top + 6f * scale)
            categoryIconPath.lineTo(left + 26f * scale, top + 16f * scale)
            categoryIconPath.lineTo(left + 9f * scale, top + 26f * scale)
            categoryIconPath.close()
            categoryIconPaint.color = getThemeColor(R.attr.colorAccentSuccess)
            categoryIconPaint.style = Paint.Style.STROKE
            categoryIconPaint.strokeWidth = 3.5f * scale
            categoryIconPaint.strokeCap = Paint.Cap.ROUND
            categoryIconPaint.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(categoryIconPath, categoryIconPaint)
            return
        }

        val color = when (block.category) {
            BlockController.Category.SEND ->
                ContextCompat.getColor(context, R.color.sol_violet)
            BlockController.Category.RECEIVE ->
                ContextCompat.getColor(context, R.color.sol_blue)
            BlockController.Category.MISC ->
                getThemeColor(android.R.attr.textColorSecondary)
        }
        drawCategoryIcon(canvas, left, top, block.category, color)
    }

    private fun iconTopAtFirstTitleLine(titleLayout: StaticLayout?, titleTop: Float): Float {
        val firstLineHeight = if (titleLayout != null && titleLayout.lineCount > 0) {
            (titleLayout.getLineBottom(0) - titleLayout.getLineTop(0)).toFloat()
        } else {
            blockCategoryIconSize
        }
        return titleTop + (firstLineHeight - blockCategoryIconSize) / 2f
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

    private fun containerResolveChild(childId: Int): BlockController? =
        parentView.blockById(childId)

    private fun portIsDestination(): Boolean {
        return parentView.hoveredDestination?.model?.id == model!!.id
    }

    private fun portIsSource(): Boolean {
        return parentView.linkingFrom?.model?.id == model!!.id
    }

    // ----- End Temp region -----

    public fun updateContainerBounds() {
        updateTextPaint()
        val children = containerResolveChilds()
        for (childBlock in children) {
            if (childBlock is ContainerBlockController) childBlock.view!!.updateContainerBounds()
        }

        val title = getDisplayTitle().replace(Regex("[\\r\\n]+"), " ")
        containerTitlePaint.set(textPaint)
        containerTitlePaint.color = getThemeColor(android.R.attr.textColor)
        containerTitlePaint.typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT,
            android.graphics.Typeface.BOLD
        )
        val titleWidth = containerTitlePaint.measureText(title)
        val titleTextWidth = max(1f, ceil(titleWidth).toFloat())
        val titleRequiredWidth = titleTextWidth +
            blockStandardContentPadding * 2f + 48f + blockCategoryIconSlot
        cachedContainerTitleLayout = createWrappedTextLayout(
            title,
            containerTitlePaint,
            titleTextWidth,
            maxLines = 1
        )
        val titleHeight = cachedContainerTitleLayout?.height?.toFloat()
            ?: (textPaint.fontMetrics.bottom - textPaint.fontMetrics.top)
        val titleRequiredHeight = titleHeight + blockStandardContentPadding * 2f
        val titleAreaHeight = max(containerTitleHeight, titleHeight + blockStandardContentPadding)

        if (isFolded) {
            width = max(260f, titleRequiredWidth)
            height = max(140f, titleRequiredHeight + containerTitleHeight)
            return
        }

        var childrenRequiredWidth = 0f
        var childrenRequiredHeight = 0f
        for (childBlock in children) {
            val child = childBlock.view!!
            childrenRequiredWidth = max(childrenRequiredWidth, child.x + child.width)
            childrenRequiredHeight = max(childrenRequiredHeight, child.y + child.height)
        }

        val childrenWidth = childrenRequiredWidth + blockStandardContentPadding
        val childrenHeight = childrenRequiredHeight + blockStandardContentPadding + titleAreaHeight
        width = max(260f, max(titleRequiredWidth, childrenWidth))
        height = max(140f, max(titleRequiredHeight + containerTitleHeight, childrenHeight))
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

    @Suppress("DEPRECATION")
    private fun createWrappedTextLayout(
        text: String,
        paint: TextPaint,
        maxWidth: Float,
        maxLines: Int = blockTextMaxLines
    ): StaticLayout? {
        if (text.isBlank()) return null
        val width = maxWidth.toInt().coerceAtLeast(1)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(4f, 1f)
                .setIncludePad(false)
                .setMaxLines(maxLines)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
        }

        val layout = StaticLayout(
            text,
            paint,
            width,
            Layout.Alignment.ALIGN_CENTER,
            1f,
            4f,
            false
        )
        if (maxLines <= 0 || layout.lineCount <= maxLines) return layout
        val lastLineStart = layout.getLineStart(maxLines - 1)
        val lastLineEnd = layout.getLineEnd(maxLines - 1)
        var lastLine = text.substring(lastLineStart, lastLineEnd).trimEnd()
        val ellipsis = "…"
        while (lastLine.isNotEmpty() && paint.measureText(lastLine + ellipsis) > width) {
            lastLine = lastLine.dropLast(1)
        }
        val truncated = text.substring(0, lastLineStart) + lastLine + ellipsis
        return StaticLayout(
            truncated,
            paint,
            width,
            Layout.Alignment.ALIGN_CENTER,
            1f,
            4f,
            false
        )
    }

    private fun getBlockTitle(content: BlockController = contentModel()): String =
        if (content is CustomSignalBlockController) {
            content.customSignal?.name?.takeIf { it.isNotBlank() } ?: content.name
        } else {
            content.name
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

    private fun usesCommandSummaryStyle(content: BlockController): Boolean =
        content !is SignalSendBlockController &&
            content !is CustomSignalBlockController &&
            (content is SendBlockController ||
                content is VehicleCommandSendBlockController ||
                content is ReceiveBlockController ||
                content is VehicleCommandsReceiveBlockController)

    private fun getSummary(): List<String> {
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
            is VehicleCommandSendBlockController -> {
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
            is VehicleCommandsReceiveBlockController -> content.commands.joinToString("\n") { it.command }
            is ReceiveBlockBaseController -> content.text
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
    }

    internal fun updateBlockContentSize() {
        updateTextPaint()
        val block = model!!
        val content = contentModel()
        if (block is ContainerBlockController) return

        val vehicleCommandsReceive = content as? VehicleCommandsReceiveBlockController
        titleTextPaint.set(textPaint)
        titleTextPaint.color = getThemeColor(android.R.attr.textColor)
        titleTextPaint.typeface = android.graphics.Typeface.create(
            android.graphics.Typeface.DEFAULT,
            android.graphics.Typeface.BOLD
        )
        summaryTextPaint.set(textPaint)
        summaryTextPaint.color = getThemeColor(android.R.attr.textColorSecondary)
        summaryTextPaint.typeface = if (usesCommandSummaryStyle(content)) {
            android.graphics.Typeface.MONOSPACE
        } else {
            textPaint.typeface
        }

        if (content is PathRouterBlockController) {
            val labels = getPathRouterButtonLabels()
            width = getButtonGridWidth(labels, content.name)
            cachedTitleLayout = createWrappedTextLayout(
                content.name,
                titleTextPaint,
                width - blockStandardContentPadding * 2f - blockCategoryIconSlot
            )
            cachedSummaryLayout = null
            height = max(
                164f,
                max(cachedTitleLayout?.height?.toFloat() ?: 0f, blockCategoryIconSize) +
                    72f + getButtonGridContentHeight(labels)
            )
            return
        }
        if (vehicleCommandsReceive != null && vehicleCommandsReceive.commands.size > 1) {
            val labels = vehicleCommandsReceiveButtonLabels(vehicleCommandsReceive)
            width = getButtonGridWidth(labels, content.name)
            cachedTitleLayout = createWrappedTextLayout(
                content.name,
                titleTextPaint,
                width - blockStandardContentPadding * 2f - blockCategoryIconSlot
            )
            cachedSummaryLayout = null
            height = max(
                164f,
                max(cachedTitleLayout?.height?.toFloat() ?: 0f, blockCategoryIconSize) +
                    72f + getButtonGridContentHeight(labels)
            )
            return
        }

        val title = getBlockTitle(content)
        val summaryLines = getSummary()
        val summary = summaryLines.joinToString("\n")
        val naturalTextWidth = max(
            titleTextPaint.measureText(title),
            summaryLines.maxOfOrNull { summaryTextPaint.measureText(it) } ?: 0f
        )
        width = max(
            if (content.hasSignalSlider()) 300f else 260f,
            minOf(
                maxBlockWidth,
                naturalTextWidth + blockStandardContentPadding * 2f + blockCategoryIconSlot
            )
        )

        val contentWidth = width - blockStandardContentPadding * 2f - blockCategoryIconSlot
        cachedTitleLayout = createWrappedTextLayout(title, titleTextPaint, contentWidth)
        cachedSummaryLayout = createWrappedTextLayout(summary, summaryTextPaint, contentWidth)
        val signalSliderHeight = if (content.hasSignalSlider()) 64f * SIGNAL_SLIDER_SCALE else 0f
        val requiredHeight = (cachedTitleLayout?.height ?: 0) +
            (cachedSummaryLayout?.height ?: 0) +
            (if (cachedSummaryLayout == null) 0 else 4) +
            blockStandardContentPadding * 2f +
            signalSliderHeight
        height = max(if (content.hasSignalSlider()) 180f + 32f else 100f, requiredHeight.toFloat())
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
        if (model is ShadowBlockController || model is ControlsContainerBlockController) return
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
        val blockModel = model ?: return
        if (blockModel.id in drawn) return

        val nodeWorldPos = getWorldCoords()
        if (!parentView.intersectsViewport(
                nodeWorldPos.x,
                nodeWorldPos.y,
                nodeWorldPos.x + width,
                nodeWorldPos.y + height
            )
        ) {
            parentView.markDescendantsDrawn(blockModel, drawn)
            return
        }
        if (!drawn.add(blockModel.id)) return

        rect.set(
            nodeWorldPos.x,
            nodeWorldPos.y,
            nodeWorldPos.x + width,
            nodeWorldPos.y + height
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

        val executionFailed = contentModel().state == BlockController.State.FAILED
        paint.strokeWidth = if (selected || executionFailed) {
            blockBorderWidthSelected
        } else {
            blockBorderWidth
        }

        paint.color = when {
            selected -> accentColor
            executionFailed -> getExecutionColor(contentModel()) ?: textColor
            else -> textColor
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
            val titleLayout = cachedContainerTitleLayout
            val titleTop = nodeWorldPos.y + blockStandardContentPadding / 2f
            drawBlockIcon(
                canvas,
                nodeWorldPos.x + blockStandardContentPadding,
                iconTopAtFirstTitleLine(titleLayout, titleTop),
                contentModel()
            )
            if (titleLayout != null) {
                canvas.save()
                canvas.translate(
                    nodeWorldPos.x + blockStandardContentPadding + blockCategoryIconSlot,
                    nodeWorldPos.y + blockStandardContentPadding / 2f
                )
                titleLayout.draw(canvas)
                canvas.restore()
            }

            /*
             * Draw the fold indicator at the top-right.
             */
            val size = foldIndicatorSize
            val centerX = nodeWorldPos.x + width - 28f
            val centerY = nodeWorldPos.y + blockStandardContentPadding

            val path = foldIndicatorPath
            path.rewind()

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
            } else if (
                (contentModel() as? VehicleCommandsReceiveBlockController)?.commands?.size?.let { it > 1 } == true
            ) {
                drawVehicleCommandsReceiveContent(canvas, nodeWorldPos, textColor)
            } else {
                val content = contentModel()
                val title = if (content is CustomSignalBlockController) {
                    content.customSignal?.name?.takeIf { it.isNotBlank() } ?: content.name
                } else {
                    content.name
                }
                val contentLeft =
                nodeWorldPos.x + blockStandardContentPadding + blockCategoryIconSlot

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

            val titleLayout = cachedTitleLayout
            val summaryLayout = cachedSummaryLayout
            val totalHeight = (titleLayout?.height ?: 0) +
                (if (summaryLayout == null) 0 else 4 + summaryLayout.height)
            var currentTop = contentTop + max(0f, (contentHeight - totalHeight) / 2f)

            drawBlockIcon(
                canvas,
                nodeWorldPos.x + blockStandardContentPadding,
                iconTopAtFirstTitleLine(titleLayout, currentTop),
                content
            )
            if (titleLayout != null) {
                canvas.save()
                canvas.translate(contentLeft, currentTop)
                titleLayout.draw(canvas)
                canvas.restore()
                currentTop += titleLayout.height + 4f
            }
            if (summaryLayout != null) {
                if (usesCommandSummaryStyle(content)) {
                    var summaryWidth = 0f
                    for (line in 0 until summaryLayout.lineCount) {
                        summaryWidth = max(summaryWidth, summaryLayout.getLineWidth(line))
                    }
                    val summaryPadding = 5f
                    val visibleSummaryWidth = minOf(contentWidth, summaryWidth)
                    val summaryLeft = contentLeft + (contentWidth - visibleSummaryWidth) / 2f
                    summaryBackgroundPaint.style = Paint.Style.FILL
                    summaryBackgroundPaint.color = getThemeColor(androidx.appcompat.R.attr.colorPrimary)
                    canvas.drawRoundRect(
                        RectF(
                            summaryLeft - summaryPadding,
                            currentTop - 3f,
                            summaryLeft + visibleSummaryWidth + summaryPadding,
                            currentTop + summaryLayout.height + 3f
                        ),
                        9f,
                        9f,
                        summaryBackgroundPaint
                    )
                }
                canvas.save()
                canvas.translate(contentLeft, currentTop)
                summaryLayout.draw(canvas)
                canvas.restore()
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
            canvas,
            nodeWorldPos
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
                val target = parentView.blockById(link.to) ?: return@mapNotNull null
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

    fun getPathRouterButtonLabel(index: Int): String {
        val target = getPathRouterTargets().getOrNull(index) ?: return ""
        return pathRouterButtonLabel(target, index)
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

    private fun getPathRouterButtonLabels(): List<String> =
        getPathRouterTargets().mapIndexed { index, target -> pathRouterButtonLabel(target, index) }

    private fun vehicleCommandsReceiveButtonLabels(receive: VehicleCommandsReceiveBlockController): List<String> =
        receive.commands.map { trigger -> trigger.buttonLabel.ifBlank { trigger.command } }

    private fun getButtonGridColumnCount(buttonCount: Int): Int =
        minOf(4, buttonCount).coerceAtLeast(1)

    private fun getButtonGridWidth(labels: List<String>, title: String): Float {
        if (labels.isEmpty()) return 260f
        val paint = pathRouterLabelPaint()
        val columns = getButtonGridColumnCount(labels.size)
        val desiredButtonWidth = labels.maxOf { (paint.measureText(it) + 24f) * PATH_ROUTER_BUTTON_SCALE }
        val buttonsWidth = desiredButtonWidth * columns +
            PATH_ROUTER_BUTTON_GAP * (columns - 1)
        val titleWidth = getTextWidth(title) + blockStandardContentPadding * 2f + blockCategoryIconSlot
        return max(
            260f,
            minOf(maxBlockWidth, max(titleWidth, buttonsWidth + blockStandardContentPadding * 2f))
        )
    }

    private fun getButtonGridCellWidth(buttonCount: Int): Float {
        val columns = getButtonGridColumnCount(buttonCount)
        return (width - blockStandardContentPadding * 2f -
            PATH_ROUTER_BUTTON_GAP * (columns - 1)) / columns
    }

    private fun getButtonGridRowHeights(labels: List<String>): List<Float> {
        if (labels.isEmpty()) return emptyList()
        val paint = pathRouterLabelPaint()
        val columns = getButtonGridColumnCount(labels.size)
        val cellWidth = getButtonGridCellWidth(labels.size)
        val lineHeight = paint.fontMetrics.descent - paint.fontMetrics.ascent + 2f
        return labels.chunked(columns).map { rowLabels ->
            val maxLines = rowLabels.maxOf { label ->
                wrapPathRouterLabel(
                    label,
                    paint,
                    cellWidth - 24f * PATH_ROUTER_BUTTON_SCALE
                ).size
            }
            max(44f * PATH_ROUTER_BUTTON_SCALE, maxLines * lineHeight + 16f * PATH_ROUTER_BUTTON_SCALE)
        }
    }

    private fun getButtonGridContentHeight(labels: List<String>): Float {
        val rowHeights = getButtonGridRowHeights(labels)
        return rowHeights.sum() + PATH_ROUTER_BUTTON_GAP * (rowHeights.size - 1).coerceAtLeast(0)
    }

    private fun getButtonGridButtonBounds(index: Int, labels: List<String>, top: Float): RectF? {
        if (index !in labels.indices) return null
        val columns = getButtonGridColumnCount(labels.size)
        val row = index / columns
        val column = index % columns
        val rowCount = minOf(columns, labels.size - row * columns)
        val cellWidth = getButtonGridCellWidth(labels.size)
        val rowWidth = rowCount * cellWidth + PATH_ROUTER_BUTTON_GAP * (rowCount - 1)
        val left = getWorldCoords().x + (width - rowWidth) / 2f +
            column * (cellWidth + PATH_ROUTER_BUTTON_GAP)
        val rowHeights = getButtonGridRowHeights(labels)
        val rowTop = top + rowHeights.take(row).sum() + PATH_ROUTER_BUTTON_GAP * row
        val rowHeight = rowHeights[row]
        return RectF(left, rowTop, left + cellWidth, rowTop + rowHeight)
    }

    private fun getVehicleCommandReceiveButtonBounds(index: Int): RectF? {
        val receive = contentModel() as? VehicleCommandsReceiveBlockController ?: return null
        val labels = vehicleCommandsReceiveButtonLabels(receive)
        if (labels.size <= 1) return null
        val nodeWorldPos = getWorldCoords()
        val titleHeight = max(cachedTitleLayout?.height?.toFloat() ?: 0f, blockCategoryIconSize)
        val top = nodeWorldPos.y + 24f + titleHeight + PATH_ROUTER_TITLE_BUTTON_GAP
        return getButtonGridButtonBounds(index, labels, top)
    }

    private fun getPathRouterButtonBounds(index: Int): RectF? {
        if (model?.contentBlock() !is PathRouterBlockController) return null
        val labels = getPathRouterButtonLabels()
        val nodeWorldPos = getWorldCoords()
        val titleHeight = max(cachedTitleLayout?.height?.toFloat() ?: 0f, blockCategoryIconSize)
        val top = nodeWorldPos.y + 24f + titleHeight + PATH_ROUTER_TITLE_BUTTON_GAP
        return getButtonGridButtonBounds(index, labels, top)
    }

    fun findPathRouterButtonIndex(worldX: Float, worldY: Float): Int? {
        when (val content = model?.contentBlock()) {
            is PathRouterBlockController -> {
                for (index in getPathRouterTargets().indices) {
                    if (getPathRouterButtonBounds(index)?.contains(worldX, worldY) == true) return index
                }
            }
            is VehicleCommandsReceiveBlockController -> {
                for (index in content.commands.indices) {
                    if (getVehicleCommandReceiveButtonBounds(index)?.contains(worldX, worldY) == true) return index
                }
            }
        }
        return null
    }

    fun togglePathRouterButton(index: Int) {
        when (val content = model?.contentBlock()) {
            is PathRouterBlockController -> {
                val target = getPathRouterTargets().getOrNull(index) ?: return
                parentView.model?.togglePathRouterPath(content, target.id)
            }
            is VehicleCommandsReceiveBlockController -> {
                parentView.model?.toggleVehicleCommandsReceive(content, index)
            }
        }
    }

    private fun drawVehicleCommandsReceiveContent(
        canvas: Canvas,
        nodeWorldPos: Coordinates,
        textColor: Int
    ) {
        val receive = contentModel() as? VehicleCommandsReceiveBlockController ?: return
        val labels = vehicleCommandsReceiveButtonLabels(receive)
        if (labels.size <= 1) return
        val commandTextPaint = TextPaint(textPaint).apply {
            color = textColor
            textSize = getTextSize()
            typeface = android.graphics.Typeface.MONOSPACE
        }
        val titleLayout = cachedTitleLayout
        val titleTop = nodeWorldPos.y + 24f
        drawBlockIcon(
            canvas,
            nodeWorldPos.x + blockStandardContentPadding,
            iconTopAtFirstTitleLine(titleLayout, titleTop),
            receive
        )
        if (titleLayout != null) {
            canvas.save()
            canvas.translate(
                nodeWorldPos.x + blockStandardContentPadding + blockCategoryIconSlot,
                nodeWorldPos.y + 24f
            )
            titleLayout.draw(canvas)
            canvas.restore()
        }
        val accentColor = getThemeColor(androidx.appcompat.R.attr.colorAccent)
        for ((index, label) in labels.withIndex()) {
            val bounds = getVehicleCommandReceiveButtonBounds(index) ?: continue
            val enabled = receive.commands[index].enabled
            paint.style = Paint.Style.FILL
            paint.color = if (enabled) accentColor else getThemeColor(android.R.attr.textColorSecondary)
            paint.alpha = if (enabled) 255 else 110
            canvas.drawRoundRect(bounds, 12f, 12f, paint)
            paint.alpha = 255
            commandTextPaint.color = if (enabled) 0xffffffff.toInt() else textColor
            commandTextPaint.textSize = getTextSize() * 1.15f * PATH_ROUTER_BUTTON_SCALE
            val wrapped = wrapPathRouterLabel(
                label,
                commandTextPaint,
                bounds.width() - 24f * PATH_ROUTER_BUTTON_SCALE
            )
            val metrics = commandTextPaint.fontMetrics
            val lineHeight = metrics.descent - metrics.ascent + 2f
            val totalTextHeight = lineHeight * wrapped.size
            val firstBaseline = bounds.centerY() - totalTextHeight / 2f - metrics.ascent
            wrapped.forEachIndexed { lineIndex, line ->
                canvas.drawText(
                    line,
                    bounds.centerX() - commandTextPaint.measureText(line) / 2f,
                    firstBaseline + lineIndex * lineHeight,
                    commandTextPaint
                )
            }
        }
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
        val titleLayout = cachedTitleLayout
        val titleTop = nodeWorldPos.y + 24f
        drawBlockIcon(
            canvas,
            nodeWorldPos.x + blockStandardContentPadding,
            iconTopAtFirstTitleLine(titleLayout, titleTop),
            router
        )
        if (titleLayout != null) {
            canvas.save()
            canvas.translate(
                nodeWorldPos.x + blockStandardContentPadding + blockCategoryIconSlot,
                nodeWorldPos.y + 24f
            )
            titleLayout.draw(canvas)
            canvas.restore()
        }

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

    fun containsInteractiveWidget(worldX: Float, worldY: Float): Boolean =
        containsSignalSlider(worldX, worldY) || findPathRouterButtonIndex(worldX, worldY) != null

    fun containsSignalSlider(worldX: Float, worldY: Float): Boolean {
        val content = model?.contentBlock() ?: return false
        if (!content.hasSignalSlider()) return false
        return getSignalSliderBounds().contains(worldX, worldY)
    }

    fun toggleBinarySignalValue() {
        val content = model?.contentBlock() ?: return
        if (!isBinarySignalSlider(content)) return
        val current = (content as? SignalSliderController)?.signalValue ?: 0.0
        content.updateSignalValue(if (current >= 0.5) 0.0 else 1.0)
        if (content is VariableControllerBlockController) {
            parentView.model?.updateVariableControllerValue(content)
        }
        parentView.refreshBlockLayout(this)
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
        parentView.refreshBlockLayout(this)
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
        canvas: Canvas,
        nodeWorldPos: Coordinates
    ) {
        val model = this.model ?: return
        if (model is ShadowBlockController || model is ControlsContainerBlockController) return
        val selected = isSelected()
        val colorAccent = getThemeColor(
            androidx.appcompat.R.attr.colorAccent
        )
        val centerX = nodeWorldPos.x + width / 2f

        if (model.hasIncomingPort()) {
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

    fun controlsDisplayTitle(): String = getBlockTitle()

    fun controlsDisplaySummary(): String = getSummary().joinToString("\n")

    fun hasBinaryControlsWidget(): Boolean =
        model?.contentBlock()?.let(::isBinarySignalSlider) == true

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
        parentView.refreshLayoutBounds()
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
