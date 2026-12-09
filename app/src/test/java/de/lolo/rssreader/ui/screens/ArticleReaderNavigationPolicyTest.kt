package de.lolo.rssreader.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * AUD2-01/FIX-004: Navigationsentscheidung des Readers.
 *
 * Vorher wurde das app-eigene Schema (rssreader-article://) VOR der isMainFrame-Pruefung
 * behandelt - ein Link in einem erlaubten HTTPS-Unterframe konnte damit eine externe Aktion
 * (Browserstart) ausloesen. Jetzt gilt: app-eigenes Schema nur im Hauptdokument.
 */
class ArticleReaderNavigationPolicyTest {

    private val articleScheme = "rssreader-article"

    @Test
    fun appEigenesSchemaImHauptdokumentOeffnetDenArtikel() {
        assertEquals(
            ReaderNavigationDecision.OPEN_ARTICLE,
            decideReaderNavigation(articleScheme, isMainFrame = true)
        )
    }

    @Test
    fun appEigenesSchemaAusUnterframeWirdBlockiert() {
        assertEquals(
            "Ein Unterframe darf keine externe Aktion ausloesen",
            ReaderNavigationDecision.BLOCK,
            decideReaderNavigation(articleScheme, isMainFrame = false)
        )
    }

    @Test
    fun normalerHttpsLinkOeffnetExternNurImHauptdokument() {
        assertEquals(
            ReaderNavigationDecision.OPEN_EXTERNAL,
            decideReaderNavigation("https", isMainFrame = true)
        )
    }

    @Test
    fun httpsLinkImUnterframeBleibtInDerWebView() {
        assertEquals(
            "Unterframe-Links navigieren nur im Frame, nicht in eine fremde App",
            ReaderNavigationDecision.ALLOW_IN_WEBVIEW,
            decideReaderNavigation("https", isMainFrame = false)
        )
    }

    @Test
    fun mailtoOeffnetExtern() {
        assertEquals(
            ReaderNavigationDecision.OPEN_EXTERNAL,
            decideReaderNavigation("mailto", isMainFrame = true)
        )
    }

    @Test
    fun gefaehrlicheSchemataImHauptdokumentWerdenBlockiert() {
        listOf("file", "content", "intent", "javascript", "vbscript", "data").forEach { scheme ->
            assertEquals(
                "Schema $scheme muss blockiert werden",
                ReaderNavigationDecision.BLOCK,
                decideReaderNavigation(scheme, isMainFrame = true)
            )
        }
    }

    @Test
    fun fehlendesSchemaLaesstDieWebViewEntscheiden() {
        assertEquals(
            ReaderNavigationDecision.ALLOW_IN_WEBVIEW,
            decideReaderNavigation(null, isMainFrame = true)
        )
    }
}
