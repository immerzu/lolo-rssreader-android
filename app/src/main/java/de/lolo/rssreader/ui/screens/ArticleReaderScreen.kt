package de.lolo.rssreader.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.ViewConfiguration

import android.text.TextUtils
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.RenderProcessGoneDetail
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.compose.AsyncImage
import de.lolo.rssreader.R
import de.lolo.rssreader.data.db.ArticleNavigationEntry
import de.lolo.rssreader.data.db.ArticleEntity
import de.lolo.rssreader.data.network.ExtractedArticleContent
import de.lolo.rssreader.data.network.UrlRedaction
import de.lolo.rssreader.data.repository.FAVORITES_FEED_ID
import de.lolo.rssreader.data.repository.FeedRepository
import de.lolo.rssreader.debug.DebugLogger
import de.lolo.rssreader.ui.formatRelativeTime
import de.lolo.rssreader.ui.shareArticle
import java.io.ByteArrayInputStream
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import kotlin.math.abs
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleReaderScreen(
    articleId: Long,
    repository: FeedRepository,
    showImages: Boolean,
    articleBodyTextSizeOffset: Int,
    favoritesContext: Boolean = false,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val effectiveArticleBodyTextSizeOffset = articleBodyTextSizeOffset.coerceIn(-2, 2)
    var currentArticleId by rememberSaveable { mutableLongStateOf(articleId) }
    var article by remember { mutableStateOf<ArticleEntity?>(null) }
    var isLoadingArticle by rememberSaveable { mutableStateOf(true) }
    var swipeDirection by remember { mutableStateOf(SwipeDirection.None) }
    var hasShownInitialArticle by rememberSaveable { mutableStateOf(false) }
    var showSwipeHint by rememberSaveable { mutableStateOf(false) }
    var activeWebView by remember { mutableStateOf<WebView?>(null) }
    var webViewFailed by remember(currentArticleId) { mutableStateOf(false) }
    var isFeedHeavy by remember { mutableStateOf(false) }
    val webSwipeTracker = remember { WebSwipeTracker() }
    val defaultBodyTextStyle = MaterialTheme.typography.bodyLarge
    // Wurde der Reader aus der Favoritenliste geoeffnet, stammen die Wisch-Nachbarn
    // aus der Favoritenliste, nicht aus dem Quellfeed (Audit RSS-A20).
    val navigationFeedId = if (favoritesContext) FAVORITES_FEED_ID else article?.feedId
    val articleNavigationFlow = remember(repository, navigationFeedId) {
        navigationFeedId?.let(repository::observeArticleNavigation) ?: flowOf(emptyList())
    }
    val articleNavigation by articleNavigationFlow.collectAsState(initial = emptyList())
    val fallbackBodyTextStyle = remember(defaultBodyTextStyle, effectiveArticleBodyTextSizeOffset) {
        defaultBodyTextStyle.copy(
            fontSize = (defaultBodyTextStyle.fontSize.value + effectiveArticleBodyTextSizeOffset).sp
        )
    }
    val currentIndex by remember(article?.id, articleNavigation) {
        derivedStateOf { articleNavigation.indexOfFirst { it.id == article?.id } }
    }
    val newerArticleId by remember(currentIndex, articleNavigation) {
        derivedStateOf {
            if (currentIndex > 0) articleNavigation[currentIndex - 1].id else null
        }
    }
    val olderArticleId by remember(currentIndex, articleNavigation) {
        derivedStateOf {
            if (currentIndex != -1 && currentIndex < articleNavigation.lastIndex) {
                articleNavigation[currentIndex + 1].id
            } else {
                null
            }
        }
    }
    val openInBrowser = { openArticleInBrowser(context, article?.link) }
    var fullTextState by remember(currentArticleId) { mutableStateOf<FullTextState>(FullTextState.Idle) }
    var showFullText by remember(currentArticleId) { mutableStateOf(false) }
    // Artikel, die in dieser Reader-Sitzung bereits als gelesen markiert wurden.
    // Verhindert Doppelmarkierungen, wenn mehrere Ausloeser (Oeffnen, Wischen, Verlassen)
    // denselben Artikel betreffen.
    val markedReadArticleIds = remember { mutableSetOf<Long>() }
    val loadFullText: () -> Unit = {
        val targetArticle = article
        val targetUrl = targetArticle?.link?.trim().orEmpty()
        if (targetArticle == null || targetUrl.isBlank()) {
            // Kein Artikellink: stiller Fallback auf den Feed-Inhalt, keine Meldung.
            fullTextState = FullTextState.Idle
            DebugLogger.w(TAG, "Volltext nicht moeglich: kein Artikellink, articleId=${targetArticle?.id}")
        } else if (fullTextState !is FullTextState.Loading) {
            fullTextState = FullTextState.Loading
            scope.launch {
                DebugLogger.i(TAG, "Volltext wird geladen: articleId=${targetArticle.id}")
                runCatching { repository.fetchArticleFullText(targetUrl) }
                    .onSuccess { content ->
                        fullTextState = FullTextState.Success(content)
                        showFullText = true
                        DebugLogger.i(
                            TAG,
                            "Volltext geladen: articleId=${targetArticle.id}, chars=${content.plainText.length}, images=${content.imageUrls.size}"
                        )
                    }
                    .onFailure { throwable ->
                        if (throwable is CancellationException) {
                            throw throwable
                        }
                        // Stiller Fallback: kein Banner, keine Meldung - der Feed-Inhalt bleibt stehen.
                        fullTextState = FullTextState.Idle
                        showFullText = false
                        DebugLogger.w(
                            TAG,
                            "Volltext fehlgeschlagen, Fallback auf Feed-Inhalt: articleId=${targetArticle.id}",
                            throwable
                        )
                    }
            }
        }
    }
    val triggerSwipe: (SwipeDirection) -> Unit = { direction ->
        val targetArticleId = resolveSwipeTargetArticleId(direction, newerArticleId, olderArticleId)
        if (targetArticleId != null) {
            val leavingArticleId = currentArticleId
            scope.launch {
                // Waagerechtes Weiterwischen: der verlassene Artikel gilt als gelesen.
                // Bei erstem/letztem Artikel ist targetArticleId null -> kein Wechsel, keine Markierung.
                markArticleReadOnce(
                    articleId = leavingArticleId,
                    alreadyMarkedIds = markedReadArticleIds,
                    markRead = { id -> withContext(Dispatchers.IO) { repository.markRead(id) } },
                    onFailure = { id, throwable ->
                        DebugLogger.w(
                            TAG,
                            "Artikel konnte nicht als gelesen markiert werden: articleId=$id",
                            throwable
                        )
                    }
                )
                swipeDirection = direction
                currentArticleId = targetArticleId
            }
        }
    }

    // Nur die erste Komposition uebernimmt die Route-ID. Nach einer Activity-Neuerstellung
    // steht currentArticleId bereits auf dem zuletzt gelesenen Artikel; ein erneutes
    // Zuweisen wuerde zum Einstiegsartikel zurueckspringen (Audit RSS-A21).
    LaunchedEffect(articleId) {
        if (!hasShownInitialArticle) {
            currentArticleId = articleId
        }
    }

    // Bedienweg ohne Wischgeste (TalkBack, Tastatur, Schaltersteuerung): der
    // Artikelwechsel ist sonst nur ueber Touch-Gesten erreichbar (Audit RSS-A22).
    val nextArticleLabel = stringResource(R.string.article_reader_next_article)
    val previousArticleLabel = stringResource(R.string.article_reader_previous_article)

    LaunchedEffect(currentArticleId) {
        isLoadingArticle = true
        webViewFailed = false
        DebugLogger.i(TAG, "Artikel wird geladen: articleId=$currentArticleId")
        // Ein Lesefehler der Datenbank darf die Leseransicht nicht abbrechen
        // (Audit RSS-A34).
        val loadedArticle = runCatching {
            withContext(Dispatchers.IO) { repository.getArticle(currentArticleId) }
        }.onFailure { throwable ->
            if (throwable is CancellationException) throw throwable
            DebugLogger.w(TAG, "Artikel konnte nicht gelesen werden: articleId=$currentArticleId", throwable)
        }.getOrNull()
        article = loadedArticle
        if (loadedArticle != null) {
            DebugLogger.i(TAG, "Artikel geladen: articleId=${loadedArticle.id}, title=${loadedArticle.title.take(80)}")
            // Oeffnen markiert wie bisher den Einstiegsartikel. Beim Weiterwischen uebernimmt
            // triggerSwipe die Markierung des verlassenen Artikels, beim Verlassen der
            // Leseransicht markiert markVisibleArticleAsReadOnExit den zuletzt sichtbaren.
            if (shouldMarkReadOnArticleLoad(currentArticleId, articleId)) {
                // Der Guard wird erst NACH erfolgreichem Schreiben gesetzt: ein DB-Fehler
                // laesst den Artikel ungelesen und blockiert keinen spaeteren Versuch.
                markArticleReadOnce(
                    articleId = currentArticleId,
                    alreadyMarkedIds = markedReadArticleIds,
                    markRead = { id -> withContext(Dispatchers.IO) { repository.markRead(id) } },
                    onFailure = { id, throwable ->
                        DebugLogger.w(
                            TAG,
                            "Artikel konnte nicht als gelesen markiert werden: articleId=$id",
                            throwable
                        )
                    }
                )
            }
            val feed = runCatching {
                withContext(Dispatchers.IO) { repository.getFeed(loadedArticle.feedId) }
            }.getOrNull()
            isFeedHeavy = feed?.heavy == true
            if (isFeedHeavy) {
                DebugLogger.i(TAG, "Heavy-Feed erkannt: feedId=${loadedArticle.feedId}, articleId=${loadedArticle.id}")
            }
        } else {
            DebugLogger.w(TAG, "Artikel nicht gefunden: articleId=$currentArticleId")
        }
        isLoadingArticle = false
    }

    LaunchedEffect(article?.id) {
        if (article != null) {
            if (!hasShownInitialArticle) {
                hasShownInitialArticle = true
            }
            showSwipeHint = true
            delay(SWIPE_HINT_DURATION_MS.toLong())
            showSwipeHint = false
        }
    }

    LaunchedEffect(article?.id, swipeDirection) {
        if (article != null && swipeDirection != SwipeDirection.None) {
            delay(ARTICLE_SWITCH_ANIMATION_MS.toLong())
            swipeDirection = SwipeDirection.None
        }
    }

    // Der zuletzt tatsaechlich im Reader sichtbar geladene Artikel. Wird beim Verlassen
    // der Leseransicht markiert (siehe markVisibleArticleAsReadOnExit).
    val latestLoadedArticleId by rememberUpdatedState(article?.id ?: 0L)
    fun markVisibleArticleAsReadOnExit() {
        val visibleArticleId = latestLoadedArticleId
        if (shouldMarkArticleRead(visibleArticleId, markedReadArticleIds)) {
            markedReadArticleIds += visibleArticleId
            repository.markReadInBackground(visibleArticleId)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            destroyWebView(activeWebView)
            activeWebView = null
        }
    }

    // Verlassen der Leseransicht: deckt sowohl den Navigations-Ausstieg (Zurueck-Pfeil,
    // Back-Taste, Systemgeste -> onDispose) als auch das In-den-Hintergrund-Gehen
    // (Home-Button -> ON_STOP) ab. Der Set-Guard sorgt fuer genau eine Markierung.
    val readerLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(readerLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                markVisibleArticleAsReadOnExit()
            }
        }
        readerLifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            readerLifecycleOwner.lifecycle.removeObserver(observer)
            markVisibleArticleAsReadOnExit()
        }
    }

    // Zusätzliche Absicherung bei Artikelwechsel: Wenn der Artikel gewechselt wird,
    // den noch aktiven WebView zerstören, falls AndroidView.onRelease nicht rechtzeitig feuert.
    DisposableEffect(currentArticleId) {
        val capturedWebView = activeWebView
        onDispose {
            destroyWebView(capturedWebView)
            if (activeWebView === capturedWebView) {
                activeWebView = null
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = article?.title ?: stringResource(R.string.article_default_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    Row {
                        IconButton(onClick = onBack) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(R.string.common_back)
                            )
                        }
                    }
                },
                actions = {
                    if (!article?.link.isNullOrBlank()) {
                        // Ein einziges Volltext-Symbol (A4-Blatt) mit kombinierter Funktion:
                        // Idle -> laden, Success -> zwischen Volltext und Kurzfassung umschalten.
                        val fullTextLoaded = fullTextState is FullTextState.Success
                        val fullTextLoading = fullTextState is FullTextState.Loading
                        val fullTextContentDescriptionRes = when {
                            !fullTextLoaded -> R.string.article_reader_full_text_cd
                            showFullText -> R.string.article_reader_full_text_show_feed
                            else -> R.string.article_reader_full_text_show_full
                        }
                        IconButton(
                            onClick = {
                                when {
                                    fullTextLoading -> Unit
                                    fullTextLoaded -> showFullText = !showFullText
                                    else -> loadFullText()
                                }
                            },
                            enabled = !fullTextLoading
                        ) {
                            if (fullTextLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp
                                )
                            } else {
                                Icon(
                                    Icons.AutoMirrored.Filled.Article,
                                    contentDescription = stringResource(fullTextContentDescriptionRes),
                                    tint = if (fullTextLoaded && showFullText) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                        IconButton(onClick = { shareArticle(context, article?.title, article?.link) }) {
                            Icon(
                                Icons.Default.Share,
                                contentDescription = stringResource(R.string.article_share_cd)
                            )
                        }
                        IconButton(onClick = openInBrowser) {
                            Icon(
                                Icons.Default.OpenInBrowser,
                                contentDescription = stringResource(R.string.article_reader_open_browser_cd)
                            )
                        }
                    }
                }
            )
        }
    ) { padding ->
        if (isLoadingArticle && article == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator()
            }
        } else if (article == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.article_reader_not_found),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            val colorScheme = MaterialTheme.colorScheme
            Box(modifier = Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = article,
                    transitionSpec = {
                        if (!hasShownInitialArticle || initialState == null || targetState == null) {
                            ContentTransform(
                                targetContentEnter = EnterTransition.None,
                                initialContentExit = ExitTransition.None
                            )
                        } else when (swipeDirection) {
                            SwipeDirection.ToOlder -> {
                                (
                                    slideInHorizontally(
                                        animationSpec = tween(durationMillis = ARTICLE_SWITCH_ANIMATION_MS),
                                        initialOffsetX = { it }
                                    ) + fadeIn(
                                        animationSpec = tween(durationMillis = ARTICLE_SWITCH_FADE_IN_MS)
                                    )
                                ) togetherWith (
                                    slideOutHorizontally(
                                        animationSpec = tween(durationMillis = ARTICLE_SWITCH_ANIMATION_MS),
                                        targetOffsetX = { -it }
                                    ) + fadeOut(
                                        animationSpec = tween(durationMillis = ARTICLE_SWITCH_FADE_OUT_MS)
                                    )
                                )
                            }
                            SwipeDirection.ToNewer -> {
                                (
                                    slideInHorizontally(
                                        animationSpec = tween(durationMillis = ARTICLE_SWITCH_ANIMATION_MS),
                                        initialOffsetX = { -it }
                                    ) + fadeIn(
                                        animationSpec = tween(durationMillis = ARTICLE_SWITCH_FADE_IN_MS)
                                    )
                                ) togetherWith (
                                    slideOutHorizontally(
                                        animationSpec = tween(durationMillis = ARTICLE_SWITCH_ANIMATION_MS),
                                        targetOffsetX = { it }
                                    ) + fadeOut(
                                        animationSpec = tween(durationMillis = ARTICLE_SWITCH_FADE_OUT_MS)
                                    )
                                )
                            }
                            SwipeDirection.None -> {
                                ContentTransform(
                                    targetContentEnter = EnterTransition.None,
                                    initialContentExit = ExitTransition.None
                                )
                            }
                        }
                    },
                    contentKey = { it?.id ?: -1L },
                    label = "article-swipe"
                ) { currentArticle ->
                    val readerLoadProfile = remember(currentArticle?.id, currentArticle?.contentHtml) {
                        analyzeReaderLoad(currentArticle)
                    }
                    LaunchedEffect(currentArticle?.id, readerLoadProfile) {
                        if (currentArticle != null && readerLoadProfile.isHeavy) {
                            Log.d(
                                TAG,
                                "Heavy article detected: articleId=${currentArticle.id}, " +
                                    "reasons=${readerLoadProfile.reasonSummary}, " +
                                    "fallback=${readerLoadProfile.useFallback}"
                            )
                        }
                    }
                    val fullTextContent = (fullTextState as? FullTextState.Success)
                        ?.content
                        ?.takeIf { showFullText }
                    val articleHtml = remember(
                        currentArticle,
                        showImages,
                        colorScheme,
                        effectiveArticleBodyTextSizeOffset,
                        fullTextContent
                    ) {
                        buildReaderHtml(
                            article = currentArticle,
                            showImages = showImages,
                            colorScheme = colorScheme,
                            articleBodyTextSizeOffset = effectiveArticleBodyTextSizeOffset,
                            loadProfile = readerLoadProfile,
                            contentHtmlOverride = fullTextContent?.html
                        )
                    }
                    val articleHtmlContent = remember(currentArticle?.link, articleHtml, readerLoadProfile, isFeedHeavy) {
                        articleHtml?.let {
                            ReaderHtmlContent(
                                baseUrl = currentArticle?.link,
                                html = it,
                                requiresJavaScript = !isFeedHeavy && it.requiresReaderJavaScript(),
                                loadProfile = readerLoadProfile
                            )
                        }
                    }
                    val shouldUseWebView = remember(articleHtmlContent) {
                        articleHtmlContent?.shouldUseWebView() == true
                    }
                    val fallbackScrollState = rememberScrollState()
                    val fallbackImageUrls = remember(currentArticle?.imageUrls, readerLoadProfile) {
                        currentArticle?.imageUrls
                            ?.split("\n")
                            ?.filter { imageUrl ->
                                imageUrl.isNotBlank() && imageUrl.looksLikeDirectImageUrl()
                            }
                            ?.let { imageUrls ->
                                if (readerLoadProfile.isHeavy) {
                                    imageUrls.take(READER_HEAVY_ARTICLE_MAX_IMAGES)
                                } else {
                                    imageUrls
                                }
                            }
                            .orEmpty()
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .readerArticleSwitchSemantics(
                                hasNewer = newerArticleId != null,
                                hasOlder = olderArticleId != null,
                                nextLabel = nextArticleLabel,
                                previousLabel = previousArticleLabel,
                                onSwitch = triggerSwipe
                            )
                            .then(
                                if (shouldUseWebView && !webViewFailed) {
                                    Modifier
                                } else {
                                    Modifier.fallbackSwipe(
                                        newerArticleId = newerArticleId,
                                        olderArticleId = olderArticleId,
                                        onSwipeStart = { showSwipeHint = false },
                                        onSwipeTrigger = triggerSwipe
                                    )
                                }
                            ),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        if (shouldUseWebView && !webViewFailed) {
                            AndroidView(
                                factory = { viewContext ->
                                    WebView(viewContext).apply {
                                        activeWebView = this
                                        DebugLogger.i(
                                            TAG,
                                            "WebView erstellt: articleId=${currentArticle?.id?.toString().orEmpty()}"
                                        )
                                        setRendererPriorityPolicy(
                                            WebView.RENDERER_PRIORITY_BOUND,
                                            true
                                        )
                                        configureReaderWebViewSettings(
                                            webView = this,
                                            requiresJavaScript = false
                                        )
                                        overScrollMode = WebView.OVER_SCROLL_NEVER
                                        // Touch-Beobachtung direkt am nativen WebView, damit
                                        // normales Lesen nicht von einer Compose-Wischgeste
                                        // versehentlich als Artikelwechsel gewertet wird.
                                        setOnTouchListener { _, motionEvent ->
                                            when (motionEvent.actionMasked) {
                                                MotionEvent.ACTION_DOWN -> {
                                                    webSwipeTracker.startX = motionEvent.x
                                                    webSwipeTracker.startY = motionEvent.y
                                                    webSwipeTracker.deltaX = 0f
                                                    webSwipeTracker.deltaY = 0f
                                                    webSwipeTracker.downTimeMs = SystemClock.uptimeMillis()
                                                    showSwipeHint = false
                                                    false
                                                }

                                                MotionEvent.ACTION_MOVE -> {
                                                    webSwipeTracker.deltaX = motionEvent.x - webSwipeTracker.startX
                                                    webSwipeTracker.deltaY = motionEvent.y - webSwipeTracker.startY
                                                    false
                                                }

                                                MotionEvent.ACTION_UP -> {
                                                    val gestureDurationMs = SystemClock.uptimeMillis() - webSwipeTracker.downTimeMs
                                                    val isLongPress = gestureDurationMs >= ViewConfiguration.getLongPressTimeout()
                                                    if (!isLongPress) {
                                                        val swipeResult = determineHorizontalSwipeDirection(
                                                            totalHorizontalDrag = webSwipeTracker.deltaX,
                                                            totalVerticalDrag = webSwipeTracker.deltaY,
                                                            canGoNewer = newerArticleId != null,
                                                            canGoOlder = olderArticleId != null
                                                        )
                                                        if (swipeResult != SwipeDirection.None) {
                                                            triggerSwipe(swipeResult)
                                                        }
                                                    }
                                                    webSwipeTracker.reset()
                                                    false
                                                }

                                                MotionEvent.ACTION_CANCEL -> {
                                                    webSwipeTracker.reset()
                                                    false
                                                }

                                                else -> false
                                            }
                                        }
                                        webViewClient = object : WebViewClient() {
                                            private fun isActiveReaderWebView(view: WebView?): Boolean =
                                                view != null &&
                                                    activeWebView === view &&
                                                    currentArticle?.id == currentArticleId

                                            override fun shouldInterceptRequest(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): WebResourceResponse? {
                                                // AUD2-01: Die Sperre gilt unabhaengig davon, ob
                                                // JavaScript aktiv ist. Frueher kehrte der Aufruf bei
                                                // requiresJavaScript sofort zurueck und liess damit
                                                // file:/content:/intent:-Subressourcen durch.
                                                if (!isActiveReaderWebView(view)) {
                                                    return super.shouldInterceptRequest(view, request)
                                                }
                                                if (
                                                    shouldBlockReaderSubresource(
                                                        targetUri = request?.url,
                                                        isMainFrame = request?.isForMainFrame == true
                                                    )
                                                ) {
                                                    DebugLogger.w(
                                                        TAG,
                                                        "WebView Subresource blockiert: articleId=${currentArticle?.id?.toString().orEmpty()}, uri=${UrlRedaction.redactForLog(request?.url?.toString())}"
                                                    )
                                                    return createBlockedSubresourceResponse()
                                                }
                                                return super.shouldInterceptRequest(view, request)
                                            }

                                            override fun onPageFinished(view: WebView?, url: String?) {
                                                super.onPageFinished(view, url)
                                                DebugLogger.d(
                                                    TAG,
                                                    "WebView Seite geladen: articleId=${currentArticle?.id?.toString().orEmpty()}, url=${UrlRedaction.redactForLog(url)}"
                                                )
                                            }

                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                request: WebResourceRequest?
                                            ): Boolean {
                                                return handleExternalNavigation(
                                                    context = viewContext,
                                                    targetUri = request?.url,
                                                    isMainFrame = request?.isForMainFrame == true
                                                )
                                            }

                                            override fun onRenderProcessGone(
                                                view: WebView?,
                                                detail: RenderProcessGoneDetail?
                                            ): Boolean {
                                                DebugLogger.w(
                                                    TAG,
                                                    "WebView Renderprozess beendet: articleId=${currentArticle?.id?.toString().orEmpty()}, crashed=${detail?.didCrash() == true}"
                                                )
                                                val isActiveView = isActiveReaderWebView(view)
                                                if (isActiveView) {
                                                    activeWebView = null
                                                }
                                                destroyWebView(view)
                                                if (isActiveView) {
                                                    webViewFailed = true
                                                }
                                                return true
                                            }

                                            override fun onReceivedError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                error: WebResourceError?
                                            ) {
                                                super.onReceivedError(view, request, error)
                                        if (request?.isForMainFrame == true) {
                                            DebugLogger.w(
                                                TAG,
                                                "WebView Fehler im Hauptframe: articleId=${currentArticle?.id?.toString().orEmpty()}, code=${error?.errorCode}"
                                            )
                                            if (isActiveReaderWebView(view)) {
                                                webViewFailed = true
                                            }
                                        }
                                    }

                                            override fun onReceivedHttpError(
                                                view: WebView?,
                                                request: WebResourceRequest?,
                                                errorResponse: WebResourceResponse?
                                            ) {
                                                super.onReceivedHttpError(view, request, errorResponse)
                                        if (request?.isForMainFrame == true) {
                                            DebugLogger.w(
                                                TAG,
                                                "WebView HTTP-Fehler im Hauptframe: articleId=${currentArticle?.id?.toString().orEmpty()}, code=${errorResponse?.statusCode}"
                                            )
                                            if (isActiveReaderWebView(view)) {
                                                webViewFailed = true
                                            }
                                        }
                                    }

                                            @Deprecated("Deprecated in WebView, but still used on some devices.")
                                            override fun shouldOverrideUrlLoading(
                                                view: WebView?,
                                                url: String?
                                            ): Boolean {
                                                return handleExternalNavigation(
                                                    context = viewContext,
                                                    targetUri = url?.let(Uri::parse),
                                                    isMainFrame = true
                                                )
                                            }

                                            @Deprecated("Deprecated on older WebView versions.")
                                            override fun onReceivedError(
                                                view: WebView?,
                                                errorCode: Int,
                                                description: String?,
                                                failingUrl: String?
                                            ) {
                                                @Suppress("DEPRECATION")
                                                super.onReceivedError(view, errorCode, description, failingUrl)
                                                if (!failingUrl.isNullOrBlank() && failingUrl == view?.url) {
                                                    DebugLogger.w(
                                                        TAG,
                                                        "Legacy WebView Fehler: articleId=${currentArticle?.id?.toString().orEmpty()}, code=$errorCode, url=$failingUrl"
                                                    )
                                                    if (isActiveReaderWebView(view)) {
                                                        webViewFailed = true
                                                    }
                                                }
                                            }
                                        }
                                    }
                                },
                                update = { webView ->
                                    if (articleHtmlContent != null && webView.tag != articleHtmlContent) {
                                        webViewFailed = false
                                        webView.tag = articleHtmlContent
                                        configureReaderWebViewSettings(
                                            webView = webView,
                                            requiresJavaScript = articleHtmlContent.requiresJavaScript
                                        )
                                        webView.resumeTimers()
                                        webView.onResume()
                                        DebugLogger.i(
                                            TAG,
                                            "WebView Inhalt geladen: articleId=${currentArticle?.id?.toString().orEmpty()}, heavy=${articleHtmlContent.loadProfile.isHeavy}, js=${articleHtmlContent.requiresJavaScript}"
                                        )
                                        webView.loadDataWithBaseURL(
                                            resolveReaderWebViewBaseUrl(articleHtmlContent.baseUrl),
                                            articleHtmlContent.html,
                                            "text/html",
                                            "utf-8",
                                            null
                                        )
                                    }
                                },
                                onRelease = { releasedWebView ->
                                    if (activeWebView === releasedWebView) {
                                        activeWebView = null
                                    }
                                    destroyWebView(releasedWebView)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )
                        } else {
                            ReaderFallbackContent(
                                article = currentArticle,
                                fullTextPlainText = fullTextContent?.plainText,
                                showImages = showImages,
                                fallbackImageUrls = fallbackImageUrls,
                                bodyTextStyle = fallbackBodyTextStyle,
                                scrollState = fallbackScrollState,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f),
                                onOpenArticle = openInBrowser
                            )
                        }
                    }
                }
                AnimatedVisibility(
                    visible = showSwipeHint,
                    enter = fadeIn(animationSpec = tween(durationMillis = 220)),
                    exit = fadeOut(animationSpec = tween(durationMillis = 280)),
                    modifier = Modifier
                        .fillMaxSize()
                        .navigationBarsPadding()
                        .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        Text(
                            text = "←",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.align(Alignment.BottomStart)
                        )
                        Text(
                            text = "→",
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.align(Alignment.BottomEnd)
                        )
                    }
                }
            }
        }
    }
}

private fun buildReaderHtml(
    article: ArticleEntity?,
    showImages: Boolean,
    colorScheme: ColorScheme,
    articleBodyTextSizeOffset: Int,
    loadProfile: ReaderLoadProfile,
    contentHtmlOverride: String? = null
): String? {
    article ?: return null
    val prefersDark = colorScheme.background.luminance() < 0.5f
    val articleBodyFontSizePx = (17 + articleBodyTextSizeOffset.coerceIn(-2, 2)).coerceIn(15, 19)
    val encodedTitle = TextUtils.htmlEncode(article.title)
    val encodedDate = article.publishedAt
        ?.let { formatRelativeTime(it) }
        ?.let(TextUtils::htmlEncode)
    val imageMaxWidthPx = if (loadProfile.isHeavy) 460 else 560
    val imageMaxHeightPx = if (loadProfile.isHeavy) 220 else 300
    val videoMaxHeightPx = if (loadProfile.isHeavy) 180 else 240
    val heavyMediaContainRule = if (loadProfile.isHeavy) {
        """
        img, figure, iframe, video {
          content-visibility: auto;
          contain-intrinsic-size: 240px 180px;
        }
        """
    } else {
        ""
    }
    val htmlBody = (contentHtmlOverride ?: article.contentHtml).let { body ->
        if (body.isBlank()) {
            article.plainText
                .lineSequence()
                .map(TextUtils::htmlEncode)
                .joinToString(separator = "<br><br>")
        } else {
            // Der Reader rendert den Titel als eigenen Header; die identische Titelzeile
            // aus dem Artikel-HTML wuerde sonst doppelt erscheinen (RSS-FIX-003).
            removeDuplicateTitleHeading(body, article.title)
        }
    }
    val rawBody = htmlBody.normalizeReaderBodyHtml(loadProfile, showImages)
    if (rawBody.isBlank()) {
        return null
    }
    val articleTapUrl = buildArticleTapUrl(article.link)
    // AUD2-01: Bilder werden als Link auf den Artikel ausgegeben, damit der Bild-Tipp auch
    // OHNE JavaScript funktioniert (der WebViewClient faengt das app-eigene Schema ab).
    // Frueher hing diese Funktion am eingebetteten Skript und ging bei js=false verloren.
    val bodyHtml = if (showImages && articleTapUrl.isNotBlank()) {
        wrapReaderImagesWithArticleLink(rawBody, articleTapUrl)
    } else {
        rawBody
    }
    val twitterScript = ""
    val imageRule = if (showImages) {
        ""
    } else {
        "img, figure { display: none !important; }"
    }
    val imageTapScript = if (articleTapUrl.isNotBlank()) {
        """
        <script>
          document.addEventListener('DOMContentLoaded', function() {
            ${buildArticleUrlAssignment(articleTapUrl)}
            document.querySelectorAll('img').forEach(function(img) {
              img.loading = 'lazy';
              img.decoding = 'async';
              img.addEventListener('click', function(event) {
                event.preventDefault();
                event.stopPropagation();
                window.location.href = articleUrl;
              });
            });
            document.querySelectorAll('iframe').forEach(function(frame) {
              frame.loading = 'lazy';
            });
            // Force the title link through the same external-open path.
            var titleLink = document.querySelector('h1 a');
            if (titleLink) {
              titleLink.addEventListener('click', function(event) {
                event.preventDefault();
                event.stopPropagation();
                window.location.href = articleUrl;
              });
            }
            // Redirect fragment-only and mailto links through the external-open scheme
            // so they reliably trigger shouldOverrideUrlLoading.
            // Intercept all link clicks (except already-handled title and image links)
            // and route them through the external-open scheme for reliable handling.
            document.body.addEventListener('click', function(event) {
              var link = event.target;
              while (link && link.tagName !== 'A') {
                link = link.parentElement;
              }
              if (link && link.tagName === 'A') {
                // Skip the title link (already handled by its own listener).
                if (link.parentElement && link.parentElement.tagName === 'H1') return;
                // Skip image-wrapper links (already handled by the img listener).
                if (link.querySelector('img')) return;
                var href = link.getAttribute('href');
                if (!href) return;
                var lower = href.trim().toLowerCase();
                // Skip javascript:/intent: etc. — let WebView security handle them.
                if (lower.startsWith('javascript:') || lower.startsWith('intent:') ||
                    lower.startsWith('file:') || lower.startsWith('data:') ||
                    lower.startsWith('vbscript:')) return;
                event.preventDefault();
                event.stopPropagation();
                window.location.href = 'rssreader-article://open?url=' + encodeURIComponent(href);
              }
            }, true);
          });
        </script>
        """
    } else {
        ""
    }
    return """
        <!DOCTYPE html>
        <html lang="${java.util.Locale.getDefault().language}">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <meta name="color-scheme" content="${if (prefersDark) "dark" else "light"}" />
          <style>
            :root {
              color-scheme: ${if (prefersDark) "dark" else "light"};
              --bg: ${colorScheme.background.toCssColor()};
              --text: ${colorScheme.onBackground.toCssColor()};
              --muted: ${colorScheme.onSurfaceVariant.toCssColor()};
              --accent: ${colorScheme.primary.toCssColor()};
              --surface: ${colorScheme.surfaceVariant.toCssColor()};
              --border: ${colorScheme.outline.toCssColor()};
            }
            * {
              box-sizing: border-box;
            }
            html {
              background: var(--bg);
            }
            body {
              margin: 0;
              padding: 18px 16px 28px;
              background: var(--bg);
              color: var(--text);
              font-family: sans-serif;
              font-size: ${articleBodyFontSizePx}px;
              line-height: 1.7;
              overflow-wrap: anywhere;
              -webkit-text-size-adjust: 100%;
              word-break: break-word;
            }
            a {
              color: var(--accent);
              text-decoration-thickness: 0.08em;
              text-underline-offset: 0.14em;
            }
            h1 {
              margin: 0 0 3px;
              font-size: 19px;
              line-height: 1.12;
            }
            h2, h3 {
              margin: 1.4em 0 0.55em;
              line-height: 1.25;
            }
            h2 {
              font-size: 1.3rem;
            }
            h3 {
              font-size: 1.15rem;
            }
            p {
              margin: 0 0 1em;
              line-height: 1.72;
            }
            ul, ol {
              margin: 0.4em 0 1.1em;
              padding-left: 1.45em;
            }
            li {
              margin: 0.24em 0;
            }
            blockquote {
              margin: 1.1em 0;
              padding: 0.15em 0 0.15em 1em;
              border-left: 4px solid var(--accent);
              color: var(--muted);
              background: color-mix(in srgb, var(--surface) 75%, transparent);
            }
            .meta {
              margin: 0 0 16px;
              color: var(--muted);
              font-size: 0.95rem;
            }
            img, iframe, video, blockquote, twitterwidget {
              max-width: 100% !important;
            }
            img, figure, iframe, video, blockquote, twitterwidget,
            a[style*="float:"], div[style*="float:"], span[style*="float:"],
            p[style*="float:"], section[style*="float:"], article[style*="float:"],
            [class*="align"], [class*="caption"], [class*="wp-block"], [class*="size-"] {
              float: none !important;
              clear: both !important;
            }
            [class*="align"], [class*="caption"], [class*="wp-block"] {
              display: block !important;
              margin-left: auto !important;
              margin-right: auto !important;
              width: auto !important;
              max-width: min(100%, ${imageMaxWidthPx}px) !important;
            }
            img {
              display: block;
              max-width: min(100%, ${imageMaxWidthPx}px) !important;
              width: auto !important;
              height: auto !important;
              max-height: ${imageMaxHeightPx}px !important;
              margin: 0.85em auto 1.1em;
              margin-left: auto;
              margin-right: auto;
              border-radius: 14px;
            }
            a[href*="youtube.com"] img,
            a[href*="youtu.be"] img,
            img[src*="ytimg.com"],
            img[src*="youtube.com"],
            img[src*="i.ytimg.com"] {
              max-width: min(100%, 480px) !important;
              max-height: 200px !important;
            }
            figure {
              margin: 1em auto 1.15em;
              max-width: min(100%, 560px);
              width: auto !important;
            }
            figure > img {
              margin-bottom: 0;
            }
            figcaption {
              margin-top: 0.55em;
              color: var(--muted);
              font-size: 0.92rem;
              line-height: 1.45;
            }
            /* Universell: Medieninhalte werden auf die verfuegbare Breite begrenzt und
               horizontal zentriert — unabhaengig davon, welches Element der Feed liefert
               (Bild, Video, Audio/Podcast, iframe, Canvas, Twitter-Embed). */
            picture, video, audio, iframe, canvas, twitterwidget {
              display: block;
              max-width: 100% !important;
              margin-left: auto !important;
              margin-right: auto !important;
            }
            /* Inline-SVG nicht auf display:block zwingen (Icons im Fliesstext), nur begrenzen. */
            svg {
              max-width: 100% !important;
              height: auto !important;
            }
            audio {
              width: min(100%, ${imageMaxWidthPx}px) !important;
              margin: 1em auto 1.15em;
            }
            iframe {
              display: block;
              width: min(100%, 560px) !important;
              max-width: 100% !important;
              margin: 1em auto 1.15em;
              margin-left: auto;
              margin-right: auto;
              border: 0;
            }
            iframe[src*="youtube.com"],
            iframe[src*="youtu.be"],
            iframe[src*="youtube-nocookie.com"],
            iframe[src*="player.vimeo.com"] {
              display: block;
              width: min(100%, ${imageMaxWidthPx}px) !important;
              max-width: 100% !important;
              height: auto !important;
              aspect-ratio: 16 / 9;
              max-height: ${videoMaxHeightPx}px !important;
              margin: 1em auto 1.15em;
              border: 0;
              border-radius: 14px;
              background: #000;
            }
            /* Feed-Embeds bringen teils feste Breiten mit (WordPress: <div style="width: 640px" class="wp-video">).
               Ohne diese Regel bezieht sich max-width:100% des Videos auf den breiten Container statt auf den
               Viewport, und das Video wird rechts abgeschnitten dargestellt. */
            div[style*="width"], div[style*="height"] {
              width: auto !important;
              max-width: 100% !important;
              height: auto !important;
            }
            /* Video ohne max-height-Kappung: eine gedeckelte Hoehe bei voller Breite verzerrt das Seitenverhaeltnis. */
            video {
              display: block;
              width: 100% !important;
              max-width: 100% !important;
              height: auto !important;
              aspect-ratio: 16 / 9;
              margin: 1em auto 1.15em;
              border: 0;
              border-radius: 14px;
              background: #000;
              object-fit: contain;
            }
            table {
              display: block;
              width: 100%;
              max-width: 100%;
              margin: 1.2em 0;
              overflow-x: auto;
              border-collapse: collapse;
              border-spacing: 0;
              white-space: nowrap;
              border: 1px solid var(--border);
              background: color-mix(in srgb, var(--surface) 55%, transparent);
            }
            th, td {
              padding: 0.65em 0.8em;
              border: 1px solid var(--border);
              text-align: left;
              vertical-align: top;
            }
            th {
              color: var(--text);
              background: color-mix(in srgb, var(--surface) 80%, transparent);
            }
            pre, code {
              font-family: "Cascadia Mono", "Consolas", monospace;
            }
            code {
              padding: 0.14em 0.35em;
              border-radius: 6px;
              background: color-mix(in srgb, var(--surface) 88%, transparent);
            }
            pre {
              margin: 1.2em 0;
              padding: 0.95em 1em;
              border-radius: 12px;
              background: color-mix(in srgb, var(--surface) 88%, transparent);
              border: 1px solid var(--border);
              overflow-x: auto;
              white-space: pre-wrap;
              overflow-wrap: anywhere;
            }
            pre code {
              padding: 0;
              background: transparent;
            }
            hr {
              border: 0;
              border-top: 1px solid var(--border);
              margin: 1.5em 0;
            }
            [align="left"], [align="right"] {
              float: none !important;
            }
            $heavyMediaContainRule
            $imageRule
          </style>
          $twitterScript
          $imageTapScript
        </head>
        <body>
          <h1><a href="${buildReaderTitleHref(article.link, articleTapUrl)}">$encodedTitle</a></h1>
          ${encodedDate?.let { """<div class="meta">$it</div>""" } ?: ""}
          $bodyHtml
        </body>
        </html>
    """.trimIndent()
}

private fun Color.toCssColor(): String {
    val red = (red * 255).toInt().coerceIn(0, 255)
    val green = (green * 255).toInt().coerceIn(0, 255)
    val blue = (blue * 255).toInt().coerceIn(0, 255)
    return "rgb($red, $green, $blue)"
}

private data class ReaderHtmlContent(
    val baseUrl: String?,
    val html: String,
    val requiresJavaScript: Boolean,
    val loadProfile: ReaderLoadProfile
)

internal fun resolveReaderWebViewBaseUrl(articleBaseUrl: String?): String {
    val resolvedArticleBaseUrl = articleBaseUrl
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?.let { runCatching { URI(it) }.getOrNull() }
        ?.takeIf { uri ->
            when (uri.scheme?.lowercase()) {
                "http", "https" -> true
                else -> false
            }
        }
        ?.toString()

    return resolvedArticleBaseUrl ?: READER_WEBVIEW_BASE_URL
}

private fun ReaderHtmlContent.shouldUseWebView(): Boolean {
    return !loadProfile.useFallback &&
        (requiresJavaScript || readerComplexHtmlRegex.containsMatchIn(html))
}

internal fun sanitizeReaderBodyHtmlForTest(
    html: String,
    isHeavy: Boolean = false,
    showImages: Boolean = true
): String = html.normalizeReaderBodyHtml(ReaderLoadProfile(isHeavy = isHeavy), showImages)

// Erzeugt aus einem (potenziell nicht vertrauenswürdigen) Wert ein korrekt
// gequotetes JavaScript-String-Literal. JSONObject.quote umschließt den Wert
// mit doppelten Anführungszeichen und maskiert " \ sowie Steuerzeichen, sodass
// der Wert nicht aus dem String-Literal ausbrechen und keinen Code einschleusen
// kann. Das Ergebnis wird OHNE zusätzliche manuelle Anführungszeichen eingebettet.
internal fun toJavaScriptStringLiteral(value: String): String =
    org.json.JSONObject.quote(value)

// Baut die (nicht vertrauenswürdige) Artikel-Tap-URL exakt wie im Produktions-
// pfad: article.link -> Uri.encode -> "<scheme>://open?url=...". Ausgelagert,
// damit Tests genau diesen Erzeugungspfad prüfen können.
internal fun buildArticleTapUrl(link: String): String =
    link.takeIf { it.isNotBlank() }
        ?.let { "$IMAGE_TAP_SCHEME://open?url=${Uri.encode(it)}" }
        .orEmpty()

// Erzeugt die vollständige JavaScript-Zuweisungszeile, die im Reader-Skript
// eingebettet wird. Der Wert wird über toJavaScriptStringLiteral als genau ein
// korrekt gequotetes Literal eingesetzt – OHNE zusätzliche manuelle Quotes.
// Test und Produktion nutzen dadurch exakt denselben Generierungspfad.
internal fun buildArticleUrlAssignment(articleTapUrl: String): String =
    "var articleUrl = ${toJavaScriptStringLiteral(articleTapUrl)};"

// RSS-HOTFIX-002: Der Titel-Link zeigt auf das app-eigene Schema, nicht auf die Artikel-URL
// selbst. Grund: Die WebView wird mit der Artikel-URL als Basis geladen; ein Klick auf genau
// diese URL ist fuer Chromium eine Navigation auf dasselbe Dokument und loest deshalb KEINEN
// WebViewClient-Aufruf aus (kein shouldOverrideUrlLoading, kein Browserstart). Ueber das
// app-eigene Schema laeuft der Klick auch ohne JavaScript zuverlaessig durch
// handleExternalNavigation. Ohne Artikel-Tap-URL bleibt der bisherige Link erhalten.
internal fun buildReaderTitleHref(articleLink: String, articleTapUrl: String): String =
    articleTapUrl.ifBlank { TextUtils.htmlEncode(articleLink) }

/**
 * AUD2-01: Wickelt jedes Artikelbild in einen Link auf den Artikel, damit der Bild-Tipp auch
 * ohne JavaScript funktioniert - der WebViewClient faengt das app-eigene Schema ab.
 *
 * Bilder, die bereits in einem Link stehen, bleiben unveraendert. Ohne Bilder oder ohne
 * Artikel-Link wird das HTML unveraendert zurueckgegeben (keine Serialisierung).
 */
internal fun wrapReaderImagesWithArticleLink(bodyHtml: String, articleTapUrl: String): String {
    if (bodyHtml.isBlank() || articleTapUrl.isBlank()) {
        return bodyHtml
    }
    if (!bodyHtml.contains("<img", ignoreCase = true)) {
        return bodyHtml
    }
    val document = Jsoup.parseBodyFragment(bodyHtml)
    val images = document.select("img").filter { image ->
        image.parent()?.tagName()?.equals("a", ignoreCase = true) != true
    }
    if (images.isEmpty()) {
        return bodyHtml
    }
    images.forEach { image ->
        image.wrap("""<a href="$articleTapUrl"></a>""")
    }
    return document.body().html()
}

private fun String.normalizeReaderBodyHtml(
    loadProfile: ReaderLoadProfile,
    showImages: Boolean = true
): String {
    // Reader-HTML bleibt lesbar, aber fremde Inline-Skripte und Feed-eigene Styles
    // sollen die WebView nicht unnötig belasten oder das Layout destabilisieren.
    var normalizedHtml = this
    normalizedHtml = readerScriptTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerUnsafeIframeRegex.replace(normalizedHtml, "")
    normalizedHtml = readerSrcdocAttributeRegex.replace(normalizedHtml, "")
    normalizedHtml = readerExecutableUrlAttributeRegex.replace(normalizedHtml, "")
    normalizedHtml = readerBaseTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerLinkTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerMetaTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerStyleTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerNoscriptTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerTemplateTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerPluginEmbedTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerLegacyFrameTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerAppletTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerLegacyMiscTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerLegacyPresentationTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerFormTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerFormControlTagRegex.replace(normalizedHtml, "")
    normalizedHtml = readerInlineEventHandlerRegex.replace(normalizedHtml, "")
    normalizedHtml = readerDangerousStyleAttributeRegex.replace(normalizedHtml, "")
    normalizedHtml = readerResponsiveImageAttributeRegex.replace(normalizedHtml, "")
    normalizedHtml = readerLegacyImageMapAttributeRegex.replace(normalizedHtml, "")
    normalizedHtml = readerLegacyFlowAttributeRegex.replace(normalizedHtml, "")
    // style-Attribute auf <img> und <figure> entfernen – das Reader-CSS steuert
    // deren Darstellung vollständig. Inline-Styles mit float:left/right würden
    // sonst das Layout zerstören (Text neben grossen Bildern in Mini-Spalte).
    normalizedHtml = readerImgStyleAttributeRegex.replace(normalizedHtml, "$1$2")
    normalizedHtml = readerFigureStyleAttributeRegex.replace(normalizedHtml, "$1$2")
    normalizedHtml = normalizedHtml.stripVideoSizeAttributes()
    normalizedHtml = readerInteractionAttributeRegex.replace(normalizedHtml, "")
    normalizedHtml = readerMetadataAttributeRegex.replace(normalizedHtml, "")
    // Deaktivierte Bilder werden entfernt und nicht nur per CSS ausgeblendet:
    // "display: none" verhindert keinen Ladevorgang, der Anbieter bekaeme den
    // Aufruf trotzdem (Audit RSS-A08). <picture>-Quellen fallen mit weg.
    if (!showImages) {
        normalizedHtml = readerImgTagRegex.replace(normalizedHtml, "")
        normalizedHtml = readerPictureTagRegex.replace(normalizedHtml, "")
    }
    if (!loadProfile.isHeavy) {
        return normalizedHtml
    }

    return readerHeavyMediaTagRegex
        .replace(normalizedHtml, "")
        .limitReaderImages(READER_HEAVY_ARTICLE_MAX_IMAGES)
}

// Entfernt width/height aus <video>-Tags. Ein Regex-Durchlauf trifft nur das erste
// Attribut, weil der Anker "<video" im bereits konsumierten Bereich liegt; deshalb
// wird wiederholt, bis sich nichts mehr aendert.
private fun String.stripVideoSizeAttributes(): String {
    var current = this
    repeat(4) {
        val next = readerVideoSizeAttributeRegex.replace(current, "$1")
        if (next == current) {
            return current
        }
        current = next
    }
    return current
}

// AUD2-01: JavaScript wird nur noch fuer Funktionen aktiviert, die es wirklich brauchen:
// Twitter-Embeds, Fragment- und mailto-Links sowie eingebettete Medien (iframe/video/embed/
// object). Normale Links (http/https) laufen ohne JavaScript ueber shouldOverrideUrlLoading; der
// Bild-Tipp und der Titel-Link funktionieren ueber den im HTML erzeugten rssreader-article:-Link.
internal fun String.requiresReaderJavaScript(): Boolean {
    return contains("platform.twitter.com/widgets.js") ||
        contains("href=\"#", ignoreCase = true) || contains("href='#", ignoreCase = true) ||
        contains("mailto:", ignoreCase = true) ||
        readerMediaEmbedTagRegex.containsMatchIn(this)
}

private fun analyzeReaderLoad(article: ArticleEntity?): ReaderLoadProfile {
    val html = article?.contentHtml.orEmpty()
    if (html.isBlank()) {
        return ReaderLoadProfile()
    }

    val htmlLength = html.length
    val imageCount = readerImgTagRegex.findAll(html).count()
    val mediaEmbedCount = readerHeavyMediaTagRegex.findAll(html).count()
    val reasons = buildList {
        if (htmlLength >= READER_HEAVY_HTML_LENGTH_THRESHOLD) {
            add("html=$htmlLength")
        }
        if (imageCount >= READER_HEAVY_IMAGE_COUNT_THRESHOLD) {
            add("img=$imageCount")
        }
        if (mediaEmbedCount >= READER_HEAVY_MEDIA_COUNT_THRESHOLD) {
            add("media=$mediaEmbedCount")
        }
    }

    val useFallback =
        htmlLength >= READER_FALLBACK_HTML_LENGTH_THRESHOLD ||
            mediaEmbedCount >= READER_FALLBACK_MEDIA_COUNT_THRESHOLD ||
            (
                htmlLength >= READER_HEAVY_HTML_LENGTH_THRESHOLD &&
                    imageCount >= READER_FALLBACK_IMAGE_COUNT_THRESHOLD
                )

    return ReaderLoadProfile(
        isHeavy = reasons.isNotEmpty(),
        useFallback = useFallback,
        htmlLength = htmlLength,
        imageCount = imageCount,
        mediaEmbedCount = mediaEmbedCount,
        reasonSummary = reasons.joinToString(", ")
    )
}

private fun String.limitReaderImages(maxImages: Int): String {
    if (maxImages <= 0) {
        return readerImgTagRegex.replace(this, "")
    }
    var keptImages = 0
    return readerImgTagRegex.replace(this) {
        if (keptImages < maxImages) {
            keptImages += 1
            it.value
        } else {
            ""
        }
    }
}

private fun String.looksLikeDirectImageUrl(): Boolean {
    val normalizedUrl = trim()
    if (
        !normalizedUrl.startsWith("https://", ignoreCase = true) &&
        !normalizedUrl.startsWith("http://", ignoreCase = true)
    ) {
        return false
    }

    val lowerPath = substringBefore('#')
        .substringBefore('?')
        .lowercase()

    return lowerPath.endsWith(".jpg") ||
        lowerPath.endsWith(".jpeg") ||
        lowerPath.endsWith(".png") ||
        lowerPath.endsWith(".webp") ||
        lowerPath.endsWith(".gif") ||
        lowerPath.endsWith(".bmp") ||
        lowerPath.endsWith(".svg") ||
        lowerPath.endsWith(".avif")
}

@Composable
private fun ReaderFallbackContent(
    article: ArticleEntity?,
    fullTextPlainText: String?,
    showImages: Boolean,
    fallbackImageUrls: List<String>,
    bodyTextStyle: androidx.compose.ui.text.TextStyle,
    scrollState: androidx.compose.foundation.ScrollState,
    modifier: Modifier = Modifier,
    onOpenArticle: () -> Unit
) {
    val compactHeaderTextStyle = MaterialTheme.typography.titleMedium.copy(
        fontSize = 17.sp,
        lineHeight = 19.sp
    )

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = article?.title.orEmpty(),
            style = compactHeaderTextStyle,
            modifier = Modifier.clickable(onClick = onOpenArticle)
        )
        if (article?.publishedAt != null) {
            Text(
                text = formatRelativeTime(
                    article.publishedAt,
                    stringResource(R.string.common_never)
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = resolveReaderFallbackBodyText(
                article = article,
                fullTextPlainText = fullTextPlainText,
                emptyTextLabel = stringResource(R.string.article_reader_no_text)
            ),
            style = bodyTextStyle
        )
        if (showImages) {
            fallbackImageUrls.forEach { imageUrl ->
                AsyncImage(
                    model = imageUrl,
                    contentDescription = stringResource(R.string.article_reader_image_cd),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenArticle() }
                )
            }
        } else if (!article?.imageUrls.isNullOrBlank()) {
            Text(
                text = stringResource(R.string.article_reader_images_disabled),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun handleExternalNavigation(
    context: android.content.Context,
    targetUri: Uri?,
    isMainFrame: Boolean
): Boolean {
    return when (decideReaderNavigation(targetUri?.scheme, isMainFrame)) {
        ReaderNavigationDecision.OPEN_ARTICLE -> {
            openArticleInBrowser(context, targetUri?.getQueryParameter("url"))
            true
        }
        ReaderNavigationDecision.OPEN_EXTERNAL -> {
            openArticleInBrowser(context, targetUri?.toString())
            true
        }
        ReaderNavigationDecision.BLOCK -> {
            DebugLogger.w(
                TAG,
                "Reader-Navigation blockiert: mainFrame=$isMainFrame, uri=${UrlRedaction.redactForLog(targetUri?.toString())}"
            )
            true
        }
        ReaderNavigationDecision.ALLOW_IN_WEBVIEW -> false
    }
}

/**
 * AUD2-01/FIX-004: Entscheidet, was mit einer WebView-Navigation passiert.
 *
 * Das app-eigene Schema wird nur im Hauptdokument akzeptiert. Ein Unterframe (z. B. ein
 * erlaubtes HTTPS-Embed) darf keine externe Aktion ausloesen - genau das war vorher moeglich,
 * weil der Schema-Zweig vor der isMainFrame-Pruefung stand.
 */
internal fun decideReaderNavigation(
    scheme: String?,
    isMainFrame: Boolean
): ReaderNavigationDecision {
    if (scheme == null) {
        return ReaderNavigationDecision.ALLOW_IN_WEBVIEW
    }
    if (normalizeReaderNavigationScheme(scheme) == IMAGE_TAP_SCHEME) {
        return if (isMainFrame) {
            ReaderNavigationDecision.OPEN_ARTICLE
        } else {
            ReaderNavigationDecision.BLOCK
        }
    }
    if (!isMainFrame) {
        return ReaderNavigationDecision.ALLOW_IN_WEBVIEW
    }
    return if (isReaderExternallyOpenableScheme(scheme)) {
        ReaderNavigationDecision.OPEN_EXTERNAL
    } else {
        ReaderNavigationDecision.BLOCK
    }
}

internal enum class ReaderNavigationDecision {
    OPEN_ARTICLE,
    OPEN_EXTERNAL,
    BLOCK,
    ALLOW_IN_WEBVIEW
}

private fun shouldBlockReaderSubresource(targetUri: Uri?, isMainFrame: Boolean): Boolean {
    return shouldBlockReaderSubresourceScheme(
        scheme = targetUri?.scheme,
        isMainFrame = isMainFrame
    )
}

internal fun shouldBlockReaderSubresourceScheme(
    scheme: String?,
    isMainFrame: Boolean
): Boolean {
    if (isMainFrame || scheme == null) {
        return false
    }

    return normalizeReaderNavigationScheme(scheme) in READER_BLOCKED_SUBRESOURCE_SCHEMES
}

private fun createBlockedSubresourceResponse(): WebResourceResponse =
    WebResourceResponse(
        "text/plain",
        "utf-8",
        ByteArrayInputStream(ByteArray(0))
    )

private fun openArticleInBrowser(context: android.content.Context, articleLink: String?) {
    val targetUri = articleLink
        ?.trim()
        ?.takeIf { it.isNotBlank() }
        ?.let(Uri::parse)
        ?.takeIf { uri -> isReaderExternallyOpenableScheme(uri.scheme) }
        ?: return

    val intent = if (targetUri.scheme == "mailto") {
        Intent(Intent.ACTION_SENDTO, targetUri)
    } else {
        Intent(Intent.ACTION_VIEW, targetUri)
    }
    runCatching {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure {
        DebugLogger.w(TAG, "Link konnte nicht geoeffnet werden: ${UrlRedaction.redactForLog(targetUri.toString())}", it)
    }
}

internal fun isReaderExternallyOpenableScheme(scheme: String?): Boolean {
    return normalizeReaderNavigationScheme(scheme) in READER_EXTERNAL_OPENABLE_SCHEMES
}

private fun normalizeReaderNavigationScheme(scheme: String?): String? = scheme?.lowercase()

@SuppressLint("ClickableViewAccessibility")
private fun clearWebViewForReuse(
    webView: WebView?,
    forDestroy: Boolean = false
) {
    webView ?: return
    if (destroyedReaderWebViews[webView] == true) {
        return
    }
    runCatching {
        webView.setOnTouchListener(null)
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = null
        webView.tag = null
        webView.stopLoading()
        webView.onPause()
        webView.pauseTimers()
        if (!forDestroy) {
            webView.loadUrl("about:blank")
            webView.clearHistory()
        }
        webView.clearFocus()
    }
}

private fun configureReaderWebViewSettings(
    webView: WebView,
    requiresJavaScript: Boolean
) {
    runCatching {
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, false)
        }
        val settings = webView.settings.apply {
            javaScriptEnabled = requiresJavaScript
            domStorageEnabled = requiresJavaScript
            cacheMode = WebSettings.LOAD_DEFAULT
            loadsImagesAutomatically = true
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            offscreenPreRaster = false
            builtInZoomControls = false
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
        }
        // Kein Scrollbalken in der Leseansicht: Lange Beitraege werden ohnehin per
        // Fingerwisch gescrollt; der Indikator liegt nur am rechten Rand und stoert
        // dort die Wischgeste zum Beitragswechsel.
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false
        DebugLogger.d(
            TAG,
            buildString {
                append("WebView Settings: ")
                append("js=").append(settings.javaScriptEnabled)
                append(", domStorage=").append(settings.domStorageEnabled)
                append(", fileAccess=").append(settings.allowFileAccess)
                append(", contentAccess=").append(settings.allowContentAccess)
                append(", multiWindow=").append(settings.supportMultipleWindows())
                append(", jsOpenWindows=").append(settings.javaScriptCanOpenWindowsAutomatically)
                append(", mixedContentMode=").append(settings.mixedContentMode)
                append(", safeBrowsing=").append(settings.safeBrowsingEnabled)
            }
        )
    }.onFailure {
        DebugLogger.w(
            TAG,
            "WebView Einstellungen konnten nicht vollstaendig gesetzt werden",
            it
        )
    }
}

private fun destroyWebView(webView: WebView?) {
    webView ?: return
    if (destroyedReaderWebViews[webView] == true) {
        return
    }
    destroyedReaderWebViews[webView] = true
    DebugLogger.i("ArticleReaderScreen", "WebView zerstoert")
    runCatching {
        (webView.parent as? ViewGroup)?.removeView(webView)
        clearWebViewForReuse(webView, forDestroy = true)
        webView.removeAllViews()
        webView.destroy()
    }
}

/**
 * Entfernt die erste `<h1>`-Ueberschrift des Artikel-HTML, wenn sie (normalisiert) exakt dem
 * angezeigten Artikeltitel entspricht. Der Reader rendert den Titel selbst; eine identische
 * Wiederholung wuerde doppelt erscheinen (RSS-FIX-003).
 *
 * Abweichende Ueberschriften und alle weiteren Gliederungsebenen (`h2`, `h3`, ...) bleiben
 * unveraendert. Ohne passende erste Ueberschrift wird das HTML unveraendert zurueckgegeben.
 */
internal fun removeDuplicateTitleHeading(bodyHtml: String, articleTitle: String): String {
    if (bodyHtml.isBlank()) {
        return bodyHtml
    }
    val expected = articleTitle.normalizeHeadingText()
    if (expected.isEmpty()) {
        return bodyHtml
    }
    val document = Jsoup.parseBodyFragment(bodyHtml)
    val heading = document.selectFirst("h1") ?: return bodyHtml
    if (heading.normalizeHeadingText() != expected) {
        return bodyHtml
    }
    heading.remove()
    return document.body().html()
}

private fun String.normalizeHeadingText(): String =
    replace(Regex("\\s+"), " ").trim().lowercase()

private fun Element.normalizeHeadingText(): String = text().normalizeHeadingText()

internal fun resolveReaderFallbackBodyText(article: ArticleEntity?): String {
    return article?.plainText?.ifBlank { "Kein Textinhalt vorhanden." }.orEmpty()
}

internal fun resolveReaderFallbackBodyText(
    article: ArticleEntity?,
    fullTextPlainText: String?,
    emptyTextLabel: String
): String {
    // Der nachgeladene Volltext gehoert auch in die native Ersatzansicht; vorher
    // zeigte sie weiter den Feed-Text (Audit RSS-A19).
    return fullTextPlainText?.takeIf { it.isNotBlank() }
        ?: article?.plainText?.ifBlank { emptyTextLabel }.orEmpty()
}

private data class ReaderLoadProfile(
    val isHeavy: Boolean = false,
    val useFallback: Boolean = false,
    val htmlLength: Int = 0,
    val imageCount: Int = 0,
    val mediaEmbedCount: Int = 0,
    val reasonSummary: String = ""
)

private const val TAG = "ArticleReaderScreen"
private const val IMAGE_TAP_SCHEME = "rssreader-article"
private const val READER_WEBVIEW_BASE_URL = "https://localhost/"
private const val ARTICLE_SWITCH_ANIMATION_MS = 280
private const val ARTICLE_SWITCH_FADE_IN_MS = 180
private const val ARTICLE_SWITCH_FADE_OUT_MS = 140
// Swipe-Schwelle erhoeht, damit Textauswahl/Markieren nicht versehentlich
// als Artikelwechsel gewertet wird. Horizontal muss nun laenger und klarer
// dominant sein als zuvor.
private const val ARTICLE_SWIPE_THRESHOLD_PX = 120f
private const val ARTICLE_SWIPE_DIRECTION_BIAS = 1.75f
private const val SWIPE_HINT_DURATION_MS = 2400
private const val READER_HEAVY_HTML_LENGTH_THRESHOLD = 60000
private const val READER_HEAVY_IMAGE_COUNT_THRESHOLD = 12
private const val READER_HEAVY_MEDIA_COUNT_THRESHOLD = 3
private const val READER_FALLBACK_HTML_LENGTH_THRESHOLD = 120000
private const val READER_FALLBACK_IMAGE_COUNT_THRESHOLD = 28
private const val READER_FALLBACK_MEDIA_COUNT_THRESHOLD = 5
private const val READER_HEAVY_ARTICLE_MAX_IMAGES = 8
private val readerStyleTagRegex = Regex(
    "<style\\b[^>]*>.*?</style>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
// Entfernt <script>-Bloecke. Der Endtag wird tolerant gematcht ("</script >",
// "</script type=...>"), selbstschliessende Skript-Tags ("<script src=.../>")
// werden ebenfalls entfernt: Ein exakt erwartetes "</script>" liess sich mit
// gueltigem HTML umgehen (Audit RSS-A01).
private val readerScriptTagRegex = Regex(
    "<script\\b[^>]*>.*?</script[^>]*>|<script\\b[^>]*/>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
// AUD2-01: Embeds mit data:/javascript:/file:-Quellen werden samt Inhalt entfernt. Ein
// data:-iframe laeuft bei aktivem JavaScript in einem eigenen Dokument und ist in Feeds
// nicht legitim; inline data:-Bilder (data:image/...) bleiben erlaubt.
private val readerUnsafeIframeRegex = Regex(
    "<iframe\\b[^>]*\\bsrc\\s*=\\s*[\"']?\\s*(?:data|javascript|vbscript|file|content):.*?</iframe\\s*>|<iframe\\b[^>]*\\bsrc\\s*=\\s*[\"']?\\s*(?:data|javascript|vbscript|file|content):[^>]*>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
// srcdoc traegt HTML im Attribut; Chromium fuehrt darin Skripte im Eltern-Dokument
// aus (Audit RSS-A01). Das Attribut wird entfernt; legitime iframes mit src bleiben.
private val readerSrcdocAttributeRegex = Regex(
    "\\ssrcdoc\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)",
    RegexOption.IGNORE_CASE
)
// javascript:/vbscript:-URLs in Link- und Quellattributen sind ausfuehrbar, sobald
// JavaScript aktiv ist. Das Attribut wird komplett entfernt (Audit RSS-A01).
private val readerExecutableUrlAttributeRegex = Regex(
    "\\s(?:href|src|action|formaction|xlink:href)\\s*=\\s*(?:\"\\s*(?:javascript|vbscript)[^\"]*\"|'\\s*(?:javascript|vbscript)[^']*'|(?:javascript|vbscript)[^\\s>]*)",
    RegexOption.IGNORE_CASE
)
private val readerBaseTagRegex = Regex(
    "<base\\b[^>]*>",
    RegexOption.IGNORE_CASE
)
private val readerMetaTagRegex = Regex(
    "<meta\\b[^>]*>",
    RegexOption.IGNORE_CASE
)
private val readerLinkTagRegex = Regex(
    "<link\\b[^>]*>",
    RegexOption.IGNORE_CASE
)
private val readerFormTagRegex = Regex(
    "</?form\\b[^>]*>",
    RegexOption.IGNORE_CASE
)
private val readerFormControlTagRegex = Regex(
    "</?(?:input|button|select|textarea|option|optgroup|fieldset|legend|keygen|menuitem|command)\\b[^>]*>",
    RegexOption.IGNORE_CASE
)
private val readerPluginEmbedTagRegex = Regex(
    "<\\s*(?:embed|object)\\b[^>]*>.*?</\\s*(?:embed|object)\\s*>|<\\s*(?:embed|object)\\b[^>]*/?>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerLegacyFrameTagRegex = Regex(
    "<\\s*(?:frame|frameset)\\b[^>]*>.*?</\\s*(?:frame|frameset)\\s*>|<\\s*(?:frame|frameset)\\b[^>]*/?>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerAppletTagRegex = Regex(
    "<\\s*applet\\b[^>]*>.*?</\\s*applet\\s*>|<\\s*applet\\b[^>]*/?>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerLegacyMiscTagRegex = Regex(
    "<\\s*(?:xml|isindex|nextid|scriptlet)\\b[^>]*>.*?</\\s*(?:xml|isindex|nextid|scriptlet)\\s*>|<\\s*(?:xml|isindex|nextid|scriptlet)\\b[^>]*/?>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerLegacyPresentationTagRegex = Regex(
    "<\\s*(?:bgsound|basefont|param|spacer|plaintext)\\b[^>]*/?>|<\\s*/?\\s*(?:marquee|blink|noembed|noframes|nobr|multicol|center|font|acronym|tt|strike|big|listing|xmp|layer|ilayer|nolayer|shadow|banner)\\b[^>]*>",
    RegexOption.IGNORE_CASE
)
private val readerTemplateTagRegex = Regex(
    "<template\\b[^>]*>.*?</template>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerNoscriptTagRegex = Regex(
    "<noscript\\b[^>]*>.*?</noscript>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerResponsiveImageAttributeRegex = Regex(
    "\\s(?:srcset|sizes|fetchpriority|dynsrc|lowsrc|datasrc|datafld|dataformatas|background|ping|manifest|profile|longdesc|cite|codebase|archive|classid|pluginspage|pluginurl|crossorigin|referrerpolicy|integrity|attributionsrc|importance|target|download)\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)",
    RegexOption.IGNORE_CASE
)
private val readerLegacyImageMapAttributeRegex = Regex(
    "\\s(?:usemap\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|ismap\\b)",
    RegexOption.IGNORE_CASE
)
private val readerLegacyFlowAttributeRegex = Regex(
    "\\s(?:align|hspace|vspace)\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)",
    RegexOption.IGNORE_CASE
)
// Entfernt style="..." aus <img>-Tags. Das Reader-CSS steuert Bild-Darstellung
// vollständig; inline-Style mit float:left würde sonst Text neben das Bild zwingen.
private val readerImgStyleAttributeRegex = Regex(
    "(<img\\b[^>]*?)\\s+style\\s*=\\s*(?:\"[^\"]*\"|'[^']*')([^>]*?>)",
    RegexOption.IGNORE_CASE
)
private val readerFigureStyleAttributeRegex = Regex(
    "(<figure\\b[^>]*?)\\s+style\\s*=\\s*(?:\"[^\"]*\"|'[^']*')([^>]*?>)",
    RegexOption.IGNORE_CASE
)
// Entfernt feste Breiten-/Hoehenattribute aus <video>-Tags. WordPress-Embeds liefern
// width="640" height="360"; die Groesse soll aber das Reader-CSS bestimmen, sonst
// behaelt das Video seine intrinsische Groesse und ragt aus dem Viewport.
private val readerVideoSizeAttributeRegex = Regex(
    "(<video\\b[^>]*?)\\s(?:width|height)\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)",
    RegexOption.IGNORE_CASE
)
private val readerInteractionAttributeRegex = Regex(
    "\\s(?:contenteditable|draggable|spellcheck|autofocus|tabindex|accesskey|hidefocus|unselectable|contextmenu|inputmode|enterkeyhint|autocapitalize|autocorrect|autocomplete|translate|popover|popovertarget|popovertargetaction|virtualkeyboardpolicy|writingsuggestions)(?:\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+))?",
    RegexOption.IGNORE_CASE
)
private val readerMetadataAttributeRegex = Regex(
    "\\s(?:itemscope\\b|itemprop\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|itemid\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|itemref\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|itemtype\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|about\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|typeof\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|property\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|resource\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|vocab\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|prefix\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|slot\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|part\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|exportparts\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|nonce\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)|blocking\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+))",
    RegexOption.IGNORE_CASE
)
private val READER_EXTERNAL_OPENABLE_SCHEMES = setOf("http", "https", "mailto")
private val READER_BLOCKED_SUBRESOURCE_SCHEMES =
    setOf("file", "content", "intent", "vbscript", "javascript")
private val readerInlineEventHandlerRegex = Regex(
    "\\s+on[a-zA-Z0-9_-]+\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+)",
    RegexOption.IGNORE_CASE
)
private val readerDangerousStyleAttributeRegex = Regex(
    "\\sstyle\\s*=\\s*(\"[^\"]*(?:expression\\s*\\(|behavior\\s*:|-moz-binding\\s*:|url\\s*\\(\\s*['\"]?\\s*(?:javascript|vbscript)\\s*:)[^\"]*\"|'[^']*(?:expression\\s*\\(|behavior\\s*:|-moz-binding\\s*:|url\\s*\\(\\s*['\"]?\\s*(?:javascript|vbscript)\\s*:)[^']*'|[^\\s>]*(?:expression\\s*\\(|behavior\\s*:|-moz-binding\\s*:|url\\s*\\(\\s*['\"]?\\s*(?:javascript|vbscript)\\s*:)[^\\s>]*)",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerImgTagRegex = Regex(
    "<img\\b[^>]*>",
    RegexOption.IGNORE_CASE
)
private val readerPictureTagRegex = Regex(
    "<picture\\b[^>]*>.*?</picture>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerHeavyMediaTagRegex = Regex(
    "<\\s*(?:iframe|video|embed|object)\\b[^>]*>.*?</\\s*(?:iframe|video|embed|object)\\s*>|<\\s*(?:iframe|video|embed|object)\\b[^>]*/?>",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
)
private val readerComplexHtmlRegex = Regex(
    "<\\s*(?:a|iframe|video|embed|object|table|blockquote|pre|code|ul|ol|li|h[2-6])\\b|twitter-tweet|instagram-media|tiktok",
    RegexOption.IGNORE_CASE
)
// RSS-HOTFIX-002: Eingebettete Medien brauchen JavaScript - ohne laeuft z. B. der
// YouTube-Player nicht ("aktiviere JavaScript"). Geprueft werden tatsaechliche Tags im
// bereits bereinigten HTML, nicht beliebige Textfragmente. Unsichere Quellen (data:,
// javascript:, file:, content:) sind zu diesem Zeitpunkt schon entfernt.
private val readerMediaEmbedTagRegex = Regex(
    "<\\s*(?:iframe|video|embed|object)\\b",
    RegexOption.IGNORE_CASE
)
private val destroyedReaderWebViews = WeakHashMap<WebView, Boolean>()

private class WebSwipeTracker {
    var startX: Float = 0f
    var startY: Float = 0f
    var deltaX: Float = 0f
    var deltaY: Float = 0f
    var downTimeMs: Long = 0L

    fun reset() {
        startX = 0f
        startY = 0f
        deltaX = 0f
        deltaY = 0f
        downTimeMs = 0L
    }
}

private fun Modifier.readerArticleSwitchSemantics(
    hasNewer: Boolean,
    hasOlder: Boolean,
    nextLabel: String,
    previousLabel: String,
    onSwitch: (SwipeDirection) -> Unit
): Modifier {
    val actions = buildList {
        if (hasOlder) {
            add(
                CustomAccessibilityAction(nextLabel) {
                    onSwitch(SwipeDirection.ToOlder)
                    true
                }
            )
        }
        if (hasNewer) {
            add(
                CustomAccessibilityAction(previousLabel) {
                    onSwitch(SwipeDirection.ToNewer)
                    true
                }
            )
        }
    }
    if (actions.isEmpty()) {
        return this
    }
    return semantics { customActions = actions }
}

private fun Modifier.fallbackSwipe(
    newerArticleId: Long?,
    olderArticleId: Long?,
    onSwipeStart: () -> Unit,
    onSwipeTrigger: (SwipeDirection) -> Unit
): Modifier {
    return this.pointerInput(newerArticleId, olderArticleId) {
        var totalHorizontalDrag = 0f
        var downTimeMs = 0L
        detectHorizontalDragGestures(
            onDragStart = {
                totalHorizontalDrag = 0f
                downTimeMs = SystemClock.uptimeMillis()
                onSwipeStart()
            },
            onHorizontalDrag = { _, dragAmount ->
                totalHorizontalDrag += dragAmount
            },
            onDragEnd = {
                val gestureDurationMs = SystemClock.uptimeMillis() - downTimeMs
                if (gestureDurationMs < ViewConfiguration.getLongPressTimeout()) {
                    val swipeResult = determineHorizontalSwipeDirection(
                        totalHorizontalDrag = totalHorizontalDrag,
                        totalVerticalDrag = 0f,
                        canGoNewer = newerArticleId != null,
                        canGoOlder = olderArticleId != null
                    )
                    if (swipeResult != SwipeDirection.None) {
                        onSwipeTrigger(swipeResult)
                    }
                }
            },
            onDragCancel = {}
        )
    }
}

internal enum class SwipeDirection {
    None,
    ToNewer,
    ToOlder
}

internal fun determineHorizontalSwipeDirection(
    totalHorizontalDrag: Float,
    totalVerticalDrag: Float,
    canGoNewer: Boolean,
    canGoOlder: Boolean
): SwipeDirection {
    val isHorizontalSwipe =
        abs(totalHorizontalDrag) >= ARTICLE_SWIPE_THRESHOLD_PX &&
            abs(totalHorizontalDrag) > abs(totalVerticalDrag) * ARTICLE_SWIPE_DIRECTION_BIAS

    if (!isHorizontalSwipe) {
        return SwipeDirection.None
    }

    return when {
        totalHorizontalDrag >= ARTICLE_SWIPE_THRESHOLD_PX && canGoNewer -> SwipeDirection.ToNewer
        totalHorizontalDrag <= -ARTICLE_SWIPE_THRESHOLD_PX && canGoOlder -> SwipeDirection.ToOlder
        else -> SwipeDirection.None
    }
}

/**
 * Beim Laden eines Artikels wird nur der Einstiegsartikel (Oeffnen aus der Liste) als
 * gelesen markiert. Alle weiteren Artikel werden beim waagerechten Weiterwischen durch
 * [resolveSwipeTargetArticleId]/`triggerSwipe` markiert, sobald sie verlassen werden -
 * dadurch gibt es keinen doppelten Markier-Pfad fuer denselben Ausloeser.
 */
internal fun shouldMarkReadOnArticleLoad(currentArticleId: Long, entryArticleId: Long): Boolean =
    currentArticleId == entryArticleId

/**
 * Entscheidet, ob ein Artikel jetzt als gelesen markiert werden soll.
 *
 * `false` bei ungueltiger ID oder wenn der Artikel in dieser Reader-Sitzung bereits
 * markiert wurde - dadurch sind Doppelmarkierungen ausgeschlossen, wenn mehrere
 * Ausloeser (Oeffnen, Weiterwischen, Verlassen der Leseransicht) zusammentreffen.
 */
internal fun shouldMarkArticleRead(articleId: Long, alreadyMarkedIds: Set<Long>): Boolean =
    articleId > 0L && articleId !in alreadyMarkedIds

/**
 * Markiert [articleId] genau einmal als gelesen und meldet, ob das Schreiben geklappt hat.
 *
 * - [alreadyMarkedIds] wird **erst nach erfolgreichem Schreiben** ergaenzt. Ein
 *   fehlgeschlagener Versuch blockiert dadurch keinen erneuten Versuch und gilt nicht
 *   faelschlich als erledigt.
 * - [CancellationException] wird unveraendert weitergereicht (kein Verschlucken von
 *   Coroutine-Abbruch).
 * - Gewoehnliche Schreibfehler werden ueber [onFailure] gemeldet, aber nicht geworfen:
 *   ein Datenbankfehler soll die Leseransicht nicht abstuerzen lassen.
 */
internal suspend fun markArticleReadOnce(
    articleId: Long,
    alreadyMarkedIds: MutableSet<Long>,
    markRead: suspend (Long) -> Unit,
    onFailure: (Long, Throwable) -> Unit
): Boolean {
    if (!shouldMarkArticleRead(articleId, alreadyMarkedIds)) {
        return false
    }
    return try {
        markRead(articleId)
        alreadyMarkedIds += articleId
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onFailure(articleId, e)
        false
    }
}

/**
 * Ermittelt den Artikel, zu dem eine waagerechte Wischgeste in der Leseransicht wechselt.
 *
 * Liefert `null`, wenn keine Richtung erkannt wurde oder in diese Richtung kein Artikel
 * existiert (erster bzw. letzter Artikel). In diesem Fall findet kein Wechsel statt und
 * es wird auch kein Artikel als gelesen markiert.
 */
internal fun resolveSwipeTargetArticleId(
    direction: SwipeDirection,
    newerArticleId: Long?,
    olderArticleId: Long?
): Long? = when (direction) {
    SwipeDirection.ToNewer -> newerArticleId
    SwipeDirection.ToOlder -> olderArticleId
    SwipeDirection.None -> null
}

internal fun resolveArticleLinkForExternalOpen(rawHref: String?, articleUrl: String?): String? {    val href = rawHref?.trim().orEmpty()
    if (href.isBlank()) return null
    val lower = href.lowercase()
    if (lower.startsWith("javascript:") || lower.startsWith("intent:") ||
        lower.startsWith("file:") || lower.startsWith("data:") ||
        lower.startsWith("vbscript:")) {
        return null
    }
    if (lower.startsWith("http://") || lower.startsWith("https://") ||
        lower.startsWith("mailto:")) {
        return href
    }
    val base = articleUrl?.trim()?.takeIf { it.isNotBlank() }
        ?.let { runCatching { URI(it) }.getOrNull() }
    if (base == null) return null
    val resolved = base.resolve(href).toString()
    val resolvedScheme = URI(resolved).scheme?.lowercase().orEmpty()
    return when (resolvedScheme) {
        "http", "https", "mailto" -> resolved
        else -> null
    }
}




/**
 * Zustand des optionalen Volltext-Nachladens in der Leseransicht.
 * Standard ist [Idle]: es wird nichts geladen und der Feed-Inhalt angezeigt.
 */
internal sealed interface FullTextState {
    data object Idle : FullTextState
    data object Loading : FullTextState
    data class Success(val content: ExtractedArticleContent) : FullTextState
}


