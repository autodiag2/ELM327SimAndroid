package com.github.autodiag2.elm327emu

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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

data class StatsEntropyBucket(val elapsedMs: Long, val average: Double)

data class StatsEntropyHistory(
    val all: List<StatsEntropyBucket>,
    val elm: List<StatsEntropyBucket>,
    val vehicle: List<StatsEntropyBucket>
)

data class StatsSnapshot(
    val requestStats: Map<String, Int>,
    val entropyHistory: StatsEntropyHistory,
    val requestsReceivedCount: Int,
    val responsesSentCount: Int,
    val elapsedMs: Long,
    val startedAtMs: Long
)

// Maintains the rolling command window and 100 ms averages as requests arrive.
internal class StatsEntropyAccumulator {
    private data class Bucket(val index: Long, var sum: Double = 0.0, var count: Int = 0)
    private val window = ArrayDeque<String>()
    private val frequencies = HashMap<String, Int>()
    private val buckets = ArrayDeque<Bucket>()
    private var frequencySum = 0.0

    fun add(elapsedMs: Long, command: String) {
        if (window.size == WINDOW_SIZE) changeFrequency(window.removeFirst(), -1)
        window.addLast(command)
        changeFrequency(command, 1)
        val index = elapsedMs / SAMPLE_INTERVAL_MS
        if (buckets.peekLast()?.index != index) buckets.addLast(Bucket(index))
        val bucket = buckets.peekLast()!!
        val entropy = ln(window.size.toDouble()) - frequencySum / window.size
        bucket.sum += if (entropy < 1e-10) 0.0 else entropy
        bucket.count++
        trim(elapsedMs)
    }

    private fun changeFrequency(command: String, delta: Int) {
        val old = frequencies[command] ?: 0
        val new = old + delta
        frequencySum += TERMS[new] - TERMS[old]
        if (new == 0) frequencies.remove(command) else frequencies[command] = new
    }

    private fun trim(elapsedMs: Long) {
        val cutoff = elapsedMs - MAX_HISTORY_MS
        while (buckets.isNotEmpty() && (buckets.first.index + 1) * SAMPLE_INTERVAL_MS < cutoff) {
            buckets.removeFirst()
        }
    }

    fun snapshot(elapsedMs: Long): List<StatsEntropyBucket> {
        trim(elapsedMs)
        return buckets.map {
            StatsEntropyBucket(it.index * SAMPLE_INTERVAL_MS + SAMPLE_INTERVAL_MS / 2, it.sum / it.count)
        }
    }

    companion object {
        const val SAMPLE_INTERVAL_MS = 100L
        private const val WINDOW_SIZE = 32
        private const val MAX_HISTORY_MS = 60 * 60_000L
        private val TERMS = DoubleArray(WINDOW_SIZE + 1) { n -> if (n == 0) 0.0 else n * ln(n.toDouble()) }
    }
}

class StatsController {
    private val lock = Any()
    private var requestsReceivedCount = 0
    private var responsesSentCount = 0
    private var startedAtMs = System.currentTimeMillis()
    private var view: StatsView? = null
    private val requestStats = mutableMapOf<String, Int>()
    private var allEntropy = StatsEntropyAccumulator()
    private var elmEntropy = StatsEntropyAccumulator()
    private var vehicleEntropy = StatsEntropyAccumulator()
    private val handler = Handler(Looper.getMainLooper())
    private var refreshScheduled = false
    private val deliverRefresh = Runnable {
        val target: StatsView?
        val snapshot: StatsSnapshot?
        synchronized(lock) {
            refreshScheduled = false
            target = view
            val elapsed = System.currentTimeMillis() - startedAtMs
            snapshot = if (target == null) null else StatsSnapshot(
                requestStats.toMap(),
                StatsEntropyHistory(allEntropy.snapshot(elapsed), elmEntropy.snapshot(elapsed), vehicleEntropy.snapshot(elapsed)),
                requestsReceivedCount, responsesSentCount, elapsed, startedAtMs
            )
        }
        if (snapshot != null) target?.maybeUpdateUI(snapshot)
    }

    companion object {
        const val PREF_ENTROPY_HISTORY_MINUTES = "stats_entropy_history_minutes"
        const val DEFAULT_ENTROPY_HISTORY_MINUTES = 3
    }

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
                val elapsed = now - startedAtMs
                allEntropy.add(elapsed, command)
                if (command.startsWith("AT")) elmEntropy.add(elapsed, command)
                else if (command.length >= 2 && command.take(2).all { it in '0'..'9' || it in 'A'..'F' }) {
                    vehicleEntropy.add(elapsed, command)
                }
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
            allEntropy = StatsEntropyAccumulator()
            elmEntropy = StatsEntropyAccumulator()
            vehicleEntropy = StatsEntropyAccumulator()
            startedAtMs = System.currentTimeMillis()
        }
        refresh()
    }

    fun refresh() {
        synchronized(lock) {
            if (view == null || refreshScheduled) return
            refreshScheduled = true
            handler.postDelayed(deliverRefresh, 250L)
        }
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
    private val metricsGrid: LinearLayout
    private val metricRows: List<LinearLayout>
    private val metricCards: List<View>
    private var metricColumns = 2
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
    private var currentSnapshot: StatsSnapshot? = null
    private var sessionStartedAtMs = System.currentTimeMillis()
    private var allRequestsExpanded = false
    private var selectedEntropyFilter = EntropyFilter.ALL
    private var allLogEntries: List<LogEntry> = emptyList()
    private var groupedLogEntries: List<LogEntry> = emptyList()
    private var retainedLogEntries: List<LogEntry> = emptyList()
    private var baseFullEntropySeries: List<StatsEntropyPoint> = emptyList()
    private var baseFilteredEntropySeries: List<StatsEntropyPoint> = emptyList()
    private var fullEntropySeries: List<StatsEntropyPoint> = emptyList()
    private var selectedRangeStartMs: Long? = null
    private var selectedRangeEndMs: Long? = null
    private var hasUserSelectedRange = false
    private var logController: LogController? = null
    private var isObservingLog = false
    private var appliedHistoryWindowMs = -1L
    private var retainedLogStartMs: Long? = null
    private var retainedLogCount = -1
    var onOpenJournal: (() -> Unit)? = null

    private val logObserver: (List<LogEntry>) -> Unit = ::updateLogEntries
    private val sessionTick = object : Runnable {
        override fun run() {
            renderSessionDuration()
            if (isAttachedToWindow) mainHandler.postDelayed(this, 1000L)
        }
    }
    private val entropyTick = object : Runnable {
        override fun run() {
            renderEntropy(currentSnapshot, rebuildSeries = false)
            if (isAttachedToWindow) mainHandler.postDelayed(this, ENTROPY_TICK_INTERVAL_MS)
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
        metricRows = List(metricsGrid.childCount) { metricsGrid.getChildAt(it) as LinearLayout }
        metricCards = metricRows.flatMap { row -> List(row.childCount) { row.getChildAt(it) } }
        topContainer = findViewById(R.id.stats_top_requests)
        topRequestsToggle = findViewById(R.id.stats_requests_toggle)
        entropyFilters = findViewById(R.id.stats_entropy_filters)
        val chartContainer = findViewById<FrameLayout>(R.id.stats_entropy_chart)
        entropyChart = StatsEntropyChartView(context).also {
            chartContainer.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        entropyRangeCaption = findViewById(R.id.stats_entropy_range_caption)
        val timelineContainer = findViewById<FrameLayout>(R.id.stats_entropy_timeline)
        timelineSelector = StatsTimelineRangeView(context).also {
            timelineContainer.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        timelineSelector.onRangeChanged = { start, end ->
            selectedRangeStartMs = start
            selectedRangeEndMs = end
            hasUserSelectedRange = true
            updateLogEntriesForRange(scrollToStart = true)
            updateRangeCaption()
            renderEntropy(currentSnapshot, rebuildSeries = false)
        }
        recentLogView = findViewById(R.id.stats_recent_log)
        emptyLogText = findViewById(R.id.stats_log_empty)
        logRangeCaption = findViewById(R.id.stats_log_range_caption)
        recentLogView.layoutManager = LinearLayoutManager(context)
        recentLogView.adapter = recentLogAdapter
        recentLogView.itemAnimator = null
        recentLogView.isNestedScrollingEnabled = false
        recentLogView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateRecentLogLayoutMetrics()
        }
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
        mainHandler.removeCallbacks(entropyTick)
        mainHandler.post(entropyTick)
        renderEntropy(currentSnapshot, rebuildSeries = currentSnapshot != null, refreshLog = true)
        observeLogController()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        if (width <= 0) return
        metricsGrid.post { updateMetricsColumns() }
    }

    private fun updateMetricsColumns() {
        val columns = if (width / resources.displayMetrics.density >= FOUR_COLUMN_MIN_WIDTH_DP) 4 else 2
        if (metricColumns == columns) return

        // Weighted LinearLayout rows also measure correctly inside a ScrollView on older Android.
        metricRows.forEach { it.removeAllViews() }
        metricCards.forEachIndexed { index, card -> metricRows[index / columns].addView(card) }
        val visibleRows = (metricCards.size + columns - 1) / columns
        metricRows.forEachIndexed { index, row -> row.isVisible = index < visibleRows }
        metricColumns = columns
    }

    override fun onDetachedFromWindow() {
        mainHandler.removeCallbacks(sessionTick)
        mainHandler.removeCallbacks(entropyTick)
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
        allLogEntries = entries
            .filter { it.type == LogEntryType.RECV || it.type == LogEntryType.SENT }
            .sortedBy { it.ts }
        groupedLogEntries = allLogEntries.filter { it.count > 1 }
        renderEntropy(
            currentSnapshot,
            rebuildSeries = false,
            refreshLog = true
        )
    }

    private fun updateLogEntriesForRange(scrollToStart: Boolean = false) {
        val start = selectedRangeStartMs ?: Long.MIN_VALUE
        val end = selectedRangeEndMs ?: Long.MAX_VALUE
        val visibleLogEntries = if (groupedLogEntries.isEmpty()) {
            retainedLogEntries.filter { it.ts in start..end }
        } else {
            retainedLogEntries.flatMap { entry ->
                if (entry.count <= 1) {
                    if (entry.ts in start..end) listOf(entry) else emptyList()
                } else {
                    entry.occurrencesInRange(start, end).map { occurrence ->
                        entry.copy(id = occurrence.id, ts = occurrence.timestampMs, count = 1)
                    }
                }
            }.sortedWith(compareBy<LogEntry> { it.ts }.thenBy { it.id })
        }
        recentLogAdapter.updateEntries(visibleLogEntries)
        recentLogView.isVisible = visibleLogEntries.isNotEmpty()
        emptyLogText.isVisible = visibleLogEntries.isEmpty()
        logRangeCaption.text = context.getString(R.string.stats_log_range_count, visibleLogEntries.size)
        if (scrollToStart && visibleLogEntries.isNotEmpty()) {
            (recentLogView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(0, 0)
        }
    }

    private fun updateRecentLogLayoutMetrics() {
        if (recentLogView.width <= 0) return
        val measurementView = recentLogAdapter.testTextView(context).apply {
            textSize = RECENT_LOG_TEXT_SIZE_SP
        }
        val characterWidth = measurementView.paint.measureText("M")
        if (characterWidth <= 0f) return

        // LogAdapter rows reserve 36dp for the card margins and horizontal padding.
        val availableWidthPx = recentLogView.width - recentLogView.paddingLeft -
            recentLogView.paddingRight - dp(RECENT_LOG_HORIZONTAL_INSETS_DP)
        if (availableWidthPx <= 0) return
        val charsPerLine = (availableWidthPx / characterWidth)
            .toInt()
            .coerceAtLeast(MIN_LOG_CHARS_PER_LINE)
        if (charsPerLine != recentLogAdapter.charsPerLine) {
            recentLogAdapter.charsPerLine = charsPerLine
        }
    }

    fun maybeUpdateUI(snapshot: StatsSnapshot) {
        updateUI(snapshot)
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
                setColor(themeColor(androidx.appcompat.R.attr.colorPrimary))
            }
        }
        row.addView(rankText, LinearLayout.LayoutParams(dp(26), dp(26)))

        val codeText = TextView(context).apply {
            text = command
            typeface = android.graphics.Typeface.MONOSPACE
            textSize = 12f
            gravity = Gravity.CENTER
            setSingleLine(true)
            setHorizontallyScrolling(false)
            ellipsize = android.text.TextUtils.TruncateAt.END
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            setPadding(dp(7), dp(4), dp(7), dp(4))
            setTextColor(themeColor(android.R.attr.textColorPrimary))
            background = GradientDrawable().apply {
                cornerRadius = dp(7).toFloat()
                setColor(themeColor(androidx.appcompat.R.attr.colorPrimary))
                setStroke(dp(1), themeColor(androidx.appcompat.R.attr.colorControlNormal))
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
            val foreground = themeColor(androidx.appcompat.R.attr.colorAccent)
            val background = ColorUtils.setAlphaComponent(themeColor(android.R.attr.textColorSecondary), 55)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                progressTintList = ColorStateList.valueOf(foreground)
                progressBackgroundTintList = ColorStateList.valueOf(background)
            } else {
                (progressDrawable?.mutate() as? LayerDrawable)?.apply {
                    findDrawableByLayerId(android.R.id.progress)?.setColorFilter(
                        PorterDuffColorFilter(foreground, PorterDuff.Mode.SRC_IN)
                    )
                    findDrawableByLayerId(android.R.id.background)?.setColorFilter(
                        PorterDuffColorFilter(background, PorterDuff.Mode.SRC_IN)
                    )
                }
            }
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
                    else themeColor(android.R.attr.colorBackground)
                )
                setStroke(
                    dp(1),
                    if (selected) themeColor(androidx.appcompat.R.attr.colorAccent)
                    else themeColor(androidx.appcompat.R.attr.colorControlNormal)
                )
            }
            button.setTextColor(
                if (selected) ContextCompat.getColor(context, android.R.color.white)
                else themeColor(android.R.attr.textColorSecondary)
            )
        }
    }

    private fun renderEntropy(
        snapshot: StatsSnapshot?,
        rebuildSeries: Boolean = snapshot != null,
        refreshLog: Boolean = false
    ) {
        val startedAtMs = snapshot?.startedAtMs ?: sessionStartedAtMs
        if (rebuildSeries) {
            val history = snapshot?.entropyHistory
            baseFullEntropySeries = buildEntropySeries(history?.all.orEmpty(), startedAtMs)
            baseFilteredEntropySeries = when (selectedEntropyFilter) {
                EntropyFilter.ALL -> baseFullEntropySeries
                EntropyFilter.ELM -> buildEntropySeries(history?.elm.orEmpty(), startedAtMs)
                EntropyFilter.VEHICLE -> buildEntropySeries(history?.vehicle.orEmpty(), startedAtMs)
            }
        }

        val nowMs = System.currentTimeMillis()
        val historyWindowMs = context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE)
            .getInt(
                StatsController.PREF_ENTROPY_HISTORY_MINUTES,
                StatsController.DEFAULT_ENTROPY_HISTORY_MINUTES
            ).coerceIn(MIN_ENTROPY_HISTORY_MINUTES, MAX_ENTROPY_HISTORY_MINUTES) * 60_000L
        val cutoffMs = nowMs - historyWindowMs
        val oldestLogMs = allLogEntries.firstOrNull()?.ts
        val oldestRequestMs = baseFullEntropySeries.firstOrNull()?.timestampMs
        val firstExchangeMs = listOfNotNull(oldestLogMs, oldestRequestMs).minOrNull()
            ?: startedAtMs
        val retainedStartMs = maxOf(firstExchangeMs, cutoffMs)
        val newestExchangeMs = maxOf(
            allLogEntries.lastOrNull()?.ts ?: nowMs,
            baseFullEntropySeries.lastOrNull()?.timestampMs ?: nowMs
        )
        val domainEndMs = maxOf(nowMs, newestExchangeMs, retainedStartMs + 1L)
        val logStartIndex = lowerBoundLog(allLogEntries, retainedStartMs)
        val logEndIndex = upperBoundLog(allLogEntries, domainEndMs)
        val retainedCount = (logEndIndex - logStartIndex).coerceAtLeast(0)
        val firstRetainedLogMs = allLogEntries.getOrNull(logStartIndex)?.ts
        val retentionChanged = historyWindowMs != appliedHistoryWindowMs ||
            retainedCount != retainedLogCount ||
            firstRetainedLogMs != retainedLogStartMs
        appliedHistoryWindowMs = historyWindowMs
        retainedLogCount = retainedCount
        retainedLogStartMs = firstRetainedLogMs
        if (refreshLog || retentionChanged) {
            val olderGroups = groupedLogEntries.filter {
                it.ts < retainedStartMs && it.hasOccurrenceSince(retainedStartMs)
            }
            retainedLogEntries = olderGroups + allLogEntries.subList(logStartIndex, logEndIndex)
        }

        val fullSeriesStartIndex = lowerBoundPoint(baseFullEntropySeries, retainedStartMs)
        val fullSeriesEndIndex = upperBoundPoint(baseFullEntropySeries, domainEndMs)
        val retainedFullSeries = baseFullEntropySeries.subList(fullSeriesStartIndex, fullSeriesEndIndex)
        val filteredSeriesStartIndex = lowerBoundPoint(baseFilteredEntropySeries, retainedStartMs)
        val filteredSeriesEndIndex = upperBoundPoint(baseFilteredEntropySeries, domainEndMs)
        val retainedFilteredSeries = baseFilteredEntropySeries.subList(
            filteredSeriesStartIndex,
            filteredSeriesEndIndex
        )
        fullEntropySeries = appendIdleDecay(retainedFullSeries, nowMs)
        val filteredSeries = appendIdleDecay(retainedFilteredSeries, nowMs)

        val rangeStartBeforeClamp = selectedRangeStartMs
        val rangeEndBeforeClamp = selectedRangeEndMs
        if (!hasUserSelectedRange || selectedRangeStartMs == null || selectedRangeEndMs == null) {
            selectedRangeStartMs = retainedStartMs
            selectedRangeEndMs = domainEndMs
        } else {
            val start = selectedRangeStartMs!!
            val end = selectedRangeEndMs!!
            when {
                end < retainedStartMs -> {
                    // The selected history has completely rolled out. Return the selector to
                    // the live range so it cannot remain collapsed at the moving left edge.
                    hasUserSelectedRange = false
                    selectedRangeStartMs = retainedStartMs
                    selectedRangeEndMs = domainEndMs
                }
                start > domainEndMs -> {
                    selectedRangeStartMs = domainEndMs
                    selectedRangeEndMs = domainEndMs
                }
                else -> {
                    selectedRangeStartMs = start.coerceIn(retainedStartMs, domainEndMs)
                    selectedRangeEndMs = end.coerceIn(retainedStartMs, domainEndMs)
                    if (selectedRangeStartMs!! > selectedRangeEndMs!!) {
                        selectedRangeStartMs = retainedStartMs
                        selectedRangeEndMs = retainedStartMs
                    }
                }
            }
        }
        val rangeWasClamped = rangeStartBeforeClamp != selectedRangeStartMs ||
            rangeEndBeforeClamp != selectedRangeEndMs

        val elapsedMs = (nowMs - firstExchangeMs).coerceAtLeast(0L)
        val steppedSpanMs = ((elapsedMs + INITIAL_CHART_SPAN_MS - 1L) / INITIAL_CHART_SPAN_MS)
            .coerceAtLeast(1L) * INITIAL_CHART_SPAN_MS
        val chartIsRolling = elapsedMs >= historyWindowMs
        val chartStartMs = if (chartIsRolling) cutoffMs else firstExchangeMs
        val chartEndMs = if (chartIsRolling) nowMs else firstExchangeMs + minOf(steppedSpanMs, historyWindowMs)
        entropyChart.setData(
            filteredSeries,
            chartStartMs,
            maxOf(chartEndMs, chartStartMs + 1L),
            startedAtMs,
            selectedRangeStartMs,
            selectedRangeEndMs,
            getString(R.string.stats_no_entropy_data)
        )
        timelineSelector.setData(
            fullEntropySeries,
            retainedStartMs,
            domainEndMs,
            selectedRangeStartMs,
            selectedRangeEndMs
        )
        updateRangeCaption()
        if (refreshLog || retentionChanged || rangeWasClamped) {
            updateLogEntriesForRange()
        }
    }

    private fun appendIdleDecay(points: List<StatsEntropyPoint>, nowMs: Long): List<StatsEntropyPoint> {
        val last = points.lastOrNull() ?: return emptyList()
        if (nowMs <= last.timestampMs) return points
        val result = ArrayList<StatsEntropyPoint>(points.size + IDLE_DECAY_MAX_SAMPLES)
        result.addAll(points)
        val decayEndMs = minOf(nowMs, last.timestampMs + IDLE_DECAY_MAX_MS)
        var timestampMs = last.timestampMs + ENTROPY_SAMPLE_INTERVAL_MS
        while (timestampMs < decayEndMs) {
            val ageMs = timestampMs - last.timestampMs
            val value = (last.value * kotlin.math.exp(-ageMs / ENTROPY_DECAY_TIME_CONSTANT_MS)).toFloat()
            result.add(StatsEntropyPoint(timestampMs, value))
            timestampMs += ENTROPY_SAMPLE_INTERVAL_MS
        }
        if (nowMs > decayEndMs) {
            result.add(StatsEntropyPoint(decayEndMs, 0f))
            result.add(StatsEntropyPoint(nowMs, 0f))
        } else if (result.last().timestampMs < nowMs) {
            val ageMs = nowMs - last.timestampMs
            val value = (last.value * kotlin.math.exp(-ageMs / ENTROPY_DECAY_TIME_CONSTANT_MS)).toFloat()
            result.add(StatsEntropyPoint(nowMs, value))
        }
        return result
    }

    private fun lowerBoundLog(entries: List<LogEntry>, timestampMs: Long): Int {
        var low = 0
        var high = entries.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (entries[middle].ts < timestampMs) low = middle + 1 else high = middle
        }
        return low
    }

    private fun upperBoundLog(entries: List<LogEntry>, timestampMs: Long): Int {
        var low = 0
        var high = entries.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (entries[middle].ts <= timestampMs) low = middle + 1 else high = middle
        }
        return low
    }

    private fun lowerBoundPoint(points: List<StatsEntropyPoint>, timestampMs: Long): Int {
        var low = 0
        var high = points.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (points[middle].timestampMs < timestampMs) low = middle + 1 else high = middle
        }
        return low
    }

    private fun upperBoundPoint(points: List<StatsEntropyPoint>, timestampMs: Long): Int {
        var low = 0
        var high = points.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (points[middle].timestampMs <= timestampMs) low = middle + 1 else high = middle
        }
        return low
    }

    private fun buildEntropySeries(
        buckets: List<StatsEntropyBucket>,
        startedAtMs: Long
    ): List<StatsEntropyPoint> {
        val maximum = buckets.maxOfOrNull { it.average } ?: 0.0
        return buckets.map {
            StatsEntropyPoint(startedAtMs + it.elapsedMs,
                if (maximum > 0.0) (it.average / maximum).toFloat().coerceIn(0f, 1f) else 0f)
        }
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
        private const val ENTROPY_TICK_INTERVAL_MS = 500L
        private const val TOP_REQUESTS_LIMIT = 5
        private const val ENTROPY_SAMPLE_INTERVAL_MS = StatsEntropyAccumulator.SAMPLE_INTERVAL_MS
        private const val ENTROPY_DECAY_TIME_CONSTANT_MS = 5_000.0
        private const val IDLE_DECAY_MAX_MS = 30_000L
        private const val IDLE_DECAY_MAX_SAMPLES = 300
        private const val INITIAL_CHART_SPAN_MS = 30_000L
        private const val MIN_ENTROPY_HISTORY_MINUTES = 1
        private const val MAX_ENTROPY_HISTORY_MINUTES = 60
        private const val FOUR_COLUMN_MIN_WIDTH_DP = 400f
        private const val RECENT_LOG_TEXT_SIZE_SP = 12f
        private const val RECENT_LOG_HORIZONTAL_INSETS_DP = 36
        private const val MIN_LOG_CHARS_PER_LINE = 20
    }
}

private data class StatsEntropyPoint(
    val timestampMs: Long,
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
    private val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val chartPath = Path()
    private val fillPath = Path()
    private var linePoints: List<StatsEntropyPoint> = emptyList()
    private var sessionStartedAtMs = 0L
    private var domainStartMs: Long = 0L
    private var domainEndMs: Long = 1L
    private var selectedRangeStartMs: Long? = null
    private var selectedRangeEndMs: Long? = null
    private var emptyText = ""
    private var accentColor: Int = ContextCompat.getColor(context, R.color.sol_blue)
    private var labelColor: Int = ContextCompat.getColor(context, R.color.sol_base01)

    init {
        contentDescription = context.getString(R.string.stats_entropy)
    }

    fun setData(
        linePoints: List<StatsEntropyPoint>,
        domainStartMs: Long,
        domainEndMs: Long,
        sessionStartedAtMs: Long,
        rangeStartMs: Long?,
        rangeEndMs: Long?,
        emptyText: String
    ) {
        this.linePoints = linePoints
        this.domainStartMs = domainStartMs
        this.domainEndMs = maxOf(domainEndMs, domainStartMs + 1L)
        this.sessionStartedAtMs = sessionStartedAtMs
        selectedRangeStartMs = rangeStartMs
        selectedRangeEndMs = rangeEndMs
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

        drawTimeLabels(canvas, left, right, bottom, domainStart, domainEnd)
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
        return domainStartMs to domainEndMs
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

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun sp(value: Float): Float = android.util.TypedValue.applyDimension(
        android.util.TypedValue.COMPLEX_UNIT_SP,
        value,
        resources.displayMetrics
    )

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
        domainStartMs: Long,
        domainEndMs: Long,
        selectedStartMs: Long?,
        selectedEndMs: Long?
    ) {
        this.points = points
        this.domainStartMs = domainStartMs
        this.domainEndMs = maxOf(domainEndMs, domainStartMs + 1L)
        this.selectedStartMs = selectedStartMs ?: domainStartMs
        this.selectedEndMs = selectedEndMs ?: domainEndMs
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

        selectionPaint.color = ColorUtils.setAlphaComponent(accentColor, 42)
        val selectionRect = RectF(startX, top, endX, bottom)
        canvas.drawRoundRect(selectionRect, dp(7f), dp(7f), selectionPaint)
        handlePaint.color = accentColor
        selectionRect.set(startX - dp(4f), top, startX + dp(4f), bottom)
        canvas.drawRoundRect(selectionRect, dp(4f), dp(4f), handlePaint)
        selectionRect.set(endX - dp(4f), top, endX + dp(4f), bottom)
        canvas.drawRoundRect(selectionRect, dp(4f), dp(4f), handlePaint)
        linePaint.color = ContextCompat.getColor(context, android.R.color.white)
        linePaint.strokeWidth = dp(1.5f)
        canvas.drawLine(startX, top + dp(12f), startX, bottom - dp(12f), linePaint)
        canvas.drawLine(endX, top + dp(12f), endX, bottom - dp(12f), linePaint)
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        val domainStart = domainStartMs ?: return false
        val domainEnd = domainEndMs ?: return false
        if (domainEnd <= domainStart) return true
        val start = (selectedStartMs ?: domainStart).coerceIn(domainStart, domainEnd)
        val end = (selectedEndMs ?: domainEnd).coerceIn(start, domainEnd)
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
                val selectionWidth = (end - start).coerceAtLeast(1L)
                val minimumSpan = (span * MIN_RANGE_FRACTION).toLong()
                    .coerceAtLeast(1L)
                    .coerceAtMost(selectionWidth)
                val updated = when (dragMode) {
                    DragMode.START -> {
                        val latestAllowedStart = (end - minimumSpan).coerceAtLeast(domainStart)
                        val newStart = (start + delta).coerceIn(domainStart, latestAllowedStart)
                        newStart to end
                    }
                    DragMode.END -> {
                        val earliestAllowedEnd = (start + minimumSpan).coerceAtMost(domainEnd)
                        val newEnd = (end + delta).coerceIn(earliestAllowedEnd, domainEnd)
                        start to newEnd
                    }
                    DragMode.WINDOW -> {
                        val width = (end - start).coerceIn(1L, span)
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
