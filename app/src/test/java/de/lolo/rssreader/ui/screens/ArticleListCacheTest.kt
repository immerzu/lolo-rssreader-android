package de.lolo.rssreader.ui.screens

import de.lolo.rssreader.data.db.ArticleListItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RSS-FIX-004/005: Zwischenspeicher der Artikelliste.
 *
 * Der Schluessel beschreibt den Abfragekontext (Feed, Filter, Sortierung) ohne Paging-Limit.
 * Ein spaet eintreffendes Vorabladen darf keinen neueren Flow-Stand ueberschreiben, und der
 * Speicher bleibt auf eine Seite begrenzt.
 */
class ArticleListCacheTest {

    private val feedId = 7L

    private fun item(id: Long, read: Boolean = false) = ArticleListItem(
        id = id,
        feedId = feedId,
        title = "Artikel $id",
        link = "https://example.com/$id",
        publishedAt = id,
        plainText = "Text $id",
        isRead = read,
        isFavorite = false
    )

    private fun key(unreadOnly: Boolean = false, newestFirst: Boolean = true, feed: Long = feedId) =
        ArticleListQueryKey(feedId = feed, unreadOnly = unreadOnly, newestFirst = newestFirst)

    @After
    fun tearDown() {
        ArticleListScreenArticleCache.clear()
    }

    @Test
    fun vorabGeladeneListeWirdFuerDenGleichenKontextGeliefert() {
        val articles = listOf(item(1), item(2))
        ArticleListScreenArticleCache.putIfAbsent(key(), articles)

        assertEquals(articles, ArticleListScreenArticleCache.get(key()))
    }

    @Test
    fun spaetesVorabladenUeberschreibtNeuerenFlowStandNicht() {
        val flowStand = listOf(item(10), item(11))
        ArticleListScreenArticleCache.put(key(), flowStand)

        // Vorabladen endet nach dem Flow und traegt aeltere Daten.
        ArticleListScreenArticleCache.putIfAbsent(key(), listOf(item(1)))

        assertEquals(
            "Ein spaetes Vorabladen darf den neueren Stand nicht ersetzen",
            flowStand,
            ArticleListScreenArticleCache.get(key())
        )
    }

    @Test
    fun vorabladenFuerAnderenFeedErsetztDenStand() {
        ArticleListScreenArticleCache.putIfAbsent(key(feed = 7L), listOf(item(1)))
        ArticleListScreenArticleCache.putIfAbsent(key(feed = 8L), listOf(item(2)))

        assertEquals(listOf(2L), ArticleListScreenArticleCache.get(key(feed = 8L)).map { it.id })
        assertTrue(ArticleListScreenArticleCache.get(key(feed = 7L)).isEmpty())
    }

    @Test
    fun schnellerFeedwechselZeigtKeineFremdArtikel() {
        ArticleListScreenArticleCache.put(key(feed = 7L), listOf(item(1), item(2)))

        assertTrue(
            "Ein anderer Feed darf nie den Stand des vorigen Feeds sehen",
            ArticleListScreenArticleCache.get(key(feed = 8L)).isEmpty()
        )
    }

    @Test
    fun filterwechselLiefertKeineUngefiltertenArtikel() {
        ArticleListScreenArticleCache.put(key(unreadOnly = false), listOf(item(1), item(2, read = true)))

        assertTrue(
            "Nach dem Umschalten auf 'nur ungelesene' darf der ungefilterte Stand nicht erscheinen",
            ArticleListScreenArticleCache.get(key(unreadOnly = true)).isEmpty()
        )
    }

    @Test
    fun sortierwechselLiefertKeinenAltenStand() {
        ArticleListScreenArticleCache.put(key(newestFirst = true), listOf(item(1)))

        assertTrue(ArticleListScreenArticleCache.get(key(newestFirst = false)).isEmpty())
    }

    @Test
    fun cacheIstAufDieErsteSeiteBegrenzt() {
        val many = (1L..250L).map { item(it) }
        ArticleListScreenArticleCache.put(key(), many)

        assertEquals(
            "Der Zwischenspeicher darf nicht mit dem Paging-Limit wachsen",
            ARTICLE_LIST_CACHE_MAX,
            ArticleListScreenArticleCache.get(key()).size
        )
    }

    @Test
    fun clearEntferntDenStand() {
        ArticleListScreenArticleCache.put(key(), listOf(item(1)))
        ArticleListScreenArticleCache.clear()

        assertTrue(ArticleListScreenArticleCache.get(key()).isEmpty())
    }

    @Test
    fun ladezustandNurOhneJedeDatenquelle() {
        val loaded = listOf(item(1))

        assertTrue(
            "Ohne Flow-Emission und ohne Zwischenstand muss ein Ladezustand erscheinen",
            shouldShowArticleListLoading(observedArticles = null, visibleArticles = emptyList())
        )
        assertFalse(
            "Ein vorab geladener Stand ist kein Ladezustand",
            shouldShowArticleListLoading(observedArticles = null, visibleArticles = loaded)
        )
        assertFalse(
            "Ein tatsaechlich leerer Feed ist kein Ladezustand",
            shouldShowArticleListLoading(observedArticles = emptyList(), visibleArticles = emptyList())
        )
        assertFalse(
            "Vorhandene Artikel sind kein Ladezustand",
            shouldShowArticleListLoading(observedArticles = loaded, visibleArticles = loaded)
        )
    }

    @Test
    fun favoritenGeltenErstNachGeladenerListeAlsLeer() {
        assertFalse(
            "Der initiale Zaehlerwert 0 darf keinen Leerzustand ausloesen",
            shouldShowFavoritesEmpty(observedArticles = null, visibleArticles = emptyList(), totalArticleCount = 0)
        )
        assertFalse(
            "Ohne bestaetigte Zaehlung kein Leerzustand",
            shouldShowFavoritesEmpty(observedArticles = emptyList(), visibleArticles = emptyList(), totalArticleCount = null)
        )
        assertTrue(
            "Leere Favoritenliste mit bestaetigter 0 ist der echte Leerzustand",
            shouldShowFavoritesEmpty(observedArticles = emptyList(), visibleArticles = emptyList(), totalArticleCount = 0)
        )
        assertFalse(
            shouldShowFavoritesEmpty(observedArticles = listOf(item(1)), visibleArticles = listOf(item(1)), totalArticleCount = 0)
        )
    }

    @Test
    fun keineUngelesenenErstNachBestaetigtemBestand() {
        assertFalse(
            "Der initiale Zaehlerwert 0 darf keinen Leerzustand ausloesen",
            shouldShowNoUnreadEmpty(true, observedArticles = emptyList(), visibleArticles = emptyList(), totalArticleCount = null)
        )
        assertFalse(
            "Ohne geladene Liste kein Leerzustand",
            shouldShowNoUnreadEmpty(true, observedArticles = null, visibleArticles = emptyList(), totalArticleCount = 5)
        )
        assertTrue(
            shouldShowNoUnreadEmpty(true, observedArticles = emptyList(), visibleArticles = emptyList(), totalArticleCount = 5)
        )
        assertFalse(
            "Ohne Filter kein Leerzustand",
            shouldShowNoUnreadEmpty(false, observedArticles = emptyList(), visibleArticles = emptyList(), totalArticleCount = 5)
        )
    }
}
