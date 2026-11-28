package de.lolo.rssreader.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * RSS-PERF-001: Logzeilen werden in einem Hintergrund-Thread geschrieben statt synchron im
 * aufrufenden Thread. Reihenfolge und Vollstaendigkeit muessen erhalten bleiben.
 *
 * Der Test prueft den Schreiber direkt (ohne Singleton), damit er unabhaengig von der
 * Testreihenfolge bleibt.
 */
class DebugLogWriterTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun schreibtZeilenNachFlushInReihenfolge() {
        val file = File(temporaryFolder.root, "rss-reader-debug.log")
        val writer = DebugLogWriter(fileProvider = { file })

        writer.append("erste Zeile\n")
        writer.append("zweite Zeile\n")
        writer.flush()

        val content = file.readText()
        assertTrue("Datei wurde nicht angelegt", file.exists())
        val first = content.indexOf("erste Zeile")
        val second = content.indexOf("zweite Zeile")
        assertTrue("erste Zeile fehlt", first >= 0)
        assertTrue("zweite Zeile fehlt", second >= 0)
        assertTrue("Reihenfolge vertauscht", first < second)
    }

    @Test
    fun legtFehlendeDateiAn() {
        val file = File(temporaryFolder.root, "neu.log")
        val writer = DebugLogWriter(fileProvider = { file })
        assertTrue("Datei darf vorher nicht existieren", !file.exists())

        writer.append("zeile\n")
        writer.flush()

        assertEquals("zeile\n", file.readText())
    }

    @Test
    fun leertZuGrosseDateiVorDemSchreiben() {
        val file = File(temporaryFolder.root, "gross.log")
        file.writeText("x".repeat(2048))
        val writer = DebugLogWriter(fileProvider = { file }, maxBytes = 1024L)

        writer.append("frisch\n")
        writer.flush()

        assertEquals("frisch\n", file.readText())
    }

    @Test
    fun flushOhneEintraegeBlockiertNicht() {
        val file = File(temporaryFolder.root, "leer.log")
        val writer = DebugLogWriter(fileProvider = { file })
        writer.flush()
        writer.flush()
    }

    @Test
    fun fehlendesZielSchreibtNichtsUndWirftNicht() {
        val writer = DebugLogWriter(fileProvider = { null })
        writer.append("zeile\n")
        writer.flush()
    }

    @Test
    fun appendLazyErzeugtTextImHintergrundUndHaeltDieReihenfolge() {
        val file = File(temporaryFolder.root, "lazy.log")
        val writer = DebugLogWriter(fileProvider = { file })
        val callerThread = Thread.currentThread().name
        var providerThread = ""

        writer.append("erste\n")
        writer.appendLazy {
            providerThread = Thread.currentThread().name
            "zweite\n"
        }
        writer.flush()

        val content = file.readText()
        assertTrue("Reihenfolge vertauscht: $content", content.indexOf("erste") < content.indexOf("zweite"))
        assertTrue("Text wurde im Aufrufer-Thread erzeugt", providerThread != callerThread)
        assertEquals("rss-debug-log", providerThread)
    }
}
