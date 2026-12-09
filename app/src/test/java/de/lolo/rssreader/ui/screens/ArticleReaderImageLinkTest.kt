package de.lolo.rssreader.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * AUD2-01: Der Bild-Tipp im Reader darf nicht von JavaScript abhaengen.
 *
 * Frueher leitete ein eingebettetes Skript jeden Bild-Klick auf den Artikel um. Seit der
 * JavaScript-Pfad auf echte Sonderfaelle reduziert wurde, laeuft das Skript nicht mehr bei
 * jedem Artikel - der Bild-Tipp waere dann funktionslos. Deshalb steht jedes Bild jetzt in
 * einem Link auf das app-eigene Schema, den der WebViewClient ohne JavaScript abfaengt.
 */
class ArticleReaderImageLinkTest {

    private val articleTapUrl =
        "rssreader-article://open?url=https%3A%2F%2Fexample.com%2Fartikel"

    @Test
    fun bildOhneLinkWirdInArtikelLinkGewickelt() {
        val html = """<p>Text</p><img src="https://example.com/foto.jpg" alt="Foto">"""

        val result = wrapReaderImagesWithArticleLink(html, articleTapUrl)

        assertTrue("Bild muss im Artikel-Link stehen", result.contains("<a href=\"$articleTapUrl\">"))
        assertTrue(result.contains("foto.jpg"))
        assertTrue(result.contains("<p>Text</p>"))
    }

    @Test
    fun bildInBestehendemLinkBleibtUnveraendert() {
        val html =
            """<a href="https://example.com/quelle"><img src="https://example.com/foto.jpg"></a>"""

        val result = wrapReaderImagesWithArticleLink(html, articleTapUrl)

        assertEquals(
            "Bestehende Links duerfen nicht verschachtelt werden",
            0,
            Regex("rssreader-article").findAll(result).count()
        )
        assertTrue(result.contains("example.com/quelle"))
    }

    @Test
    fun mehrereBilderWerdenAlleGewickelt() {
        val html = """<img src="a.jpg"><img src="b.jpg"><img src="c.jpg">"""

        val result = wrapReaderImagesWithArticleLink(html, articleTapUrl)

        assertEquals(3, Regex("rssreader-article").findAll(result).count())
    }

    @Test
    fun ohneArtikelLinkBleibtHtmlUnveraendert() {
        val html = """<img src="a.jpg">"""

        assertEquals(html, wrapReaderImagesWithArticleLink(html, ""))
    }

    @Test
    fun ohneBildBleibtHtmlUnveraendert() {
        val html = """<p>Nur Text, kein Bild.</p>"""

        assertEquals(html, wrapReaderImagesWithArticleLink(html, articleTapUrl))
    }

    @Test
    fun bildHtmlBrauchtKeinJavaScriptMehr() {
        val html = """<p>Text</p><img src="https://example.com/foto.jpg">"""

        assertFalse(
            "Bilder allein duerfen kein JavaScript aktivieren",
            html.requiresReaderJavaScript()
        )
    }

    @Test
    fun artikelSchemaImHtmlBrauchtKeinJavaScript() {
        val html = """<a href="$articleTapUrl"><img src="a.jpg"></a>"""

        assertFalse(
            "Das app-eigene Schema wird vom WebViewClient behandelt",
            html.requiresReaderJavaScript()
        )
    }

    @Test
    fun sanitizeUndWrapErhaltenBildOhneEventHandler() {
        val sanitiert = sanitizeReaderBodyHtmlForTest(
            """<img src="https://example.com/foto.jpg" onerror="alert(1)">"""
        )

        val ergebnis = wrapReaderImagesWithArticleLink(sanitiert, articleTapUrl)

        assertFalse("EventHandler muss entfernt sein", ergebnis.contains("onerror", ignoreCase = true))
        assertTrue("Bild bleibt sichtbar", ergebnis.contains("foto.jpg"))
        assertTrue("Bild ist ein Artikel-Link", ergebnis.contains("rssreader-article://open"))
    }
}
