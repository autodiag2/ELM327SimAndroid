package com.github.autodiag2.elm327emu

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.github.autodiag2.elm327emu.log.LogAdapter
import com.github.autodiag2.elm327emu.log.LogController
import com.github.autodiag2.elm327emu.log.LogEntry
import com.github.autodiag2.elm327emu.log.LogEntryType
import java.util.ArrayDeque
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

data class StatsRequestPoint(
    val elapsedMs: Long,
    val command: String
)

data class StatsSnapshot(
    val requestStats: Map<String, Int>,
    val requestHistory: List<StatsRequestPoint>,
    val requestCount: Int,
    val responseCount: Int,
    val elapsedMs: Long,
    val startedAtMs: Long
)

class StatsController {
    private val lock = Any()
    private var requestCount = 0
    private var responseCount = 0
    private val startedAtMs = System.currentTimeMillis()
    private var view: StatsView? = null
    private val requestStats = mutableMapOf<String, Int>()
    private val requestHistory = ArrayDeque<StatsRequestPoint>()

    fun attachView(view: StatsView?) {
        synchronized(lock) {
            this.view = view
        }
        refresh()
    }

    fun detachView() {
        synchronized(lock) {
            view = null
        }
    }

    fun onDataReceived(data: ByteArray, size_used: Int) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            requestCount++
            extractCommand(data, size_used)?.let { command ->
                requestStats[command] = (requestStats[command] ?: 0) + 1
                requestHistory.addLast(StatsRequestPoint(now - startedAtMs, command))
                while (requestHistory.size > MAX_HISTORY_SIZE) requestHistory.removeFirst()
            }
        }
        refresh()
    }

    fun onDataSent(data: ByteArray, size_used: Int) {
        synchronized(lock) {
            responseCount++
        }
        refresh()
    }

    fun refresh() {
        val target: StatsView?
        val snapshot: StatsSnapshot
        synchronized(lock) {
            target = view
            snapshot = StatsSnapshot(
                requestStats = requestStats.toMap(),
                requestHistory = requestHistory.toList(),
                requestCount = requestCount,
                responseCount = responseCount,
                elapsedMs = System.currentTimeMillis() - startedAtMs,
                startedAtMs = startedAtMs
            )
        }
        target?.maybeUpdateUI(snapshot)
    }

    private fun extractCommand(data: ByteArray, size: Int): String? {
        return try {
            String(data, 0, size).trim()
                .replace("\r", "")
                .replace("\n", "")
                .replace(" ", "")
                .uppercase(Locale.ROOT)
                .takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val MAX_HISTORY_SIZE = 300
    }
}

class StatsView(context: Context) : FrameLayout(context) {
    private val requestsText: TextView
    private val responsesText: TextView
    private val exchangesText: TextView
    private val qpsText: TextView
    private val sessionText: TextView
    private val metricsGrid: GridLayout
    private val topContainer: LinearLayout
    private val topRequestsToggle: TextView
    private val entropyFilters: LinearLayout
    private val entropyChart: StatsEntropyChartView
    private val recentLogView: RecyclerView
    private val emptyLogText: TextView
    private val recentLogAdapter = LogAdapter(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var pendingSnapshot: StatsSnapshot? = null
    private var currentSnapshot: StatsSnapshot? = null
    private var sessionStartedAtMs = System.currentTimeMillis()
    private var allRequestsExpanded = false
    private var selectedEntropyFilter = EntropyFilter.ALL
    private var logController: LogController? = null
    private var isObservingLog = false
    var onOpenJournal: (() -> Unit)? = null

    private val logObserver: (List<LogEntry>) -> Unit = ::updateLogEntries
    private val updateUiRunnable = Runnable {
        pendingSnapshot?.also {
            pendingSnapshot = null
            updateUI(it)
        }
    }
    private val sessionTick = object : Runnable {
        override fun run() {
            renderSessionDuration()
            if (isAttachedToWindow) mainHandler.postDelayed(this, 1000L)
        }
    }

    private enum class EntropyFilter {
        ALL,
        ELM,
        VEHICLE
    }

    init {
        inflate(context, R.layout.stats, this)
        exchangesText = findViewById(R.id.stats_exchanges)
        requestsText = findViewById(R.id.stats_requests)
        responsesText = findViewById(R.id.stats_responses)
        qpsText = findViewById(R.id.stats_qps)
        sessionText = findViewById(R.id.stats_session)
        metricsGrid = findViewById(R.id.stats_metrics)
        topContainer = findViewById(R.id.stats_top_requests)
        topRequestsToggle = findViewById(R.id.stats_requests_toggle)
        entropyFilters = findViewById(R.id.stats_entropy_filters)
        val chartContainer = findViewById<FrameLayout>(R.id.stats_entropy_chart)
        entropyChart = StatsEntropyChartView(context).also {
            chartContainer.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        recentLogView = findViewById(R.id.stats_recent_log)
        emptyLogText = findViewById(R.id.stats_log_empty)
        recentLogView.layoutManager = LinearLayoutManager(context)
        recentLogView.adapter = recentLogAdapter
        recentLogView.itemAnimator = null

        topRequestsToggle.setOnClickListener {
            allRequestsExpanded = !allRequestsExpanded
            currentSnapshot?.let(::updateTopRequests)
        }
        findViewById<TextView>(R.id.stats_open_journal).setOnClickListener {
            onOpenJournal?.invoke()
        }
        createEntropyFilters()
        renderEntropy(null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        mainHandler.removeCallbacks(sessionTick)
        mainHandler.post(sessionTick)
        observeLogController()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width <= 0) return
        val columns = if (width / resources.displayMetrics.density >= FOUR_COLUMN_MIN_WIDTH_DP) 4 else 2
        if (metricsGrid.columnCount != columns) metricsGrid.columnCount = columns
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(sessionTick)
        mainHandler.removeCallbacks(updateUiRunnable)
        stopObservingLogController()
        super.onDetachedFromWindow()
    }

    fun attachLogController(controller: LogController) {
        if (logController === controller) return
        stopObservingLogController()
        logController = controller
        observeLogController()
    }

    fun detachLogController() {
        stopObservingLogController()
        logController = null
        updateLogEntries(emptyList())
    }

    private fun observeLogController() {
        val controller = logController ?: return
        if (!isAttachedToWindow || isObservingLog) return
        controller.addSnapshotObserver(logObserver)
        isObservingLog = true
    }

    private fun stopObservingLogController() {
        val controller = logController
        if (controller != null && isObservingLog) {
            controller.removeSnapshotObserver(logObserver)
        }
        isObservingLog = false
    }

    private fun updateLogEntries(entries: List<LogEntry>) {
        val exchanges = entries.filter { it.type == LogEntryType.RECV || it.type == LogEntryType.SENT }
            .takeLast(8)
        recentLogAdapter.replace(exchanges)
        recentLogView.isVisible = exchanges.isNotEmpty()
        emptyLogText.isVisible = exchanges.isEmpty()
        if (exchanges.isNotEmpty()) recentLogView.scrollToPosition(exchanges.lastIndex)
    }

    fun maybeUpdateUI(snapshot: StatsSnapshot) {
        pendingSnapshot = snapshot
        mainHandler.removeCallbacks(updateUiRunnable)
        mainHandler.postDelayed(updateUiRunnable, UI_UPDATE_INTERVAL_MS)
    }

    private fun updateUI(snapshot: StatsSnapshot) {
        currentSnapshot = snapshot
        sessionStartedAtMs = snapshot.startedAtMs
        val numberFormat = java.text.NumberFormat.getIntegerInstance(Locale.getDefault())
        requestsText.text = numberFormat.format(snapshot.requestCount)
        responsesText.text = numberFormat.format(snapshot.responseCount)
        exchangesText.text = numberFormat.format(snapshot.requestCount + snapshot.responseCount)
        val elapsedSeconds = (snapshot.elapsedMs / 1000.0).coerceAtLeast(1.0)
        qpsText.text = String.format(Locale.getDefault(), "%.1f", snapshot.requestCount / elapsedSeconds)
        renderSessionDuration()
        updateTopRequests(snapshot)
        renderEntropy(snapshot)
    }

    private fun renderSessionDuration() {
        val elapsedSeconds = ((System.currentTimeMillis() - sessionStartedAtMs) / 1000L).coerceAtLeast(0L)
        val hours = elapsedSeconds / 3600L
        val minutes = (elapsedSeconds % 3600L) / 60L
        val seconds = elapsedSeconds % 60L
        val duration = String.format(Locale.getDefault(), "%02d:%02d:%02d", hours, minutes, seconds)
        sessionText.text = getString(R.string.stats_session_format, duration)
    }

    private fun updateTopRequests(snapshot: StatsSnapshot) {
        topContainer.removeAllViews()
        val sorted = snapshot.requestStats.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        if (sorted.isEmpty()) {
            topRequestsToggle.isVisible = false
            topContainer.addView(TextView(context).apply {
                text = getString(R.string.stats_no_requests)
                textSize = 14f
                setTextColor(themeColor(android.R.attr.textColorSecondary))
                setPadding(dp(6), dp(12), dp(6), dp(12))
            })
            return
        }

        topRequestsToggle.isVisible = sorted.size > TOP_REQUESTS_LIMIT
        topRequestsToggle.text = getString(
            if (allRequestsExpanded) R.string.stats_view_less else R.string.stats_view_all
        )
        val displayed = if (allRequestsExpanded) sorted else sorted.take(TOP_REQUESTS_LIMIT)
        val maxCount = (sorted.firstOrNull()?.value ?: 1).coerceAtLeast(1)
        displayed.forEachIndexed { index, entry ->
            topContainer.addView(createRequestRow(index + 1, entry.key, entry.value, maxCount))
        }
    }

    private fun createRequestRow(rank: Int, command: String, count: Int, maxCount: Int): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(5), dp(2), dp(5))
        }
        val rankText = TextView(context).apply {
            text = rank.toString()
            gravity = Gravity.CENTER
            textSize = 12f
            setTextColor(themeColor(android.R.attr.textColorPrimary))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, R.color.sol_base2))
            }
        }
        row.addView(rankText, LinearLayout.LayoutParams(dp(26), dp(26)))

        val codeText = TextView(context).apply {
            text = command
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(7), dp(4), dp(7), dp(4))
            setTextColor(themeColor(android.R.attr.textColorPrimary))
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(ContextCompat.getColor(context, R.color.sol_base2))
                setStroke(dp(1), ContextCompat.getColor(context, R.color.sol_base1))
            }
        }
        row.addView(codeText, LinearLayout.LayoutParams(dp(70), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6)
            marginEnd = dp(8)
        })

        val details = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val titleAndCount = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = requestLabel(command)
            textSize = 12f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(themeColor(android.R.attr.textColorPrimary))
        }
        titleAndCount.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val countText = TextView(context).apply {
            text = NumberFormatCompat.format(count)
            textSize = 12f
            gravity = Gravity.END
            setTextColor(themeColor(android.R.attr.textColorPrimary))
        }
        titleAndCount.addView(countText, LinearLayout.LayoutParams(dp(44), ViewGroup.LayoutParams.WRAP_CONTENT))
        details.addView(titleAndCount)

        val progress = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = (count * 100f / maxCount).roundToInt().coerceIn(0, 100)
            progressTintList = ColorStateList.valueOf(themeColor(androidx.appcompat.R.attr.colorAccent))
            progressBackgroundTintList = ColorStateList.valueOf(
                ColorUtils.setAlphaComponent(themeColor(android.R.attr.textColorSecondary), 55)
            )
        }
        details.addView(progress, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(6)).apply {
            topMargin = dp(3)
        })
        row.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun requestLabel(command: String): String {
        val normalized = command.uppercase(Locale.ROOT)
        return when {
            normalized.startsWith("010C") -> getString(R.string.stats_command_engine_rpm)
            normalized.startsWith("010D") -> getString(R.string.stats_command_vehicle_speed)
            normalized.startsWith("0105") -> getString(R.string.stats_command_coolant_temp)
            normalized.startsWith("0104") -> getString(R.string.stats_command_engine_load)
            normalized == "03" || normalized.startsWith("03") -> getString(R.string.stats_command_read_dtcs)
            else -> command
        }
    }

    private fun createEntropyFilters() {
        val definitions = listOf(
            EntropyFilter.ALL to R.string.stats_filter_all,
            EntropyFilter.ELM to R.string.stats_filter_elm,
            EntropyFilter.VEHICLE to R.string.stats_filter_vehicle
        )
        entropyFilters.removeAllViews()
        definitions.forEach { (filter, label) ->
            val button = TextView(context).apply {
                text = getString(label)
                gravity = Gravity.CENTER
                textSize = 11f
                maxLines = 1
                isClickable = true
                isFocusable = true
                setPadding(dp(11), dp(8), dp(11), dp(8))
                background = GradientDrawable().apply { cornerRadius = dp(10).toFloat() }
                setOnClickListener {
                    selectedEntropyFilter = filter
                    updateEntropyFilterStyles()
                    renderEntropy(currentSnapshot)
                }
            }
            val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            }
            entropyFilters.addView(button, params)
        }
        updateEntropyFilterStyles()
    }

    private fun updateEntropyFilterStyles() {
        for (index in 0 until entropyFilters.childCount) {
            val button = entropyFilters.getChildAt(index) as? TextView ?: continue
            val filter = EntropyFilter.values().getOrNull(index) ?: continue
            val selected = filter == selectedEntropyFilter
            (button.background as? GradientDrawable)?.apply {
                setColor(
                    if (selected) themeColor(androidx.appcompat.R.attr.colorAccent)
                    else ContextCompat.getColor(context, R.color.sol_base3)
                )
                setStroke(
                    dp(1),
                    if (selected) themeColor(androidx.appcompat.R.attr.colorAccent)
                    else ContextCompat.getColor(context, R.color.sol_base1)
                )
            }
            button.setTextColor(
                if (selected) ContextCompat.getColor(context, android.R.color.white)
                else themeColor(android.R.attr.textColorSecondary)
            )
        }
    }

    private fun renderEntropy(snapshot: StatsSnapshot?) {
        val commands = snapshot?.requestHistory.orEmpty()
        val filtered = commands.filter { point ->
            when (selectedEntropyFilter) {
                EntropyFilter.ALL -> true
                EntropyFilter.ELM -> point.command.startsWith("AT", ignoreCase = true)
                EntropyFilter.VEHICLE -> isVehicleCommand(point.command)
            }
        }
        val values = ArrayDeque<String>()
        val points = ArrayList<StatsEntropyPoint>(filtered.size)
        filtered.forEach { event ->
            values.addLast(event.command)
            while (values.size > ENTROPY_WINDOW_SIZE) values.removeFirst()
            points.add(StatsEntropyPoint(event.elapsedMs, normalizedEntropy(values)))
        }
        entropyChart.setData(points.takeLast(CHART_POINT_LIMIT), getString(R.string.stats_no_entropy_data))
    }

    private fun normalizedEntropy(values: Collection<String>): Float {
        if (values.size < 2) return 0f
        val frequencies = values.groupingBy { it }.eachCount().values
        val total = values.size.toDouble()
        val entropy = frequencies.sumOf { frequency ->
            val probability = frequency / total
            -probability * ln(probability)
        }
        val maximum = ln(values.size.toDouble())
        return if (maximum == 0.0) 0f else (entropy / maximum).toFloat().coerceIn(0f, 1f)
    }

    private fun isVehicleCommand(command: String): Boolean {
        val normalized = command.uppercase(Locale.ROOT)
        if (normalized.startsWith("AT")) return false
        return normalized.length >= 2 && normalized.take(2).all { it in '0'..'9' || it in 'A'..'F' }
    }

    private fun getString(resource: Int): String = context.getString(resource)

    private fun getString(resource: Int, value: String): String = context.getString(resource, value)

    private fun themeColor(attribute: Int): Int {
        val values = context.theme.obtainStyledAttributes(intArrayOf(attribute))
        return try {
            values.getColor(0, ContextCompat.getColor(context, R.color.sol_base01))
        } finally {
            values.recycle()
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private object NumberFormatCompat {
        fun format(value: Int): String = java.text.NumberFormat.getIntegerInstance(Locale.getDefault()).format(value)
    }

    companion object {
        private const val UI_UPDATE_INTERVAL_MS = 140L
        private const val TOP_REQUESTS_LIMIT = 5
        private const val ENTROPY_WINDOW_SIZE = 32
        private const val CHART_POINT_LIMIT = 120
        private const val FOUR_COLUMN_MIN_WIDTH_DP = 400f
    }
}

private data class StatsEntropyPoint(val elapsedMs: Long, val value: Float)

private class StatsEntropyChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = sp(11f) }
    private val chartPath = Path()
    private val fillPath = Path()
    private var points: List<StatsEntropyPoint> = emptyList()
    private var emptyText = ""
    private var accentColor: Int = ContextCompat.getColor(context, R.color.sol_blue)
    private var labelColor: Int = ContextCompat.getColor(context, R.color.sol_base01)

    fun setData(points: List<StatsEntropyPoint>, emptyText: String) {
        this.points = points
        this.emptyText = emptyText
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        accentColor = resolveColor(androidx.appcompat.R.attr.colorAccent, R.color.sol_blue)
        labelColor = resolveColor(android.R.attr.textColorPrimary, R.color.sol_base01)
        val density = resources.displayMetrics.density
        val left = 38f * density
        val right = width - 8f * density
        val top = 14f * density
        val bottom = height - 31f * density
        if (right <= left || bottom <= top) return

        textPaint.color = labelColor
        textPaint.textSize = sp(11f)
        textPaint.typeface = android.graphics.Typeface.DEFAULT
        gridPaint.color = ColorUtils.setAlphaComponent(labelColor, 42)
        gridPaint.strokeWidth = density
        linePaint.color = accentColor
        linePaint.strokeWidth = 2.5f * density
        fillPaint.color = ColorUtils.setAlphaComponent(accentColor, 45)

        val labels = listOf("1.0", "0.5", "0.0")
        labels.forEachIndexed { index, label ->
            val fraction = index / 2f
            val y = top + (bottom - top) * fraction
            canvas.drawLine(left, y, right, y, gridPaint)
            canvas.drawText(label, 0f, y + textPaint.textSize * 0.35f, textPaint)
        }

        if (points.isEmpty()) {
            textPaint.color = labelColor
            textPaint.textSize = sp(13f)
            canvas.drawText(
                emptyText,
                left + 6f * density,
                top + (bottom - top) / 2f,
                textPaint
            )
            drawTimeLabels(canvas, left, right, bottom, density)
            return
        }

        chartPath.reset()
        fillPath.reset()
        val denominator = max(1, points.lastIndex)
        points.forEachIndexed { index, point ->
            val x = left + (right - left) * index / denominator
            val y = bottom - (bottom - top) * point.value.coerceIn(0f, 1f)
            if (index == 0) {
                chartPath.moveTo(x, y)
                fillPath.moveTo(x, bottom)
                fillPath.lineTo(x, y)
            } else {
                chartPath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(right, bottom)
        fillPath.close()
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(chartPath, linePaint)
        val finalPoint = points.last()
        val markerX = if (points.size == 1) left else right
        val markerY = bottom - (bottom - top) * finalPoint.value.coerceIn(0f, 1f)
        fillPaint.color = accentColor
        canvas.drawCircle(markerX, markerY, 4f * density, fillPaint)
        fillPaint.color = ColorUtils.setAlphaComponent(accentColor, 45)
        drawTimeLabels(canvas, left, right, bottom, density, points)
    }

    private fun drawTimeLabels(
        canvas: Canvas,
        left: Float,
        right: Float,
        bottom: Float,
        density: Float,
        points: List<StatsEntropyPoint> = emptyList()
    ) {
        textPaint.color = labelColor
        textPaint.textSize = sp(10f)
        val firstTime = points.firstOrNull()?.elapsedMs ?: 0L
        val lastTime = points.lastOrNull()?.elapsedMs ?: firstTime
        val middleTime = firstTime + (lastTime - firstTime) / 2L
        canvas.drawText(formatChartTime(firstTime), left, bottom + 19f * density, textPaint)
        val middle = formatChartTime(middleTime)
        canvas.drawText(middle, (left + right) / 2f - textPaint.measureText(middle) / 2f, bottom + 19f * density, textPaint)
        val end = formatChartTime(lastTime)
        canvas.drawText(end, right - textPaint.measureText(end), bottom + 19f * density, textPaint)
    }

    private fun formatChartTime(elapsedMs: Long): String {
        val seconds = (elapsedMs / 1000L).coerceAtLeast(0L)
        return String.format(Locale.getDefault(), "%02d:%02d", seconds / 60L, seconds % 60L)
    }

    private fun resolveColor(attribute: Int, fallback: Int): Int {
        val values = context.theme.obtainStyledAttributes(intArrayOf(attribute))
        return try {
            values.getColor(0, ContextCompat.getColor(context, fallback))
        } finally {
            values.recycle()
        }
    }

    private fun sp(value: Float): Float = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics
    )
}
