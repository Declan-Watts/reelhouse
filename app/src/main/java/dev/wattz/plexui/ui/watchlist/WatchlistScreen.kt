package dev.wattz.plexui.ui.watchlist

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.DownloadsResult
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.WatchState
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.ui.LocalShellState
import dev.wattz.plexui.ui.LocalTopTabsHaveFocus
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.browse.requestFocusReliably
import dev.wattz.plexui.ui.components.RowPivotBringIntoViewSpec
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.downloads.ListTone
import dev.wattz.plexui.ui.downloads.ProgressBar
import dev.wattz.plexui.ui.downloads.SCREEN_DOWNLOADS_REFRESH_MS
import dev.wattz.plexui.ui.downloads.color
import dev.wattz.plexui.ui.downloads.rememberDownloads
import dev.wattz.plexui.ui.home.cardImageUrl
import dev.wattz.plexui.ui.kit.Chip
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitCardFrame
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.OptionsSheet
import dev.wattz.plexui.ui.kit.PosterCard
import dev.wattz.plexui.ui.kit.SkeletonBlock
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.kit.SkeletonPosterGrid
import dev.wattz.plexui.ui.kit.TitleAction
import dev.wattz.plexui.ui.kit.TitleActionEffect
import dev.wattz.plexui.ui.kit.ToastHost
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.rememberTitleActionRunner
import dev.wattz.plexui.ui.kit.rememberTitleMembership
import dev.wattz.plexui.ui.kit.rememberToastController
import dev.wattz.plexui.ui.kit.titleActionEffect
import dev.wattz.plexui.ui.kit.titleActionOptions
import dev.wattz.plexui.ui.kit.titleActions
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDensity
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.isLowSpecTv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val SORT_FOCUS_KEY = "watchlist_sort"

/**
 * Seven posters fill the row at TV size, the shared grid count (KIT PlexDensity). The empty state
 * fits above the safe edge at 540 dp: 12 + title 42 + 10 + line 52 + 10 + Browse 44 + 10 + heading 24
 * + 10 + 6 + poster 170 + caption 28 + 6 = 424 dp (R3AKitHomeWatchlistTest).
 */
internal val ShelfPosterWidth = 113.dp
internal val ShelfPosterHeight = ShelfPosterWidth * 1.5f
private val ReadyCardWidth = 236.dp
private val ReadyCardHeight = 133.dp
private val ReadyShade = Brush.verticalGradient(listOf(Color(0x00050609), Color(0xEB050609)))
private val DefaultCheckingStatus = WatchlistStatus(WatchlistCopy.CHECKING, WatchlistCopy.YOUR_SERVER, ListTone.Waiting)
private val DefaultWaitingStatus = WatchlistStatus(WatchlistCopy.WAITING, WatchlistCopy.NOT_FOUND_YET, ListTone.Waiting)

private enum class Shelf(val id: String) { Ready("ready"), OnItsWay("way"), OnServer("server") }

@Stable
private class WatchlistFocusPool {
    private val map = HashMap<String, FocusRequester>()
    operator fun get(key: String): FocusRequester? = map[key]
    fun getOrPut(key: String): FocusRequester = map.getOrPut(key) { FocusRequester() }
    fun prune(activeKeys: Set<String>) {
        val iterator = map.keys.iterator()
        while (iterator.hasNext()) {
            if (iterator.next() !in activeKeys) iterator.remove()
        }
    }
}

/**
 * Watchlist tab (W12): three shelves in order of usefulness. Ready to watch (wide cards, OK plays),
 * On its way (live state in words), On your server. One focus stop per title; Menu opens Details
 * and Remove. Up from the first shelf reaches Sort, then the tabs. Empty: the product sentence,
 * Browse, and a row of Trending posters where OK saves (and requests) with an Undo toast.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun WatchlistScreen(
    app: PlexUiApp,
    server: SelectedServer,
    onOpen: (MediaItem) -> Unit,
    onBrowse: () -> Unit,
    modifier: Modifier = Modifier,
    onPlay: ((PlayRequest) -> Unit)? = null,
) {
    val vm: WatchlistViewModel = viewModel(
        key = "watchlist_${server.id}",
        factory = WatchlistViewModel.factory(app.catalogRepository),
    )
    val state by vm.uiState.collectAsStateWithLifecycle()
    val tabsHaveFocus = LocalTopTabsHaveFocus.current
    val shellState = LocalShellState.current
    val toastController = rememberToastController()
    val listState = rememberLazyListState()
    val scrollThresholdPx = with(LocalDensity.current) { 8.dp.roundToPx() }

    // The empty state stays while you save suggestions from it; the shelves show on the next visit.
    var pinEmpty by remember { mutableStateOf(false) }
    LaunchedEffect(state.isEmpty) { if (state.isEmpty) pinEmpty = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.load()
        if (vm.uiState.value.savedSuggestionKeys.isEmpty() || !vm.uiState.value.isEmpty) pinEmpty = false
    }
    val showEmpty = !state.isLoading && state.errorMessage == null &&
        (state.isEmpty || (pinEmpty && state.savedSuggestionKeys.isNotEmpty()))

    LaunchedEffect(listState, scrollThresholdPx) {
        snapshotFlow {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > scrollThresholdPx
        }.collect { shellState.headerScrolled = it }
    }

    val browseFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }
    val sortChipFocus = remember { FocusRequester() }
    val cardFocusRequesters = remember { WatchlistFocusPool() }
    val rowStates = remember { HashMap<Shelf, LazyListState>() }
    var pendingFocusKey by remember { mutableStateOf<String?>(null) }
    var lastFocusedCardKey by remember { mutableStateOf<String?>(null) }
    var optionsItem by remember { mutableStateOf<MediaItem?>(null) }
    var optionsOpenedByLongPress by remember { mutableStateOf(false) }
    var sortSheetOpen by remember { mutableStateOf(false) }

    val nowEpochSec = remember(state.ready, state.waiting, state.unknown) { System.currentTimeMillis() / 1_000L }
    val shelves = remember(state.ready, state.waiting, state.unknown, nowEpochSec) {
        watchlistShelves(state.groups, nowEpochSec)
    }
    val orderedKeys = remember(shelves) { shelves.orderedKeys }
    val orderedKeySet = remember(orderedKeys) { orderedKeys.toHashSet() }
    val shelfList = remember(shelves) {
        listOf(Shelf.Ready to shelves.ready, Shelf.OnItsWay to shelves.onItsWay, Shelf.OnServer to shelves.onServer)
            .filter { it.second.isNotEmpty() }
    }

    LaunchedEffect(orderedKeySet, state.suggestionsState) {
        val active = HashSet<String>(orderedKeySet.size + SUGGESTION_COUNT)
        active.addAll(orderedKeySet)
        val suggestions = (state.suggestionsState as? SuggestionsLoadState.Loaded)?.items.orEmpty()
        for (item in suggestions) active.add(watchlistCardKey(item))
        cardFocusRequesters.prune(active)
    }

    LaunchedEffect(state.failedRemovalId) {
        if (state.failedRemovalId > 0L) {
            toastController.show(
                text = WatchlistCopy.REMOVE_FAILED,
                actionLabel = Vocabulary.RETRY,
                onAction = { vm.retryRemoval() },
                assertive = true,
                takeFocus = true,
            )
        }
    }

    LaunchedEffect(showEmpty) {
        if (showEmpty && !tabsHaveFocus && pendingFocusKey == null) runCatching { browseFocus.requestFocus() }
    }

    LaunchedEffect(state.errorMessage, state.isLoading) {
        if (!state.isLoading && state.errorMessage != null && !tabsHaveFocus) runCatching { retryFocus.requestFocus() }
    }

    /** Scrolls the card's shelf and row into view, then focuses it. */
    suspend fun focusCard(key: String): Boolean {
        cardFocusRequesters[key]?.let { if (it.requestFocusReliably()) return true }
        val shelfIndex = shelfList.indexOfFirst { (_, items) -> items.any { watchlistCardKey(it) == key } }
        if (shelfIndex < 0) return false
        val (shelf, items) = shelfList[shelfIndex]
        listState.scrollToItem(shelfIndex + 1) // + header
        rowStates[shelf]?.scrollToItem(items.indexOfFirst { watchlistCardKey(it) == key }.coerceAtLeast(0))
        return cardFocusRequesters[key]?.requestFocusReliably() == true
    }

    // Wait for the card to be back in the list (Undo) and laid out before focusing it.
    LaunchedEffect(pendingFocusKey, orderedKeys, showEmpty) {
        val target = pendingFocusKey ?: return@LaunchedEffect
        when {
            target == SORT_FOCUS_KEY -> sortChipFocus.requestFocusReliably()
            showEmpty -> cardFocusRequesters[target]?.requestFocusReliably() ?: browseFocus.requestFocusReliably()
            target in orderedKeySet -> focusCard(target)
            orderedKeys.isEmpty() -> browseFocus.requestFocusReliably()
            else -> return@LaunchedEffect
        }
        pendingFocusKey = null
    }

    val hasItems = orderedKeys.isNotEmpty() && !showEmpty
    LaunchedEffect(hasItems, state.isLoading) {
        if (!state.isLoading && hasItems && !tabsHaveFocus && pendingFocusKey == null) {
            focusCard(lastFocusedCardKey?.takeIf { it in orderedKeySet } ?: orderedKeys.first())
        }
    }

    val scope = rememberCoroutineScope()
    var playJob by remember { mutableStateOf<Job?>(null) }
    // Movies play their library key; shows resolve their next episode first, else open the show page.
    val playItem: (MediaItem, String) -> Unit = play@{ item, libKey ->
        val play = onPlay
        if (play == null) {
            onOpen(item)
            return@play
        }
        if (!watchlistNeedsEpisode(item)) {
            play(PlayRequest(libKey))
            return@play
        }
        if (playJob?.isActive == true) return@play
        playJob = scope.launch {
            val clientId = app.sessionStore.getOrCreateClientId()
            val request = catalogResult { app.plexServerApi.fetchShowEpisodes(server, clientId, libKey) }
                .getOrNull()
                ?.let(::watchlistShowPlayRequest)
            if (request != null) play(request) else onOpen(item)
        }
    }

    val handleRemove: (MediaItem) -> Unit = { item ->
        val removedKey = watchlistCardKey(item)
        pendingFocusKey = nextFocusKeyAfterRemoval(orderedKeys, removedKey)
        optionsItem = null
        vm.removeItem(item)
        toastController.show(
            text = Vocabulary.TOAST_WATCHLIST_REMOVED,
            actionLabel = Vocabulary.UNDO,
            onAction = {
                pendingFocusKey = removedKey
                vm.undoRemoval()
            },
            takeFocus = true,
        )
    }

    val saveSuggestion: (MediaItem) -> Unit = { item ->
        vm.saveSuggestion(
            item = item,
            onSaved = {
                toastController.show(
                    text = WatchlistCopy.savedToast(item.primaryTitle, suggestionMaybeOnServer(item)),
                    actionLabel = Vocabulary.UNDO,
                    onAction = {
                        pendingFocusKey = watchlistCardKey(item)
                        vm.undoSuggestion(item)
                    },
                    takeFocus = true,
                )
            },
            onError = { toastController.show(text = WatchlistCopy.SAVE_FAILED, assertive = true) },
        )
    }
    val titleActionRunner = rememberTitleActionRunner(app.catalogRepository, toastController)

    val openOptions: (MediaItem, Boolean) -> Unit = { item, longPress ->
        optionsOpenedByLongPress = longPress
        optionsItem = item
    }

    fun cardModifier(key: String): Modifier {
        val requester = cardFocusRequesters.getOrPut(key)
        return Modifier
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) lastFocusedCardKey = key }
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            state.isLoading -> {
                SkeletonGroup(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 12.dp),
                ) {
                    SkeletonPosterGrid(columns = PlexDensity.PosterGridColumns, rows = 2)
                }
            }

            state.errorMessage != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(horizontal = PlexDimensions.SafeHorizontal),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Text(
                        text = state.errorMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyLarge,
                        color = PlexColors.TextMutedAA,
                    )
                    KitButton(
                        label = Vocabulary.RETRY,
                        variant = KitButtonVariant.Primary,
                        onClick = { vm.load() },
                        modifier = Modifier.focusRequester(retryFocus),
                    )
                }
            }

            showEmpty -> {
                WatchlistEmptyState(
                    server = server,
                    suggestionsState = state.suggestionsState,
                    isSaved = { item ->
                        val key = watchlistCardKey(item)
                        key in state.savedSuggestionKeys || key in state.watchlistKeys
                    },
                    browseFocus = browseFocus,
                    cardModifier = ::cardModifier,
                    onBrowse = onBrowse,
                    onOpen = onOpen,
                    onOptions = openOptions,
                    onRetrySuggestions = vm::retryTrendingSuggestions,
                    onSaveSuggestion = saveSuggestion,
                )
            }

            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().trackDpadHold(),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    item(key = "watchlist_toolbar", contentType = "toolbar") {
                        WatchlistToolbar(
                            total = shelves.total,
                            sortLabel = watchlistSortChipLabel(state.sort, state.hasTimestamps),
                            onSort = { sortSheetOpen = true },
                            sortFocus = sortChipFocus,
                        )
                    }
                    shelfList.forEach { (shelf, items) ->
                        item(key = "shelf_${shelf.id}", contentType = "shelf_${shelf.id}") {
                            val rowState = rememberLazyListState()
                            DisposableEffect(shelf, rowState) {
                                rowStates[shelf] = rowState
                                onDispose {
                                    if (rowStates[shelf] === rowState) rowStates.remove(shelf)
                                }
                            }
                            when (shelf) {
                                Shelf.Ready -> WatchlistShelf(
                                    title = WatchlistCopy.SHELF_READY,
                                    note = WatchlistCopy.arrivedCount(items.size),
                                    items = items,
                                    rowState = rowState,
                                    spacing = PlexDimensions.GapLandscape,
                                ) { item ->
                                    val key = watchlistCardKey(item)
                                    ReadyCard(
                                        item = item,
                                        server = server,
                                        why = arrivedLine(item, nowEpochSec),
                                        onClick = {
                                            val libKey = item.libraryRatingKey
                                            if (libKey != null) playItem(item, libKey) else onOpen(item)
                                        },
                                        onOptions = { openOptions(item, true) },
                                        modifier = cardModifier(key),
                                    )
                                }
                                Shelf.OnItsWay -> OnItsWayShelf(
                                    app = app,
                                    server = server,
                                    items = items,
                                    rowState = rowState,
                                    hasUnknown = state.unknown.isNotEmpty(),
                                    retryingAvailability = state.retryingAvailability,
                                    onRetryAvailability = vm::retryAvailability,
                                    onOpen = onOpen,
                                    onOptions = { openOptions(it, true) },
                                    cardModifier = ::cardModifier,
                                )
                                Shelf.OnServer -> WatchlistShelf(
                                    title = WatchlistCopy.SHELF_ON_SERVER,
                                    note = items.size.toString(),
                                    items = items,
                                    rowState = rowState,
                                ) { item ->
                                    ShelfPoster(
                                        item = item,
                                        server = server,
                                        onClick = { onOpen(item) },
                                        onOptions = { openOptions(item, true) },
                                        modifier = cardModifier(watchlistCardKey(item)),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val activeOptionsItem = optionsItem
        val closeSortSheet = {
            sortSheetOpen = false
            pendingFocusKey = SORT_FOCUS_KEY
        }
        val sheetMembership = activeOptionsItem?.let { rememberTitleMembership(app.catalogRepository, it) }
        val sheetOptions = remember(activeOptionsItem, sheetMembership, onPlay, showEmpty, state.savedSuggestionKeys) {
            if (activeOptionsItem == null) {
                emptyList()
            } else {
                val item = activeOptionsItem
                val saved = showEmpty && watchlistCardKey(item) in state.savedSuggestionKeys
                val membership = when {
                    saved -> Membership.Member
                    showEmpty -> sheetMembership ?: Membership.Unknown
                    else -> Membership.Member
                }
                // Shows resolve their next episode first, so Watchlist keeps its own Play row.
                val libraryKey = item.libraryRatingKey
                val play = if (libraryKey == null) emptyList() else listOf(
                    OptionItem(id = "play", label = Vocabulary.PLAY, icon = KitIcons.Play, onClick = {
                        optionsItem = null
                        playItem(item, libraryKey)
                    }),
                )
                // The empty state's suggestions save here; removing one stays on its Undo toast.
                val actions = titleActions(item, membership, canPlay = false)
                    .filterNot { showEmpty && it == TitleAction.RemoveFromWatchlist }
                play + titleActionOptions(actions, onAction = { action ->
                    val key = watchlistCardKey(item)
                    when (action) {
                        TitleAction.Open -> {
                            optionsItem = null
                            onOpen(item)
                        }
                        TitleAction.RemoveFromWatchlist -> handleRemove(item)
                        TitleAction.AddToWatchlist -> {
                            optionsItem = null
                            pendingFocusKey = key
                            saveSuggestion(item)
                        }
                        else -> {
                            optionsItem = null
                            pendingFocusKey = key
                            (titleActionEffect(action, item) as? TitleActionEffect.Mutate)
                                ?.let { titleActionRunner.mutate(it.mutation, action) }
                        }
                    }
                })
            }
        }

        val sortOptions = remember(state.sort, state.hasTimestamps) {
            WatchlistSort.entries.map { sort ->
                OptionItem(
                    id = sort.id,
                    label = watchlistSortOptionLabel(sort, state.hasTimestamps),
                    applied = state.sort == sort,
                    onClick = {
                        closeSortSheet()
                        vm.setSort(sort)
                    },
                )
            }
        }

        OptionsSheet(
            open = activeOptionsItem != null,
            title = activeOptionsItem?.primaryTitle.orEmpty(),
            subtitle = activeOptionsItem?.year?.toString(),
            options = sheetOptions,
            openedByLongPress = optionsOpenedByLongPress,
            onDismiss = {
                pendingFocusKey = activeOptionsItem?.let(::watchlistCardKey)
                optionsItem = null
            },
        )

        OptionsSheet(
            open = sortSheetOpen,
            title = WatchlistCopy.SORT_TITLE,
            options = sortOptions,
            onDismiss = closeSortSheet,
        )

        // Back or timeout on a focused toast returns to the nearest card (Undo restores its own card).
        ToastHost(
            controller = toastController,
            modifier = Modifier.align(Alignment.TopCenter),
            onFocusReleased = { afterAction ->
                if (!afterAction || pendingFocusKey == null) {
                    pendingFocusKey = if (showEmpty) lastFocusedCardKey ?: "" else toastReturnFocusKey(lastFocusedCardKey, orderedKeys)
                }
            },
        )
    }
}

/**
 * Scoped shelf that owns the 5 s relay downloads poll strictly while On its way is non-empty,
 * precomputing all card statuses off-main so polls never recompose WatchlistScreen or sibling shelves.
 */
@Composable
private fun OnItsWayShelf(
    app: PlexUiApp,
    server: SelectedServer,
    items: List<MediaItem>,
    rowState: LazyListState,
    hasUnknown: Boolean,
    retryingAvailability: Boolean,
    onRetryAvailability: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onOptions: (MediaItem) -> Unit,
    cardModifier: (String) -> Modifier,
) {
    val downloads by rememberDownloads(app, SCREEN_DOWNLOADS_REFRESH_MS)
    val downloadItems = (downloads as? DownloadsResult.Loaded)?.snapshot?.items.orEmpty()
    val statuses by produceState<Map<String, WatchlistStatus>>(
        initialValue = emptyMap(),
        items,
        downloadItems,
    ) {
        value = withContext(Dispatchers.Default) {
            buildWatchlistStatuses(items, downloadItems, System.currentTimeMillis())
        }
    }
    WatchlistShelf(
        title = WatchlistCopy.SHELF_ON_ITS_WAY,
        note = WatchlistCopy.onItsWayCount(items.size),
        items = items,
        rowState = rowState,
        action = if (hasUnknown) {
            {
                KitButton(
                    label = if (retryingAvailability) Vocabulary.CHECKING_YOUR_SERVER else Vocabulary.RETRY,
                    enabled = !retryingAvailability,
                    onClick = onRetryAvailability,
                )
            }
        } else {
            null
        },
    ) { item ->
        val key = watchlistCardKey(item)
        val status = statuses[key]
            ?: if (item.availability == MediaAvailability.Unknown) DefaultCheckingStatus else DefaultWaitingStatus
        OnItsWayCard(
            item = item,
            server = server,
            status = status,
            onClick = { onOpen(item) },
            onOptions = { onOptions(item) },
            modifier = cardModifier(key),
        )
    }
}

@Composable
private fun WatchlistToolbar(total: Int, sortLabel: String, onSort: () -> Unit, sortFocus: FocusRequester) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = PlexDimensions.SafeHorizontal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = WatchlistCopy.TITLE,
            style = MaterialTheme.typography.headlineMedium,
            color = PlexColors.TextPrimary,
        )
        Spacer(Modifier.width(12.dp))
        Text(WatchlistCopy.saved(total), fontSize = 17.sp, color = PlexColors.TextMutedAA)
        Spacer(Modifier.weight(1f))
        Chip(
            label = sortLabel,
            selected = false,
            trailingIcon = KitIcons.ChevronDown,
            onClick = onSort,
            modifier = Modifier.focusRequester(sortFocus),
        )
    }
}

/** A shelf: title, a quiet note, an optional action, then one row of cards (keyed, lazy). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WatchlistShelf(
    title: String,
    note: String?,
    items: List<MediaItem>,
    rowState: LazyListState,
    spacing: Dp = PlexDimensions.GapPoster,
    action: (@Composable () -> Unit)? = null,
    card: @Composable (MediaItem) -> Unit,
) {
    val lowSpec = isLowSpecTv()
    val pivot = remember(lowSpec) { RowPivotBringIntoViewSpec(lowSpecDeadZone = lowSpec) }
    Column {
        Row(
            modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = PlexColors.TextPrimary)
            if (!note.isNullOrBlank()) Text(note, fontSize = 16.sp, color = PlexColors.TextMutedAA)
            action?.invoke()
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides pivot) {
            LazyRow(
                state = rowState,
                modifier = Modifier.trackDpadHold(),
                contentPadding = PaddingValues(horizontal = PlexDimensions.SafeHorizontal, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                itemsIndexed(items, key = { _, item -> watchlistCardKey(item) }, contentType = { _, _ -> title }) { _, item ->
                    card(item)
                }
            }
        }
    }
}

/** Ready to watch: wide art card, title and why it is here; Play shows inside the focused card without recomposing it. */
@Composable
private fun ReadyCard(
    item: MediaItem,
    server: SelectedServer,
    why: String?,
    onClick: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier,
) {
    val focusedState = remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val imageUrl = cardImageUrl(server, item.artPath ?: item.posterPath, ReadyCardWidth, ReadyCardHeight)
    val accessible = remember(item.primaryTitle, why) {
        listOfNotNull(item.primaryTitle, why, Vocabulary.PLAY).joinToString(", ")
    }
    KitCardFrame(
        title = item.primaryTitle,
        subtitle = why,
        imageUrl = imageUrl,
        accessibleLabel = accessible,
        onClick = onClick,
        onFocus = null,
        onOptions = onOptions,
        imageWidthPx = with(density) { ReadyCardWidth.roundToPx() },
        imageHeightPx = with(density) { ReadyCardHeight.roundToPx() },
        modifier = modifier
            .size(ReadyCardWidth, ReadyCardHeight)
            .onFocusChanged { focusedState.value = it.isFocused },
    ) {
        ReadyCardOverlay(item.primaryTitle, why, focusedState)
    }
}

@Composable
private fun BoxScope.ReadyCardOverlay(title: String, why: String?, focused: State<Boolean>) {
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .fillMaxHeight(0.75f)
            .background(ReadyShade),
    )
    Column(
        Modifier
            .align(Alignment.BottomStart)
            .padding(start = 12.dp, bottom = 10.dp)
            .layout { measurable, constraints ->
                val endPad = if (focused.value) 92.dp.roundToPx() else 12.dp.roundToPx()
                val maxW = (constraints.maxWidth - endPad).coerceAtLeast(0)
                val minW = constraints.minWidth.coerceAtMost(maxW)
                val placeable = measurable.measure(constraints.copy(minWidth = minW, maxWidth = maxW))
                layout(placeable.width, placeable.height) {
                    placeable.place(0, 0)
                }
            },
    ) {
        Text(
            text = title,
            fontSize = 20.sp,
            lineHeight = 24.sp,
            fontWeight = FontWeight.SemiBold,
            color = PlexColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (why != null) {
            Text(why, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.StatusReady, maxLines = 1)
        }
    }
    ReadyCardPlayPill(focused, Modifier.align(Alignment.BottomEnd))
}

@Composable
private fun ReadyCardPlayPill(focused: State<Boolean>, modifier: Modifier) {
    Row(
        modifier = modifier
            .padding(10.dp)
            .graphicsLayer { alpha = if (focused.value) 1f else 0f }
            .height(32.dp)
            .clip(KitGlass.Shape)
            .background(PlexColors.Accent)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(KitIcons.Play, contentDescription = null, tint = PlexColors.AccentInk, modifier = Modifier.size(16.dp))
        Text(Vocabulary.PLAY, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.AccentInk)
    }
}

/** On its way: the poster, then its live state in words (status in its tone, a quiet detail). */
@Composable
private fun OnItsWayCard(
    item: MediaItem,
    server: SelectedServer,
    status: WatchlistStatus,
    onClick: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier,
) {
    Column(Modifier.width(ShelfPosterWidth)) {
        PosterCard(
            title = item.primaryTitle,
            subtitle = listOfNotNull(status.label, status.detail).joinToString(", "),
            imageUrl = cardImageUrl(server, item.posterPath, ShelfPosterWidth, ShelfPosterHeight),
            onClick = onClick,
            onOptions = onOptions,
            width = ShelfPosterWidth,
            showCaption = false,
            modifier = modifier,
        )
        status.progress?.let { ProgressBar(it, status.tone, focused = false, modifier = Modifier.padding(top = 6.dp)) }
        Spacer(Modifier.height(7.dp))
        Text(
            text = status.label,
            fontSize = 15.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Medium,
            color = status.tone.color(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = status.detail.orEmpty(),
            fontSize = 15.sp,
            lineHeight = 19.sp,
            color = PlexColors.TextMutedAA,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ShelfPoster(
    item: MediaItem,
    server: SelectedServer,
    onClick: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier,
) {
    PosterCard(
        title = item.primaryTitle,
        subtitle = item.year?.toString(),
        imageUrl = cardImageUrl(server, item.posterPath, ShelfPosterWidth, ShelfPosterHeight),
        onClick = onClick,
        onOptions = onOptions,
        watched = item.watchState == WatchState.Watched,
        progressFraction = item.progressFraction,
        width = ShelfPosterWidth,
        showCaption = false,
        modifier = modifier,
    )
}

@Composable
private fun WatchlistEmptyState(
    server: SelectedServer,
    suggestionsState: SuggestionsLoadState,
    isSaved: (MediaItem) -> Boolean,
    browseFocus: FocusRequester,
    cardModifier: (String) -> Modifier,
    onBrowse: () -> Unit,
    onOpen: (MediaItem) -> Unit,
    onOptions: (MediaItem, Boolean) -> Unit,
    onRetrySuggestions: () -> Unit,
    onSaveSuggestion: (MediaItem) -> Unit,
) {
    val firstSuggestionFocus = remember { FocusRequester() }
    val retrySuggestionsFocus = remember { FocusRequester() }
    val suggestions = (suggestionsState as? SuggestionsLoadState.Loaded)?.items.orEmpty()
    val suggestionsFailed = suggestionsState is SuggestionsLoadState.Failed
    val allMissing = suggestions.isNotEmpty() && suggestions.none(::suggestionMaybeOnServer)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = PlexDimensions.SafeHorizontal,
                end = PlexDimensions.SafeHorizontal,
                top = 12.dp,
                bottom = PlexDimensions.SafeTop,
            ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.widthIn(max = 620.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = WatchlistCopy.EMPTY_TITLE,
                fontSize = 36.sp,
                lineHeight = 42.sp,
                fontWeight = FontWeight.SemiBold,
                color = PlexColors.TextPrimary,
            )
            Text(
                text = WatchlistCopy.EMPTY_LINE,
                fontSize = 19.sp,
                lineHeight = 26.sp,
                color = PlexColors.TextSoft,
            )
        }
        KitButton(
            label = WatchlistCopy.BROWSE,
            icon = KitIcons.Browse,
            onClick = onBrowse,
            modifier = Modifier
                .focusRequester(browseFocus)
                .focusProperties {
                    when {
                        suggestions.isNotEmpty() -> down = firstSuggestionFocus
                        suggestionsFailed -> down = retrySuggestionsFocus
                    }
                },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(WatchlistCopy.TRENDING, style = MaterialTheme.typography.titleLarge, color = PlexColors.TextPrimary)
            if (suggestions.isNotEmpty()) {
                Icon(KitIcons.Cloud, contentDescription = null, tint = PlexColors.TextMutedAA, modifier = Modifier.size(18.dp))
                Text(
                    text = if (allMissing) {
                        "${Vocabulary.GROUP_NOT_ON_YOUR_SERVER} · ${WatchlistCopy.TRENDING_NOTE}"
                    } else {
                        WatchlistCopy.TRENDING_NOTE_MIXED
                    },
                    fontSize = 16.sp,
                    color = PlexColors.TextMutedAA,
                )
            }
        }

        when (suggestionsState) {
            SuggestionsLoadState.Loading -> SkeletonGroup {
                Row(horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapPoster)) {
                    repeat(PlexDensity.PosterGridColumns) {
                        SkeletonBlock(width = ShelfPosterWidth, height = ShelfPosterHeight, radius = PlexDimensions.RadiusCard)
                    }
                }
            }

            SuggestionsLoadState.Failed -> Row(
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(WatchlistCopy.SUGGESTIONS_FAILED, style = MaterialTheme.typography.bodyLarge, color = PlexColors.TextMutedAA)
                KitButton(
                    label = Vocabulary.RETRY,
                    onClick = onRetrySuggestions,
                    modifier = Modifier
                        .focusRequester(retrySuggestionsFocus)
                        .focusProperties { up = browseFocus },
                )
            }

            is SuggestionsLoadState.Loaded -> Row(
                modifier = Modifier.padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapPoster),
            ) {
                // No button under a card: Right always moves to the next poster (known bug [97]).
                suggestions.forEachIndexed { index, item ->
                    val saved = isSaved(item)
                    SuggestionCard(
                        item = item,
                        server = server,
                        saved = saved,
                        onClick = { if (saved) onOpen(item) else onSaveSuggestion(item) },
                        onOptions = { onOptions(item, true) },
                        modifier = cardModifier(watchlistCardKey(item))
                            .then(if (index == 0) Modifier.focusRequester(firstSuggestionFocus) else Modifier)
                            .focusProperties { up = browseFocus },
                    )
                }
            }
        }
    }
}

/** A Trending poster: OK saves it (a "Saved" badge, the one kit badge style), OK again opens Details. */
@Composable
private fun SuggestionCard(
    item: MediaItem,
    server: SelectedServer,
    saved: Boolean,
    onClick: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier,
) {
    PosterCard(
        title = item.primaryTitle,
        imageUrl = cardImageUrl(server, item.posterPath, ShelfPosterWidth, ShelfPosterHeight),
        onClick = onClick,
        onOptions = onOptions,
        notOnServer = item.availability is MediaAvailability.NotInLibrary,
        badgeLabel = if (saved) WatchlistCopy.SAVED else null,
        width = ShelfPosterWidth,
        titleMaxLines = 1,
        modifier = modifier,
    )
}
