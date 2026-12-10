package dev.wattz.plexui.ui.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.data.DiscoverGenre
import dev.wattz.plexui.data.DiscoverGenreShelf
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.tmdb.TmdbAvailability
import dev.wattz.plexui.data.tmdb.TmdbCard
import dev.wattz.plexui.data.tmdb.TmdbRow
import dev.wattz.plexui.data.tmdb.key
import dev.wattz.plexui.ui.components.KeepInViewSpec
import dev.wattz.plexui.ui.home.PosterCardHeight
import dev.wattz.plexui.ui.home.PosterCardWidth
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.PosterCard
import dev.wattz.plexui.ui.kit.PosterRow
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.kit.SkeletonPosterRow
import dev.wattz.plexui.ui.kit.ToastHost
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.rememberToastController
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.isLowSpecTv
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

internal const val DISCOVER_SERVER_LINK = "browse-on-server"
internal const val DISCOVER_BACK_LINK = "browse-discover-back"
private const val DISCOVER_EMPTY = "discover-empty"
private const val TMDB_LOADING = "tmdb-loading"
private const val TMDB_FOOTER = "tmdb-attribution"
internal const val TMDB_SEE_ALL_KEY = "see-all"

private val DiscoverSafePadding = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal)
private val DiscoverListContentPadding = PaddingValues(top = 6.dp, bottom = PlexDimensions.SafeTop)

private val PlexShelfItemKey: (MediaItem) -> Any = { it.ratingKey }
private val PlexShelfContentType: (MediaItem) -> Any = { "plex-poster" }
private val TmdbEntryKey: (TmdbCard?) -> Any = { it?.key ?: TMDB_SEE_ALL_KEY }
private val TmdbEntryContentType: (TmdbCard?) -> Any = { if (it == null) "tmdb-see-all" else "tmdb-card" }
private val TmdbEntryPrefetchUrl: (TmdbCard?) -> String? = { it?.title?.posterUrl }

/** Index of the page item a pending focus key belongs to: the item key itself or "itemKey:...". */
internal fun genrePageIndexFor(pending: String?, itemKeys: List<String>): Int {
    pending ?: return -1
    return itemKeys.indexOfFirst { pending == it || pending.startsWith("$it:") }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DiscoverGenreScreen(
    genre: DiscoverGenre,
    state: BrowseUiState,
    server: SelectedServer,
    vm: BrowseViewModel,
    topTabsHaveFocus: Boolean,
    onOpen: (MediaItem) -> Unit,
    onOptions: (MediaItem) -> Unit,
    onScrolledChanged: (Boolean) -> Unit,
) {
    val scrollKey = "discover:${state.activeSection?.id}:${genre.slug}"
    val scroll = remember(scrollKey) { vm.savedScroll(scrollKey) }
    val list = rememberLazyListState(scroll?.first ?: 0, scroll?.second ?: 0)
    val threshold = with(LocalDensity.current) { 8.dp.roundToPx() }
    val toast = rememberToastController()
    val openSeeAll = LocalOpenTmdbSeeAll.current
    val shelves = remember(genre.plexShelves, state.discoverShelves) {
        if (!genre.plexShelves) {
            emptyList()
        } else {
            DiscoverGenreShelf.entries.filter { shelf ->
                (state.discoverShelves[shelf] as? BrowseShelfState.Loaded)?.contents?.items?.isEmpty() != true
            }
        }
    }
    val hasServerLink = !state.activeGenreGroup?.tagIds.isNullOrEmpty()
    val plexSettled = if (!genre.plexShelves) true else state.plexShelvesSettled
    val tmdbRows = if (plexSettled) state.dedupedTmdbRows else emptyList()
    val tmdbLoading = state.tmdbLoading || (!plexSettled && state.tmdbRows.isNotEmpty())
    val focusedLine = remember { mutableStateOf<BrowseDetailLine?>(null) }
    // Entry focus (DISCOVER_BACK_LINK) goes to the first row with cards: TV has no Back pill to land on.
    val firstRowKey = remember(shelves, state.discoverShelves, tmdbRows) {
        shelves.firstOrNull { state.discoverShelves[it] !is BrowseShelfState.Loading && state.discoverShelves[it] != null }?.key
            ?: tmdbRows.firstOrNull()?.row?.key?.takeIf { shelves.isEmpty() }
    }
    val showEmpty = shelves.isEmpty() && tmdbRows.isEmpty() && !tmdbLoading
    val itemKeys = remember(shelves, showEmpty, tmdbLoading, tmdbRows, hasServerLink) {
        buildList {
            shelves.forEach { add(it.key) }
            if (showEmpty) add(DISCOVER_EMPTY)
            if (tmdbLoading) add(TMDB_LOADING)
            tmdbRows.forEach { add(it.row.key) }
            if (tmdbRows.isNotEmpty()) add(TMDB_FOOTER)
            if (hasServerLink) add(DISCOVER_SERVER_LINK)
        }
    }

    val currentOnScrolledChanged by rememberUpdatedState(onScrolledChanged)

    LaunchedEffect(list, threshold) {
        snapshotFlow {
            list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > threshold
        }.distinctUntilChanged().collect { scrolled ->
            currentOnScrolledChanged(scrolled)
        }
    }

    LaunchedEffect(list, scrollKey) {
        snapshotFlow { list.isScrollInProgress }
            .distinctUntilChanged()
            .filter { !it }
            .collect {
                vm.rememberScroll(scrollKey, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
            }
    }

    DisposableEffect(list, scrollKey) {
        onDispose {
            vm.rememberScroll(scrollKey, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        }
    }

    LaunchedEffect(list, vm.pendingFocus, topTabsHaveFocus, itemKeys) {
        if (topTabsHaveFocus) return@LaunchedEffect
        vm.pendingFocus.collect { target ->
            val pending = target.key ?: return@collect
            val index = genrePageIndexFor(pending, itemKeys)
            if (index >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                list.scrollToItem(index)
            }
            if (index < 0 && pending.endsWith(":retry")) vm.focusDiscoverBack()
        }
    }

    val onFocusLine = remember(focusedLine) {
        { line: BrowseDetailLine -> focusedLine.value = line }
    }
    val onFocusLineNullable = remember(focusedLine) {
        { line: BrowseDetailLine? -> focusedLine.value = line }
    }
    val openCard = remember(vm, onOpen, toast) {
        { card: TmdbCard ->
            vm.openTmdbCard(card, onOpen) { toast.show(Vocabulary.TMDB_NOT_FOUND) }
        }
    }
    // Hold OK on a TMDB card finds the title on Plex first, then opens the shared sheet.
    val cardOptions = remember(vm, onOptions, toast) {
        { card: TmdbCard ->
            vm.openTmdbCard(card, onOptions) { toast.show(Vocabulary.TMDB_NOT_FOUND) }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            // B2/B3: the genre name is the title (Back returns to the genre grid), then the detail line.
            Row(
                modifier = DiscoverSafePadding.padding(top = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(genre.title, style = MaterialTheme.typography.headlineMedium, color = PlexColors.TextPrimary)
                Text(
                    BrowseCopy.onYourServer(
                        count = state.activeGenreGroup?.slug?.let { state.activeGenreCounts[it] },
                        tmdbOnly = !genre.plexShelves,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                    color = PlexColors.TextMutedAA,
                )
            }
            BrowseDetailStrip(focused = focusedLine)
            CompositionLocalProvider(LocalBringIntoViewSpec provides KeepInViewSpec) {
                LazyColumn(
                    state = list,
                    contentPadding = DiscoverListContentPadding,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    shelves.forEach { shelf ->
                        val shelfContent = state.discoverShelves[shelf]
                        item(key = shelf.key, contentType = "plex-shelf") {
                            PlexShelf(
                                shelf = shelf,
                                content = shelfContent,
                                server = server,
                                pendingFocusFlow = vm.pendingFocus,
                                topTabsHaveFocus = topTabsHaveFocus,
                                isFirst = shelf.key == firstRowKey,
                                onRetry = vm::retryShelf,
                                onRememberAnchor = vm::rememberAnchor,
                                onConsumePendingFocus = vm::consumePendingFocus,
                                onOpen = onOpen,
                                onOptions = onOptions,
                                onFocusLine = onFocusLine,
                            )
                        }
                    }
                    if (showEmpty) {
                        item(key = DISCOVER_EMPTY, contentType = "discover-empty") {
                            Text("No Discover titles in this genre.", modifier = DiscoverSafePadding, color = PlexColors.TextMutedAA)
                        }
                    }
                    if (tmdbLoading) {
                        item(key = TMDB_LOADING, contentType = "tmdb-loading") {
                            SkeletonGroup { SkeletonPosterRow(modifier = DiscoverSafePadding) }
                        }
                    }
                    tmdbRows.forEach { displayRow ->
                        val row = displayRow.row
                        item(key = row.key, contentType = "tmdb-row") {
                            val onSeeAll = remember(vm, openSeeAll, state.tmdbKind, genre.group.slug, genre.title, row) {
                                {
                                    vm.rememberAnchor("${row.key}:$TMDB_SEE_ALL_KEY")
                                    openSeeAll?.invoke(TmdbSeeAllTarget(state.tmdbKind, genre.group.slug, genre.title, row.sort))
                                    Unit
                                }
                            }
                            TmdbGenreRow(
                                row = row,
                                title = Vocabulary.tmdbRowTitle(row, genre.title),
                                cards = displayRow.cards,
                                pendingFocusFlow = vm.pendingFocus,
                                topTabsHaveFocus = topTabsHaveFocus,
                                isFirst = row.key == firstRowKey,
                                onRememberAnchor = vm::rememberAnchor,
                                onConsumePendingFocus = vm::consumePendingFocus,
                                onFocusLine = onFocusLineNullable,
                                onOpenCard = openCard,
                                onCardOptions = cardOptions,
                                onSeeAll = onSeeAll,
                            )
                        }
                    }
                    if (tmdbRows.isNotEmpty()) {
                        item(key = TMDB_FOOTER, contentType = "tmdb-footer") {
                            Text(
                                Vocabulary.TMDB_ATTRIBUTION,
                                modifier = DiscoverSafePadding,
                                style = MaterialTheme.typography.bodySmall,
                                color = PlexColors.TextMutedAA,
                            )
                        }
                    }
                    if (hasServerLink) {
                        item(key = DISCOVER_SERVER_LINK, contentType = "discover-server-link") {
                            DiscoverServerLinkButton(
                                pendingFocusFlow = vm.pendingFocus,
                                topTabsHaveFocus = topTabsHaveFocus,
                                onOpenServerGenre = vm::openServerGenre,
                                onRememberAnchor = vm::rememberAnchor,
                                onConsumePendingFocus = vm::consumePendingFocus,
                            )
                        }
                    }
                }
            }
        }
        ToastHost(controller = toast)
    }
}

@Composable
private fun DiscoverServerLinkButton(
    pendingFocusFlow: StateFlow<PendingFocusTarget>,
    topTabsHaveFocus: Boolean,
    onOpenServerGenre: () -> Unit,
    onRememberAnchor: (String) -> Unit,
    onConsumePendingFocus: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val currentOnConsume by rememberUpdatedState(onConsumePendingFocus)
    val buttonModifier = remember(focusRequester, onRememberAnchor) {
        DiscoverSafePadding
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onRememberAnchor(DISCOVER_SERVER_LINK) }
    }

    LaunchedEffect(pendingFocusFlow, topTabsHaveFocus) {
        if (topTabsHaveFocus) return@LaunchedEffect
        pendingFocusFlow.collect { target ->
            if (target.key == DISCOVER_SERVER_LINK && focusRequester.requestFocusReliably()) {
                currentOnConsume()
            }
        }
    }

    KitButton(
        label = "On your server",
        onClick = onOpenServerGenre,
        modifier = buttonModifier,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlexShelf(
    shelf: DiscoverGenreShelf,
    content: BrowseShelfState?,
    server: SelectedServer,
    pendingFocusFlow: StateFlow<PendingFocusTarget>,
    topTabsHaveFocus: Boolean,
    isFirst: Boolean,
    onRetry: (DiscoverGenreShelf) -> Unit,
    onRememberAnchor: (String) -> Unit,
    onConsumePendingFocus: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onOptions: (MediaItem) -> Unit,
    onFocusLine: (BrowseDetailLine) -> Unit,
) {
    val retryKey = "${shelf.key}:retry"
    when (content) {
        null, BrowseShelfState.Loading -> SkeletonGroup {
            SkeletonPosterRow(modifier = DiscoverSafePadding)
        }

        BrowseShelfState.Failed -> {
            val retryFocus = remember { FocusRequester() }
            val currentOnConsume by rememberUpdatedState(onConsumePendingFocus)
            val onRetryClick = remember(shelf, onRetry) { { onRetry(shelf) } }

            LaunchedEffect(pendingFocusFlow, topTabsHaveFocus, isFirst, retryKey) {
                if (topTabsHaveFocus) return@LaunchedEffect
                pendingFocusFlow.collect { target ->
                    val pending = target.key ?: return@collect
                    if ((pending == retryKey || (isFirst && pending == DISCOVER_BACK_LINK)) &&
                        retryFocus.requestFocusReliably()
                    ) {
                        currentOnConsume()
                    }
                }
            }

            Column(
                modifier = DiscoverSafePadding,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(shelf.label, style = MaterialTheme.typography.titleLarge, color = PlexColors.TextPrimary)
                Text("Could not load this shelf.", color = PlexColors.TextMutedAA)
                KitButton(
                    label = Vocabulary.RETRY,
                    onClick = onRetryClick,
                    modifier = Modifier.focusRequester(retryFocus),
                )
            }
        }

        is BrowseShelfState.Loaded -> {
            val row = content.contents
            val lowSpec = isLowSpecTv()
            val density = LocalDensity.current
            val cardWidthPx = with(density) { PosterCardWidth.roundToPx() }
            val cardHeightPx = with(density) { PosterCardHeight.roundToPx() }
            val (imgW, imgH) = remember(cardWidthPx) { quantizedPosterTranscodeSize(cardWidthPx) }

            val initialIndex = remember(row.items, shelf.key, retryKey, isFirst) {
                val pending = pendingFocusFlow.value.key
                when {
                    pending == retryKey || (isFirst && pending == DISCOVER_BACK_LINK) -> 0
                    pending != null && pending.startsWith("${shelf.key}:") -> {
                        val targetRatingKey = pending.removePrefix("${shelf.key}:")
                        row.items.indexOfFirst { it.ratingKey == targetRatingKey }.coerceAtLeast(0)
                    }
                    else -> 0
                }
            }
            val prefetchStrategy = remember(lowSpec) { LazyListPrefetchStrategy(if (lowSpec) 2 else 5) }
            val rowState = rememberLazyListState(
                initialFirstVisibleItemIndex = initialIndex,
                prefetchStrategy = prefetchStrategy,
            )
            val itemRequesters = remember { HashMap<String, FocusRequester>() }
            val currentOnConsume by rememberUpdatedState(onConsumePendingFocus)

            LaunchedEffect(rowState, pendingFocusFlow, topTabsHaveFocus, isFirst, row.items, shelf.key, retryKey) {
                if (topTabsHaveFocus || row.items.isEmpty()) return@LaunchedEffect
                pendingFocusFlow.collect { target ->
                    val pending = target.key ?: return@collect
                    val restoreIdx = when {
                        pending == retryKey || (isFirst && pending == DISCOVER_BACK_LINK) -> 0
                        pending.startsWith("${shelf.key}:") -> {
                            val targetRatingKey = pending.removePrefix("${shelf.key}:")
                            row.items.indexOfFirst { it.ratingKey == targetRatingKey }
                        }
                        else -> -1
                    }
                    if (restoreIdx < 0) return@collect
                    withFrameNanos { }
                    if (rowState.layoutInfo.visibleItemsInfo.none { it.index == restoreIdx }) {
                        rowState.scrollToItem(restoreIdx)
                        withFrameNanos { }
                    }
                    val targetKey = row.items[restoreIdx].ratingKey
                    val requester = itemRequesters[targetKey] ?: run {
                        withFrameNanos { }
                        itemRequesters[targetKey]
                    }
                    if (requester?.requestFocusReliably() == true) {
                        currentOnConsume()
                    }
                }
            }

            val prefetchImageUrl = remember(server, imgW, imgH) {
                { item: MediaItem ->
                    buildTranscodePhotoUrl(server.baseUrl, item.posterPath, server.accessToken, imgW, imgH)
                }
            }

            PosterRow(
                title = row.title,
                items = row.items,
                key = PlexShelfItemKey,
                listState = rowState,
                contentType = PlexShelfContentType,
                prefetchImageUrl = prefetchImageUrl,
                prefetchWidthPx = cardWidthPx,
                prefetchHeightPx = cardHeightPx,
            ) { _, item ->
                val cardKey = "${shelf.key}:${item.ratingKey}"
                val imageUrl = remember(server, item.posterPath, imgW, imgH) {
                    buildTranscodePhotoUrl(server.baseUrl, item.posterPath, server.accessToken, imgW, imgH)
                }
                val itemRequester = remember(item.ratingKey) {
                    itemRequesters.getOrPut(item.ratingKey) { FocusRequester() }
                }
                DisposableEffect(item.ratingKey) {
                    itemRequesters[item.ratingKey] = itemRequester
                    onDispose {
                        if (itemRequesters[item.ratingKey] === itemRequester) {
                            itemRequesters.remove(item.ratingKey)
                        }
                    }
                }
                val onClick = remember(cardKey, item, onRememberAnchor, onOpen) {
                    {
                        onRememberAnchor(cardKey)
                        onOpen(item)
                    }
                }
                val onFocus = remember(cardKey, item, onRememberAnchor, onFocusLine) {
                    {
                        onRememberAnchor(cardKey)
                        onFocusLine(browseDetailLine(item))
                    }
                }
                val onHold = remember(item, onOptions) { { onOptions(item) } }
                val cardModifier = remember(itemRequester) { Modifier.focusRequester(itemRequester) }
                val yearText = remember(item.year) { item.year?.toString() }

                PosterCard(
                    title = item.title,
                    subtitle = yearText,
                    imageUrl = imageUrl,
                    onClick = onClick,
                    onFocus = onFocus,
                    onOptions = onHold,
                    reserveSubtitleLine = true,
                    badgeLabel = Vocabulary.ON_YOUR_SERVER.takeIf { item.isInLibrary },
                    notOnServer = item.availability == MediaAvailability.NotInLibrary,
                    modifier = cardModifier,
                )
            }
        }
    }
}

/** A TMDB row: posters badged like the Plex shelves, ending in a See all card. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TmdbGenreRow(
    row: TmdbRow,
    title: String,
    cards: List<TmdbCard>,
    pendingFocusFlow: StateFlow<PendingFocusTarget>,
    topTabsHaveFocus: Boolean,
    isFirst: Boolean,
    onRememberAnchor: (String) -> Unit,
    onConsumePendingFocus: () -> Unit,
    onFocusLine: (BrowseDetailLine?) -> Unit,
    onOpenCard: (TmdbCard) -> Unit,
    onCardOptions: (TmdbCard) -> Unit,
    onSeeAll: () -> Unit,
) {
    val entries: List<TmdbCard?> = remember(cards) { cards + null }
    val lowSpec = isLowSpecTv()
    val density = LocalDensity.current
    val cardWidthPx = with(density) { PosterCardWidth.roundToPx() }
    val cardHeightPx = with(density) { PosterCardHeight.roundToPx() }

    val initialIndex = remember(entries, row.key, isFirst) {
        val pending = pendingFocusFlow.value.key
        when {
            isFirst && pending == DISCOVER_BACK_LINK -> 0
            pending != null && pending.startsWith("${row.key}:") -> {
                val entryId = pending.removePrefix("${row.key}:")
                entries.indexOfFirst { (it?.key ?: TMDB_SEE_ALL_KEY) == entryId }.coerceAtLeast(0)
            }
            else -> 0
        }
    }
    val prefetchStrategy = remember(lowSpec) { LazyListPrefetchStrategy(if (lowSpec) 2 else 5) }
    val rowState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialIndex,
        prefetchStrategy = prefetchStrategy,
    )
    val itemRequesters = remember { HashMap<String, FocusRequester>() }
    val currentOnConsume by rememberUpdatedState(onConsumePendingFocus)

    LaunchedEffect(rowState, pendingFocusFlow, topTabsHaveFocus, isFirst, entries, row.key) {
        if (topTabsHaveFocus || entries.isEmpty()) return@LaunchedEffect
        pendingFocusFlow.collect { target ->
            val pending = target.key ?: return@collect
            val restoreIdx = when {
                isFirst && pending == DISCOVER_BACK_LINK -> 0
                pending.startsWith("${row.key}:") -> {
                    val entryId = pending.removePrefix("${row.key}:")
                    entries.indexOfFirst { (it?.key ?: TMDB_SEE_ALL_KEY) == entryId }
                }
                else -> -1
            }
            if (restoreIdx < 0) return@collect
            withFrameNanos { }
            if (rowState.layoutInfo.visibleItemsInfo.none { it.index == restoreIdx }) {
                rowState.scrollToItem(restoreIdx)
                withFrameNanos { }
            }
            val entryKey = entries[restoreIdx]?.key ?: TMDB_SEE_ALL_KEY
            val requester = itemRequesters[entryKey] ?: run {
                withFrameNanos { }
                itemRequesters[entryKey]
            }
            if (requester?.requestFocusReliably() == true) {
                currentOnConsume()
            }
        }
    }

    PosterRow(
        title = title,
        items = entries,
        key = TmdbEntryKey,
        listState = rowState,
        contentType = TmdbEntryContentType,
        prefetchImageUrl = TmdbEntryPrefetchUrl,
        prefetchWidthPx = cardWidthPx,
        prefetchHeightPx = cardHeightPx,
    ) { _, card ->
        val entryKey = card?.key ?: TMDB_SEE_ALL_KEY
        val cardKey = "${row.key}:$entryKey"
        val itemRequester = remember(entryKey) {
            itemRequesters.getOrPut(entryKey) { FocusRequester() }
        }
        DisposableEffect(entryKey) {
            itemRequesters[entryKey] = itemRequester
            onDispose {
                if (itemRequesters[entryKey] === itemRequester) {
                    itemRequesters.remove(entryKey)
                }
            }
        }
        val cardModifier = remember(itemRequester) { Modifier.focusRequester(itemRequester) }

        if (card == null) {
            val onFocusSeeAll = remember(cardKey, title, onRememberAnchor, onFocusLine) {
                {
                    onRememberAnchor(cardKey)
                    onFocusLine(BrowseDetailLine(key = cardKey, title = title))
                }
            }
            PosterCard(
                title = Vocabulary.SEE_ALL,
                imageUrl = null,
                onClick = onSeeAll,
                onFocus = onFocusSeeAll,
                showCaption = false,
                modifier = cardModifier,
            )
        } else {
            val onClickCard = remember(cardKey, card, onRememberAnchor, onOpenCard) {
                {
                    onRememberAnchor(cardKey)
                    onOpenCard(card)
                }
            }
            val onFocusCard = remember(cardKey, card, onRememberAnchor, onFocusLine) {
                {
                    onRememberAnchor(cardKey)
                    onFocusLine(browseDetailLine(card))
                }
            }
            val onHoldCard = remember(card, onCardOptions) { { onCardOptions(card) } }
            TmdbPosterCard(
                card = card,
                onClick = onClickCard,
                onFocus = onFocusCard,
                onOptions = onHoldCard,
                modifier = cardModifier,
            )
        }
    }
}

@Composable
internal fun TmdbPosterCard(
    card: TmdbCard,
    onClick: () -> Unit,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    onOptions: (() -> Unit)? = null,
    width: Dp = PosterCardWidth,
) {
    val yearText = remember(card.title.year) { card.title.year?.toString() }
    val posterUrl = remember(card.title.posterPath) { card.title.posterUrl }
    PosterCard(
        title = card.title.title,
        subtitle = yearText,
        imageUrl = posterUrl,
        onClick = onClick,
        onFocus = onFocus,
        onOptions = onOptions,
        reserveSubtitleLine = true,
        badgeLabel = Vocabulary.ON_YOUR_SERVER.takeIf { card.availability is TmdbAvailability.OnServer },
        notOnServer = card.availability == TmdbAvailability.NotOnServer,
        width = width,
        modifier = modifier,
    )
}
