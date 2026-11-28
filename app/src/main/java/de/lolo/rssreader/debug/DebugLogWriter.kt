package de.lolo.rssreader.debug

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Schreibt Logzeilen in genau einem Hintergrund-Thread in eine Datei.
 *
 * Vorher lief jeder Dateizugriff synchron im aufrufenden Thread - beim Start und beim Scrollen
 * also im Main-Thread (RSS-PERF-001). Die Reihenfolge der Zeilen bleibt erhalten, weil eine
 * einzelne Warteschlange benutzt wird. [flush] wartet auf die Warteschlange (Absturz, Tests).
 */
internal class DebugLogWriter(
    private val fileProvider: () -> File?,
    private val maxBytes: Long = 256L * 1024L,
    private val flushTimeoutMs: Long = 2_000L
) {
    private val lock = Any()
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "rss-debug-log").apply { isDaemon = true }
    }

    fun append(text: String) {
        runCatching {
            executor.execute {
                synchronized(lock) {
                    runCatching {
                        rotateIfNeeded()
                        fileProvider()?.appendText(text)
                    }
                }
            }
        }
    }

    /**
     * Wie [append], aber der Text wird erst im Hintergrund-Thread erzeugt. Damit bleiben
     * teure Vorbereitungen (z. B. PackageManager-Abfragen) aus dem Startpfad (RSS-PERF-002).
     */
    fun appendLazy(textProvider: () -> String) {
        runCatching {
            executor.execute {
                synchronized(lock) {
                    runCatching {
                        rotateIfNeeded()
                        fileProvider()?.appendText(textProvider())
                    }
                }
            }
        }
    }

    fun flush() {
        val latch = CountDownLatch(1)
        runCatching {
            executor.execute { latch.countDown() }
            latch.await(flushTimeoutMs, TimeUnit.MILLISECONDS)
        }
    }

    private fun rotateIfNeeded() {
        val file = fileProvider() ?: return
        if (file.exists() && file.length() > maxBytes) {
            file.writeText("")
        } else if (!file.exists()) {
            file.createNewFile()
        }
    }
}
