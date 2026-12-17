package com.github.autodiag2.elm327emu

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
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
import kotlin.math.roundToInt

data class StatsRequestPoint(
    val elapsedMs: Long,
    val command: String
)

data class StatsSnapshot(
    val requestStats: Map<String, Int>,
    val requestHistory: List<StatsRequestPoint>,
    val requestsReceivedCount: Int,
    val responsesSentCount: Int,
    val elapsedMs: Long,
    val startedAtMs: Long
)

class StatsController {
    private val lock = Any()
    private var requestsReceivedCount = 0
    private var responsesSentCount = 0
    private var startedAtMs = System.currentTimeMillis()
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

    fun onRequestReceived(data: ByteArray, size_used: Int) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            requestsReceivedCount++
            extractCommand(data, size_used)?.let { command ->
                requestStats[command] = (requestStats[command] ?: 0) + 1
                requestHistory.addLast(StatsRequestPoint(now - startedAtMs, command))
            }
        }
        refresh()
    }

    fun onResponseSent(data: ByteArray, size_used: Int) {
        synchronized(lock) {
            responsesSentCount++
        }
        refresh()
    }

    fun reset() {
        synchronized(lock) {
            requestsReceivedCount = 0
            responsesSentCount = 0
            requestStats.clear()
            requestHistory.clear()
            startedAtMs = System.currentTimeMillis()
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
                requestsReceivedCount = requestsReceivedCount,
                responsesSentCount = responsesSentCount,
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
    private val entropyRangeCaption: TextView
    private val timelineSelector: StatsTimelineRangeView
    private val recentLogView: RecyclerView
    private val emptyLogText: TextView
    private val logRangeCaption: TextView
    private val recentLogAdapter = LogAdapter(context)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var pendingSnapshot: StatsSnapshot? = null
    private var currentSnapshot: StatsSnapshot? = null
    private var sessionStartedAtMs = System.currentTimeMillis()
    private var allRequestsExpanded = false
    private var selectedEntropyFilter = EntropyFilter.ALL
    private var allLogEntries: List<LogEntry> = emptyList()
    private var visibleLogEntries: List<LogEntry> = emptyList()
    private var fullEntropySeries: List<StatsEntropyPoint> = emptyList()
    private var selectedRangeStartMs: Long? = null
    private var selectedRangeEndMs: Long? = null
    private var hasUserSelectedRange = false
    private var hasReceivedLogSnapshot = false
    private var selectedLogEntryId: Long? = null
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
        entropyChart.onLogEntrySelected = ::selectLogEntry
        entropyRangeCaption = findViewById(R.id.stats_entropy_range_caption)
        val timelineContainer = findViewById<FrameLayout>(R.id.stats_entropy_timeline)
        timelineSelector = StatsTimelineRangeView(context).also {
            timelineContainer.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        timelineSelector.onRangeChanged = { start, end ->
            selectedRangeStartMs = start
            selectedRangeEndMs = end
            hasUserSelectedRange = true
            selectedLogEntryId = null
            updateLogEntriesForRange(scrollToStart = true)
            updateRangeCaption()
            renderEntropy(currentSnapshot)
        }
        recentLogView = findViewById(R.id.stats_recent_log)
        emptyLogText = findViewById(R.id.stats_log_empty)
        logRangeCaption = findViewById(R.id.stats_log_range_caption)
        recentLogView.layoutManager = LinearLayoutManager(context)
        recentLogView.adapter = recentLogAdapter
        recentLogView.itemAnimator = null
        logRangeCaption.text = context.getString(R.string.stats_log_range_count, 0)

        findViewById<View>(R.id.stats_entropy_info).setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(context)
                .setTitle(R.string.stats_entropy_info_title)
                .setMessage(R.string.stats_entropy_info_message)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }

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
        val isFirstSnapshot = !hasReceivedLogSnapshot
        allLogEntries = entries
            .filter { it.type == LogEntryType.RECV || it.type == LogEntryType.SENT }
            .sortedBy { it.ts }
        if (allLogEntries.isEmpty()) {
            selectedRangeStartMs = null
            selectedRangeEndMs = null
            hasUserSelectedRange = false
            selectedLogEntryId = null
            recentLogAdapter.clearSelection()
        } else {
            if (selectedLogEntryId != null && allLogEntries.none { it.id == selectedLogEntryId }) {
                selectedLogEntryId = null
            }
            val first = allLogEntries.first().ts
            val last = allLogEntries.last().ts
            if (!hasUserSelectedRange || selectedRangeStartMs == null || selectedRangeEndMs == null) {
                selectedRangeStartMs = first
                selectedRangeEndMs = last
            } else {
                selectedRangeStartMs = selectedRangeStartMs!!.coerceIn(first, last)
                selectedRangeEndMs = selectedRangeEndMs!!.coerceIn(first, last)
                if (selectedRangeStartMs!! > selectedRangeEndMs!!) {
                    selectedRangeStartMs = first
                    selectedRangeEndMs = last
                    hasUserSelectedRange = false
                }
            }
        }
        hasReceivedLogSnapshot = true
        updateTimelineView()
        updateRangeCaption()
        updateLogEntriesForRange(scrollToLatest = isFirstSnapshot)
        renderEntropy(currentSnapshot)
    }

    private fun updateLogEntriesForRange(
        scrollToLatest: Boolean = false,
        scrollToStart: Boolean = false,
        selectedEntryId: Long? = null
    ) {
        val layout = recentLogView.layoutManager as? LinearLayoutManager
        val previousFirstVisible = layout?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
        val previousFirstVisibleId = visibleLogEntries.getOrNull(previousFirstVisible)?.id
        val previousFirstVisibleOffset = layout?.let { manager ->
            manager.findViewByPosition(previousFirstVisible)
                ?.let { manager.getDecoratedTop(it) - recentLogView.paddingTop }
        }
            ?: 0
        val userScrollInProgress = recentLogView.scrollState != RecyclerView.SCROLL_STATE_IDLE
        val wasAtBottom = recentLogAdapter.itemCount > 0 &&
            (layout?.findLastVisibleItemPosition() ?: -1) >= recentLogAdapter.itemCount - 1
        val start = selectedRangeStartMs ?: Long.MIN_VALUE
        val end = selectedRangeEndMs ?: Long.MAX_VALUE
        visibleLogEntries = allLogEntries.filter { it.ts in start..end }
        if (selectedEntryId == null && selectedLogEntryId != null &&
            visibleLogEntries.none { it.id == selectedLogEntryId }
        ) {
            selectedLogEntryId = null
        }
        recentLogAdapter.replace(visibleLogEntries)
        recentLogView.isVisible = visibleLogEntries.isNotEmpty()
        emptyLogText.isVisible = visibleLogEntries.isEmpty()
        logRangeCaption.text = context.getString(R.string.stats_log_range_count, visibleLogEntries.size)
        recentLogView.post {
            val last = recentLogAdapter.itemCount - 1
            val targetPosition = when {
                last < 0 -> return@post
                selectedEntryId != null -> visibleLogEntries.indexOfFirst {
                    it.id == selectedEntryId
                }
                scrollToStart -> 0
                scrollToLatest || (wasAtBottom && !userScrollInProgress) -> last
                userScrollInProgress -> return@post
                else -> previousFirstVisibleId?.let { anchorId ->
                    visibleLogEntries.indexOfFirst { it.id == anchorId }
                        .takeIf { it >= 0 }
                } ?: previousFirstVisible.coerceAtMost(last)
            }
            if (targetPosition >= 0) {
                val preservingAnchor = selectedEntryId == null &&
                    !scrollToStart &&
                    !scrollToLatest &&
                    !(wasAtBottom && !userScrollInProgress)
                layout?.scrollToPositionWithOffset(
                    targetPosition,
                    if (preservingAnchor) previousFirstVisibleOffset else 0
                )
            }
        }
        (selectedEntryId ?: selectedLogEntryId)?.let { id ->
            if (visibleLogEntries.any { it.id == id }) {
                recentLogAdapter.clearSelection()
                recentLogAdapter.toggleEntrySelection(id)
            }
        }
    }

    private fun selectLogEntry(entryId: Long) {
        if (visibleLogEntries.none { it.id == entryId }) return
        selectedLogEntryId = entryId
        entropyChart.setSelectedLogEntry(entryId)
        updateLogEntriesForRange(selectedEntryId = entryId)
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
        requestsText.text = numberFormat.format(snapshot.requestsReceivedCount)
        responsesText.text = numberFormat.format(snapshot.responsesSentCount)
        exchangesText.text = numberFormat.format(snapshot.requestsReceivedCount + snapshot.responsesSentCount)
        val elapsedSeconds = (snapshot.elapsedMs / 1000.0).coerceAtLeast(1.0)
        qpsText.text = String.format(
            Locale.getDefault(),
            "%.1f",
            snapshot.requestsReceivedCount / elapsedSeconds
        )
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
        val history = snapshot?.requestHistory.orEmpty()
        val startedAtMs = snapshot?.startedAtMs ?: sessionStartedAtMs
        fullEntropySeries = buildEntropySeries(history, startedAtMs) { true }
        val filteredSeries = when (selectedEntropyFilter) {
            EntropyFilter.ALL -> fullEntropySeries
            EntropyFilter.ELM -> buildEntropySeries(history, startedAtMs) {
                it.startsWith("AT", ignoreCase = true)
            }
            EntropyFilter.VEHICLE -> buildEntropySeries(history, startedAtMs, ::isVehicleCommand)
        }
        val displayEntries = allLogEntries
        entropyChart.setData(
            filteredSeries,
            fullEntropySeries,
            displayEntries,
            startedAtMs,
            selectedRangeStartMs,
            selectedRangeEndMs,
            selectedLogEntryId,
            getString(R.string.stats_no_entropy_data)
        )
        updateTimelineView()
        updateRangeCaption()
    }

    private fun buildEntropySeries(
        history: List<StatsRequestPoint>,
        startedAtMs: Long,
        include: (String) -> Boolean
    ): List<StatsEntropyPoint> {
        val values = ArrayDeque<String>()
        val points = ArrayList<StatsEntropyPoint>(history.size)
        history.filter { include(it.command) }.forEach { event ->
            values.addLast(event.command)
            while (values.size > ENTROPY_WINDOW_SIZE) values.removeFirst()
            points.add(
                StatsEntropyPoint(
                    timestampMs = startedAtMs + event.elapsedMs,
                    elapsedMs = event.elapsedMs,
                    value = normalizedEntropy(values)
                )
            )
        }
        return points
    }

    private fun updateTimelineView() {
        timelineSelector.setData(
            fullEntropySeries,
            allLogEntries,
            selectedRangeStartMs,
            selectedRangeEndMs
        )
    }

    private fun updateRangeCaption() {
        val start = selectedRangeStartMs
        val end = selectedRangeEndMs
        entropyRangeCaption.text = if (start == null || end == null) {
            getString(R.string.stats_selected_range_initial)
        } else {
            context.getString(
                R.string.stats_selected_range_format,
                formatSessionTime(start),
                formatSessionTime(end)
            )
        }
    }

    private fun formatSessionTime(timestampMs: Long): String {
        val elapsedSeconds = ((timestampMs - sessionStartedAtMs) / 1000L).coerceAtLeast(0L)
        return String.format(
            Locale.getDefault(),
            "%02d:%02d",
            elapsedSeconds / 60L,
            elapsedSeconds % 60L
        )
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
        private const val FOUR_COLUMN_MIN_WIDTH_DP = 400f
    }
}

private data class StatsEntropyPoint(
    val timestampMs: Long,
    val elapsedMs: Long,
    val value: Float
)

private class StatsEntropyChartView(context: Context) : View(context) {
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2)
    }
    private val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tooltipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val tooltipBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.5f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chartPath = Path()
    private val fillPath = Path()
    private var linePoints: List<StatsEntropyPoint> = emptyList()
    private var allPoints: List<StatsEntropyPoint> = emptyList()
    private var logEntries: List<LogEntry> = emptyList()
    private var sessionStartedAtMs = 0L
    private var selectedRangeStartMs: Long? = null
    private var selectedRangeEndMs: Long? = null
    private var selectedLogEntryId: Long? = null
    private var emptyText = ""
    private var accentColor: Int = ContextCompat.getColor(context, R.color.sol_blue)
    private var labelColor: Int = ContextCompat.getColor(context, R.color.sol_base01)
    private var backgroundColor: Int = ContextCompat.getColor(context, R.color.sol_base3)
    var onLogEntrySelected: ((Long) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
        contentDescription = context.getString(R.string.stats_timeline_accessibility)
    }

    fun setData(
        linePoints: List<StatsEntropyPoint>,
        allPoints: List<StatsEntropyPoint>,
        entries: List<LogEntry>,
        sessionStartedAtMs: Long,
        rangeStartMs: Long?,
        rangeEndMs: Long?,
        selectedEntryId: Long?,
        emptyText: String
    ) {
        this.linePoints = linePoints
        this.allPoints = allPoints
        logEntries = entries
        this.sessionStartedAtMs = sessionStartedAtMs
        selectedRangeStartMs = rangeStartMs
        selectedRangeEndMs = rangeEndMs
        selectedLogEntryId = selectedEntryId
        this.emptyText = emptyText
        invalidate()
    }

    fun setSelectedLogEntry(id: Long?) {
        selectedLogEntryId = id
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        accentColor = resolveColor(androidx.appcompat.R.attr.colorAccent, R.color.sol_blue)
        labelColor = resolveColor(android.R.attr.textColorPrimary, R.color.sol_base01)
        backgroundColor = resolveColor(android.R.attr.colorBackground, R.color.sol_base3)
        val density = resources.displayMetrics.density
        val left = 38f * density
        val right = width - 8f * density
        val top = 14f * density
        val bottom = height - 31f * density
        if (right <= left || bottom <= top) return

        textPaint.color = labelColor
        textPaint.textSize = sp(11f)
        gridPaint.color = ColorUtils.setAlphaComponent(labelColor, 42)
        gridPaint.strokeWidth = density
        linePaint.color = accentColor
        linePaint.strokeWidth = 2.5f * density
        fillPaint.color = ColorUtils.setAlphaComponent(accentColor, 45)

        val yLabels = listOf("1.0", "0.5", "0.0")
        yLabels.forEachIndexed { index, label ->
            val y = top + (bottom - top) * index / 2f
            canvas.drawLine(left, y, right, y, gridPaint)
            canvas.drawText(label, 0f, y + textPaint.textSize * 0.35f, textPaint)
        }

        val (domainStart, domainEnd) = timeDomain()
        val rangeStart = selectedRangeStartMs?.let { timeToX(it, left, right, domainStart, domainEnd) } ?: left
        val rangeEnd = selectedRangeEndMs?.let { timeToX(it, left, right, domainStart, domainEnd) } ?: right
        rangePaint.color = ColorUtils.setAlphaComponent(labelColor, 18)
        canvas.drawRect(left, top, rangeStart, bottom, rangePaint)
        canvas.drawRect(rangeEnd, top, right, bottom, rangePaint)
        rangePaint.color = ColorUtils.setAlphaComponent(accentColor, 28)
        canvas.drawRect(rangeStart, top, rangeEnd, bottom, rangePaint)
        gridPaint.color = ColorUtils.setAlphaComponent(accentColor, 160)
        canvas.drawLine(rangeStart, top, rangeStart, bottom, gridPaint)
        canvas.drawLine(rangeEnd, top, rangeEnd, bottom, gridPaint)
        gridPaint.color = ColorUtils.setAlphaComponent(labelColor, 42)

        if (linePoints.isEmpty()) {
            textPaint.color = labelColor
            textPaint.textSize = sp(13f)
            canvas.drawText(emptyText, left + 6f * density, top + (bottom - top) / 2f, textPaint)
        } else {
            chartPath.reset()
            fillPath.reset()
            linePoints.forEachIndexed { index, point ->
                val x = timeToX(point.timestampMs, left, right, domainStart, domainEnd)
                val y = yForValue(point.value, top, bottom)
                if (index == 0) {
                    chartPath.moveTo(x, y)
                    fillPath.moveTo(x, bottom)
                    fillPath.lineTo(x, y)
                } else {
                    chartPath.lineTo(x, y)
                    fillPath.lineTo(x, y)
                }
            }
            val finalX = timeToX(linePoints.last().timestampMs, left, right, domainStart, domainEnd)
            fillPath.lineTo(finalX, bottom)
            fillPath.close()
            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(chartPath, linePaint)
        }

        val selectedEntry = logEntries.firstOrNull { it.id == selectedLogEntryId }
        logEntries.forEach { entry ->
            val dot = dotLocation(entry, left, right, top, bottom, domainStart, domainEnd)
            val inRange = (selectedRangeStartMs == null || entry.ts >= selectedRangeStartMs!!) &&
                (selectedRangeEndMs == null || entry.ts <= selectedRangeEndMs!!)
            val color = ContextCompat.getColor(
                context,
                if (entry.type == LogEntryType.RECV) R.color.sol_blue else R.color.sol_green
            )
            dotPaint.color = if (inRange) color else ColorUtils.setAlphaComponent(color, 72)
            val radius = if (entry.id == selectedLogEntryId) 4.5f * density else 2.7f * density
            canvas.drawCircle(dot.first, dot.second, radius, dotPaint)
            if (entry.id == selectedLogEntryId) {
                dotOutlinePaint.color = ContextCompat.getColor(context, android.R.color.white)
                canvas.drawCircle(dot.first, dot.second, radius + density, dotOutlinePaint)
                dotOutlinePaint.color = accentColor
                canvas.drawCircle(dot.first, dot.second, radius + 2.5f * density, dotOutlinePaint)
            }
        }

        drawTimeLabels(canvas, left, right, bottom, domainStart, domainEnd)
        selectedEntry?.let { entry ->
            val dot = dotLocation(entry, left, right, top, bottom, domainStart, domainEnd)
            drawTooltip(canvas, dot.first, dot.second, entry, top, left, right)
        }
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> return true
            android.view.MotionEvent.ACTION_UP -> {
                val (left, right, top, bottom) = plotBounds()
                val (domainStart, domainEnd) = timeDomain()
                val rangeStart = selectedRangeStartMs ?: domainStart
                val rangeEnd = selectedRangeEndMs ?: domainEnd
                val radius = dp(24f)
                val nearest = logEntries.asSequence()
                    .filter { it.ts in rangeStart..rangeEnd }
                    .map { entry ->
                        val point = dotLocation(entry, left, right, top, bottom, domainStart, domainEnd)
                        Triple(entry, point.first, point.second)
                    }
                    .minByOrNull { (_, x, y) ->
                        val dx = x - event.x
                        val dy = y - event.y
                        dx * dx + dy * dy
                    }
                if (nearest != null) {
                    val dx = nearest.second - event.x
                    val dy = nearest.third - event.y
                    if (dx * dx + dy * dy <= radius * radius) {
                        onLogEntrySelected?.invoke(nearest.first.id)
                    }
                }
                performClick()
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun dotLocation(
        entry: LogEntry,
        left: Float,
        right: Float,
        top: Float,
        bottom: Float,
        domainStart: Long,
        domainEnd: Long
    ): Pair<Float, Float> {
        val x = timeToX(entry.ts, left, right, domainStart, domainEnd)
        val value = nearestEntropyValue(entry.ts)
        return x to yForValue(value, top, bottom)
    }

    private fun nearestEntropyValue(timestampMs: Long): Float {
        if (allPoints.isEmpty()) return 0f
        var low = 0
        var high = allPoints.lastIndex
        while (low <= high) {
            val middle = (low + high) ushr 1
            if (allPoints[middle].timestampMs < timestampMs) low = middle + 1 else high = middle - 1
        }
        val before = allPoints.getOrNull(high)
        val after = allPoints.getOrNull(low)
        return when {
            before == null -> after?.value ?: 0f
            after == null -> before.value
            timestampMs - before.timestampMs <= after.timestampMs - timestampMs -> before.value
            else -> after.value
        }
    }

    private fun drawTooltip(
        canvas: Canvas,
        dotX: Float,
        dotY: Float,
        entry: LogEntry,
        top: Float,
        left: Float,
        right: Float
    ) {
        val density = resources.displayMetrics.density
        val value = nearestEntropyValue(entry.ts)
        val width = 112f * density
        val height = 43f * density
        val x = if (right - width < left) left else (dotX - width / 2f).coerceIn(left, right - width)
        val y = (dotY - height - 9f * density).coerceAtLeast(top)
        val rect = RectF(x, y, x + width, y + height)
        tooltipPaint.color = backgroundColor
        tooltipBorderPaint.color = accentColor
        canvas.drawRoundRect(rect, 7f * density, 7f * density, tooltipPaint)
        canvas.drawRoundRect(rect, 7f * density, 7f * density, tooltipBorderPaint)
        textPaint.color = labelColor
        textPaint.textSize = sp(11f)
        canvas.drawText("t = ${formatTime(entry.ts)}", x + 8f * density, y + 17f * density, textPaint)
        canvas.drawText(
            "H = ${String.format(Locale.getDefault(), "%.2f", value)}",
            x + 8f * density,
            y + 34f * density,
            textPaint
        )
    }

    private fun drawTimeLabels(
        canvas: Canvas,
        left: Float,
        right: Float,
        bottom: Float,
        start: Long,
        end: Long
    ) {
        textPaint.color = labelColor
        textPaint.textSize = sp(10f)
        val first = formatTime(start)
        val middle = formatTime(start + (end - start) / 2L)
        val last = formatTime(end)
        canvas.drawText(first, left, bottom + dp(19f), textPaint)
        canvas.drawText(middle, (left + right) / 2f - textPaint.measureText(middle) / 2f, bottom + dp(19f), textPaint)
        canvas.drawText(last, right - textPaint.measureText(last), bottom + dp(19f), textPaint)
    }

    private fun timeDomain(): Pair<Long, Long> {
        val start = logEntries.firstOrNull()?.ts ?: allPoints.firstOrNull()?.timestampMs ?: sessionStartedAtMs
        val end = logEntries.lastOrNull()?.ts ?: allPoints.lastOrNull()?.timestampMs ?: start
        return start to end
    }

    private fun plotBounds(): PlotBounds {
        val density = resources.displayMetrics.density
        return PlotBounds(38f * density, width - 8f * density, 14f * density, height - 31f * density)
    }

    private fun timeToX(time: Long, left: Float, right: Float, start: Long, end: Long): Float {
        if (end <= start) return (left + right) / 2f
        return left + ((time - start).toDouble() / (end - start)).toFloat().coerceIn(0f, 1f) * (right - left)
    }

    private fun yForValue(value: Float, top: Float, bottom: Float): Float =
        bottom - (bottom - top) * value.coerceIn(0f, 1f)

    private fun formatTime(timestampMs: Long): String {
        val seconds = ((timestampMs - sessionStartedAtMs) / 1000L).coerceAtLeast(0L)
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

    private fun dp(value: Int): Float = dp(value.toFloat())
    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun sp(value: Float): Float = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics
    )

    private data class PlotBounds(val left: Float, val right: Float, val top: Float, val bottom: Float)
}

private class StatsTimelineRangeView(context: Context) : View(context) {
    private enum class DragMode { START, END, WINDOW }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val selectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private var points: List<StatsEntropyPoint> = emptyList()
    private var entries: List<LogEntry> = emptyList()
    private var domainStartMs: Long? = null
    private var domainEndMs: Long? = null
    private var selectedStartMs: Long? = null
    private var selectedEndMs: Long? = null
    private var accentColor = ContextCompat.getColor(context, R.color.sol_blue)
    private var labelColor = ContextCompat.getColor(context, R.color.sol_base01)
    private var dragMode: DragMode? = null
    private var lastX = 0f
    var onRangeChanged: ((Long, Long) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
    }

    fun setData(
        points: List<StatsEntropyPoint>,
        entries: List<LogEntry>,
        selectedStartMs: Long?,
        selectedEndMs: Long?
    ) {
        this.points = points
        this.entries = entries
        val first = entries.firstOrNull()?.ts ?: points.firstOrNull()?.timestampMs
        val last = entries.lastOrNull()?.ts ?: points.lastOrNull()?.timestampMs
        domainStartMs = first
        domainEndMs = last
        this.selectedStartMs = selectedStartMs ?: first
        this.selectedEndMs = selectedEndMs ?: last
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        accentColor = resolveColor(androidx.appcompat.R.attr.colorAccent, R.color.sol_blue)
        labelColor = resolveColor(android.R.attr.textColorPrimary, R.color.sol_base01)
        val start = domainStartMs ?: return
        val end = domainEndMs ?: start
        val density = resources.displayMetrics.density
        val left = dp(14f)
        val right = width - dp(14f)
        val top = dp(9f)
        val bottom = height - dp(9f)
        if (right <= left || bottom <= top) return

        val selectedStart = selectedStartMs ?: start
        val selectedEnd = selectedEndMs ?: end
        val startX = timeToX(selectedStart, left, right, start, end)
        val endX = timeToX(selectedEnd, left, right, start, end)
        val baselineY = bottom - dp(7f)

        fillPaint.color = ColorUtils.setAlphaComponent(accentColor, 40)
        val linePath = Path().apply {
            if (points.isNotEmpty()) {
                points.forEachIndexed { index, point ->
                    val x = timeToX(point.timestampMs, left, right, start, end)
                    val y = baselineY - dp(20f) * point.value.coerceIn(0f, 1f)
                    if (index == 0) moveTo(x, y) else lineTo(x, y)
                }
                lineTo(timeToX(points.last().timestampMs, left, right, start, end), baselineY)
                lineTo(timeToX(points.first().timestampMs, left, right, start, end), baselineY)
                close()
            }
        }
        if (points.isNotEmpty()) canvas.drawPath(linePath, fillPaint)

        linePaint.color = ColorUtils.setAlphaComponent(labelColor, 85)
        linePaint.strokeWidth = dp(1f)
        canvas.drawLine(left, baselineY, right, baselineY, linePaint)
        linePaint.color = accentColor
        linePaint.strokeWidth = dp(1.5f)
        path.reset()
        points.forEachIndexed { index, point ->
            val x = timeToX(point.timestampMs, left, right, start, end)
            val y = baselineY - dp(20f) * point.value.coerceIn(0f, 1f)
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        if (points.size > 1) canvas.drawPath(path, linePaint)

        fillPaint.color = ColorUtils.setAlphaComponent(labelColor, 100)
        entries.forEach { entry ->
            val x = timeToX(entry.ts, left, right, start, end)
            val color = ContextCompat.getColor(
                context,
                if (entry.type == LogEntryType.RECV) R.color.sol_blue else R.color.sol_green
            )
            fillPaint.color = ColorUtils.setAlphaComponent(color, 170)
            canvas.drawCircle(x, baselineY + dp(1f), dp(1.6f), fillPaint)
        }

        selectionPaint.color = ColorUtils.setAlphaComponent(accentColor, 42)
        val selectionRect = RectF(startX, top, endX, bottom)
        canvas.drawRoundRect(selectionRect, dp(7f), dp(7f), selectionPaint)
        handlePaint.color = accentColor
        canvas.drawRoundRect(startX - dp(4f), top, startX + dp(4f), bottom, dp(4f), dp(4f), handlePaint)
        canvas.drawRoundRect(endX - dp(4f), top, endX + dp(4f), bottom, dp(4f), dp(4f), handlePaint)
        linePaint.color = ContextCompat.getColor(context, android.R.color.white)
        linePaint.strokeWidth = dp(1.5f)
        canvas.drawLine(startX, top + dp(12f), startX, bottom - dp(12f), linePaint)
        canvas.drawLine(endX, top + dp(12f), endX, bottom - dp(12f), linePaint)
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        val domainStart = domainStartMs ?: return false
        val domainEnd = domainEndMs ?: return false
        if (domainEnd <= domainStart) return true
        val start = selectedStartMs ?: domainStart
        val end = selectedEndMs ?: domainEnd
        val (left, right) = horizontalBounds()
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                val startX = timeToX(start, left, right, domainStart, domainEnd)
                val endX = timeToX(end, left, right, domainStart, domainEnd)
                dragMode = when {
                    kotlin.math.abs(event.x - startX) <= dp(20f) -> DragMode.START
                    kotlin.math.abs(event.x - endX) <= dp(20f) -> DragMode.END
                    event.x in startX..endX -> DragMode.WINDOW
                    event.x < startX -> DragMode.START
                    else -> DragMode.END
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val span = (domainEnd - domainStart).coerceAtLeast(1L)
                val delta = ((event.x - lastX) / (right - left) * span).toLong()
                val minimumSpan = (span * MIN_RANGE_FRACTION).toLong().coerceAtLeast(1L)
                val updated = when (dragMode) {
                    DragMode.START -> {
                        val newStart = (start + delta).coerceIn(domainStart, end - minimumSpan)
                        newStart to end
                    }
                    DragMode.END -> {
                        val newEnd = (end + delta).coerceIn(start + minimumSpan, domainEnd)
                        start to newEnd
                    }
                    DragMode.WINDOW -> {
                        val width = (end - start).coerceAtLeast(minimumSpan)
                        val newStart = (start + delta).coerceIn(domainStart, domainEnd - width)
                        newStart to (newStart + width)
                    }
                    null -> start to end
                }
                lastX = event.x
                selectedStartMs = updated.first
                selectedEndMs = updated.second
                invalidate()
                onRangeChanged?.invoke(updated.first, updated.second)
                return true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                dragMode = null
                parent?.requestDisallowInterceptTouchEvent(false)
                performClick()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun horizontalBounds(): Pair<Float, Float> = dp(14f) to (width - dp(14f))

    private fun timeToX(time: Long, left: Float, right: Float, start: Long, end: Long): Float {
        if (end <= start) return (left + right) / 2f
        return left + ((time - start).toDouble() / (end - start)).toFloat().coerceIn(0f, 1f) * (right - left)
    }

    private fun resolveColor(attribute: Int, fallback: Int): Int {
        val values = context.theme.obtainStyledAttributes(intArrayOf(attribute))
        return try {
            values.getColor(0, ContextCompat.getColor(context, fallback))
        } finally {
            values.recycle()
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    companion object {
        private const val MIN_RANGE_FRACTION = 0.025
    }
}
