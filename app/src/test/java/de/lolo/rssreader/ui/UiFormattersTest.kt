package de.lolo.rssreader.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * RSS-DUP-001-014: gemeinsame relative Zeitformatierung mit optionalem Label.
 * Nur der Null-Fall ist ohne Android-Laufzeit pruefbar (kein DateUtils-Aufruf).
 */
class UiFormattersTest {

    @Test
    fun nullTimestampUsesDefaultNeverLabel() {
        assertEquals("nie", formatRelativeTime(null))
    }

    @Test
    fun nullTimestampUsesCustomNeverLabel() {
        assertEquals("noch nie", formatRelativeTime(null, neverLabel = "noch nie"))
    }

    /**
     * RSS-PERF-001: Der Formatter wird wiederverwendet. Das Ergebnis muss unveraendert dem
     * bisherigen Muster entsprechen und darf sich zwischen Aufrufen nicht unterscheiden.
     */
    @Test
    fun feedUpdatedAtKeepsPatternAcrossRepeatedCalls() {
        val timestamp = 1_700_000_000_000L

        val first = formatFeedUpdatedAt(timestamp)
        val second = formatFeedUpdatedAt(timestamp)

        assertEquals(first, second)
        assertEquals(true, Regex("""\d{2}\.\d{2}\.\d{2} \d{2}:\d{2}""").matches(first))
    }

    @Test
    fun feedUpdatedAtIsSafeFromMultipleThreads() {
        val timestamp = 1_700_000_000_000L
        val expected = formatFeedUpdatedAt(timestamp)
        val failures = java.util.concurrent.atomic.AtomicInteger(0)
        val threads = (1..4).map {
            Thread {
                repeat(200) {
                    if (formatFeedUpdatedAt(timestamp) != expected) {
                        failures.incrementAndGet()
                    }
                }
            }
        }

        threads.forEach { it.start() }
        threads.forEach { it.join() }

        assertEquals(0, failures.get())
    }

    @Test
    fun nullFeedTimestampUsesNever() {
        assertEquals("nie", formatFeedUpdatedAt(null))
    }
}
