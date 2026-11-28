package de.lolo.rssreader.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.lolo.rssreader.R
import de.lolo.rssreader.data.db.FeedSummary
import de.lolo.rssreader.data.repository.FAVORITES_FEED_ID
import de.lolo.rssreader.debug.DebugLogger
import de.lolo.rssreader.ui.formatFeedUpdatedAt
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import androidx.compose.foundation.Image
import kotlinx.coroutines.delay
import java.net.URI

private const val FEED_LIST_LOADING_DELAY_MS = 400L

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FeedListScreen(
    feeds: List<FeedSummary>,
    feedsLoaded: Boolean,
    isRefreshing: Boolean,
    isMoveMode: Boolean,
    onOpenFeed: (Long) -> Unit,
    onOpenFeedMenu: (Long) -> Unit,
    onMoveFeedUp: (Long) -> Unit,
    onMoveFeedDown: (Long) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState()
) {
    LaunchedEffect(feedsLoaded, feeds.size, isRefreshing, isMoveMode) {
        DebugLogger.d(
            "FeedListScreen",
            "state feedsLoaded=$feedsLoaded, feedCount=${feeds.size}, isRefreshing=$isRefreshing, isMoveMode=$isMoveMode"
        )
    }
    var showLoadingPlaceholder by remember { mutableStateOf(false) }
    LaunchedEffect(feedsLoaded) {
        if (feedsLoaded) {
            showLoadingPlaceholder = false
        } else {
            showLoadingPlaceholder = false
            delay(FEED_LIST_LOADING_DELAY_MS)
            showLoadingPlaceholder = true
        }
    }

    if (!feedsLoaded) {
        if (!showLoadingPlaceholder) {
            Box(modifier = modifier.fillMaxSize())
            return
        }
        LaunchedEffect(Unit) {
            DebugLogger.i("FeedListScreen", "Ladezustand gerendert, weil feedsLoaded=false")
        }
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CircularProgressIndicator()
                Text(
                    stringResource(R.string.feed_list_loading),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
        return
    }

    if (feeds.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stringResource(R.string.feed_list_empty_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.feed_list_empty_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
        }
        return
    }

    LazyColumn(state = listState, modifier = modifier.fillMaxSize()) {
        if (isMoveMode) {
            item(key = "move-mode-hint") {
                Text(
                    text = stringResource(R.string.feed_list_move_mode_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                )
            }
        }
        itemsIndexed(feeds, key = { _, feed -> feed.id }) { index, feed ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onClick = {
                            if (!isMoveMode) {
                                DebugLogger.i(
                                    "FeedListScreen",
                                    "Feed aus Uebersicht angeklickt: feedId=${feed.id}, title=${feed.displayTitle}"
                                )
                                onOpenFeed(feed.id)
                            }
                        },
                        onLongClick = {
                            if (!isMoveMode) {
                                DebugLogger.i(
                                    "FeedListScreen",
                                    "Feed-Menue per Long-Click: feedId=${feed.id}, title=${feed.displayTitle}"
                                )
                                onOpenFeedMenu(feed.id)
                            }
                        }
                    )
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        if (isMoveMode) {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
                        } else {
                            Color.Transparent
                        }
                    )
                    .padding(horizontal = if (isMoveMode) 8.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                if (feed.id == FAVORITES_FEED_ID) {
                    FavoriteFeedIcon(
                        modifier = Modifier.padding(top = 1.dp),
                        alpha = if (feed.isUnreadFeed) 1f else 0.58f
                    )
                } else {
                    // Favicon-Adresse nur einmal je Feed aufloesen: URI-Parsing pro
                    // Recomposition kostet beim Scrollen unnoetig Zeit (RSS-PERF-001).
                    val iconUrl = remember(feed.iconUrl, feed.siteUrl, feed.url) {
                        resolveFeedIconUrl(feed)
                    }
                    FeedIcon(
                        title = feed.displayTitle,
                        iconUrl = iconUrl,
                        alpha = if (feed.isUnreadFeed) 1f else 0.58f,
                        modifier = Modifier.padding(top = 1.dp)
                    )
                }
                if (feed.lastRefreshFailed) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = stringResource(R.string.feed_list_refresh_failed_cd),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier
                            .size(20.dp)
                            .padding(top = 3.dp)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val feedTitleColor = if (feed.isUnreadFeed) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f)
                    }
                    val feedMetaColor = if (feed.isUnreadFeed) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.92f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.48f)
                    }
                    val updatedLabel = stringResource(R.string.feed_list_updated_label)
                    val unreadSuffix = stringResource(R.string.feed_list_unread_suffix)
                    val wifiLabel = stringResource(R.string.feed_list_wifi_label)
                    val syncLabel = stringResource(R.string.feed_list_sync_label)
                    // Der Text wird nur neu gebaut, wenn sich wirklich etwas aendert
                    // (RSS-PERF-001); vorher lief das buildString bei jeder Recomposition.
                    val metaText = remember(
                        feed,
                        isRefreshing,
                        updatedLabel,
                        unreadSuffix,
                        wifiLabel,
                        syncLabel
                    ) {
                        formatFeedMetaText(
                            feed = feed,
                            isRefreshing = isRefreshing,
                            updatedLabel = updatedLabel,
                            unreadSuffix = unreadSuffix,
                            wifiLabel = wifiLabel,
                            syncLabel = syncLabel
                        )
                    }
                    Text(
                        text = feed.displayTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (feed.isUnreadFeed) FontWeight.SemiBold else FontWeight.Normal,
                        color = feedTitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = feedMetaColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (isMoveMode) {
                    // Der virtuelle Favoriten-Eintrag steht immer oben und ist nicht
                    // verschiebbar; der erste echte Feed hat keinen Vorgaenger
                    // (Audit RSS-A23).
                    val isVirtualFavorites = feed.id == FAVORITES_FEED_ID
                    val firstMovableIndex =
                        if (feeds.firstOrNull()?.id == FAVORITES_FEED_ID) 1 else 0
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.UnfoldMore,
                            contentDescription = "Verschiebbar",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp)
                        )
                        IconButton(
                            onClick = { onMoveFeedUp(feed.id) },
                            enabled = !isVirtualFavorites && index > firstMovableIndex,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ArrowUpward,
                                contentDescription = "Feed nach oben"
                            )
                        }
                        IconButton(
                            onClick = { onMoveFeedDown(feed.id) },
                            enabled = !isVirtualFavorites && index < feeds.lastIndex,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ArrowDownward,
                                contentDescription = "Feed nach unten"
                            )
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun FeedIcon(
    title: String,
    iconUrl: String?,
    alpha: Float,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(6.dp)

    Surface(
        modifier = modifier
            .size(22.dp)
            .alpha(alpha),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        if (iconUrl.isNullOrBlank()) {
            FeedIconFallback(title = title)
        } else {
            // RSS-PERF-002: kein SubcomposeAsyncImage mehr. Das Bild wird als Painter geladen
            // (gleiche Coil-Caches) und der Buchstabe nur waehrend Laden/Fehler gezeigt -
            // optisch identisch, aber ohne Subcomposition je Zeile und Frame.
            val painter = rememberAsyncImagePainter(model = iconUrl)
            Box(modifier = Modifier.fillMaxSize()) {
                val painterState = painter.state
                if (
                    painterState is AsyncImagePainter.State.Loading ||
                    painterState is AsyncImagePainter.State.Error
                ) {
                    FeedIconFallback(title = title)
                }
                Image(
                    painter = painter,
                    contentDescription = "$title Icon",
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(shape)
                )
            }
        }
    }
}

@Composable
private fun FeedIconFallback(title: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = title.trim().firstOrNull()?.uppercase() ?: "?",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Bold
        )
    }
}

private fun resolveFeedIconUrl(feed: FeedSummary): String? {
    return when {
        !feed.iconUrl.isNullOrBlank() -> feed.iconUrl
        else -> buildFaviconUrl(feed.siteUrl ?: feed.url)
    }
}

/**
 * Baut den Untertitel einer Feed-Zeile ("Aktualisiert:…, 3/10 ungelesen …").
 *
 * Reine Funktion, damit die Zeile den Text einmal je Datenstand bauen kann statt bei jeder
 * Recomposition (RSS-PERF-001). Das Format bleibt unveraendert.
 */
internal fun formatFeedMetaText(
    feed: FeedSummary,
    isRefreshing: Boolean,
    updatedLabel: String,
    unreadSuffix: String,
    wifiLabel: String,
    syncLabel: String
): String = buildString {
    // Der virtuelle Favoriten-Feed hat keinen Abrufzeitpunkt.
    if (feed.id != FAVORITES_FEED_ID) {
        append(updatedLabel)
        append(formatFeedUpdatedAt(feed.lastFetchedAt))
        append(", ")
    }
    append(feed.unreadArticles)
    append("/")
    append(feed.totalArticles)
    append(' ')
    append(unreadSuffix)
    if (feed.wifiOnly) {
        append(' ')
        append(wifiLabel)
    }
    if (isRefreshing) {
        append(' ')
        append(syncLabel)
    }
}

private fun buildFaviconUrl(sourceUrl: String?): String? {
    val value = sourceUrl?.trim().orEmpty()
    if (value.isBlank()) {
        return null
    }

    return runCatching {
        val uri = URI(value)
        val scheme = uri.scheme ?: "https"
        val host = uri.host ?: return null
        "$scheme://$host/favicon.ico"
    }.getOrNull()
}


