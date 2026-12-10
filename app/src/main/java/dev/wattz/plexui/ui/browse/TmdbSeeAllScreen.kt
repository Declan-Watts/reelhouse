package dev.wattz.plexui.ui.browse

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.tmdb.TmdbCard
import dev.wattz.plexui.data.tmdb.TmdbGenreMap
import dev.wattz.plexui.data.tmdb.TmdbKind
import dev.wattz.plexui.data.tmdb.TmdbLibrary
import dev.wattz.plexui.data.tmdb.TmdbSort
import dev.wattz.plexui.data.tmdb.appendTmdbTitles
import dev.wattz.plexui.data.tmdb.key
import dev.wattz.plexui.data.tmdb.resolveTmdbCard
import dev.wattz.plexui.data.tmdb.tmdbNextPage
import dev.wattz.plexui.ui.components.KeepInViewSpec
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.kit.BackButton
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.SegmentOption
import dev.wattz.plexui.ui.kit.SegmentedControl
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.kit.SkeletonPosterGrid
import dev.wattz.plexui.ui.kit.TitleActionTarget
import dev.wattz.plexui.ui.kit.TitleActionsSheet
import dev.wattz.plexui.ui.kit.ToastHost
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.rememberTitleActionRunner
import dev.wattz.plexui.ui.kit.rememberToastController
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDensity
import dev.wattz.plexui.ui.theme.PlexDimensions
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val ROUTE_TMDB_SEE_ALL = "tmdb/{kind}/{slug}?genre={genre}&sort={sort}"
private const val SEE_ALL_COLUMNS = PlexDensity.PosterGridColumns
private const val LOAD_AHEAD = SEE_ALL_COLUMNS * 2

private val SeeAllCancelRightModifier = Modifier.focusProperties { right = FocusRequester.Cancel }
private val SeeAllGridPadding = PaddingValues(
    start = PlexDimensions.SafeHorizontal,
    end = PlexDimensions.SafeHorizontal,
    top = 8.dp,
    bottom = PlexDimensions.SafeTop,
)
private val SeeAllCardKey: (Int, TmdbCard) -> Any = { _, card -> card.key }
private val SeeAllCardContentType: (Int, TmdbCard) -> Any = { _, _ -> "tmdb-card" }

/** A genre page TMDB row opened as a full grid. */
@Immutable
data class TmdbSeeAllTarget(val kind: TmdbKind, val slug: String, val genre: String, val sort: TmdbSort)

internal fun tmdbSeeAllRoute(target: TmdbSeeAllTarget): String =
    "tmdb/${target.kind.path}/${Uri.encode(target.slug)}?genre=${Uri.encode(target.genre)}&sort=${target.sort.key}"

/** Opens See all from a genre page inside the main shell; null outside it. */
val LocalOpenTmdbSeeAll = staticCompositionLocalOf<((TmdbSeeAllTarget) -> Unit)?> { null }

@Immutable
internal data class TmdbSeeAllState(
    val sort: TmdbSort,
    val cards: List<TmdbCard> = emptyList(),
    val page: Int = 0,
    val totalPages: Int = 0,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val loadingMore: Boolean = false,
    val loadMoreFailed: Boolean = false,
) {
    val nextPage: Int? get() = if (page == 0) null else tmdbNextPage(page, totalPages)
}

internal class TmdbSeeAllViewModel(
    private val app: PlexUiApp,
    private val kind: TmdbKind,
    slug: String,
    sort: TmdbSort,
) : ViewModel() {
    private val filter = TmdbGenreMap.filter(slug, kind)
    private val _state = MutableStateFlow(TmdbSeeAllState(sort))
    val state: StateFlow<TmdbSeeAllState> = _state.asStateFlow()
    private val library: Deferred<TmdbLibrary> = viewModelScope.async {
        catalogResult { app.catalogRepository.tmdbLibrary() }.getOrDefault(TmdbLibrary())
    }
    private var job: Job? = null
    private var resolveJob: Job? = null

    /** Last focused card; read only when the grid comes back, so focus moves never recompose. */
    var focusedKey: String? = null

    /** A sort switch keeps focus on the switch instead of jumping into the new grid. */
    var keepFocusOnSort = false

    init {
        load(sort)
    }

    fun selectSort(sort: TmdbSort) {
        if (sort == _state.value.sort && !_state.value.failed) return
        focusedKey = null
        keepFocusOnSort = true
        load(sort)
    }

    fun retry() = load(_state.value.sort)

    private fun load(sort: TmdbSort) {
        job?.cancel()
        _state.value = TmdbSeeAllState(sort)
        job = viewModelScope.launch { fetch(sort, page = 1) }
    }

    fun loadMore() {
        val current = _state.value
        val next = current.nextPage ?: return
        if (current.loadingMore || current.loading) return
        _state.update { it.copy(loadingMore = true, loadMoreFailed = false) }
        job = viewModelScope.launch { fetch(current.sort, next) }
    }

    private suspend fun fetch(sort: TmdbSort, page: Int) {
        val result = catalogResult {
            val f = checkNotNull(filter) { "No TMDB filter" }
            app.tmdbApi.discover(kind, f, sort, page)
        }
        val known = library.await()
        val fetched = result.getOrNull()
        if (fetched == null) {
            _state.update { s ->
                if (s.sort != sort) return@update s
                if (page == 1) s.copy(loading = false, failed = true)
                else s.copy(loadingMore = false, loadMoreFailed = true)
            }
            return
        }
        val existing = _state.value.takeIf { it.sort == sort }?.cards.orEmpty()
        val mergedCards = withContext(Dispatchers.Default) {
            val titles = appendTmdbTitles(existing.map { it.title }, fetched.titles)
            val byKey = existing.associateBy { it.key }
            titles.map { byKey[it.key] ?: TmdbCard(it, known.availability(it)) }
        }
        _state.update { s ->
            if (s.sort != sort) return@update s
            s.copy(
                cards = mergedCards,
                page = page,
                totalPages = fetched.totalPages,
                loading = false,
                loadingMore = false,
            )
        }
    }

    fun open(card: TmdbCard, onOpen: (MediaItem) -> Unit, onMissing: () -> Unit) {
        if (resolveJob?.isActive == true) return
        resolveJob = viewModelScope.launch {
            resolveTmdbCard(app.catalogRepository, card)?.let(onOpen) ?: onMissing()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TmdbSeeAllScreen(
    app: PlexUiApp,
    target: TmdbSeeAllTarget,
    onBack: () -> Unit,
    onOpen: (MediaItem) -> Unit,
) {
    val vm: TmdbSeeAllViewModel = viewModel { TmdbSeeAllViewModel(app, target.kind, target.slug, target.sort) }
    val state by vm.state.collectAsStateWithLifecycle()
    val toast = rememberToastController()
    val grid = rememberLazyGridState()
    val focusedLine = remember { mutableStateOf<BrowseDetailLine?>(null) }
    val itemRequesters = remember { HashMap<String, FocusRequester>() }
    val sortOptions = remember { TmdbSort.entries.map { SegmentOption(it.key, Vocabulary.tmdbSortLabel(it)) } }
    val onSelectSort = remember(vm) { { key: String -> vm.selectSort(TmdbSort.fromKey(key)) } }
    val onCardMissing = remember(toast) { { toast.show(Vocabulary.TMDB_NOT_FOUND); Unit } }
    // Hold OK finds the title on Plex, then opens the shared title sheet (R5-HOLD).
    val sheetItem = remember { mutableStateOf<MediaItem?>(null) }
    val showSheet = remember(sheetItem) { { item: MediaItem -> sheetItem.value = item } }
    val titleActions = rememberTitleActionRunner(app.catalogRepository, toast)

    val density = LocalDensity.current
    val windowWidthPx = LocalWindowInfo.current.containerSize.width
    val cellWidth = remember(windowWidthPx, density) {
        val maxWidth = if (windowWidthPx > 0) with(density) { windowWidthPx.toDp() } else 960.dp
        browsePosterCellWidth(maxWidth, showRail = false)
    }

    // Focus target when the grid (re)appears: the remembered card, else the first one.
    val restoreKey = remember(state.sort, state.loading) {
        vm.focusedKey?.takeIf { key -> state.cards.any { it.key == key } } ?: state.cards.firstOrNull()?.key
    }

    LaunchedEffect(grid, state.sort) {
        // Emits the item count while the end is near, so each new page can ask for the next one.
        snapshotFlow {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: return@snapshotFlow null
            info.totalItemsCount.takeIf { last >= it - LOAD_AHEAD }
        }.distinctUntilChanged().collect { if (it != null) vm.loadMore() }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(PlexColors.Background)
            .trackDpadHold(),
    ) {
        Column(Modifier.fillMaxSize().padding(top = PlexDimensions.SafeTop)) {
            Row(
                modifier = Modifier.padding(start = PlexDimensions.SafeHorizontal, end = PlexDimensions.SafeHorizontal, top = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                BackButton(onClick = onBack)
                Text(
                    "${target.genre} ${if (target.kind == TmdbKind.Movie) "movies" else "shows"}",
                    style = MaterialTheme.typography.headlineMedium,
                    color = PlexColors.TextPrimary,
                )
                Text(BrowseCopy.FROM_TMDB, style = MaterialTheme.typography.bodyLarge, color = PlexColors.TextMutedAA)
            }
            // B2: the detail line holds the sort; Right at the last column stays put (no rail here).
            BrowseDetailStrip(focused = focusedLine) {
                SegmentedControl(
                    options = sortOptions,
                    selectedId = state.sort.key,
                    onSelect = onSelectSort,
                )
            }
            when {
                state.failed -> BrowseEmptyOrError(
                    heading = "Could not load ${target.genre}",
                    body = "TMDB did not answer.",
                    actionLabel = Vocabulary.RETRY,
                    onAction = vm::retry,
                    isError = true,
                    autoFocusAction = true,
                )

                state.loading -> SkeletonGroup {
                    SkeletonPosterGrid(
                        columns = SEE_ALL_COLUMNS,
                        rows = 2,
                        modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 12.dp),
                    )
                }

                state.cards.isEmpty() -> BrowseEmptyOrError(
                    heading = "No titles",
                    body = "TMDB has nothing for ${target.genre} with this sort.",
                )

                else -> Box(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalBringIntoViewSpec provides KeepInViewSpec) {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(SEE_ALL_COLUMNS),
                            state = grid,
                            contentPadding = SeeAllGridPadding,
                            horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapPoster),
                            verticalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            itemsIndexed(
                                state.cards,
                                key = SeeAllCardKey,
                                contentType = SeeAllCardContentType,
                            ) { index, card ->
                                val edge = isRightEdge(index, state.cards.size, SEE_ALL_COLUMNS)
                                val itemRequester = remember(card.key) {
                                    itemRequesters.getOrPut(card.key) { FocusRequester() }
                                }
                                DisposableEffect(card.key) {
                                    itemRequesters[card.key] = itemRequester
                                    onDispose {
                                        if (itemRequesters[card.key] === itemRequester) {
                                            itemRequesters.remove(card.key)
                                        }
                                    }
                                }
                                val onClickCard = remember(card, vm, onOpen, onCardMissing) {
                                    {
                                        vm.focusedKey = card.key
                                        vm.open(card, onOpen, onCardMissing)
                                    }
                                }
                                val onFocusCard = remember(card, vm, focusedLine) {
                                    {
                                        vm.focusedKey = card.key
                                        focusedLine.value = browseDetailLine(card)
                                    }
                                }
                                val cardModifier = remember(itemRequester, edge) {
                                    Modifier
                                        .focusRequester(itemRequester)
                                        .then(if (edge) SeeAllCancelRightModifier else Modifier)
                                }

                                val onHoldCard = remember(card, vm, showSheet, onCardMissing) {
                                    {
                                        vm.focusedKey = card.key
                                        vm.open(card, showSheet, onCardMissing)
                                    }
                                }
                                TmdbPosterCard(
                                    card = card,
                                    onClick = onClickCard,
                                    onFocus = onFocusCard,
                                    onOptions = onHoldCard,
                                    width = cellWidth,
                                    modifier = cardModifier,
                                )
                            }
                            if (state.loadMoreFailed) {
                                item(
                                    key = "load-more-retry",
                                    span = { GridItemSpan(maxLineSpan) },
                                    contentType = "load-more-retry",
                                ) {
                                    KitButton(label = Vocabulary.RETRY, onClick = vm::loadMore)
                                }
                            }
                        }
                    }
                    LaunchedEffect(restoreKey) {
                        val key = restoreKey ?: return@LaunchedEffect
                        val index = state.cards.indexOfFirst { it.key == key }
                        if (index < 0) return@LaunchedEffect
                        if (vm.keepFocusOnSort) {
                            vm.keepFocusOnSort = false
                            grid.scrollToItem(0)
                            return@LaunchedEffect
                        }
                        if (grid.layoutInfo.visibleItemsInfo.none { it.index == index }) {
                            grid.scrollToItem(index)
                            withFrameNanos { }
                        }
                        val requester = itemRequesters[key] ?: run {
                            withFrameNanos { }
                            itemRequesters[key]
                        }
                        requester?.requestFocusReliably()
                    }
                }
            }
        }
        TitleActionsSheet(
            target = sheetItem.value?.let { TitleActionTarget(it) },
            onClose = { sheetItem.value = null },
            catalog = app.catalogRepository,
            onOpen = onOpen,
            onPlay = null,
            runner = titleActions,
            restoreFocus = { vm.focusedKey?.let { itemRequesters[it] }?.let { runCatching { it.requestFocus() } } },
        )
        ToastHost(
            controller = toast,
            onFocusReleased = { vm.focusedKey?.let { itemRequesters[it] }?.let { runCatching { it.requestFocus() } } },
        )
    }
}
