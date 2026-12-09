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
    fun bildTapSchemaBrauchtJavaScript() {
        assertTrue(
            """<img src="rssreader-article://open?url=https%3A%2F%2Fexample.com%2Fbild.jpg">"""
                .requiresReaderJavaScript()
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
}
