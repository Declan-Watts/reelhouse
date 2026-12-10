package dev.wattz.plexui.ui.downloads

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.DownloadArtwork
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.DownloadViewer
import dev.wattz.plexui.data.DownloadsRepository
import dev.wattz.plexui.data.DownloadsResult
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.titleKey
import dev.wattz.plexui.ui.home.cardImageUrl
import dev.wattz.plexui.ui.kit.PosterCard
import dev.wattz.plexui.ui.kit.PosterRow
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.theme.PlexColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** Opens the Downloads tab. Provided by the main shell. */
val LocalOpenDownloads = staticCompositionLocalOf<(() -> Unit)?> { null }

internal const val HOME_DOWNLOADS_REFRESH_MS = 15_000L
internal const val SCREEN_DOWNLOADS_REFRESH_MS = 5_000L

internal val DownloadCardWidth = 128.dp


/** Polls the relay while the page hosting this is resumed, and stops when it is not. */
@Composable
internal fun rememberDownloads(app: PlexUiApp, intervalMs: Long): State<DownloadsResult?> {
    val repository = remember(app) { DownloadsRepository.shared(app.httpClient) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(repository, lifecycle, intervalMs) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val token = app.sessionStore.sessionFlow.first().authToken
                if (token.isNullOrBlank()) break
                repository.refresh(token)
                delay(intervalMs)
            }
        }
    }
    return repository.state.collectAsStateWithLifecycle()
}

/** The viewer's Plex names and watchlist, for sorting their titles first. */
@Composable
internal fun rememberDownloadViewer(app: PlexUiApp): State<DownloadViewer> {
    val repository = remember(app) { DownloadsRepository.shared(app.httpClient) }
    return produceState(DownloadViewer(), app, repository) {
        val token = app.sessionStore.sessionFlow.first().authToken ?: return@produceState
        value = repository.viewer(token) {
            val identity = catalogResult {
                app.plexAuthApi.fetchIdentity(app.sessionStore.getOrCreateClientId(), token)
            }.getOrNull()
            val watchlist = catalogResult { app.catalogRepository.watchlist() }.getOrDefault(emptyList())
            DownloadViewer.of(identity, watchlist)
        }
    }
}

/** The Plex title for this download, once found (watchlist or search). */
@Composable
internal fun rememberDownloadMatch(app: PlexUiApp, server: SelectedServer, item: DownloadItem, watchlist: List<MediaItem>): MediaItem? {
    val artwork = remember(app) { DownloadArtwork.shared(app.catalogRepository) }
    val match by produceState(artwork.peek(server.id, item), artwork, server.id, item.titleKey, item.state == DownloadState.READY) {
        artwork.resolve(server.id, item, watchlist)?.let { value = it }
    }
    return match
}

/** Poster card for a download: title, then the state line on up to two lines. */
@Composable
internal fun DownloadCard(
    item: DownloadItem,
    match: MediaItem?,
    server: SelectedServer,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = DownloadCardWidth,
) {
    val stateLine = remember(item) { downloadStateLine(item) }
    val imageUrl = cardImageUrl(server, match?.posterPath, width, width * 1.5f)
    Column(modifier = Modifier.width(width)) {
        PosterCard(
            title = item.title,
            subtitle = stateLine,
            imageUrl = imageUrl,
            onClick = onClick,
            modifier = modifier,
            progressFraction = downloadProgressFraction(item),
            badgeLabel = downloadBadge(item),
            width = width,
            showCaption = false,
        )
        DownloadCaption(
            title = item.title,
            line = stateLine,
            lineColor = if (item.state == DownloadState.FAILED) PlexColors.StatusFailed else PlexColors.TextMuted,
        )
    }
}

/** Last card in the Home row: opens the Downloads screen. */
@Composable
internal fun DownloadsSeeAllCard(onClick: () -> Unit, modifier: Modifier = Modifier, width: Dp = DownloadCardWidth) {
    Column(modifier = Modifier.width(width)) {
        PosterCard(
            title = Vocabulary.DOWNLOADS_SEE_ALL,
            imageUrl = null,
            onClick = onClick,
            modifier = modifier,
            width = width,
            showCaption = false,
        )
        DownloadCaption(title = Vocabulary.DOWNLOADS_SEE_ALL, line = Vocabulary.DOWNLOADS, lineColor = PlexColors.TextMuted)
    }
}

@Composable
private fun DownloadCaption(title: String, line: String, lineColor: Color) {
    val minHeight = with(LocalDensity.current) { 20.sp.toDp() + (18.sp * 2).toDp() + 2.dp }
    Spacer(Modifier.height(9.dp))
    Column(Modifier.heightIn(min = minHeight)) {
        Text(
            text = title,
            fontSize = 15.sp,
            lineHeight = 20.sp,
            style = MaterialTheme.typography.bodyLarge,
            color = PlexColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = line,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            style = MaterialTheme.typography.bodyMedium,
            color = lineColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Home "Downloading" row. [keys] come from [downloadsRowKeys]; [cardModifier] adds the Home
 * focus plumbing (restore requester, focus anchor) for the card at that index and key.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DownloadsHomeRail(
    app: PlexUiApp,
    server: SelectedServer,
    title: String,
    items: List<DownloadItem>,
    keys: List<String>,
    watchlist: List<MediaItem>,
    listState: LazyListState,
    bringIntoViewSpec: BringIntoViewSpec,
    cardModifier: @Composable (index: Int, key: String) -> Modifier,
    onOpen: (MediaItem) -> Unit,
    onOpenAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cards = remember(items, keys) { keys.zip(items + listOf<DownloadItem?>(null)) }
    PosterRow(
        title = title,
        items = cards,
        key = { it.first },
        listState = listState,
        contentType = { if (it.second == null) "downloads_see_all" else "download" },
        bringIntoViewSpec = bringIntoViewSpec,
        modifier = modifier,
    ) { index, (key, item) ->
        val focus = cardModifier(index, key)
        if (item == null) {
            DownloadsSeeAllCard(onClick = onOpenAll, modifier = focus)
        } else {
            val match = rememberDownloadMatch(app, server, item, watchlist)
            DownloadCard(
                item = item,
                match = match,
                server = server,
                modifier = focus,
                onClick = { downloadOpenTarget(item, match)?.let(onOpen) ?: onOpenAll() },
            )
        }
    }
}
