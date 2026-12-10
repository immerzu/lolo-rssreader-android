package de.lolo.rssreader.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import de.lolo.rssreader.data.db.ArticleDao
import de.lolo.rssreader.data.db.ArticleEntity
import de.lolo.rssreader.data.db.ArticleListItem
import de.lolo.rssreader.data.db.ArticleSearchResult
import de.lolo.rssreader.data.db.AppDatabase
import de.lolo.rssreader.data.db.FeedDao
import de.lolo.rssreader.data.db.FeedEntity
import de.lolo.rssreader.data.db.FeedSummary
import de.lolo.rssreader.data.errors.RssReaderException
import de.lolo.rssreader.data.network.ArticleFullTextExtractor
import de.lolo.rssreader.data.network.ExtractedArticleContent
import de.lolo.rssreader.data.network.FeedEncoding
import de.lolo.rssreader.data.network.FeedFetcher
import de.lolo.rssreader.data.network.FeedParser
import de.lolo.rssreader.data.network.UrlRedaction
import de.lolo.rssreader.data.opml.OpmlCodec
import de.lolo.rssreader.data.opml.OpmlFeedEntry
import de.lolo.rssreader.debug.DebugLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.nio.charset.StandardCharsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

// Kennung des virtuellen Feeds "Favoriten". Sie ist keine Zeile in der Tabelle `feeds`,
// sondern ein Sentinel: Alle Repository-Aufrufe mit dieser ID arbeiten auf `isFavorite = 1`.
const val FAVORITES_FEED_ID: Long = -1L

private const val REFRESH_PARALLELISM = 2

data class RefreshRunStats(
    val refreshedFeeds: Int = 0,
    val skippedFeeds: Int = 0,
    val failedFeeds: Int = 0,
    val retryableFeeds: Int = 0,
    val newArticles: Int = 0
)

data class OpmlImportResult(
    val importedFeeds: Int = 0,
    val skippedFeeds: Int = 0,
    val failedFeeds: Int = 0,
    val firstFailedFeedUrl: String? = null
)

private data class OpmlImportOutcome(
    val imported: Boolean = false,
    val skipped: Boolean = false,
    val failedUrl: String? = null
)

data class RepositoryDiagnosticsSnapshot(
    val feedCount: Int,
    val articleCount: Int,
    val searchIndexRowCount: Int,
    val manualFtsMode: Boolean,
    val lastRefreshRunStats: RefreshRunStats?,
    val lastImportResult: OpmlImportResult?,
    val debugLogFilePath: String?
)

// Refresh/Import/Export-Lebenszyklus delegiert an Support-Dateien:
// FTS → FeedRepositoryFtsSupport, OPML → FeedRepositoryOpmlSupport, Refresh → FeedRepositoryRefreshSupport.
// Artikel-Hilfsfunktionen am Dateiende bleiben hier – zu eng mit Room-Entity-Lifecycle gekoppelt.
class FeedRepository(
    private val database: AppDatabase,
    private val feedDao: FeedDao,
    private val articleDao: ArticleDao,
    private val fetcher: FeedFetcher,
    private val parser: FeedParser,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val fullTextExtractor: ArticleFullTextExtractor = ArticleFullTextExtractor()
) {
    // Fresh databases at the current schema version never create the old FTS triggers.
    // MIGRATION_7_8 removes that historical v6 -> v7 trigger legacy from supported upgrades.
    // Manual repository-side FTS maintenance remains the only intended runtime source of truth.
    @Volatile
    private var lastRefreshRunStats: RefreshRunStats? = null
    @Volatile
    private var lastImportResult: OpmlImportResult? = null
    private val refreshGuard = Any()

    private fun startRefresh(): Boolean = synchronized(refreshGuard) {
        if (refreshInProgress) {
            DebugLogger.w(TAG, "refreshAll abgebrochen: paralleler Refresh läuft bereits")
            false
        } else {
            refreshInProgress = true
            true
        }
    }

    private fun finishRefresh() {
        refreshInProgress = false
    }

    @Volatile
    private var refreshInProgress = false
    // Eigener Scope fuer Schreibvorgaenge, die nicht an einen Composable-Lebenszyklus
    // gebunden sein duerfen (Markieren beim Verlassen der Leseransicht).
    private val backgroundWriteScope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val ftsMaintenance = FtsMaintenance(database) { droppedTriggers ->
        DebugLogger.i(TAG, "fts_mode mode=manual droppedTriggers=$droppedTriggers")
    }

    fun observeFeedSummaries(): Flow<List<FeedSummary>> =
        feedDao.observeSummaries().guarded("feed_summaries")
    fun observeFeeds(): Flow<List<FeedEntity>> =
        feedDao.observeFeeds().guarded("feeds")

    // Lesefehler der Datenbank (Audit RSS-A34): pro Lesepfad gemeldet, damit die UI
    // eine sachliche Meldung zeigen kann, statt einen Leerzustand vorzutaeuschen.
    private val _readFailures = MutableStateFlow<Map<String, DataReadFailure>>(emptyMap())
    val readFailures: StateFlow<Map<String, DataReadFailure>> = _readFailures.asStateFlow()

    /** Nimmt die aktuelle Lesefehler-Meldung zurueck (Nutzer hat sie bestaetigt). */
    fun clearReadFailures() {
        _readFailures.value = emptyMap()
    }

    private fun <T> Flow<T>.guarded(source: String): Flow<T> = guardDatabaseRead(
        source = source,
        onFailure = { failure ->
            _readFailures.update { failures -> failures + (source to failure) }
        },
        onData = {
            _readFailures.update { failures -> failures - source }
        }
    )

    // Virtueller Feed "Favoriten": sammelt alle gesternten Artikel, hat keine Quelle im Netz.
    // Er erscheint auf der Startseite nur, solange mindestens ein Favorit existiert.
    fun observeFavoriteSummary(): Flow<FeedSummary?> =
        articleDao.observeFavoriteCounts().map { counts ->
            if (counts.totalArticles <= 0) {
                null
            } else {
                FeedSummary(
                    id = FAVORITES_FEED_ID,
                    // Der sichtbare Titel kommt lokalisiert aus der UI (R.string.favorites_title);
                    // dieser Wert ist nur der Fallback, falls die UI ihn nicht setzt.
                    title = "Favoriten",
                    customTitle = null,
                    url = "",
                    siteUrl = null,
                    iconUrl = null,
                    displayOrder = Int.MIN_VALUE,
                    lastFetchedAt = null,
                    wifiOnly = false,
                    lastOpenedAt = null,
                    totalArticles = counts.totalArticles,
                    unreadArticles = counts.unreadArticles
                )
            }
        }.guarded("favorite_summary")

    fun observeFeed(feedId: Long): Flow<FeedEntity?> =
        if (feedId == FAVORITES_FEED_ID) {
            kotlinx.coroutines.flow.flowOf(null)
        } else {
            feedDao.observeById(feedId).guarded("feed")
        }

    fun observeArticles(feedId: Long) =
        if (feedId == FAVORITES_FEED_ID) {
            articleDao.observeFavorites().guarded("favorite_articles")
        } else {
            articleDao.observeByFeed(feedId).guarded("feed_articles")
        }

    /**
     * Schlanke Artikelliste fuer die Listenansicht (Audit RSS-A16): Projektion ohne
     * HTML-Inhalt, Sortierung/Filter in SQL, [limit] als Seitengroesse.
     */
    fun observeArticleListItems(
        feedId: Long,
        unreadOnly: Boolean,
        newestFirst: Boolean,
        limit: Int
    ): Flow<List<ArticleListItem>> =
        if (feedId == FAVORITES_FEED_ID) {
            articleDao.observeFavoriteListItems(unreadOnly, newestFirst, limit)
                .guarded("favorite_list")
        } else {
            articleDao.observeArticleListItems(feedId, unreadOnly, newestFirst, limit)
                .guarded("article_list")
        }

    /**
     * RSS-FIX-004: Einmalige Abfrage der Artikelliste (ohne Flow). Wird beim Feed-Klick
     * genutzt, damit die erste Seite schon vor dem Aufbau des Listen-Screens vorliegt.
     * Filter, Sortierung und Limit entsprechen exakt dem beobachteten Flow.
     */
    suspend fun loadArticleListItems(
        feedId: Long,
        unreadOnly: Boolean,
        newestFirst: Boolean,
        limit: Int
    ): List<ArticleListItem> =
        if (feedId == FAVORITES_FEED_ID) {
            articleDao.loadFavoriteListItems(unreadOnly, newestFirst, limit)
        } else {
            articleDao.loadArticleListItems(feedId, unreadOnly, newestFirst, limit)
        }

    fun observeUnreadCount(feedId: Long): Flow<Int> =
        if (feedId == FAVORITES_FEED_ID) {
            articleDao.observeFavoriteUnreadCount().guarded("favorite_unread_count")
        } else {
            articleDao.observeUnreadCountByFeed(feedId).guarded("unread_count")
        }

    fun observeArticleCount(feedId: Long): Flow<Int> =
        if (feedId == FAVORITES_FEED_ID) {
            articleDao.observeFavoriteArticleCount().guarded("favorite_article_count")
        } else {
            articleDao.observeArticleCountByFeed(feedId).guarded("article_count")
        }

    fun observeArticleNavigation(feedId: Long) =
        if (feedId == FAVORITES_FEED_ID) {
            articleDao.observeFavoritesNavigation().guarded("favorite_navigation")
        } else {
            articleDao.observeNavigationByFeed(feedId).guarded("article_navigation")
        }
    fun searchArticles(query: String): Flow<List<ArticleSearchResult>> =
        if (query.isBlank()) {
            kotlinx.coroutines.flow.flowOf(emptyList())
        } else {
            val searchSpec = buildArticleSearchSpec(query)
            val results = if (searchSpec.matchQuery == null) {
                articleDao.searchArticlesFallback(searchSpec.query)
            } else {
                articleDao.searchArticles(
                    query = searchSpec.query,
                    matchQuery = searchSpec.matchQuery
                )
            }
            results.guarded("search")
        }

    suspend fun addFeed(
        url: String,
        customTitle: String?,
        wifiOnly: Boolean,
        displayOrder: Int? = null
    ): Long =
        runOnIo {
            val validatedUrl = requireSupportedFeedScheme(url)
            val fetchResult = fetchAndParseFeed(validatedUrl)
            val success = fetchResult as? de.lolo.rssreader.data.network.FeedFetchResult.Success ?: throw RssReaderException.HttpError(304)
            val parsed = parser.parse(success.payload, success.payload.finalUrl ?: validatedUrl)
            try {
                insertParsedFeed(
                    url = validatedUrl,
                    customTitle = customTitle,
                    wifiOnly = wifiOnly,
                    parsed = parsed,
                    displayOrder = displayOrder,
                    etag = success.etag,
                    lastModified = success.lastModified,
                    heavy = success.payload.defensiveMode
                )
            } catch (_: SQLiteConstraintException) {
                throw RssReaderException.DuplicateFeed()
            }
        }

    /**
     * Prueft vor dem Speichern, ob die Feed-URL ein erlaubtes Schema (http/https)
     * mit Host besitzt. Verhindert, dass Adressen wie file:// oder ftp:// in die
     * Datenbank gelangen. Die HTTPS-only-Policy prueft der FeedFetcher beim Fetch
     * (http:// wird dort mit RssReaderException.HttpNotAllowed abgelehnt).
     */
    private fun requireSupportedFeedScheme(url: String): String {
        val trimmed = url.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: throw RssReaderException.InvalidUrl(trimmed)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            throw RssReaderException.InvalidUrl(trimmed)
        }
        if (uri.host.isNullOrBlank()) {
            throw RssReaderException.InvalidUrl(trimmed)
        }
        return trimmed
    }

    suspend fun refreshAll(hasWifiConnection: Boolean? = null): RefreshRunStats {
        return runOnIo {
            if (!startRefresh()) {
                return@runOnIo RefreshRunStats()
            }
            try {
                DebugLogger.i(TAG, "refreshAll gestartet")
                val feeds = feedDao.getAll()
                val refreshableFeeds = mutableListOf<FeedEntity>()
                var skippedFeeds = 0

                feeds.forEach { feed ->
                    if (hasWifiConnection != null && feed.wifiOnly && !hasWifiConnection) {
                        skippedFeeds += 1
                    } else {
                        refreshableFeeds += feed
                    }
                }

                refreshFeedsBounded(
                    feeds = refreshableFeeds,
                    skippedFeeds = skippedFeeds
                ).let { stats ->
                    rememberRefreshRunStats(stats).also {
                        DebugLogger.i(
                            TAG,
                            "refreshAll beendet: refreshed=${stats.refreshedFeeds}, failed=${stats.failedFeeds}, skipped=${stats.skippedFeeds}, new=${stats.newArticles}"
                        )
                    }
                }
            } finally {
                finishRefresh()
            }
        }
    }

    suspend fun refreshFeed(feedId: Long): Int {
        // Der virtuelle Favoriten-Feed hat keine Quelle im Netz.
        if (feedId == FAVORITES_FEED_ID) {
            return 0
        }
        return runOnIo {
            val feed = feedDao.getById(feedId) ?: return@runOnIo 0
            DebugLogger.i(TAG, "refreshFeed gestartet: feedId=$feedId, url=${UrlRedaction.redactForLog(feed.url)}")
            try {
                val inserted = refreshFeedInternal(feed)
                DebugLogger.i(
                    TAG,
                    "refreshFeed beendet: feedId=$feedId, inserted=$inserted"
                )
                inserted ?: 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                feedDao.markRefreshFailed(feed.id)
                throw e
            }
        }
    }

    suspend fun refreshFeedIcon(feedId: Long) {
        runOnIo {
            val feed = feedDao.getById(feedId) ?: return@runOnIo
            val fetchResult = fetchAndParseFeed(feed.url)
            val success = fetchResult as? de.lolo.rssreader.data.network.FeedFetchResult.Success ?: throw RssReaderException.HttpError(304)
            val parsed = parser.parse(success.payload, success.payload.finalUrl ?: feed.url)
            feedDao.update(
                feed.copy(
                    siteUrl = parsed.siteUrl ?: feed.siteUrl,
                    iconUrl = parsed.iconUrl,
                    lastFetchedAt = feed.lastFetchedAt,
                    etag = success.etag ?: feed.etag,
                    lastModified = success.lastModified ?: feed.lastModified
                )
            )
        }
    }

    suspend fun refreshAllInBackground(
        isUnmeteredNetwork: Boolean,
        hasWifiConnection: Boolean = isUnmeteredNetwork
    ): RefreshRunStats {
        return runOnIo {
            if (!startRefresh()) {
                return@runOnIo RefreshRunStats()
            }
            try {
                val feeds = feedDao.getAll()
                val refreshableFeeds = mutableListOf<FeedEntity>()
                var skippedFeeds = 0

                feeds.forEach { feed ->
                    if (feed.wifiOnly && !hasWifiConnection) {
                        skippedFeeds += 1
                    } else {
                        refreshableFeeds += feed
                    }
                }

                refreshFeedsBounded(
                    feeds = refreshableFeeds,
                    skippedFeeds = skippedFeeds,
                    logPrefix = "Hintergrund-Aktualisierung"
                ).let(::rememberRefreshRunStats)
            } finally {
                finishRefresh()
            }
        }
    }

    suspend fun updateFeed(feedId: Long, url: String, customTitle: String?, wifiOnly: Boolean) {
        runOnIo {
            val existingFeed = feedDao.getById(feedId) ?: return@runOnIo
            val normalizedUrl = url.trim()
            if (existingFeed.url == normalizedUrl) {
                // Nur Name oder WLAN-Regel geaendert: keine Netzabfrage, damit die
                // Bearbeitung auch offline funktioniert (Audit RSS-A14).
                feedDao.updateLocalMetadata(
                    feedId = feedId,
                    customTitle = customTitle?.takeIf { it.isNotBlank() },
                    wifiOnly = wifiOnly
                )
                DebugLogger.i(TAG, "updateFeed: lokale Metadaten gespeichert (kein Abruf): feedId=$feedId")
                return@runOnIo
            }
            val fetchResult = fetchAndParseFeed(normalizedUrl)
            val success = fetchResult as? de.lolo.rssreader.data.network.FeedFetchResult.Success ?: throw RssReaderException.HttpError(304)
            val becameHeavy = !existingFeed.heavy && success.payload.defensiveMode
            val effectivePayload = if (existingFeed.heavy && !success.payload.defensiveMode) {
                success.payload.copy(defensiveMode = true)
            } else {
                success.payload
            }
            val parsed = parser.parse(effectivePayload, effectivePayload.finalUrl ?: normalizedUrl)
            ensureManualSearchIndexMaintenance()

            try {
                database.withTransaction {
                    feedDao.update(
                        existingFeed.copy(
                            title = parsed.title,
                            customTitle = customTitle?.takeIf { it.isNotBlank() },
                            url = normalizedUrl,
                            siteUrl = parsed.siteUrl,
                            iconUrl = parsed.iconUrl,
                            lastFetchedAt = System.currentTimeMillis(),
                            wifiOnly = wifiOnly,
                            etag = success.etag,
                            lastModified = success.lastModified,
                            heavy = existingFeed.heavy || becameHeavy
                        )
                    )
                    // Favoriten der alten Quelle bleiben erhalten (mit Inhalt und Link),
                    // bekommen aber einen eindeutigen Schluessel, damit die neue Quelle
                    // sie nicht ueberschreibt (Audit RSS-A03).
                    articleDao.rekeyFavoritesForSourceChange(feedId)
                    articleDao.deleteByFeedId(feedId)
                    insertArticlesInCurrentTransaction(
                        feedId = feedId,
                        parsed = parsed,
                        searchIndexMayContainStaleRows = true,
                        heavy = existingFeed.heavy || becameHeavy
                    )
                }
            } catch (_: SQLiteConstraintException) {
                throw RssReaderException.DuplicateFeed()
            }
        }
    }

    suspend fun deleteFeed(feedId: Long) {
        runOnIo {
            ensureManualSearchIndexMaintenance()
            database.withTransaction {
                feedDao.deleteById(feedId)
                articleDao.deleteStaleSearchIndexEntries()
            }
        }
    }

    suspend fun deleteAllFeeds(): Int {
        return runOnIo {
            ensureManualSearchIndexMaintenance()
            database.withTransaction {
                val deletedFeeds = feedDao.countFeeds()
                feedDao.deleteAll()
                articleDao.deleteStaleSearchIndexEntries()
                deletedFeeds
            }
        }
    }

    suspend fun getFeed(feedId: Long) = runOnIo { feedDao.getById(feedId) }
    suspend fun getArticle(articleId: Long) = runOnIo { articleDao.getById(articleId) }

    /**
     * Laedt den Volltext eines Artikels aus der Originalseite nach. Wird nur auf
     * ausdrueckliche Nutzeraktion in der Leseransicht aufgerufen; Fehler werden
     * an den Aufrufer weitergereicht, damit dieser auf den Feed-Inhalt zurueckfallen kann.
     */
    suspend fun fetchArticleFullText(articleUrl: String): ExtractedArticleContent {
        return runOnIo { fullTextExtractor.fetch(articleUrl) }
    }

    suspend fun markRead(articleId: Long) {
        runOnIo { articleDao.markRead(articleId) }
    }

    /**
     * Markiert einen Artikel als gelesen, ohne auf das Ergebnis zu warten.
     *
     * Wird beim Verlassen der Leseransicht genutzt: Der Aufruf erfolgt aus einem
     * Composable-Abbau (onDispose) bzw. aus einem Lifecycle-Callback heraus, wo kein
     * an die Komposition gebundener Coroutine-Scope mehr zur Verfuegung steht.
     * Fehler werden verschluckt (der Artikel bleibt dann ungelesen).
     */
    fun markReadInBackground(articleId: Long) {
        if (articleId <= 0L) {
            return
        }
        backgroundWriteScope.launch {
            runCatching { markRead(articleId) }
        }
    }

    suspend fun markUnread(articleId: Long) {
        runOnIo { articleDao.markUnread(articleId) }
    }

    suspend fun setFavorite(articleId: Long, isFavorite: Boolean) {
        runOnIo { articleDao.setFavorite(articleId, isFavorite) }
    }

    suspend fun markAllRead(feedId: Long): Int {
        if (feedId == FAVORITES_FEED_ID) {
            return runOnIo { articleDao.markAllFavoritesRead() }
        }
        return runOnIo { articleDao.markAllRead(feedId) }
    }

    suspend fun markAllUnread(feedId: Long): Int {
        return runOnIo { articleDao.markAllUnread(feedId) }
    }

    suspend fun markAllReadGlobally(): Int {
        return runOnIo {
            val affectedArticles = articleDao.markAllReadGlobally()
            DebugLogger.i(TAG, "mark_all_read beendet: betroffene_artikel=$affectedArticles")
            affectedArticles
        }
    }

    suspend fun markAllUnreadGlobally(): Int {
        return runOnIo {
            val affectedArticles = articleDao.markAllUnreadGlobally()
            feedDao.resetAllOpenedStates()
            affectedArticles
        }
    }

    suspend fun deleteAllReadEntries(): Int {
        return deleteArticlesWithSearchCleanup(
            invalidateConditionalState = {
                feedDao.resetConditionalStateForFeedsWithReadArticles()
                DebugLogger.i(TAG, "refresh_state_reset scope=feedsMitGelesenenEintraegen")
            },
            deleteAction = { articleDao.deleteAllRead() }
        )
    }

    suspend fun deleteFeedReadEntries(feedId: Long): Int {
        return deleteArticlesWithSearchCleanup(
            invalidateConditionalState = {
                feedDao.resetConditionalState(feedId)
                DebugLogger.i(TAG, "refresh_state_reset scope=feed feedId=$feedId")
            },
            deleteAction = { articleDao.deleteReadByFeedId(feedId) }
        )
    }

    suspend fun deleteAllEntries(): Int {
        return deleteArticlesWithSearchCleanup { articleDao.deleteAllNonFavorite() }
    }

    suspend fun deleteFeedEntries(feedId: Long): Int {
        return deleteArticlesWithSearchCleanup { articleDao.deleteByFeedId(feedId) }
    }

    suspend fun feedCount(): Int = runOnIo { feedDao.countFeeds() }

    suspend fun diagnosticsSnapshot(): RepositoryDiagnosticsSnapshot = runOnIo {
        RepositoryDiagnosticsSnapshot(
            feedCount = feedDao.countFeeds(),
            articleCount = articleDao.countArticles(),
            searchIndexRowCount = articleDao.countSearchIndexRows(),
            manualFtsMode = true,
            lastRefreshRunStats = lastRefreshRunStats,
            lastImportResult = lastImportResult,
            debugLogFilePath = DebugLogger.currentLogFilePath()
        )
    }

    suspend fun markFeedOpened(feedId: Long) {
        if (feedId == FAVORITES_FEED_ID) {
            return
        }
        runOnIo { feedDao.markOpened(feedId, System.currentTimeMillis()) }
    }

    suspend fun moveFeedUp(feedId: Long) {
        runOnIo {
            database.withTransaction {
                val feeds = feedDao.getAll().toMutableList()
                val currentIndex = feeds.indexOfFirst { it.id == feedId }
                if (currentIndex <= 0) {
                    return@withTransaction
                }
                    // Swap positions in the sorted list, then reassign sequential displayOrder.
                    // This is robust against duplicate or unsequenced displayOrder values.
                val feed = feeds[currentIndex]
                feeds[currentIndex] = feeds[currentIndex - 1]
                feeds[currentIndex - 1] = feed
                reassignSequentialDisplayOrders(feeds)
            }
        }
    }

    suspend fun moveFeedDown(feedId: Long) {
        runOnIo {
            database.withTransaction {
                val feeds = feedDao.getAll().toMutableList()
                val currentIndex = feeds.indexOfFirst { it.id == feedId }
                if (currentIndex == -1 || currentIndex >= feeds.lastIndex) {
                    return@withTransaction
                }
                    // Swap positions in the sorted list, then reassign sequential displayOrder.
                    // This is robust against duplicate or unsequenced displayOrder values.
                val feed = feeds[currentIndex]
                feeds[currentIndex] = feeds[currentIndex + 1]
                feeds[currentIndex + 1] = feed
                reassignSequentialDisplayOrders(feeds)
            }
        }
    }

    suspend fun resetFeedUpdatedAt(feedId: Long) {
        runOnIo {
            database.withTransaction {
                val feed = feedDao.getById(feedId) ?: return@withTransaction
                // lastFetchedAt steuert das Heavy-Throttling; etag/lastModified steuern die
                // bedingten Abruf-Header. Ohne deren Ruecksetzung wuerde der naechste Abruf
                // weiter im Skip-Pfad (304 bzw. 200 mit gleichem ETag) landen.
                feedDao.update(
                    feed.copy(lastFetchedAt = null, etag = null, lastModified = null)
                )
                val affectedArticles = articleDao.markAllUnread(feedId)
                DebugLogger.i(
                    TAG,
                    "reset_fetch_state feedId=$feedId etagGenullt=true lastModifiedGenullt=true" +
                        " lastFetchedAtGenullt=true artikelAufUngelesen=$affectedArticles"
                )
            }
        }
    }

    suspend fun importOpml(inputStream: InputStream): OpmlImportResult = runOnIo {
        DebugLogger.i(TAG, "Import gestartet")
        val importBytes = readImportBytes(inputStream)
        val xml = FeedEncoding.decode(importBytes)
        val detectedFeedUrl = OpmlImportSupport.detectImportableFeedUrl(xml)
        val entries = runCatching {
            OpmlImportSupport.parseEntriesOrEmpty(importBytes)
        }.getOrElse { throwable ->
            if (throwable is RssReaderException.InvalidXml) {
                if (detectedFeedUrl.isNullOrBlank()) {
                    throw RssReaderException.UnsupportedImportFile()
                }
                emptyList()
            } else {
                throw throwable
            }
        }

        if (entries.isEmpty()) {
            val feedUrl = detectedFeedUrl
            val parsed = runCatching { parser.parse(xml, feedUrl) }.getOrElse { throwable ->
                if (throwable is RssReaderException.InvalidXml) {
                    throw RssReaderException.UnsupportedImportFile()
                }
                throw throwable
            }
            if (feedUrl.isNullOrBlank()) {
                DebugLogger.w(TAG, "Importdatei enthielt keine erkennbare Feed-URL")
                throw RssReaderException.UnsupportedImportFile()
            }
            if (feedDao.existsByUrl(feedUrl)) {
                return@runOnIo rememberImportCounts(
                    importedFeeds = 0,
                    skippedFeeds = 1,
                    failedFeeds = 0
                ).also {
                    DebugLogger.i(TAG, "Import uebersprungen, Feed existiert bereits: $feedUrl")
                }
            }

            return@runOnIo runCatching {
                insertParsedFeed(
                    url = feedUrl,
                    customTitle = null,
                    wifiOnly = false,
                    parsed = parsed
                )
            }.fold(
                onSuccess = {
                    rememberImportCounts(
                        importedFeeds = 1,
                        skippedFeeds = 0,
                        failedFeeds = 0
                    ).also {
                        DebugLogger.i(TAG, "Einzelner Feed aus XML importiert: $feedUrl")
                    }
                },
                onFailure = { throwable ->
                    if (throwable is SQLiteConstraintException) {
                        rememberImportCounts(
                            importedFeeds = 0,
                            skippedFeeds = 1,
                            failedFeeds = 0
                        ).also {
                            DebugLogger.i(TAG, "Import uebersprungen, Feed existiert bereits: $feedUrl")
                        }
                    } else {
                        throw throwable
                    }
                }
            )
        }

        val baseDisplayOrder = feedDao.getMaxDisplayOrder()
        val outcomes = entries.mapIndexed { index, entry ->
            importOpmlEntry(
                entry = entry,
                displayOrder = baseDisplayOrder + index + 1
            )
        }

        val importedFeeds = outcomes.count { it.imported }
        val skippedFeeds = outcomes.count { it.skipped }
        val failedFeeds = outcomes.count { it.failedUrl != null }
        val firstFailedFeedUrl = outcomes.firstNotNullOfOrNull { it.failedUrl }

        rememberImportCounts(
            importedFeeds = importedFeeds,
            skippedFeeds = skippedFeeds,
            failedFeeds = failedFeeds,
            firstFailedFeedUrl = firstFailedFeedUrl
        ).let { result ->
            result.also {
            DebugLogger.i(
                TAG,
                "Import beendet: imported=${result.importedFeeds}, skipped=${result.skippedFeeds}, failed=${result.failedFeeds}"
            )
            }
        }
    }

    suspend fun exportOpml(outputStream: OutputStream): Int = runOnIo {
        val entries = feedDao.getAll().map { feed ->
            OpmlFeedEntry(
                url = feed.url,
                title = feed.customTitle?.ifBlank { null } ?: feed.title
            )
        }
        val xml = OpmlCodec.build(entries)
        outputStream.write(xml.toByteArray(StandardCharsets.UTF_8))
        outputStream.flush()
        entries.size.also { count ->
            DebugLogger.i(TAG, "Export beendet: feeds=$count")
        }
    }

    private suspend fun refreshFeedInternal(feed: FeedEntity): Int? {
        // Ein Feed ohne lokal gespeicherte Artikel muss vollstaendig aufgebaut werden. Nach
        // "Alle gelesenen Eintraege loeschen" fehlen die Artikel, waehrend etag/lastModified
        // unveraendert im Feed-Datensatz stehen. Ohne diese Pruefung wuerde der Skip-Pfad
        // (304 bzw. 200 mit gleichem ETag) den Feed dauerhaft leer lassen.
        val hasLocalArticles = articleDao.countByFeed(feed.id) > 0
        if (!hasLocalArticles) {
            DebugLogger.i(
                TAG,
                "refreshFeedInternal: Skip-Pfade deaktiviert (kein lokaler Artikelbestand):" +
                    " feedId=${feed.id} etagVorhanden=${feed.etag != null}" +
                    " lastModifiedVorhanden=${feed.lastModified != null} heavy=${feed.heavy}"
            )
        }
        // Heavy-Feed-Throttling: Mindestintervall zwischen Refreshes, um Bandbreite
        // und Akku zu schonen. Gilt für automatische und manuelle Refreshes.
        if (feed.heavy && feed.lastFetchedAt != null && hasLocalArticles) {
            val elapsed = System.currentTimeMillis() - feed.lastFetchedAt
            if (elapsed < HEAVY_FEED_MIN_REFRESH_INTERVAL_MS) {
                DebugLogger.i(
                    TAG,
                    "refreshFeedInternal: Heavy-Feed-Refresh uebersprungen (Intervall): feedId=${feed.id} elapsedMin=${elapsed / 60_000}"
                )
                return null
            }
        }
        val fetchResult = fetchAndParseFeed(
            url = feed.url,
            etag = feed.etag.takeIf { hasLocalArticles },
            lastModified = feed.lastModified.takeIf { hasLocalArticles }
        )
        if (fetchResult is de.lolo.rssreader.data.network.FeedFetchResult.NotModified) {
            // Ohne lokalen Bestand beweist ein 304 nichts: der Feed bleibt leer und
            // darf deshalb nicht als erfolgreich aktualisiert gelten (Audit RSS-A13).
            if (!hasLocalArticles) {
                DebugLogger.w(
                    TAG,
                    "refreshFeedInternal: 304 ohne lokalen Artikelbestand, kein Erfolg: feedId=${feed.id}"
                )
                return null
            }
            feedDao.markRefreshed(feed.id, System.currentTimeMillis())
            DebugLogger.i(
                TAG,
                "refreshFeedInternal: Feed unveraendert (304): feedId=${feed.id}"
            )
            return 0
        }
        val success = fetchResult as? de.lolo.rssreader.data.network.FeedFetchResult.Success ?: throw RssReaderException.HttpError(304)
        // ETag-Fast-Path: Wenn der Server 200 liefert, aber denselben ETag wie beim letzten
        // Abruf, ist der Feed inhaltlich unverändert. Parsing, Artikel-Update und FTS werden
        // übersprungen – nur lastFetchedAt wird aktualisiert. Ohne lokalen Artikelbestand
        // darf der Vergleich nicht greifen, sonst bleibt der Feed leer.
        if (hasLocalArticles && feed.etag != null && success.etag != null && feed.etag == success.etag) {
            feedDao.markRefreshed(feed.id, System.currentTimeMillis())
            DebugLogger.i(TAG, "refreshFeedInternal: Feed inhaltlich unveraendert (200 + gleicher ETag): feedId=${feed.id}")
            return 0
        }
        // Heavy-Feed-Erkennung: Wenn der Server defensiveMode ausgelöst hat (Body > 5 MB),
        // wird der Feed dauerhaft als "heavy" markiert. Bei bereits als heavy markierten
        // Feeds wird defensiveMode immer erzwungen, auch wenn der Body diesmal kleiner ist.
        val becameHeavy = !feed.heavy && success.payload.defensiveMode
        val payload = if (feed.heavy && !success.payload.defensiveMode) {
            DebugLogger.i(TAG, "refreshFeedInternal: defensiveMode erzwungen (heavy feed): feedId=${feed.id}")
            success.payload.copy(defensiveMode = true)
        } else {
            success.payload
        }
        val parsed = parser.parse(payload, payload.finalUrl ?: feed.url)
        return database.withTransaction {
            // Die Antwort gehoert zur Quelle, die beim Start des Abrufs galt. Wurde
            // inzwischen eine andere URL eingetragen, wird die verspaetete Antwort
            // samt Artikeln verworfen (Audit RSS-A02).
            val currentFeed = feedDao.getById(feed.id)
            if (currentFeed == null || currentFeed.url != feed.url) {
                DebugLogger.w(
                    TAG,
                    "refreshFeedInternal: veraltete Antwort verworfen: feedId=${feed.id}" +
                        " gestartetMit=${UrlRedaction.redactForLog(feed.url)}" +
                        " aktuell=${UrlRedaction.redactForLog(currentFeed?.url)}"
                )
                return@withTransaction 0
            }
            feedDao.updateFetchResult(
                feedId = feed.id,
                fetchedAt = System.currentTimeMillis(),
                etag = success.etag,
                lastModified = success.lastModified,
                heavy = feed.heavy || becameHeavy,
                siteUrl = parsed.siteUrl,
                iconUrl = parsed.iconUrl
            )
            if (becameHeavy) {
                DebugLogger.i(TAG, "feed_heavy_marked feedId=${feed.id} url=${UrlRedaction.redactForLog(feed.url)} bytes=${success.payload.byteSize}")
            }
            insertArticlesInCurrentTransaction(
                feedId = feed.id,
                parsed = parsed,
                searchIndexMayContainStaleRows = false,
                heavy = feed.heavy || becameHeavy
            )
        }
    }

    private suspend fun insertArticlesInCurrentTransaction(
        feedId: Long,
        parsed: de.lolo.rssreader.data.network.ParsedFeed,
        searchIndexMayContainStaleRows: Boolean,
        heavy: Boolean = false
    ): Int {
        ensureManualSearchIndexMaintenance()
        val articles = createArticles(feedId = feedId, parsed = parsed)
        if (articles.isEmpty()) {
            if (searchIndexMayContainStaleRows) {
                articleDao.deleteStaleSearchIndexEntries()
            }
            DebugLogger.i(
                TAG,
                "article_write feedId=$feedId inserted=0 updated=0 unchanged=0 ftsMode=manual ftsSync=false ftsCleanup=$searchIndexMayContainStaleRows heavy=$heavy"
            )
            return 0
        }
        val insertedIds = articleDao.insertAll(articles)
        val conflictingArticles = collectConflictingArticles(
            articles = articles,
            insertedIds = insertedIds
        )
        var updatedArticles = 0
        var unchangedArticles = 0
        if (conflictingArticles.isNotEmpty()) {
            val latestConflictingArticles = collapseConflictingArticlesByUniqueKey(conflictingArticles)
            // Konfliktschluessel in Bloecken lesen: SQLite erlaubt nur begrenzt viele
            // Bind-Variablen (~999); ein grosser Feed haette den Refresh sonst
            // zurueckgerollt (Audit RSS-A07).
            val existingArticlesByUniqueKey = latestConflictingArticles
                .map { it.uniqueKey }
                .chunked(MAX_UNIQUE_KEY_BIND_BATCH)
                .flatMap { keys -> articleDao.getByFeedAndUniqueKeys(feedId = feedId, uniqueKeys = keys) }
                .associateBy { it.uniqueKey }
            val changedArticles = ArrayList<ArticleEntity>(latestConflictingArticles.size)

            latestConflictingArticles.forEach { article ->
                val existingArticle = existingArticlesByUniqueKey[article.uniqueKey]
                if (existingArticle != null && hasSameStoredArticleContent(existingArticle, article)) {
                    unchangedArticles += 1
                    return@forEach
                }
                if (existingArticle != null) {
                    changedArticles += buildUpdatedArticleEntity(
                        existingArticle = existingArticle,
                        incomingArticle = article
                    )
                }
            }
            if (changedArticles.isNotEmpty()) {
                articleDao.updateAll(changedArticles)
                updatedArticles = changedArticles.size
            }
        }
        val insertedArticles = insertedIds.count { it != -1L }
        // FTS-Synchronisierung laeuft auch fuer heavy Feeds: sonst fehlen deren neue
        // Artikel in der Volltextsuche, und alte Begriffe bleiben nach dem Wechsel in
        // den heavy-Modus suchbar (Audit RSS-A06).
        val shouldSyncSearchIndex = shouldSyncSearchIndexByFeed(
            insertedArticles = insertedArticles,
            updatedArticles = updatedArticles
        )
        if (shouldSyncSearchIndex) {
            articleDao.syncSearchIndexByFeed(feedId)
        }
        if (searchIndexMayContainStaleRows) {
            articleDao.deleteStaleSearchIndexEntries()
        }
        DebugLogger.i(
            TAG,
            "article_write feedId=$feedId inserted=$insertedArticles updated=$updatedArticles unchanged=$unchangedArticles ftsMode=manual ftsSync=$shouldSyncSearchIndex ftsCleanup=$searchIndexMayContainStaleRows heavy=$heavy"
        )
        return insertedArticles
    }

    private fun createArticles(
        feedId: Long,
        parsed: de.lolo.rssreader.data.network.ParsedFeed
    ): List<ArticleEntity> {
        return parsed.items.map { item ->
            ArticleEntity(
                feedId = feedId,
                uniqueKey = item.uniqueKey,
                title = item.title,
                link = item.link,
                publishedAt = item.publishedAt,
                plainText = item.plainText,
                contentHtml = item.contentHtml,
                imageUrls = item.imageUrls.joinToString("\n")
            )
        }
    }

    private suspend fun <T> runOnIo(block: suspend () -> T): T = withContext(ioDispatcher) {
        block()
    }

    private suspend fun fetchAndParseFeed(
        url: String,
        etag: String? = null,
        lastModified: String? = null
    ): de.lolo.rssreader.data.network.FeedFetchResult {
        return fetcher.fetch(url, etag = etag, lastModified = lastModified)
    }

    private suspend fun importOpmlEntry(
        entry: OpmlFeedEntry,
        displayOrder: Int
    ): OpmlImportOutcome {
        if (feedDao.existsByUrl(entry.url)) {
            return OpmlImportOutcome(skipped = true)
        }

        return runCatching {
            addFeed(
                url = entry.url,
                customTitle = entry.title,
                wifiOnly = false,
                displayOrder = displayOrder
            )
        }.fold(
            onSuccess = {
                OpmlImportOutcome(imported = true)
            },
            onFailure = { throwable ->
                if (throwable is CancellationException) {
                    throw throwable
                }
                if (throwable is RssReaderException.DuplicateFeed) {
                    DebugLogger.i(TAG, "Import uebersprungen, Feed existiert bereits: ${entry.url}")
                    OpmlImportOutcome(skipped = true)
                } else {
                    DebugLogger.w(
                        TAG,
                        "Feed-Import fehlgeschlagen: url=${entry.url}, title=${entry.title.orEmpty()}",
                        throwable
                    )
                    OpmlImportOutcome(failedUrl = entry.url)
                }
            }
        )
    }

    private fun readImportBytes(inputStream: InputStream): ByteArray {
        return OpmlImportSupport.readImportBytes(inputStream)
    }

    private suspend fun refreshFeedsBounded(
        feeds: List<FeedEntity>,
        skippedFeeds: Int = 0,
        logPrefix: String = "Feed-Aktualisierung"
    ): RefreshRunStats {
        val coordinator = RefreshCoordinator<FeedEntity>(
            parallelism = REFRESH_PARALLELISM,
            task = { feed: FeedEntity ->
                val inserted = refreshFeedInternal(feed)
                RefreshFeedOutcome(
                    insertedArticles = inserted,
                    // null = uebersprungen (z. B. heavy-Intervall), nicht "erfolgreich".
                    skipped = inserted == null,
                    retryableFailure = false
                )
            },
            onFailure = { feed: FeedEntity, throwable: Throwable ->
                buildRefreshFailureOutcome(
                    feed = feed,
                    logPrefix = logPrefix,
                    throwable = throwable
                )
            }
        )
        val outcomes = coordinator.run(feeds)
        return buildRefreshRunStats(
            outcomes = outcomes,
            skippedFeeds = skippedFeeds
        )
    }

    private suspend fun buildRefreshFailureOutcome(
        feed: FeedEntity,
        logPrefix: String,
        throwable: Throwable
    ): RefreshFeedOutcome {
        DebugLogger.w(TAG, "$logPrefix fehlgeschlagen: ${feed.url}", throwable)
        // Fehlerflag im Feed persistieren
        feedDao.markRefreshFailed(feed.id)
        return RefreshFeedOutcome(
            insertedArticles = null,
            retryableFailure = throwable.isRetryableRefreshFailure()
        )
    }

    private suspend fun deleteArticlesWithSearchCleanup(
        invalidateConditionalState: suspend () -> Unit = {},
        deleteAction: suspend () -> Int
    ): Int = runOnIo {
        ensureManualSearchIndexMaintenance()
        database.withTransaction {
            invalidateConditionalState()
            val deletedArticles = deleteAction()
            if (shouldDeleteStaleSearchIndexEntriesAfterDeletion(deletedArticles)) {
                articleDao.deleteStaleSearchIndexEntries()
            }
            deletedArticles
        }
    }

    private fun rememberImportResult(result: OpmlImportResult): OpmlImportResult {
        lastImportResult = result
        return result
    }

    private fun rememberImportCounts(
        importedFeeds: Int,
        skippedFeeds: Int,
        failedFeeds: Int,
        firstFailedFeedUrl: String? = null
    ): OpmlImportResult {
        return rememberImportResult(
            OpmlImportResult(
                importedFeeds = importedFeeds,
                skippedFeeds = skippedFeeds,
                failedFeeds = failedFeeds,
                firstFailedFeedUrl = firstFailedFeedUrl
            )
        )
    }

    private fun rememberRefreshRunStats(stats: RefreshRunStats): RefreshRunStats {
        lastRefreshRunStats = stats
        return stats
    }

    private suspend fun ensureManualSearchIndexMaintenance() {
        ftsMaintenance.ensureManualMode()
    }

    private suspend fun insertParsedFeed(
        url: String,
        customTitle: String?,
        wifiOnly: Boolean,
        parsed: de.lolo.rssreader.data.network.ParsedFeed,
        displayOrder: Int? = null,
        etag: String? = null,
        lastModified: String? = null,
        heavy: Boolean = false
    ): Long {
        return database.withTransaction {
            val feedId = feedDao.insert(
                FeedEntity(
                    title = parsed.title,
                    customTitle = customTitle?.takeIf { it.isNotBlank() },
                    url = url,
                    siteUrl = parsed.siteUrl,
                    iconUrl = parsed.iconUrl,
                    displayOrder = displayOrder ?: (feedDao.getMaxDisplayOrder() + 1),
                    lastFetchedAt = System.currentTimeMillis(),
                    wifiOnly = wifiOnly,
                    etag = etag,
                    lastModified = lastModified,
                    heavy = heavy
                )
            )
            insertArticlesInCurrentTransaction(
                feedId = feedId,
                parsed = parsed,
                searchIndexMayContainStaleRows = false,
                heavy = heavy
            )
            if (etag != null || lastModified != null) {
                DebugLogger.i(TAG, "feed_cache_saved feedId=$feedId url=$url etag=${etag != null} lastModified=${lastModified != null}")
            }
            if (heavy) {
                DebugLogger.i(TAG, "feed_heavy_marked feedId=$feedId url=$url reason=defensiveImport")
            }
            feedId
        }
    }

    /**
     * Assigns sequential 0-based displayOrder values to every feed in the list,
     * based on their current sorted position. Only issues UPDATE for feeds whose
     * displayOrder actually differs, minimizing unnecessary writes.
     */
    private suspend fun reassignSequentialDisplayOrders(feeds: List<FeedEntity>) {
        feeds.forEachIndexed { index, feed ->
            if (feed.displayOrder != index) {
                feedDao.updateDisplayOrder(feed.id, index)
            }
        }
    }

    companion object {
        private const val TAG = "FeedRepository"
// Konservativ unter dem SQLite-Limit von 999 Bind-Variablen (Audit RSS-A07).
private const val MAX_UNIQUE_KEY_BIND_BATCH = 500
        private const val HEAVY_FEED_MIN_REFRESH_INTERVAL_MS = 6L * 60 * 60 * 1000 // 6 Stunden
    }
}

internal data class ArticleSearchSpec(
    val query: String,
    val matchQuery: String?
)

internal fun buildArticleSearchSpec(query: String): ArticleSearchSpec {
    val normalizedQuery = query.trim()
    val tokens = articleSearchTokenRegex.findAll(normalizedQuery)
        .map { it.value.lowercase() }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()

    if (tokens.isEmpty()) {
        return ArticleSearchSpec(
            query = normalizedQuery,
            matchQuery = null
        )
    }

    return ArticleSearchSpec(
        query = normalizedQuery,
        matchQuery = tokens.joinToString(" AND ") { "$it*" }
    )
}

private val articleSearchTokenRegex = Regex("[\\p{L}\\p{N}]+")

internal fun hasSameStoredArticleContent(
    existingArticle: ArticleEntity,
    incomingArticle: ArticleEntity
): Boolean {
    return existingArticle.title == incomingArticle.title &&
        existingArticle.link == incomingArticle.link &&
        existingArticle.publishedAt == incomingArticle.publishedAt &&
        existingArticle.plainText == incomingArticle.plainText &&
        existingArticle.contentHtml == incomingArticle.contentHtml &&
        existingArticle.imageUrls == incomingArticle.imageUrls
}

internal fun shouldSyncSearchIndexByFeed(
    insertedArticles: Int,
    updatedArticles: Int
): Boolean = insertedArticles > 0 || updatedArticles > 0

internal fun shouldDeleteStaleSearchIndexEntriesAfterDeletion(
    deletedArticles: Int
): Boolean = deletedArticles > 0

internal fun collectConflictingArticles(
    articles: List<ArticleEntity>,
    insertedIds: List<Long>
): List<ArticleEntity> {
    if (articles.isEmpty() || insertedIds.isEmpty()) {
        return emptyList()
    }
    val conflictingArticles = ArrayList<ArticleEntity>(minOf(articles.size, insertedIds.size))
    val limit = minOf(articles.size, insertedIds.size)
    for (index in 0 until limit) {
        if (insertedIds[index] == -1L) {
            conflictingArticles += articles[index]
        }
    }
    return conflictingArticles
}

internal fun collapseConflictingArticlesByUniqueKey(
    conflictingArticles: List<ArticleEntity>
): List<ArticleEntity> {
    if (conflictingArticles.size < 2) {
        return conflictingArticles
    }
    val latestArticlesByUniqueKey = LinkedHashMap<String, ArticleEntity>(conflictingArticles.size)
    conflictingArticles.forEach { article ->
        latestArticlesByUniqueKey[article.uniqueKey] = article
    }
    return latestArticlesByUniqueKey.values.toList()
}

internal fun buildUpdatedArticleEntity(
    existingArticle: ArticleEntity,
    incomingArticle: ArticleEntity
): ArticleEntity {
    return existingArticle.copy(
        title = incomingArticle.title,
        link = incomingArticle.link,
        publishedAt = incomingArticle.publishedAt,
        plainText = incomingArticle.plainText,
        contentHtml = incomingArticle.contentHtml,
        imageUrls = incomingArticle.imageUrls
    )
}

private fun Throwable.isRetryableRefreshFailure(): Boolean = when (this) {
    is RssReaderException.Timeout,
    is RssReaderException.NetworkUnavailable,
    is RssReaderException.ConnectionFailed -> true

    is RssReaderException.HttpError -> code == 429 || code in 500..599
    else -> false
}








