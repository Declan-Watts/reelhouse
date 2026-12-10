package dev.wattz.plexui.ui.detail

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.ui.components.cardBadge
import dev.wattz.plexui.ui.home.PosterCardHeight
import dev.wattz.plexui.ui.home.PosterCardWidth
import dev.wattz.plexui.ui.home.PosterMediaCard
import dev.wattz.plexui.ui.kit.PosterRow

@Composable
internal fun TitlePosterRow(
    title: String,
    items: List<MediaItem>,
    server: SelectedServer,
    onOpen: (MediaItem) -> Unit,
    up: FocusRequester? = null,
) {
    if (items.isEmpty()) return
    val posters = remember(items) { items.distinctBy { posterKey(it) } }
    val list = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val cardModifier = remember(up) {
        up?.let { target -> Modifier.focusProperties { this.up = target } } ?: Modifier
    }
    val density = LocalDensity.current
    val widthPx = with(density) { PosterCardWidth.roundToPx() }
    val heightPx = with(density) { PosterCardHeight.roundToPx() }
    val prefetchUrl = remember(server, widthPx, heightPx) {
        { item: MediaItem -> buildTranscodePhotoUrl(server.baseUrl, item.posterPath, server.accessToken, widthPx, heightPx) }
    }
    var openedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreKey by remember { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { restoreKey = openedKey }
    LaunchedEffect(restoreKey, posters) {
        val index = posters.indexOfFirst { posterKey(it) == restoreKey }
        if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
    }

    PosterRow(
        title = title,
        items = posters,
        key = ::posterKey,
        contentType = { "poster" },
        listState = list,
        prefetchImageUrl = prefetchUrl,
        prefetchWidthPx = widthPx,
        prefetchHeightPx = heightPx,
    ) { _, item ->
        val itemKey = posterKey(item)
        val restore = itemKey == restoreKey
        PosterMediaCard(
            item = item,
            server = server,
            onFocus = {},
            onClick = {
                openedKey = itemKey
                onOpen(item)
            },
            modifier = if (restore) cardModifier.focusRequester(focus) else cardModifier,
            badge = item.cardBadge(),
            titleMaxLines = 2,
        )
        if (restore) {
            LaunchedEffect(Unit) {
                withFrameNanos { }
                focus.requestFocus()
                restoreKey = null
                openedKey = null
            }
        }
    }
}

private fun posterKey(item: MediaItem): String = "${item.type}/${item.ratingKey}"
