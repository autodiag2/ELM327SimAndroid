package com.github.autodiag2.elm327emu.log

import android.content.Context
import com.github.autodiag2.elm327emu.SimSignal
import com.github.autodiag2.elm327emu.log.LogRepository.AppendResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

private const val RECEIVE_DISPLAY_DELAY_MS = 45L
private const val SNAPSHOT_OBSERVER_INTERVAL_MS = 250L

class LogController(private val context: Context) {

    val model = LogRepository(context)
    var view: LogView? = null
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val operations = Channel<LogOperation>(Channel.UNLIMITED)
    private val snapshotObservers = CopyOnWriteArrayList<(List<LogEntry>) -> Unit>()
    private val snapshotRefreshScheduled = AtomicBoolean(false)
    var filename = "elm327emu_log.txt"
    private val pendingSignalMutex = Mutex()
    var pendingSignal: Pair<SimSignal, Double>? = null
        set(value) {
            field = value
        }

    private sealed class LogOperation {
        data class Append(
            val text: Any,
            val level: LogLevel,
            val data: ByteArray?,
            val serial: ByteArray?,
            val type: LogEntryType,
            val ignoreCurrentLogLevel: Boolean
        ) : LogOperation()

        data class Data(
            val type: LogEntryType,
            val data: ByteArray
        ) : LogOperation()

        data class Refresh(val result: AppendResult?) : LogOperation()
        object FlushPendingView : LogOperation()
        object Clear : LogOperation()
    }

    private val pendingViewResults = mutableListOf<AppendResult>()
    private var pendingViewFlushScheduled = false

    init {
        scope.launch {
            for (operation in operations) {
                try {
                    when (operation) {
                        is LogOperation.Append -> processAppend(operation)
                        is LogOperation.Data -> processData(operation)
                        is LogOperation.Refresh -> {
                            if (operation.result == null) {
                                refreshView(entries = model.snapshot())
                            } else {
                                refreshView(result = operation.result)
                            }
                        }
                        LogOperation.FlushPendingView -> flushPendingViewResults()
                        LogOperation.Clear -> {
                            pendingViewResults.clear()
                            pendingViewFlushScheduled = false
                            model.clear()
                            refreshView(entries = emptyList())
                            scheduleSnapshotObserverRefresh()
                        }
                    }
                } catch (e: Exception) {
                    android.util.Log.e("LogController", "Failed to process log operation", e)
                }
            }
        }
    }

    suspend fun setPendingSignal(signal: Pair<SimSignal, Double>?) {
        pendingSignalMutex.withLock {
            pendingSignal = signal
        }
    }

    fun append(
        text: Any,
        level: LogLevel = LogLevel.DEBUG,
        data: ByteArray? = null,
        size_used: Int = data?.size ?: 0,
        serial: ByteArray? = null,
        serial_size: Int = serial?.size ?: 0,
        type: LogEntryType = LogEntryType.NONE,
        ignoreCurrentLogLevel: Boolean = false
    ) {
        operations.trySend(
            LogOperation.Append(
                text,
                level,
                data?.copyOf(size_used),
                serial?.copyOf(serial_size),
                type,
                ignoreCurrentLogLevel
            )
        )
    }

    fun logData(
        type: LogEntryType,
        data: ByteArray,
        length: Int = data.size
    ) {
        operations.trySend(
            LogOperation.Data(
                type,
                data.copyOf(length)
            )
        )
    }

    private suspend fun processAppend(operation: LogOperation.Append) {
        val decodedText = when (val text = operation.text) {
            is Int -> context.getString(text)
            is String -> text
            else -> ""
        }
        val signal = if (operation.type == LogEntryType.SENT) {
            pendingSignalMutex.withLock {
                this@LogController.pendingSignal.also {
                    this@LogController.pendingSignal = null
                }
            }
        } else {
            null
        }
        val result = model.append(
            decodedText,
            operation.level,
            operation.data,
            operation.data?.size ?: 0,
            operation.serial,
            operation.serial?.size ?: 0,
            operation.type,
            signal,
            ignoreCurrentLogLevel = operation.ignoreCurrentLogLevel
        )
        if (result != null) {
            refreshView(result)
            scheduleSnapshotObserverRefresh()
        }
    }

    private suspend fun processData(operation: LogOperation.Data) {
        val signal = if (operation.type == LogEntryType.SENT) {
            pendingSignalMutex.withLock {
                this@LogController.pendingSignal.also {
                    this@LogController.pendingSignal = null
                }
            }
        } else {
            null
        }
        val result = model.logData(
            operation.type,
            operation.data,
            operation.data.size,
            signal
        )
        if (result != null) {
            refreshView(result)
            scheduleSnapshotObserverRefresh()
        }
    }

    fun addSnapshotObserver(observer: (List<LogEntry>) -> Unit) {
        snapshotObservers.addIfAbsent(observer)
        scope.launch {
            val entries = model.snapshot()
            withContext(Dispatchers.Main.immediate) {
                if (snapshotObservers.contains(observer)) observer(entries)
            }
        }
    }

    fun removeSnapshotObserver(observer: (List<LogEntry>) -> Unit) {
        snapshotObservers.remove(observer)
    }

    private fun scheduleSnapshotObserverRefresh() {
        if (snapshotObservers.isEmpty() || !snapshotRefreshScheduled.compareAndSet(false, true)) return
        scope.launch {
            delay(SNAPSHOT_OBSERVER_INTERVAL_MS)
            snapshotRefreshScheduled.set(false)
            val entries = model.snapshot()
            withContext(Dispatchers.Main.immediate) {
                snapshotObservers.forEach { observer -> observer(entries) }
            }
        }
    }

    fun clear() {
        operations.trySend(LogOperation.Clear)
    }

    fun logAsText(): String {
        return model.snapshotUnsafe().joinToString("\n") {
            if (it.text.isNotEmpty()) it.text
            else LogEntry.dataLogFormat(
                it.serial,
                it.serial.size,
                view?.logAdapter?.charsPerLine ?: 80
            )
        }
    }

    fun save() {
        val currentView = view ?: return
        currentView.modelText = logAsText()
        currentView.save(filename)
    }

    fun download() {
        val currentView = view ?: return
        scope.launch {
            val file = File(context.getExternalFilesDir(null), filename)
            file.writeText(logAsText())
            currentView.onDownload(filename)
        }
    }

    fun refresh(result: AppendResult? = null) {
        operations.trySend(LogOperation.Refresh(result))
    }

    private suspend fun refreshView(
        result: AppendResult? = null,
        entries: List<LogEntry>? = null
    ) {
        if (result != null && entries == null) {
            queueViewResult(result)
            return
        }
        if (entries != null) {
            pendingViewResults.clear()
            pendingViewFlushScheduled = false
        }
        val currentView = view ?: return
        withContext(Dispatchers.Main.immediate) {
            if (this@LogController.view === currentView) {
                currentView.refresh(result, entries)
            }
        }
    }

    private suspend fun queueViewResult(result: AppendResult) {
        result.deleted?.let { deleted ->
            pendingViewResults.removeAll { pending ->
                pending.inserted && pending.entry.type == LogEntryType.RECV && pending.entry.id == deleted.id
            }
        }
        pendingViewResults.add(result)

        val receiveIsPending = pendingViewResults.any {
            it.inserted && it.entry.type == LogEntryType.RECV
        }
        if (!receiveIsPending) {
            flushPendingViewResults()
        } else if (!pendingViewFlushScheduled) {
            pendingViewFlushScheduled = true
            scope.launch {
                delay(RECEIVE_DISPLAY_DELAY_MS)
                operations.send(LogOperation.FlushPendingView)
            }
        }
    }

    private suspend fun flushPendingViewResults() {
        pendingViewFlushScheduled = false
        if (pendingViewResults.isEmpty()) return
        val results = pendingViewResults.toList()
        pendingViewResults.clear()
        val currentView = view ?: return
        withContext(Dispatchers.Main.immediate) {
            if (this@LogController.view === currentView) {
                results.forEach { currentView.refresh(it) }
            }
        }
    }

    fun onSearchChanged(text: String) {
        val currentView = view ?: return
        currentView.search(text)
    }

    fun attachView(view: LogView) {
        this.view = view
        view.onSearchChanged = ::onSearchChanged
        view.onWidthChanged = {
            if (this.view === view) {
                view.refreshSearch()
            }
        }
        refresh()
    }

    fun detachView() {
        val currentView = view ?: return
        currentView.cancelSearch()
        currentView.onSearchChanged = null
        currentView.onWidthChanged = null
        view = null
    }
}
