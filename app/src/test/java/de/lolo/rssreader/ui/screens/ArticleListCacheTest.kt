package de.lolo.rssreader.ui.screens

import de.lolo.rssreader.data.db.ArticleListItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RSS-FIX-004: Zwischenspeicher der Artikelliste.
 *
 * Der Kontext (Feed, Filter, Sortierung, Limit) gehoert zum Schluessel. Sonst zeigt die
 * Liste nach einem Filterwechsel kurz oder dauerhaft Artikel des falschen Stands - genau der
 * Fall "leere/falsche Liste nach dem Start".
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

    private fun key(unreadOnly: Boolean = false, newestFirst: Boolean = true, limit: Int = 100) =
        ArticleListCacheKey(feedId, unreadOnly, newestFirst, limit)

    @After
    fun tearDown() {
        ArticleListScreenArticleCache.clear()
    }

    @Test
    fun vorabGeladeneListeWirdFuerDenGleichenKontextGeliefert() {
        val articles = listOf(item(1), item(2))
        ArticleListScreenArticleCache.put(key(), articles)

        assertEquals(articles, ArticleListScreenArticleCache.get(key()))
    }

    @Test
    fun fremderFeedBekommtKeineArtikel() {
        ArticleListScreenArticleCache.put(key(), listOf(item(1)))

        assertTrue(
            "Ein anderer Feed darf nie den Stand des vorigen Feeds sehen",
            ArticleListScreenArticleCache.get(
                ArticleListCacheKey(feedId = 8L, unreadOnly = false, newestFirst = true, limit = 100)
            ).isEmpty()
        )
    }

    @Test
    fun filterwechselLiefertKeineUngefiltertenArtikel() {
        // Vorab geladen ohne Filter (Normalfall beim Feed-Klick).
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
    fun seitenGroesseGehoertZumKontext() {
        ArticleListScreenArticleCache.put(key(limit = 100), listOf(item(1)))

        assertTrue(ArticleListScreenArticleCache.get(key(limit = 200)).isEmpty())
    }

    @Test
    fun neueEintraegeErsetzenDenAltenStand() {
        ArticleListScreenArticleCache.put(key(), listOf(item(1)))
        ArticleListScreenArticleCache.put(key(), listOf(item(2), item(3)))

        assertEquals(listOf(2L, 3L), ArticleListScreenArticleCache.get(key()).map { it.id })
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
}
