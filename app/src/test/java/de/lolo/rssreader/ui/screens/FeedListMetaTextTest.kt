package de.lolo.rssreader.ui.screens

import de.lolo.rssreader.data.db.FeedSummary
import de.lolo.rssreader.data.repository.FAVORITES_FEED_ID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RSS-PERF-001: Der Untertitel einer Feed-Zeile wird jetzt einmal je Datenstand gebaut
 * ([formatFeedMetaText]) statt bei jeder Recomposition. Das sichtbare Format muss dabei
 * unveraendert bleiben.
 */
class FeedListMetaTextTest {

    private val labels = MetaLabels(
        updated = "Aktualisiert:",
        unread = "ungelesen",
        wifi = "nur WLAN",
        sync = "Synchronisiert..."
    )

    private fun feed(
        id: Long = 1L,
        lastFetchedAt: Long? = 1_700_000_000_000L,
        wifiOnly: Boolean = false,
        unread: Long = 3,
        total: Long = 10
    ) = FeedSummary(
        id = id,
        title = "Du bist Halle",
        customTitle = null,
        url = "https://example.com/feed",
        siteUrl = "https://example.com",
        iconUrl = null,
        displayOrder = 1,
        lastFetchedAt = lastFetchedAt,
        wifiOnly = wifiOnly,
        lastOpenedAt = null,
        totalArticles = total,
        unreadArticles = unread
    )

    @Test
    fun regulaererFeedZeigtDatumUndZaehler() {
        val text = formatFeedMetaText(
            feed = feed(),
            isRefreshing = false,
            updatedLabel = labels.updated,
            unreadSuffix = labels.unread,
            wifiLabel = labels.wifi,
            syncLabel = labels.sync
        )

        assertTrue("Datum fehlt: $text", text.startsWith("Aktualisiert:"))
        assertTrue("Zaehler fehlt: $text", text.endsWith("3/10 ungelesen"))
        assertFalse("Ohne Aktualisierung kein Sync-Hinweis: $text", text.contains("Synchronisiert"))
    }

    @Test
    fun favoritenFeedHatKeinenAbrufzeitpunkt() {
        val text = formatFeedMetaText(
            feed = feed(id = FAVORITES_FEED_ID, lastFetchedAt = null),
            isRefreshing = false,
            updatedLabel = labels.updated,
            unreadSuffix = labels.unread,
            wifiLabel = labels.wifi,
            syncLabel = labels.sync
        )

        assertEquals("3/10 ungelesen", text)
    }

    @Test
    fun wlanUndAktualisierungWerdenAngehaengt() {
        val text = formatFeedMetaText(
            feed = feed(wifiOnly = true),
            isRefreshing = true,
            updatedLabel = labels.updated,
            unreadSuffix = labels.unread,
            wifiLabel = labels.wifi,
            syncLabel = labels.sync
        )

        assertTrue("WLAN-Hinweis fehlt: $text", text.contains("3/10 ungelesen nur WLAN"))
        assertTrue("Sync-Hinweis fehlt: $text", text.endsWith("Synchronisiert..."))
    }

    @Test
    fun fehlenderZeitstempelBleibtLesbar() {
        val text = formatFeedMetaText(
            feed = feed(lastFetchedAt = null),
            isRefreshing = false,
            updatedLabel = labels.updated,
            unreadSuffix = labels.unread,
            wifiLabel = labels.wifi,
            syncLabel = labels.sync
        )

        assertEquals("Aktualisiert:nie, 3/10 ungelesen", text)
    }

    private data class MetaLabels(
        val updated: String,
        val unread: String,
        val wifi: String,
        val sync: String
    )
}
