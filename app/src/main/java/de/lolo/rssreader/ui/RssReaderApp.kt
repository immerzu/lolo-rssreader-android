package de.lolo.rssreader.ui

import android.content.Context
import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation.NavType
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import de.lolo.rssreader.R
import de.lolo.rssreader.debug.DebugLogger
import de.lolo.rssreader.data.network.hasWifiConnection
import de.lolo.rssreader.data.repository.FeedRepository
import de.lolo.rssreader.data.settings.AppPreferences
import de.lolo.rssreader.data.settings.EntrySortOrder
import de.lolo.rssreader.data.settings.SettingsRepository
import de.lolo.rssreader.sync.RefreshScheduler
import de.lolo.rssreader.ui.navigation.Screen
import de.lolo.rssreader.ui.screens.ArticleListQueryKey
import de.lolo.rssreader.ui.screens.ARTICLE_LIST_PAGE_SIZE
import de.lolo.rssreader.ui.screens.ArticleListScreen
import de.lolo.rssreader.ui.screens.ArticleListScreenArticleCache
import de.lolo.rssreader.ui.screens.ArticleReaderScreen
import de.lolo.rssreader.ui.screens.FeedConfigScreen
import de.lolo.rssreader.ui.screens.HomeScreen
import de.lolo.rssreader.data.network.isDefinitelyOffline
import de.lolo.rssreader.ui.screens.SearchScreen
import de.lolo.rssreader.ui.screens.SettingsRouteScreen
import de.lolo.rssreader.ui.screens.findHostActivity
import de.lolo.rssreader.ui.theme.RssReaderTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

@Composable
fun RssReaderApp(
    repository: FeedRepository,
    settingsRepository: SettingsRepository,
    refreshScheduler: RefreshScheduler
) {
    val navController = rememberNavController()
    val settings by settingsRepository.settings.collectAsState(initial = null)
    val readFailures by repository.readFailures.collectAsState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val appContext = LocalContext.current.applicationContext
    val activityContext = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = currentBackStackEntry?.destination?.route
    val latestCurrentRoute by rememberUpdatedState(currentRoute)
    val latestSettings by rememberUpdatedState(settings)
    var lastBackgroundedAtElapsedMs by remember { mutableLongStateOf(0L) }
    var foregroundRefreshInProgress by remember { mutableStateOf(false) }
    var isFirstSettingsLoad by remember { mutableStateOf(true) }
    var feedListReady by remember { mutableStateOf(false) }
    var showUnreadOnlySaveFailedForFeed by remember { mutableStateOf<Long?>(null) }

    fun launchForegroundRefreshIfNeeded(nowElapsedMs: Long) {
        val loadedSettings = latestSettings ?: return
        if (
            foregroundRefreshInProgress ||
            !shouldRefreshOnForeground(
                settings = loadedSettings,
                lastBackgroundedAtElapsedMs = lastBackgroundedAtElapsedMs,
                nowElapsedMs = nowElapsedMs
            )
        ) {
            return
        }

        foregroundRefreshInProgress = true
        scope.launch {
            try {
                val hasWifiConnection = hasWifiConnection(appContext, requireInternetCapability = false)
                if (
                    isDefinitelyOffline(appContext) ||
                    shouldSkipForegroundRefreshForWifiOnlySetting(
                        settings = loadedSettings,
                        hasWifiConnection = hasWifiConnection
                    )
                ) {
                    DebugLogger.i(
                        "RssReaderApp",
                        "Vordergrund-Aktualisierung uebersprungen: offlineOderWifiOnly, " +
                            "refreshOnlyOnWifi=${loadedSettings.refreshOnlyOnWifi}, hasWifi=$hasWifiConnection"
                    )
                    return@launch
                }

                DebugLogger.i(
                    "RssReaderApp",
                    "Vordergrund-Aktualisierung nach Inaktivitaet gestartet"
                )
                val stats = repository.refreshAll(hasWifiConnection = hasWifiConnection)
                DebugLogger.i(
                    "RssReaderApp",
                    "Vordergrund-Aktualisierung beendet: refreshed=${stats.refreshedFeeds}, " +
                        "failed=${stats.failedFeeds}, skipped=${stats.skippedFeeds}, new=${stats.newArticles}"
                )
            } finally {
                foregroundRefreshInProgress = false
            }
        }
    }

    LaunchedEffect(settings?.refreshIntervalMinutes, settings?.refreshOnlyOnWifi) {
        settings?.let { loadedSettings ->
            // RSS-PERF-002: Planen der Hintergrundarbeit inklusive WorkManager-Initialisierung
            // gehoert nicht in den Main-Thread des Kaltstarts.
            withContext(Dispatchers.IO) {
                refreshScheduler.sync(loadedSettings)
            }
        }
    }

    LaunchedEffect(settings) {
        if (isFirstSettingsLoad && settings != null) {
            isFirstSettingsLoad = false
            DebugLogger.i(
                "RssReaderApp",
                "Settings erstmals geladen, warte auf die vollstaendige Feed-Uebersicht"
            )
            // Erst die gespeicherte Uebersicht zeichnen, dann aktualisieren: sonst konkurrieren
            // zehn Netzabrufe samt Datenbankschreibvorgaengen mit der ersten Abfrage
            // (RSS-PERF-001). Seit RSS-PERF-002 wartet der Start auf das Signal aus dem
            // HomeScreen statt auf eine feste Zeit; der Marker blockiert solange weitere
            // Trigger, damit die Aktualisierung genau einmal startet.
            foregroundRefreshInProgress = true
            scope.launch {
                withTimeoutOrNull(FIRST_REFRESH_MAX_WAIT_MS) {
                    snapshotFlow { feedListReady }.first { it }
                }
                foregroundRefreshInProgress = false
                launchForegroundRefreshIfNeeded(SystemClock.elapsedRealtime())
            }
        }
    }

    LaunchedEffect(currentRoute) {
        DebugLogger.i("RssReaderApp", "Route aktiv: ${currentRoute ?: "(none)"}")
    }

    // TTFD (RSS-PERF-003): Erst wenn die gespeicherte Uebersicht steht und die Einstellungen
    // geladen sind, ist die Startseite vollstaendig und bedienbar. Android zaehlt sie dann als
    // "fully drawn" - das ist die Messgroesse fuer die Startzeit.
    var fullyDrawnReported by remember { mutableStateOf(false) }
    LaunchedEffect(feedListReady, settings) {
        if (!fullyDrawnReported && feedListReady && settings != null) {
            fullyDrawnReported = true
            findHostActivity(activityContext)?.reportFullyDrawn()
            DebugLogger.i("RssReaderApp", "reportFullyDrawn: Feed-Uebersicht vollstaendig")
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    lastBackgroundedAtElapsedMs = SystemClock.elapsedRealtime()
                    DebugLogger.i(
                        "RssReaderApp",
                        "App im Hintergrund: currentRoute=${latestCurrentRoute ?: "(none)"}"
                    )
                }

                Lifecycle.Event.ON_START -> {
                    val nowElapsedMs = SystemClock.elapsedRealtime()
                    DebugLogger.i(
                        "RssReaderApp",
                        "App im Vordergrund: currentRoute=${latestCurrentRoute ?: "(none)"}, lastBackgroundedAtElapsedMs=$lastBackgroundedAtElapsedMs"
                    )
                    launchForegroundRefreshIfNeeded(nowElapsedMs)
                    if (
                        latestCurrentRoute == Screen.Reader.route &&
                        shouldResetReaderAfterInactivity(
                            lastBackgroundedAtElapsedMs = lastBackgroundedAtElapsedMs,
                            nowElapsedMs = nowElapsedMs
                        )
                    ) {
                        DebugLogger.i(
                            "RssReaderApp",
                            "Reader-Inaktivitaet erkannt, springe zur Hauptseite zurueck"
                        )
                        navController.navigate(Screen.Home.route) {
                            popUpTo(Screen.Home.route) { inclusive = false }
                            launchSingleTop = true
                        }
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    RssReaderTheme(themeMode = settings?.themeMode ?: AppPreferences().themeMode) {
        Surface {
            Box(modifier = Modifier.fillMaxSize()) {
            NavHost(navController = navController, startDestination = Screen.Home.route) {
                composable(Screen.Home.route) {
                    val loadedSettings = settings ?: AppPreferences()
                    HomeScreen(
                        repository = repository,
                        settings = loadedSettings,
                        settingsLoaded = settings != null,
                        isForegroundRefreshing = foregroundRefreshInProgress,
                        onOpenFeed = { feedId ->
                            // RSS-FIX-005: Erste Seite beim Klick vorladen. Der gespeicherte
                            // Ungelesen-Filter des Feeds wird zuvor gelesen (DataStore), damit
                            // der Vorabstand exakt zum spaeteren Abfragekontext passt.
                            val newestFirst =
                                loadedSettings.entrySortOrder == EntrySortOrder.NEWEST_FIRST
                            scope.launch {
                                try {
                                    val unreadOnly =
                                        settingsRepository.unreadOnlyFilterForFeed(feedId).first()
                                    val prefetched = repository.loadArticleListItems(
                                        feedId = feedId,
                                        unreadOnly = unreadOnly,
                                        newestFirst = newestFirst,
                                        limit = ARTICLE_LIST_PAGE_SIZE
                                    )
                                    ArticleListScreenArticleCache.putIfAbsent(
                                        ArticleListQueryKey(
                                            feedId = feedId,
                                            unreadOnly = unreadOnly,
                                            newestFirst = newestFirst
                                        ),
                                        prefetched
                                    )
                                } catch (cancellation: CancellationException) {
                                    throw cancellation
                                } catch (error: Exception) {
                                    DebugLogger.w(
                                        "RssReaderApp",
                                        "Vorabladen der Artikelliste fehlgeschlagen: feedId=$feedId",
                                        error
                                    )
                                }
                            }
                            navController.navigate(Screen.ArticleList.create(feedId))
                        },
                        onAddFeed = {
                            navController.navigate(Screen.AddFeed.route)
                        },
                        onEditFeed = { feedId ->
                            navController.navigate(Screen.EditFeed.create(feedId))
                        },
                        onOpenSearch = {
                            navController.navigate(Screen.Search.route)
                        },
                        onOpenSettings = {
                            navController.navigate(Screen.Settings.route)
                        },
                        onFeedListReady = { feedListReady = true }
                    )
                }
                composable(Screen.Search.route) {
                    SearchScreen(
                        repository = repository,
                        onOpenArticle = { articleId ->
                            navController.navigate(Screen.Reader.create(articleId))
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(Screen.Settings.route) {
                    val loadedSettings = settings ?: AppPreferences()
                    SettingsRouteScreen(
                        settings = loadedSettings,
                        settingsRepository = settingsRepository,
                        onOpenOverview = {
                            navController.navigate(Screen.Home.route) {
                                popUpTo(Screen.Home.route) { inclusive = false }
                                launchSingleTop = true
                            }
                        }
                    )
                }
                composable(Screen.AddFeed.route) {
                    FeedConfigScreen(
                        repository = repository,
                        feedId = null,
                        onBack = { navController.popBackStack() },
                        onDone = { navController.popBackStack() }
                    )
                }
                composable(
                    route = Screen.EditFeed.route,
                    arguments = listOf(navArgument("feedId") { type = NavType.LongType })
                ) { backStackEntry ->
                    val feedId = backStackEntry.arguments?.getLong("feedId") ?: return@composable
                    FeedConfigScreen(
                        repository = repository,
                        feedId = feedId,
                        onBack = { navController.popBackStack() },
                        onDone = { navController.popBackStack() }
                    )
                }
                composable(
                    route = Screen.ArticleList.route,
                    arguments = listOf(navArgument("feedId") { type = NavType.LongType })
                ) { backStackEntry ->
                    val feedId = backStackEntry.arguments?.getLong("feedId") ?: return@composable
                    // Feedbezogener Filterzustand (Issue #12): eigener DataStore-Key je feedId.
                    val unreadOnlyPreference by remember(feedId) {
                        settingsRepository.unreadOnlyFilterForFeed(feedId)
                    }.collectAsState(initial = null)
                    ArticleListScreen(
                        feedId = feedId,
                        repository = repository,
                        settings = settings ?: AppPreferences(),
                        entrySortOrder = settings?.entrySortOrder ?: AppPreferences().entrySortOrder,
                        showUnreadOnlyPreference = unreadOnlyPreference,
                        showUnreadOnlySaveFailed = showUnreadOnlySaveFailedForFeed == feedId,
                        onShowUnreadOnlyChange = { value ->
                            scope.launch {
                                runCatching { settingsRepository.setUnreadOnlyFilterForFeed(feedId, value) }
                                    .onSuccess {
                                        if (showUnreadOnlySaveFailedForFeed == feedId) {
                                            showUnreadOnlySaveFailedForFeed = null
                                        }
                                    }
                                    .onFailure { throwable ->
                                        showUnreadOnlySaveFailedForFeed = feedId
                                        DebugLogger.w(
                                            "RssReaderApp",
                                            "Filterzustand 'Nur ungelesene' konnte nicht gespeichert werden: feedId=$feedId",
                                            throwable
                                        )
                                    }
                            }
                        },
                        onOpenArticle = { articleId, favoritesContext ->
                            navController.navigate(Screen.Reader.create(articleId, favoritesContext))
                        },
                        onBack = { navController.popBackStack() }
                    )
                }
                composable(
                    route = Screen.Reader.route,
                    arguments = listOf(
                        navArgument("articleId") { type = NavType.LongType },
                        navArgument("favorites") {
                            type = NavType.BoolType
                            defaultValue = false
                        }
                    )
                ) { backStackEntry ->
                    val articleId = backStackEntry.arguments?.getLong("articleId") ?: return@composable
                    val favoritesContext = backStackEntry.arguments?.getBoolean("favorites") ?: false
                    ArticleReaderScreen(
                        articleId = articleId,
                        repository = repository,
                        showImages = settings?.showImages ?: true,
                        articleBodyTextSizeOffset = settings?.articleBodyTextSizeOffset ?: 0,
                        favoritesContext = favoritesContext,
                        onBack = { navController.popBackStack() }
                    )
                }
            }
            // Datenbank-Lesefehler sichtbar machen (Audit RSS-A34): Die betroffenen
            // Screens behalten ihren Ladezustand bzw. letzten Stand, statt einen
            // Leerzustand vorzutaeuschen.
            readFailures.values.firstOrNull()?.let {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                    tonalElevation = 6.dp
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.data_read_failed),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { repository.clearReadFailures() }) {
                            Text(stringResource(R.string.common_ok))
                        }
                    }
                }
            }
            }
        }
    }
}

internal fun shouldResetReaderAfterInactivity(
    lastBackgroundedAtElapsedMs: Long,
    nowElapsedMs: Long,
    timeoutMs: Long = READER_INACTIVITY_RESET_TIMEOUT_MS
): Boolean {
    if (lastBackgroundedAtElapsedMs <= 0L || nowElapsedMs <= lastBackgroundedAtElapsedMs) {
        return false
    }
    return nowElapsedMs - lastBackgroundedAtElapsedMs >= timeoutMs
}

internal const val READER_INACTIVITY_RESET_TIMEOUT_MS = 15L * 60L * 1000L
internal const val FOREGROUND_REFRESH_AFTER_INACTIVITY_TIMEOUT_MS = 5L * 60L * 60L * 1000L
internal const val FOREGROUND_REFRESH_ON_START_TIMEOUT_MS = 5L * 60L * 1000L
// Hoechste Wartezeit nach dem ersten Start, bis die gespeicherte Uebersicht steht (RSS-PERF-002).
// Danach wird auch ohne Signal aktualisiert, damit die Einstellung "beim Start aktualisieren"
// nicht ausfaellt.
internal const val FIRST_REFRESH_MAX_WAIT_MS = 2_000L

internal fun isForegroundRefreshEnabled(settings: AppPreferences): Boolean {
    return settings.refreshOnStart || settings.refreshIntervalMinutes > 0
}

internal fun foregroundRefreshInactivityTimeoutMs(
    settings: AppPreferences,
    defaultTimeoutMs: Long = FOREGROUND_REFRESH_AFTER_INACTIVITY_TIMEOUT_MS
): Long {
    if (settings.refreshOnStart && settings.refreshIntervalMinutes <= 0) {
        return FOREGROUND_REFRESH_ON_START_TIMEOUT_MS
    }
    return settings.refreshIntervalMinutes
        .takeIf { it > 0 }
        ?.let { TimeUnit.MINUTES.toMillis(it.toLong()) }
        ?: defaultTimeoutMs
}

internal fun shouldRefreshOnForeground(
    settings: AppPreferences,
    lastBackgroundedAtElapsedMs: Long,
    nowElapsedMs: Long,
    defaultTimeoutMs: Long = FOREGROUND_REFRESH_AFTER_INACTIVITY_TIMEOUT_MS
): Boolean {
    if (!isForegroundRefreshEnabled(settings)) return false
    // Cold Start (lastBackgroundedAtElapsedMs <= 0L): nur refreshen wenn refreshOnStart aktiv
    if (lastBackgroundedAtElapsedMs <= 0L) return settings.refreshOnStart
    if (nowElapsedMs <= lastBackgroundedAtElapsedMs) return false
    return nowElapsedMs - lastBackgroundedAtElapsedMs >= foregroundRefreshInactivityTimeoutMs(settings, defaultTimeoutMs)
}

internal fun shouldSkipForegroundRefreshForWifiOnlySetting(
    settings: AppPreferences,
    hasWifiConnection: Boolean
): Boolean {
    return settings.refreshOnlyOnWifi && !hasWifiConnection
}




