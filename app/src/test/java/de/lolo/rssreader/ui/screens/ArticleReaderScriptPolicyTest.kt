package de.lolo.rssreader.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AUD2-01: JavaScript im Reader nur noch fuer Funktionen, die es wirklich brauchen.
 *
 * Vorher genuegte ein einziger `href="http` im Artikel, um JavaScript einzuschalten - praktisch
 * jeder Feed-Artikel. Normale Links laufen ohne JavaScript ueber `shouldOverrideUrlLoading`.
 */
class ArticleReaderScriptPolicyTest {

    @Test
    fun normalerHttpLinkBrauchtKeinJavaScript() {
        val html = """<p>Text</p><a href="https://example.com/artikel">Weiterlesen</a>"""

        assertFalse(
            "Normale Links muessen ohne JavaScript funktionieren",
            html.requiresReaderJavaScript()
        )
    }

    @Test
    fun relativerLinkBrauchtKeinJavaScript() {
        assertFalse(
            """<a href="/artikel/123">Relativ</a>""".requiresReaderJavaScript()
        )
    }

    @Test
    fun artikelSchemaBrauchtKeinJavaScript() {
        // AUD2-01/FIX-003: Das app-eigene Schema wird im HTML als Link erzeugt und vom
        // WebViewClient behandelt - JavaScript ist dafuer nicht noetig.
        assertFalse(
            """<a href="rssreader-article://open?url=https%3A%2F%2Fexample.com">
                <img src="https://example.com/bild.jpg"></a>""".requiresReaderJavaScript()
        )
    }

    @Test
    fun fragmentLinkBrauchtJavaScript() {
        assertTrue("""<a href="#abschnitt">Springen</a>""".requiresReaderJavaScript())
    }

    @Test
    fun mailtoLinkBrauchtJavaScript() {
        assertTrue("""<a href="mailto:redaktion@example.com">Mail</a>""".requiresReaderJavaScript())
    }

    @Test
    fun twitterEmbedBrauchtJavaScript() {
        assertTrue(
            """<script async src="https://platform.twitter.com/widgets.js"></script>"""
                .requiresReaderJavaScript()
        )
    }

    @Test
    fun leererInhaltBrauchtKeinJavaScript() {
        assertFalse("".requiresReaderJavaScript())
        assertFalse("<p>Nur Text.</p>".requiresReaderJavaScript())
    }

    @Test
    fun eingebettetesVideoBrauchtJavaScript() {
        // RSS-HOTFIX-002: Ohne JavaScript zeigt der YouTube-Player nur
        // "Ein Fehler ist aufgetreten ... aktiviere JavaScript".
        assertTrue(
            """<iframe src="https://www.youtube.com/embed/OuSyeDNHzbw" allowfullscreen></iframe>"""
                .requiresReaderJavaScript()
        )
    }

    @Test
    fun videoEmbedObjectBrauchenJavaScript() {
        assertTrue("""<video src="https://example.com/v.mp4"></video>""".requiresReaderJavaScript())
        assertTrue("""<embed src="https://example.com/m.swf">""".requiresReaderJavaScript())
        assertTrue("""<object data="https://example.com/o"></object>""".requiresReaderJavaScript())
    }

    @Test
    fun medienAlsTextOhneTagBrauchenKeinJavaScript() {
        assertFalse(
            """<p>Hier steht nur das Wort iframe und video im Text.</p>"""
                .requiresReaderJavaScript()
        )
    }

    @Test
    fun entfernterIframeBrauchtKeinJavaScript() {
        // Nach dem Sanitizer ist ein data:-iframe gar nicht mehr im HTML - dann braucht der
        // bereinigte Inhalt auch kein JavaScript.
        val sanitized = sanitizeReaderBodyHtmlForTest(
            """<iframe src="data:text/html,<script>alert(1)</script>"></iframe>"""
        )

        assertFalse(sanitized.requiresReaderJavaScript())
    }
}
