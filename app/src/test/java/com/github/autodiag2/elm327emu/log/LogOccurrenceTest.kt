package com.github.autodiag2.elm327emu.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogOccurrenceTest {
    private fun entry() = LogEntry(
        id = 1, text = "", level = LogLevel.INFO,
        data = byteArrayOf(), serial = byteArrayOf(),
        type = LogEntryType.RECV, ts = 100
    )

    @Test
    fun repeatedExchangeAppearsWhenOriginalIsOutsideRange() {
        val entry = entry()
        entry.addOccurrence(LogOccurrence(2, 200))
        entry.addOccurrence(LogOccurrence(3, 300))

        assertEquals(listOf(LogOccurrence(2, 200)), entry.occurrencesInRange(150, 250))
        assertEquals(listOf(LogOccurrence(1, 100), LogOccurrence(2, 200)),
            entry.occurrencesInRange(100, 200))
        assertTrue(entry.hasOccurrenceSince(300))
        assertFalse(entry.hasOccurrenceSince(301))
    }

    @Test
    fun handlesOutOfOrderTimestamps() {
        val entry = entry()
        entry.addOccurrence(LogOccurrence(3, 300))
        entry.addOccurrence(LogOccurrence(2, 200))
        assertEquals(listOf(LogOccurrence(2, 200), LogOccurrence(3, 300)),
            entry.occurrencesInRange(150, 350))
    }
}
