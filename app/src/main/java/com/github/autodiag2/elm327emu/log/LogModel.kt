package com.github.autodiag2.elm327emu.log

import android.content.Context
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import com.github.autodiag2.elm327emu.SimSignal


enum class LogLevel(val value: Int) {
    NONE(0),
    ERROR(1),
    WARNING(2),
    INFO(3),
    DEBUG(4)
}

val LogLevel_DEFAULT = LogLevel.INFO

enum class LogEntryType {
    RECV, SENT, NONE
}

data class LogOccurrence(val id: Long, val timestampMs: Long)

data class LogEntry(
    val id: Long,
    val text: String,
    val level: LogLevel,
    val data: ByteArray,
    var serial: ByteArray,
    var match: Boolean = false,
    var count: Int = 0,
    val type: LogEntryType = LogEntryType.NONE,
    var pendingSignal: Pair<SimSignal, Double>? = null,
    val ts: Long = System.currentTimeMillis()
) {
    // The first occurrence is represented by ts and id. Allocate storage only for repeats.
    private var repeats: ArrayList<LogOccurrence>? = null

    @Synchronized
    fun addOccurrence(occurrence: LogOccurrence) {
        val list = repeats ?: ArrayList<LogOccurrence>().also { repeats = it }
        if (list.isEmpty() || list.last().timestampMs <= occurrence.timestampMs) {
            list.add(occurrence)
        } else {
            // Wall-clock adjustments can make a new timestamp precede an older one.
            val index = list.binarySearchBy(occurrence.timestampMs) { it.timestampMs }
            list.add(if (index < 0) -index - 1 else index + 1, occurrence)
        }
    }

    @Synchronized
    fun hasOccurrenceSince(startMs: Long): Boolean =
        ts >= startMs || (repeats?.lastOrNull()?.timestampMs ?: Long.MIN_VALUE) >= startMs

    @Synchronized
    fun occurrencesInRange(startMs: Long, endMs: Long): List<LogOccurrence> {
        val result = ArrayList<LogOccurrence>()
        if (ts in startMs..endMs) result.add(LogOccurrence(id, ts))
        val list = repeats ?: return result
        var low = 0
        var high = list.size
        while (low < high) {
            val middle = (low + high) ushr 1
            if (list[middle].timestampMs < startMs) low = middle + 1 else high = middle
        }
        while (low < list.size && list[low].timestampMs <= endMs) result.add(list[low++])
        return result
    }

    companion object {
        fun dataLogFormat(
            data: ByteArray,
            length: Int = data.size,
            charsPerLine: Int = 10
        ): String {
            val sb = StringBuilder()
            val indent = 1
            val asciiSeparator = 2
            val usable = charsPerLine - indent - asciiSeparator
            val bytesPerLine = (usable / 4).coerceIn(4, 64)
            for (i in 0 until length step bytesPerLine) {
                sb.append(" ")
                val lineEnd = minOf(i + bytesPerLine, length)
                for (j in i until i + bytesPerLine) {
                    if (j < lineEnd) {
                        sb.append(String.format("%02X ", data[j]))
                    } else {
                        sb.append("   ")
                    }
                }
                sb.append("  ")
                formatDataToString(sb, data, length, i, lineEnd)
                sb.append("\n")
            }
            return sb.toString()
        }

        fun formatDataToString(
            sb: StringBuilder,
            data: ByteArray,
            length: Int = data.size,
            start_i: Int = 0,
            lineEnd: Int = length
        ) {
            for (j in start_i until lineEnd) {
                val b = data[j].toInt() and 0xFF
                val c = if (b in 32..126) b.toChar() else '.'
                sb.append(c)
            }
        }
    }
}

class LogRepository(private val context: Context) {
    public val buffer = ArrayList<LogEntry>()
    private val mutex = Mutex()
    private var counter = 0L
    val prefs by lazy { context.getSharedPreferences("app_prefs", Context.MODE_PRIVATE) }

    companion object {
        const val PREF_LOG_GROUP = "log_exchange_dup_search"
        const val PREF_LOG_GROUP_DEFAULT = false
    }

    data class AppendResult(
        val entry: LogEntry,
        val inserted: Boolean,
        val deleted: LogEntry?,
        val modified: LogEntry?
    )

    private fun samePayload(first: LogEntry, second: LogEntry): Boolean {
        if (first.data.isNotEmpty() || second.data.isNotEmpty()) {
            return first.data.contentEquals(second.data)
        }
        if (first.serial.isNotEmpty() || second.serial.isNotEmpty()) {
            return first.serial.contentEquals(second.serial)
        }
        return first.text == second.text
    }

    private fun samePayload(
        entry: LogEntry,
        data: ByteArray?,
        dataLength: Int,
        serial: ByteArray?,
        serialLength: Int,
        text: String
    ): Boolean {
        val incomingData = data?.copyOf(dataLength) ?: ByteArray(0)
        if (entry.data.isNotEmpty() || incomingData.isNotEmpty()) {
            return entry.data.contentEquals(incomingData)
        }
        val incomingSerial = serial?.copyOf(serialLength) ?: ByteArray(0)
        if (entry.serial.isNotEmpty() || incomingSerial.isNotEmpty()) {
            return entry.serial.contentEquals(incomingSerial)
        }
        return entry.text == text
    }

    suspend fun append(
        text: String,
        level: LogLevel = LogLevel.DEBUG,
        data: ByteArray? = null,
        size_used: Int = data?.size ?: 0,
        serial: ByteArray? = null,
        serial_size: Int = serial?.size ?: 0,
        type: LogEntryType = LogEntryType.NONE,
        pendingSignal: Pair<SimSignal, Double>? = null,
        ignoreCurrentLogLevel: Boolean = false
    ): AppendResult? {
        val currentLevel = prefs.getInt("log_level", LogLevel_DEFAULT.ordinal)
        if (!ignoreCurrentLogLevel && currentLevel < level.ordinal) return null
        return mutex.withLock {
            var entry: LogEntry? = null
            var deleted: LogEntry? = null
            var modified: LogEntry? = null
            if (prefs.getBoolean(PREF_LOG_GROUP, PREF_LOG_GROUP_DEFAULT) &&
                type == LogEntryType.SENT &&
                buffer.size >= 3
            ) {
                var exchanges = 0
                var currentRecv: LogEntry? = null
                var currentRecvIdx = -1
                for (i in buffer.size - 1 downTo 1) {
                    if (buffer[i].type == LogEntryType.RECV) {
                        currentRecv = buffer[i]
                        currentRecvIdx = i
                        break
                    }
                }
                if (currentRecv != null) {
                    for (i in currentRecvIdx - 1 downTo 0) {
                        if (buffer[i].type != LogEntryType.RECV) {
                            continue
                        }
                        var sent_idx = -1
                        for (idx in (i + 1) until currentRecvIdx) {
                            if (buffer[idx].type == LogEntryType.SENT) {
                                sent_idx = idx
                                break
                            } else if (buffer[idx].type == LogEntryType.RECV) {
                                break
                            }
                        }
                        if (sent_idx == -1) {
                            continue
                        }
                        exchanges++
                        if (exchanges > prefs.getInt("log_exchange_dup_search_depth", 10)) {
                            break
                        }
                        val previousRecv = buffer[i]
                        val previousSent = buffer[sent_idx]
                        if (samePayload(previousRecv, currentRecv) &&
                            samePayload(previousSent, data, size_used, serial, serial_size, text)
                        ) {
                            deleted = buffer.removeAt(currentRecvIdx)
                            previousRecv.count++
                            previousRecv.addOccurrence(LogOccurrence(currentRecv.id, currentRecv.ts))
                            modified = previousRecv
                            entry = previousSent
                            if (pendingSignal != null) {
                                entry.pendingSignal = pendingSignal
                            }
                            break
                        }
                    }
                }
            }
            val inserted = entry == null
            if (entry == null) {
                entry = LogEntry(
                    id = counter++,
                    text = text,
                    level = level,
                    data = data?.copyOf(size_used) ?: ByteArray(0),
                    serial = serial?.copyOf(serial_size) ?: ByteArray(0),
                    type = type,
                    pendingSignal = pendingSignal
                )
                buffer.add(entry)
            }
            entry.count++
            if (!inserted && type == LogEntryType.SENT) {
                entry.addOccurrence(LogOccurrence(counter++, System.currentTimeMillis()))
            }
            AppendResult(entry, inserted, deleted, modified)
        }
    }

    suspend fun clear() {
        mutex.withLock {
            buffer.clear()
        }
    }

    suspend fun snapshot(): List<LogEntry> {
        return mutex.withLock {
            buffer.toList()
        }
    }

    /** Expand grouped exchanges so replay retains the time of every occurrence. */
    suspend fun replayEntries(): List<LogEntry> = mutex.withLock {
        val exchanges = ArrayList<LogEntry>()
        for (entry in buffer) {
            if (entry.type == LogEntryType.NONE) continue
            for (occurrence in entry.occurrencesInRange(Long.MIN_VALUE, Long.MAX_VALUE)) {
                exchanges.add(entry.copy(
                    id = occurrence.id,
                    ts = occurrence.timestampMs,
                    serial = entry.serial.copyOf()
                ))
            }
        }
        exchanges.sortBy { it.id }
        exchanges
    }

    fun snapshotUnsafe(): List<LogEntry> {
        return if (mutex.tryLock()) {
            try {
                buffer.toList()
            } finally {
                mutex.unlock()
            }
        } else {
            emptyList()
        }
    }

    private fun decodeHexAscii(data: ByteArray, length: Int): ByteArray? {
        val out = ArrayList<Byte>()
        var hi = -1
        fun hex(c: Int): Int = when (c) {
            in '0'.code..'9'.code -> c - '0'.code
            in 'A'.code..'F'.code -> c - 'A'.code + 10
            in 'a'.code..'f'.code -> c - 'a'.code + 10
            else -> -1
        }
        for (i in 0 until length) {
            val b = data[i].toInt() and 0xff
            when (b) {
                '\r'.code, '\n'.code, ' '.code, '>'.code -> continue
            }
            val v = hex(b)
            if (v < 0) {
                return null
            }
            if (hi < 0) {
                hi = v
            } else {
                out += ((hi shl 4) or v).toByte()
                hi = -1
            }
        }
        if (hi >= 0) {
            return null
        }
        return out.toByteArray()
    }

    suspend fun logData(
        type: LogEntryType,
        data: ByteArray,
        length: Int = data.size,
        pendingSignal: Pair<SimSignal, Double>? = null
    ): AppendResult? {
        val binary = decodeHexAscii(data, length) ?: ByteArray(0)
        return append(
            "",
            LogLevel.INFO,
            binary,
            binary.size,
            data,
            length,
            type,
            pendingSignal
        )
    }
}
