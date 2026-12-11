package de.lolo.rssreader.ui.screens

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import de.lolo.rssreader.BuildConfig
import de.lolo.rssreader.R
import de.lolo.rssreader.data.db.ArticleListItem
import de.lolo.rssreader.data.errors.toUserMessage
import de.lolo.rssreader.data.repository.FAVORITES_FEED_ID
import de.lolo.rssreader.data.repository.FeedRepository
import de.lolo.rssreader.data.network.isDefinitelyOffline
import de.lolo.rssreader.data.settings.AppPreferences
import de.lolo.rssreader.data.settings.EntrySortOrder
import de.lolo.rssreader.debug.DebugLogger
import de.lolo.rssreader.ui.formatRelativeTime
import de.lolo.rssreader.ui.shareArticle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

private const val SINGLE_FEED_REFRESH_TIMEOUT_MS = 120_000L // 2 Minuten
// Seitengroesse der Artikelliste (Audit RSS-A16); weitere Seiten werden am Listenende geladen.
private const val ARTICLE_LIST_PAGE_SIZE = 100

// Nur der zuletzt geladene Feed bleibt im Speicher: Die frueher unbegrenzte Map hielt
// die vollstaendigen Artikelzeilen (inklusive HTML) jedes besuchten Feeds
// (Audit RSS-A16). Gespeichert wird nur noch die schlanke Listenprojektion.
//
// RSS-FIX-005: Der Schluessel beschreibt den Abfragekontext (Feed, Filter, Sortierung) -
// bewusst ohne Paging-Limit, damit ein wachsendes Limit den Zwischenspeicher nicht
// unbegrenzt wachsen laesst. Gespeichert wird hoechstens eine Seite.
internal data class ArticleListQueryKey(
    val feedId: Long,
    val unreadOnly: Boolean,
    val newestFirst: Boolean
)

internal data class ArticleListSnapshot(
    val key: ArticleListQueryKey,
    val articles: List<ArticleListItem>
)

internal const val ARTICLE_LIST_CACHE_MAX = ARTICLE_LIST_PAGE_SIZE

// RSS-FIX-007: Wartezeit bis zur Diagnose-Warnung, wenn keine Artikeldaten eintreffen.
internal const val ARTICLE_LIST_DIAGNOSTIC_WAIT_MS = 3_000L

internal object ArticleListScreenArticleCache {
    private val _snapshot = MutableStateFlow<ArticleListSnapshot?>(null)
    val snapshot: StateFlow<ArticleListSnapshot?> = _snapshot

    fun get(key: ArticleListQueryKey): List<ArticleListItem> =
        _snapshot.value?.takeIf { it.key == key }?.articles.orEmpty()

    /** Ergebnis der beobachteten Liste - ersetzt den Stand immer. */
    fun put(key: ArticleListQueryKey, articles: List<ArticleListItem>) {
        _snapshot.value = ArticleListSnapshot(key, articles.take(ARTICLE_LIST_CACHE_MAX))
    }

    fun clear() {
        _snapshot.value = null
    }
}

/**
 * RSS-FIX-004/005: Solange weder die beobachtete Liste noch ein passender Zwischenstand
 * vorliegt, wird ein Ladezustand gezeigt - nie eine irrefuehrende leere Liste.
 */
internal fun shouldShowArticleListLoading(
    observedArticles: List<ArticleListItem>?,
    visibleArticles: List<ArticleListItem>
): Boolean = observedArticles == null && visibleArticles.isEmpty()

/**
 * RSS-FIX-005: Favoriten gelten erst als leer, wenn die Liste tatsaechlich geladen wurde
 * (leere Emission) und die Zaehlung 0 bestaetigt - nicht schon beim initialen Zaehlerwert.
 */
internal fun shouldShowFavoritesEmpty(
    isFavorites: Boolean,
    observedArticles: List<ArticleListItem>?,
    visibleArticles: List<ArticleListItem>,
    totalArticleCount: Int?
): Boolean =
    isFavorites && observedArticles != null && visibleArticles.isEmpty() && totalArticleCount == 0

/**
 * RSS-FIX-005: "Keine ungelesenen Artikel" erst nach geladener Liste und bestaetigtem
 * Gesamtbestand - der initiale Zaehlerwert 0 darf keinen falschen Leerzustand ausloesen.
 */
internal fun shouldShowNoUnreadEmpty(
    showUnreadOnly: Boolean,
    observedArticles: List<ArticleListItem>?,
    visibleArticles: List<ArticleListItem>,
    totalArticleCount: Int?
): Boolean =
    showUnreadOnly && observedArticles != null && visibleArticles.isEmpty() &&
        (totalArticleCount ?: 0) > 0

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterialApi::class,
    ExperimentalFoundationApi::class
)
@Composable
fun ArticleListScreen(
    feedId: Long,
    repository: FeedRepository,
    settings: AppPreferences,
    entrySortOrder: EntrySortOrder,
    /** Feedbezogener, persistierter Filterzustand; `null` = noch nicht aus DataStore geladen. */
    showUnreadOnlyPreference: Boolean?,
    showUnreadOnlySaveFailed: Boolean,
    onShowUnreadOnlyChange: (Boolean) -> Unit,
    onOpenArticle: (Long, Boolean) -> Unit,
    onBack: () -> Unit
) {
    val logTag = "ArticleListScreen"
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // Virtueller Feed "Favoriten": keine Netz-Aktualisierung, Titel lokalisiert.
    val isFavorites = feedId == FAVORITES_FEED_ID
    val feed by repository.observeFeed(feedId).collectAsState(initial = null)
    // Der persistierte, feedbezogene Wert (DataStore) ist die Quelle der Wahrheit;
    // [unreadOnlyFilterOverride] haelt nur die unmittelbare Reaktion auf einen Toggle,
    // bis der neue Wert zurueckfliesst. Der Override ist an die feedId gebunden, damit
    // ein Feed-Wechsel keinen fremden Zustand uebernimmt.
    var unreadOnlyFilterOverride by rememberSaveable(feedId) { mutableStateOf<Boolean?>(null) }
    val showUnreadOnly = resolveShowUnreadOnly(unreadOnlyFilterOverride, showUnreadOnlyPreference)
    // Seitengroesse der Liste (Audit RSS-A16): Bei Filter- oder Sortierwechsel beginnt
    // die Liste wieder mit einer Seite, am Listenende wird nachgeladen.
    var pageLimit by rememberSaveable(feedId, showUnreadOnly, entrySortOrder) {
        mutableIntStateOf(ARTICLE_LIST_PAGE_SIZE)
    }
    val newestFirst = entrySortOrder == EntrySortOrder.NEWEST_FIRST
    val articleListQueryKey = remember(feedId, showUnreadOnly, newestFirst) {
        ArticleListQueryKey(
            feedId = feedId,
            unreadOnly = showUnreadOnly,
            newestFirst = newestFirst
        )
    }
    // RSS-FIX-005: Das beobachtete Ergebnis traegt seinen Abfragekontext mit. Ein spaet
    // eintreffendes Ergebnis eines alten Flows (Feed-/Filter-/Sortierwechsel) wird verworfen.
    // RSS-FIX-006: distinctUntilChanged verhindert Recompositionen bei identischen Listen;
    // der Schluessel ist ein stabiler data class, damit der Flow nur bei echtem
    // Kontext- oder Limitwechsel neu entsteht.
    val observedSnapshot by remember(repository, articleListQueryKey, pageLimit) {
        repository.observeArticleListItems(
            feedId = feedId,
            unreadOnly = showUnreadOnly,
            newestFirst = newestFirst,
            limit = pageLimit
        )
            .distinctUntilChanged()
            .map { ArticleListSnapshot(articleListQueryKey, it) }
    }.collectAsState(initial = null)
    val observedArticles = observedSnapshot
        ?.takeIf { it.key == articleListQueryKey }
        ?.articles
    // RSS-FIX-004: Der vorab geladene Stand wird beobachtet (nicht nur einmal gelesen).
    val cachedSnapshot by ArticleListScreenArticleCache.snapshot.collectAsState()
    val cachedArticles = cachedSnapshot
        ?.takeIf { it.key == articleListQueryKey }
        ?.articles
        .orEmpty()
    LaunchedEffect(articleListQueryKey, observedArticles) {
        observedArticles?.let { loadedArticles ->
            ArticleListScreenArticleCache.put(articleListQueryKey, loadedArticles)
        }
    }
    // Zaehler kommen aus eigenen COUNT-Abfragen; sie sind unabhaengig von der Seitengroesse.
    // RSS-FIX-005: initial `null` (noch nicht geladen) statt 0 - sonst entstuende ein
    // falscher Leerzustand, bevor die Datenbank geantwortet hat.
    val unreadCount by remember(repository, feedId) {
        repository.observeUnreadCount(feedId)
    }.collectAsState(initial = null)
    val totalArticleCount by remember(repository, feedId) {
        repository.observeArticleCount(feedId)
    }.collectAsState(initial = null)
    val visibleArticles = observedArticles ?: cachedArticles
    // RSS-FIX-007 / RSS-DIAG-001: Diagnose fuer das sporadische Ausbleiben der Artikelliste.
    // Nur im Debug-Build aktiv; im Release entstehen keine zusaetzlichen Jobs.
    if (BuildConfig.DEBUG) {
        val screenStartMs = remember(feedId) { SystemClock.elapsedRealtime() }
        val latestObserved by rememberUpdatedState(observedArticles)
        val latestCachedSize by rememberUpdatedState(cachedArticles.size)
        val latestTotalCount by rememberUpdatedState(totalArticleCount)
        val latestUnreadCount by rememberUpdatedState(unreadCount)
        val latestFilter by rememberUpdatedState(showUnreadOnly)
        val latestUiSize by rememberUpdatedState(visibleArticles.size)
        LaunchedEffect(observedArticles, visibleArticles.size) {
            DebugLogger.i(
                logTag,
                "Liste-Emission: feedId=$feedId, n=${observedArticles?.size ?: -1}," +
                    " filter=${if (showUnreadOnly) "nurUngelesen" else "alle"}," +
                    " ui=${visibleArticles.size}, nachMs=${SystemClock.elapsedRealtime() - screenStartMs}"
            )
        }
        LaunchedEffect(feedId) {
            delay(ARTICLE_LIST_DIAGNOSTIC_WAIT_MS)
            if (latestObserved == null) {
                DebugLogger.w(
                    logTag,
                    "Keine Artikeldaten nach ${ARTICLE_LIST_DIAGNOSTIC_WAIT_MS} ms:" +
                        " feedId=$feedId," +
                        " filter=${if (latestFilter) "nurUngelesen" else "alle"}," +
                        " emission=keine, cache=$latestCachedSize, ui=$latestUiSize," +
                        " gesamt=${latestTotalCount ?: -1}, ungelesen=${latestUnreadCount ?: -1}"
                )
            }
        }
    }
    val scope = rememberCoroutineScope()
    var isRefreshing by remember { mutableStateOf(false) }
    var showRefreshIndicator by remember { mutableStateOf(false) }
    var refreshStartedAtElapsedMs by remember { mutableLongStateOf(0L) }
    val latestIsRefreshing by rememberUpdatedState(isRefreshing)
    val latestRefreshStartedAtElapsedMs by rememberUpdatedState(refreshStartedAtElapsedMs)
    var refreshIndicatorToken by rememberSaveable { mutableIntStateOf(0) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedArticleId by rememberSaveable { mutableStateOf<Long?>(null) }
    var refreshStatusText by rememberSaveable { mutableStateOf<String?>(null) }
    // Sobald der persistierte Filterwert dieses Feeds zurueckfliesst (Erfolg) oder ein
    // Speicherfehler fuer diesen Feed gemeldet wird, faellt die Ansicht auf den
    // persistierten Wert zurueck.
    LaunchedEffect(feedId, showUnreadOnlyPreference, showUnreadOnlySaveFailed) {
        unreadOnlyFilterOverride = null
        if (showUnreadOnlySaveFailed) {
            DebugLogger.w(logTag, "Filterzustand konnte nicht gespeichert werden: feedId=$feedId", null)
            errorMessage = context.getString(R.string.article_list_filter_save_failed)
        }
    }
    // Stale refreshStatusText nach Process-Death zurücksetzen
    if (refreshStatusText != null && (!isRefreshing || refreshStartedAtElapsedMs <= 0L)) {
        refreshStatusText = null
    }
    var savedFirstVisibleItemIndex by rememberSaveable(feedId) { mutableIntStateOf(0) }
    var savedFirstVisibleItemScrollOffset by rememberSaveable(feedId) { mutableIntStateOf(0) }
    var restoreApplied by remember(feedId) { mutableStateOf(false) }
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = savedFirstVisibleItemIndex,
        initialFirstVisibleItemScrollOffset = savedFirstVisibleItemScrollOffset
    )
    // Naechste Seite laden, sobald das Listenende fast erreicht ist (Audit RSS-A16).
    LaunchedEffect(listState, visibleArticles.size, pageLimit) {
        if (visibleArticles.size < pageLimit) {
            return@LaunchedEffect
        }
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { lastVisibleIndex ->
                if (lastVisibleIndex >= visibleArticles.size - 4) {
                    pageLimit += ARTICLE_LIST_PAGE_SIZE
                }
            }
    }
    fun showRefreshIndicatorBriefly() {
        val token = refreshIndicatorToken + 1
        refreshIndicatorToken = token
        showRefreshIndicator = true
        refreshStatusText = null
        scope.launch {
            delay(ARTICLE_LIST_REFRESH_INDICATOR_DURATION_MS)
            if (refreshIndicatorToken == token) {
                showRefreshIndicator = false
                if (isRefreshing) {
                    refreshStatusText = context.getString(R.string.home_refresh_running)
                }
            }
        }
    }
    val refreshFeed: () -> Unit = {
        scope.launch {
            if (isRefreshing) {
                return@launch
            }
            if (isDefinitelyOffline(context)) {
                errorMessage = noNetworkConnectionMessage(context)
                return@launch
            }
            if (
                isRefreshBlockedForWifiRequirements(
                    context = context,
                    globalRefreshOnlyOnWifi = settings.refreshOnlyOnWifi,
                    feedWifiOnly = feed?.wifiOnly == true
                )
            ) {
                errorMessage = wifiOnlyRefreshMessage(context)
                return@launch
            }
            isRefreshing = true
            refreshStartedAtElapsedMs = SystemClock.elapsedRealtime()
            showRefreshIndicatorBriefly()
            DebugLogger.i(logTag, "Feed-Refresh manuell gestartet: feedId=$feedId")
            try {
                runCatching {
                        withTimeout(SINGLE_FEED_REFRESH_TIMEOUT_MS) {
                            repository.refreshFeed(feedId)
                        }
                    }
                    .onSuccess { inserted ->
                        DebugLogger.i(
                            logTag,
                            "Feed-Refresh erfolgreich: feedId=$feedId, inserted=$inserted"
                        )
                    }
                    .onFailure {
                        if (it is TimeoutCancellationException) {
                            DebugLogger.w(logTag, "Feed-Refresh-Timeout nach ${SINGLE_FEED_REFRESH_TIMEOUT_MS}ms: feedId=$feedId")
                            errorMessage = context.getString(R.string.article_list_refresh_failed)
                        } else if (it !is CancellationException) {
                            DebugLogger.w(logTag, "Feed-Refresh fehlgeschlagen: feedId=$feedId", it)
                            errorMessage = it.toUserMessage(
                                context.getString(R.string.article_list_refresh_failed)
                            )
                        }
                    }
            } finally {
                isRefreshing = false
                refreshStartedAtElapsedMs = 0L
                refreshStatusText = null
            }
        }
    }
    val pullRefreshState = rememberPullRefreshState(
        refreshing = showRefreshIndicator,
        onRefresh = refreshFeed
    )

    LaunchedEffect(feedId, listState) {
        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                savedFirstVisibleItemIndex = index
                savedFirstVisibleItemScrollOffset = offset
            }
    }

    LaunchedEffect(feedId, visibleArticles.size, showUnreadOnly, totalArticleCount) {
        if (!restoreApplied && visibleArticles.isNotEmpty()) {
            val itemCount = visibleArticles.size + 1
            if (itemCount > 0) {
                val targetIndex = savedFirstVisibleItemIndex.coerceAtMost(itemCount - 1)
                listState.scrollToItem(targetIndex, savedFirstVisibleItemScrollOffset)
                restoreApplied = true
                DebugLogger.d(
                    logTag,
                    "Scrollposition wiederhergestellt: feedId=$feedId, index=$targetIndex, offset=$savedFirstVisibleItemScrollOffset"
                )
            }
        }
    }

    LaunchedEffect(feedId, isRefreshing, showRefreshIndicator, refreshStatusText) {
        DebugLogger.d(
            logTag,
            "state feedId=$feedId, isRefreshing=$isRefreshing, showRefreshIndicator=$showRefreshIndicator, " +
                "refreshStatusText=${refreshStatusText != null}"
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (
                event == Lifecycle.Event.ON_START &&
                shouldRecoverStaleRefreshUiState(
                    isRefreshing = latestIsRefreshing,
                    refreshStartedAtElapsedMs = latestRefreshStartedAtElapsedMs,
                    nowElapsedMs = SystemClock.elapsedRealtime()
                )
            ) {
                DebugLogger.w(logTag, "Stale Feed-Refresh-UI-State beim App-Resume zurueckgesetzt: feedId=$feedId")
                isRefreshing = false
                showRefreshIndicator = false
                refreshStatusText = null
                refreshStartedAtElapsedMs = 0L
                refreshIndicatorToken += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LaunchedEffect(feedId) {
        DebugLogger.i(logTag, "Artikelliste geoeffnet: feedId=$feedId")
        repository.markFeedOpened(feedId)
    }

    DisposableEffect(feedId) {
        DebugLogger.i(logTag, "sichtbar: feedId=$feedId")
        onDispose {
            DebugLogger.i(logTag, "verlassen: feedId=$feedId")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (isFavorites) {
                            stringResource(R.string.favorites_title)
                        } else {
                            feed?.customTitle?.ifBlank { null }
                                ?: feed?.title
                                ?: stringResource(R.string.article_default_title)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.common_back)
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val nextValue = !showUnreadOnly
                            unreadOnlyFilterOverride = nextValue
                            DebugLogger.i(
                                logTag,
                                "Filter 'Nur ungelesene' geaendert: feedId=$feedId, showUnreadOnly=$nextValue"
                            )
                            onShowUnreadOnlyChange(nextValue)
                        }
                    ) {
                        Icon(
                            Icons.Default.FilterList,
                            contentDescription = if (showUnreadOnly) {
                                stringResource(R.string.article_list_filter_show_all_cd)
                            } else {
                                stringResource(R.string.article_list_filter_unread_only_cd)
                            },
                            tint = if (showUnreadOnly) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    IconButton(
                        onClick = {
                            DebugLogger.i(logTag, "Alle Artikel als gelesen: feedId=$feedId")
                            scope.launch {
                                runCatching { repository.markAllRead(feedId) }
                                    .onFailure {
                                        if (it !is CancellationException) {
                                            DebugLogger.w(logTag, "Mark all read fehlgeschlagen: feedId=$feedId", it)
                                            errorMessage = it.toUserMessage(
                                                context.getString(R.string.article_list_mark_failed)
                                            )
                                        }
                                    }
                            }
                        }
                    ) {
                        Icon(
                            Icons.Default.DoneAll,
                            contentDescription = stringResource(R.string.article_list_mark_all_read_cd)
                        )
                    }
                    if (!isFavorites) {
                        IconButton(
                            onClick = refreshFeed,
                            enabled = !isRefreshing
                        ) {
                            RefreshActionIcon(
                                isRefreshing = showRefreshIndicator,
                                contentDescription = stringResource(R.string.article_list_refresh_feed_cd)
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (shouldShowArticleListLoading(observedArticles, visibleArticles)) {
                // RSS-FIX-004/006: Beim Betreten einen Ladezustand zeigen, statt eine leere
                // Liste mit "0 ungelesen" vorzutaeuschen.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else if (shouldShowFavoritesEmpty(isFavorites, observedArticles, visibleArticles, totalArticleCount)) {
                // Leerzustand des virtuellen Favoriten-Feeds: Die Ansicht bleibt offen,
                // der Startseiten-Eintrag verschwindet erst beim Zurueckgehen.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.favorites_empty),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (shouldShowNoUnreadEmpty(showUnreadOnly, observedArticles, visibleArticles, totalArticleCount)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        stringResource(R.string.article_list_no_unread_articles),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .pullRefresh(pullRefreshState)
            ) {
                // RSS-FIX-006: Den Zaehler erst zeigen, wenn die Datenbank geantwortet hat.
                // Ein unbekannter Wert darf nicht als bestaetigte 0 erscheinen.
                unreadCount?.let { loadedUnreadCount ->
                    item(key = "article-list-unread-header") {
                        Text(
                            text = pluralStringResource(
                                R.plurals.article_list_unread_count,
                                loadedUnreadCount,
                                loadedUnreadCount
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                }
                itemsIndexed(
                    items = visibleArticles,
                    key = { _, item -> item.id },
                    contentType = { _, _ -> "article" }
                ) { _, item ->
                    val titleColor = if (item.isRead) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    }
                    val bodyColor = if (item.isRead) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f)
                    }
                    val timeColor = if (item.isRead) {
                        MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.95f)
                    }
                    val titleStyle = MaterialTheme.typography.titleMedium
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .combinedClickable(
                                onClick = {
                                    savedFirstVisibleItemIndex = listState.firstVisibleItemIndex
                                    savedFirstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset
                                    DebugLogger.i(
                                        logTag,
                                        "Artikel aus Liste geoeffnet: articleId=${item.id}, feedId=$feedId"
                                    )
                                    onOpenArticle(item.id, isFavorites)
                                },
                                onLongClick = { selectedArticleId = item.id }
                            )
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = item.title,
                                    style = titleStyle,
                                    fontWeight = if (item.isRead) FontWeight.Normal else FontWeight.ExtraBold,
                                    color = titleColor,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Column(
                                modifier = Modifier.padding(start = 6.dp),
                                horizontalAlignment = Alignment.End,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                                    IconButton(
                                        onClick = {
                                            DebugLogger.d(
                                                logTag,
                                                "Favoritenstatus wechseln: articleId=${item.id}, target=${!item.isFavorite}"
                                            )
                                            scope.launch {
                                                runCatching {
                                                    repository.setFavorite(item.id, !item.isFavorite)
                                                }.onFailure {
                                                    if (it !is CancellationException) {
                                                        DebugLogger.w(
                                                            logTag,
                                                            "Favoritenstatus konnte nicht geaendert werden: articleId=${item.id}",
                                                            it
                                                        )
                                                        errorMessage = it.toUserMessage(
                                                            context.getString(R.string.article_list_favorite_failed)
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                        modifier = Modifier.size(28.dp)
                                    ) {
                                        if (item.isFavorite) {
                                            Icon(
                                                Icons.Filled.Star,
                                                contentDescription = stringResource(R.string.article_list_remove_favorite_cd),
                                                tint = MaterialTheme.colorScheme.primary,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        } else {
                                            Icon(
                                                Icons.Outlined.StarOutline,
                                                contentDescription = stringResource(R.string.article_list_add_favorite_cd),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    // Relative Zeit nur einmal je Zeitstempel formatieren; beim
                                    // Scrollen wurde sie sonst bei jedem Binden neu berechnet
                                    // (RSS-PERF-001).
                                    text = remember(item.publishedAt) {
                                        formatRelativeTime(item.publishedAt)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = timeColor,
                                    maxLines = 1
                                )
                            }
                        }
                        if (item.plainText.isNotBlank()) {
                            Text(
                                text = item.plainText.take(220),
                                style = MaterialTheme.typography.bodyMedium,
                                color = bodyColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    HorizontalDivider()
                }
            }
            } // end else (filtered-empty vs list)
            PullRefreshIndicator(
                refreshing = showRefreshIndicator,
                state = pullRefreshState,
                modifier = Modifier.align(Alignment.TopCenter)
            )
            if (refreshStatusText != null && !showRefreshIndicator) {
                Text(
                    text = refreshStatusText!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp)
                )
            }
        }
    }

    errorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { errorMessage = null },
            title = { Text(stringResource(R.string.common_error)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { errorMessage = null }) {
                    Text(stringResource(R.string.common_ok))
                }
            }
        )
    }

    selectedArticleId?.let { articleId ->
        val selectedArticle = visibleArticles.firstOrNull { it.id == articleId }
        if (selectedArticle != null) {
            AlertDialog(
                onDismissRequest = { selectedArticleId = null },
                title = { Text(stringResource(R.string.article_list_mark_dialog_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(selectedArticle.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            selectedArticleId = null
                            scope.launch {
                                runCatching { repository.markRead(articleId) }
                                    .onFailure {
                                        if (it !is CancellationException) {
                                            errorMessage = it.toUserMessage(
                                                context.getString(R.string.article_list_mark_read_failed)
                                            )
                                        }
                                    }
                            }
                        },
                        enabled = !selectedArticle.isRead
                    ) {
                        Text(stringResource(R.string.article_list_mark_read_action))
                    }
                },
                dismissButton = {
                    Row {
                        TextButton(
                            onClick = {
                                shareArticle(context, selectedArticle.title, selectedArticle.link)
                                selectedArticleId = null
                            }
                        ) {
                            Text(stringResource(R.string.article_share_action))
                        }
                        TextButton(
                            onClick = {
                                selectedArticleId = null
                                scope.launch {
                                runCatching { repository.markUnread(articleId) }
                                    .onFailure {
                                        if (it !is CancellationException) {
                                            errorMessage = it.toUserMessage(
                                                context.getString(R.string.article_list_mark_unread_failed)
                                            )
                                        }
                                    }
                                }
                            },
                            enabled = selectedArticle.isRead
                        ) {
                            Text(stringResource(R.string.article_list_mark_unread_action))
                        }
                        TextButton(onClick = { selectedArticleId = null }) {
                            Text(stringResource(R.string.common_cancel))
                        }
                    }
                }
            )
        } else {
            selectedArticleId = null
        }
    }
}

private const val ARTICLE_LIST_REFRESH_INDICATOR_DURATION_MS = 700L

/**
 * Wendet den Filter „Nur ungelesene Artikel" an. Reine Funktion, damit die Filterlogik
 * ohne Compose-UI testbar bleibt; Verhalten unveraendert zur bisherigen Inline-Logik.
 */
/**
 * Ermittelt den anzuzeigenden Filterzustand: Der unmittelbare Toggle-Override gewinnt,
 * danach der persistierte feedbezogene Wert; ist beides unbekannt (DataStore noch nicht
 * geladen), gilt `false` (alle Artikel) - ohne dabei etwas zu speichern.
 */
internal fun resolveShowUnreadOnly(
    override: Boolean?,
    preference: Boolean?
): Boolean = override ?: preference ?: false




