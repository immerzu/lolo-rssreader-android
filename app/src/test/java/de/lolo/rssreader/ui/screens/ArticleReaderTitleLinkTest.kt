package de.lolo.rssreader.ui.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * RSS-HOTFIX-002: Der blaue Artikeltitel im Reader muss den Originalartikel oeffnen.
 *
 * Befund: Der Titel-Link zeigte auf die Artikel-URL selbst. Die WebView wird mit genau dieser
 * URL als Basis geladen; ein Klick darauf ist fuer Chromium eine Navigation auf dasselbe
 * Dokument und loest deshalb keinen WebViewClient-Aufruf aus - der Browser ging nicht auf.
 * Belegt am 09.12.2026 auf ingo: Klick auf den Titel erzeugte weder ein Navigationslog noch
 * einen Browserstart.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ArticleReaderTitleLinkTest {

    private val articleLink =
        "https://propagandamelder-reloaded.de/2026/12/09/propagandameldungen-vom-9-dezember-2026/"

    @Test
    fun titelLinkZeigtNichtAufDieArtikelUrlSelbst() {
        val href = buildReaderTitleHref(articleLink, buildArticleTapUrl(articleLink))

        assertNotEquals(
            "Ein Klick auf dieselbe URL loest in der WebView keine Navigation aus",
            articleLink,
            href
        )
        assertEquals(
            "Der Titel-Link muss ueber das app-eigene Schema laufen",
            buildArticleTapUrl(articleLink),
            href
        )
    }

    @Test
    fun titelLinkNutztDasAppEigeneSchema() {
        val href = buildReaderTitleHref(articleLink, buildArticleTapUrl(articleLink))

        assertTrue(
            "Der Titel-Link muss vom WebViewClient behandelt werden koennen: $href",
            href.startsWith("rssreader-article://open?url=")
        )
    }

    @Test
    fun ohneArtikelTapUrlBleibtDerBisherigeLink() {
        assertEquals(
            "https://example.com/artikel?a=1&amp;b=2",
            buildReaderTitleHref("https://example.com/artikel?a=1&b=2", "")
        )
    }

    @Test
    fun titelLinkVomTypischenFeedArtikelIstNichtDieBasisUrl() {
        val baseUrl = resolveReaderWebViewBaseUrl(articleLink)

        assertNotEquals(
            "Der Titel-Link darf nicht mit der WebView-Basis-URL identisch sein",
            baseUrl,
            buildReaderTitleHref(articleLink, buildArticleTapUrl(articleLink))
        )
    }
}
