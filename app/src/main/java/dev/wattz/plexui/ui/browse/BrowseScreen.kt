package dev.wattz.plexui.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.FirstCharacter
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.LibrarySort
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.ui.LocalShellState
import dev.wattz.plexui.ui.LocalTopTabsHaveFocus
import dev.wattz.plexui.ui.components.GenreTileArt
import dev.wattz.plexui.ui.components.KeepInViewSpec
import dev.wattz.plexui.ui.kit.Chip
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.OptionsSheet
import dev.wattz.plexui.ui.kit.TitleActionTarget
import dev.wattz.plexui.ui.kit.TitleActionsSheet
import dev.wattz.plexui.ui.kit.PlexSpinner
import dev.wattz.plexui.ui.kit.SkeletonGenreGrid
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.kit.SkeletonPosterGrid
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatCount
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDensity
import dev.wattz.plexui.ui.theme.PlexDimensions
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

private const val GENRE_COLUMNS = PlexDensity.GenreGridColumns
/** The genre grid lays out on 12 spans: 3 large tiles (4 spans) then rows of 4 (3 spans). */
private const val GENRE_SPANS = 12
private const val LARGE_GENRE_TILES = 3
private const val POSTER_COLUMNS = PlexDensity.PosterGridColumns
private const val LOAD_MORE_THRESHOLD = 12

private val CancelRightFocusModifier = Modifier.focusProperties { right = FocusRequester.Cancel }

private val StandardGridContentPadding = PaddingValues(
    start = PlexDimensions.SafeHorizontal,
    end = PlexDimensions.SafeHorizontal,
    top = 8.dp,
    bottom = PlexDimensions.SafeTop,
)
private val PosterGridWithRailContentPadding = PaddingValues(
    start = PlexDimensions.SafeHorizontal,
    end = 12.dp,
    top = 8.dp,
    bottom = PlexDimensions.SafeTop,
)

private val GenreItemKey: (Int, GenreGroup) -> Any = { _, g -> g.slug }
private val CollectionItemKey: (Int, MediaItem) -> Any = { _, item -> item.ratingKey }
private val CollectionItemContentType: (Int, MediaItem) -> Any = { _, _ -> "collection" }
private val PosterItemKey: (Int, MediaItem) -> Any = { _, item -> item.ratingKey }
private val PosterItemContentType: (Int, MediaItem) -> Any = { _, _ -> "poster" }

/**
 * Computes density-aware quantized 2:3 poster transcode pixel dimensions (multiples of 60 px,
 * clamped to 180×270 .. 360×540) so Coil and PMS share stable cache keys without over-fetching.
 */
internal fun quantizedPosterTranscodeSize(widthPx: Int): Pair<Int, Int> {
    val bucketW = (((widthPx.coerceAtLeast(1) + 59) / 60) * 60).coerceIn(180, 360)
    return bucketW to (bucketW * 3 / 2)
}

internal fun browsePosterCellWidth(windowWidthDp: Dp, showRail: Boolean): Dp {
    val availableWidth = if (showRail) {
        windowWidthDp - PlexDimensions.SafeHorizontal - BrowseRailWidth
    } else {
        windowWidthDp
    }
    val endPadding = if (showRail) 12.dp else PlexDimensions.SafeHorizontal
    val gap = PlexDimensions.GapPoster
    return ((availableWidth - PlexDimensions.SafeHorizontal - endPadding - gap * (POSTER_COLUMNS - 1)) / POSTER_COLUMNS)
        .coerceIn(96.dp, 144.dp)
}

/** Browse tab content, shown under the top tabs. [onOpen] navigates to the item. */
@Composable
fun BrowseScreen(
    app: PlexUiApp,
    server: SelectedServer,
    onOpen: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scopeKey = remember(server.id, server.accessToken) {
        "browse_${server.id}_${server.accessToken.hashCode()}"
    }
    val vm: BrowseViewModel = viewModel(
        key = scopeKey,
        factory = BrowseViewModel.factory(app, server),
    )
    val state by vm.uiState.collectAsStateWithLifecycle()
    val navigation = LocalBrowseNavigation.current
    val shellState = LocalShellState.current
    val topTabsHaveFocus = LocalTopTabsHaveFocus.current

    var sortMenuOpen by remember { mutableStateOf(false) }
    var libraryPickerOpen by remember { mutableStateOf(false) }

    // B2: the strip follows these without recomposing the screen (only the strip and rail read them).
    val focusedLine = remember { mutableStateOf<BrowseDetailLine?>(null) }
    val focusedPosition = remember { mutableIntStateOf(0) }
    val railEnter = remember { mutableIntStateOf(0) }
    val sortFocus = remember { FocusRequester() }
    val viewFocus = remember { FocusRequester() }

    LaunchedEffect(navigation) {
        navigation.takeGenre()?.let { vm.openExternalGenre(it) }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        vm.restoreFocusOnResume()
    }

    // Close overlays and clear the strip on view or section transitions.
    LaunchedEffect(state.gridVersion) {
        sortMenuOpen = false
        libraryPickerOpen = false
        focusedLine.value = null
        focusedPosition.intValue = 0
    }

    // Back precedence: overlays handle their own BackHandler, then genre/collection drill-in exits.
    BackHandler(enabled = state.bar.isInGenreResults && !sortMenuOpen && !libraryPickerOpen) {
        if (state.showServerGenre && state.discoverGenre != null) vm.exitServerGenre()
        else vm.exitGenre()
    }
    BackHandler(enabled = state.bar.isInCollectionDetail && !sortMenuOpen && !libraryPickerOpen) {
        vm.exitCollection()
    }

    val activeSection = remember(state.sections, state.bar.sectionId) { state.activeSection }
    val activeGenreSection = remember(state.genresBySection, activeSection?.id) { state.activeGenreSection }
    val activeGenreGroup = remember(activeGenreSection, state.bar.genreSlug) { state.activeGenreGroup }
    val activeGenreCounts = remember(state.genreCountsBySection, activeSection?.id) { state.activeGenreCounts }
    val sectionsOfActiveType = remember(state.sections, activeSection?.type) { state.sectionsOfActiveType }
    val catalogueGenre = remember(
        activeGenreGroup,
        state.bar.genreSlug,
        state.discoverGenres,
        state.discoverGenresError,
        state.tmdbEnabled,
        state.tmdbEmptySlugs,
        activeSection?.type,
        state.showServerGenre,
    ) {
        state.catalogueGenre
    }

    val tileSectionId = activeSection?.id ?: "discover"
    val genreArt = remember(app.catalogRepository, server) { GenreTileArt(app.catalogRepository, server) }
    val railBuckets = if (state.bar.supportsAz) state.firstCharacters else emptyList()

    val windowOffset by rememberUpdatedState(state.page.windowOffset)
    val onFocusItem = remember(vm, focusedLine, focusedPosition) {
        { item: MediaItem, index: Int ->
            vm.rememberAnchor(item.ratingKey)
            focusedLine.value = browseDetailLine(item)
            focusedPosition.intValue = windowOffset + index
        }
    }
    val onOpenItem = remember(vm, onOpen) {
        { item: MediaItem ->
            vm.rememberAnchor(item.ratingKey)
            onOpen(item)
        }
    }
    // Hold OK / Menu on any title opens the shared title sheet (R5-HOLD).
    var titleSheet by remember { mutableStateOf<MediaItem?>(null) }
    val showTitleSheet = remember { { item: MediaItem -> titleSheet = item } }
    val onItemOptions = remember(vm) {
        { item: MediaItem ->
            vm.rememberAnchor(item.ratingKey)
            titleSheet = item
        }
    }
    val onScrolledChanged = remember(shellState) {
        { scrolled: Boolean -> shellState.headerScrolled = scrolled }
    }
    val onOpenSortMenu = remember { { sortMenuOpen = true } }
    val onOpenLibraryPicker = remember { { libraryPickerOpen = true } }
    val onFocusGenre = remember(vm) {
        { group: GenreGroup -> vm.rememberAnchor("genre:${group.slug}") }
    }
    val onFocusCollection = remember(vm, focusedLine) {
        { col: MediaItem ->
            vm.rememberAnchor("collection:${col.ratingKey}")
            focusedLine.value = browseDetailLine(col)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            when {
                catalogueGenre != null -> key(catalogueGenre.slug, activeSection?.id) {
                    DiscoverGenreScreen(
                        genre = catalogueGenre,
                        state = state,
                        server = server,
                        vm = vm,
                        topTabsHaveFocus = topTabsHaveFocus,
                        onOpen = onOpen,
                        onOptions = showTitleSheet,
                        onScrolledChanged = onScrolledChanged,
                    )
                }

                state.sectionsLoading || (state.bar.isInGenreResults && state.waitingForDiscoverGenres) -> {
                    SkeletonGroup {
                        SkeletonGenreGrid(
                            columns = GENRE_COLUMNS,
                            rows = 3,
                            modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 20.dp),
                        )
                    }
                }

                activeSection == null -> {
                    val genres = remember(activeGenreSection, activeGenreCounts, state.discoverGenres) {
                        state.browseGenres
                    }
                    val discoverGenresScrollKey = "genres:$tileSectionId"
                    val onDiscoverGenresScroll = remember(vm, discoverGenresScrollKey) {
                        { idx: Int, off: Int -> vm.rememberScroll(discoverGenresScrollKey, idx, off) }
                    }
                    if (state.sectionsError != null) {
                        BrowseGenreSourceError("Could not load libraries", vm::retrySections)
                    }
                    if (state.discoverGenresError) {
                        BrowseGenreSourceError("Could not load Discover genres", vm::retryDiscoverGenres)
                    }
                    BrowseGenresGridSection(
                        sectionId = tileSectionId,
                        sectionTitle = "Browse",
                        data = genres,
                        counts = emptyMap(),
                        sectionType = null,
                        loading = state.waitingForDiscoverGenres,
                        error = null,
                        art = genreArt,
                        pendingFocusFlow = vm.pendingFocus,
                        savedScroll = vm.savedScroll(discoverGenresScrollKey),
                        topTabsHaveFocus = topTabsHaveFocus,
                        onFocusGenre = onFocusGenre,
                        onSelectGenre = vm::openGenre,
                        onRetry = vm::retryDiscoverGenres,
                        onFocusConsumed = vm::consumePendingFocus,
                        onScrollPositionChanged = onDiscoverGenresScroll,
                        onScrolledChanged = onScrolledChanged,
                    )
                }

                state.bar.isInGenreResults -> {
                    val genreTitle = activeGenreGroup?.label ?: state.bar.genreSlug.orEmpty()
                    val countText = formatBrowseCount(
                        totalSize = state.page.totalSize,
                        sectionType = activeSection.type,
                        unwatched = state.bar.genreUnwatched,
                    )
                    BrowseGenreHeader(
                        genreTitle = genreTitle,
                        sectionTitle = activeSection.title,
                        onBack = if (state.showServerGenre && state.discoverGenre != null) vm::exitServerGenre else null,
                    )
                    BrowseDetailStrip(focused = focusedLine, countText = countText) {
                        Chip(
                            label = "Unwatched",
                            selected = state.bar.genreUnwatched,
                            onClick = vm::toggleGenreUnwatched,
                        )
                        BrowseSortChip(
                            sort = state.bar.sort,
                            upToViews = false,
                            sortFocus = sortFocus,
                            viewFocus = viewFocus,
                            onClick = onOpenSortMenu,
                        )
                    }
                    val genreGridKey = "genre:${activeSection.id}:${state.bar.genreSlug}:${state.bar.sort}:${state.bar.genreUnwatched}:${state.page.windowOffset}"
                    val onGenreGridScroll = remember(vm, genreGridKey) {
                        { idx: Int, off: Int -> vm.rememberScroll(genreGridKey, idx, off) }
                    }
                    val genrePage = remember(activeGenreSection, state.genresError, state.page) {
                        when {
                            activeGenreSection == null && state.genresError != null ->
                                BrowsePageState(initialError = state.genresError)
                            activeGenreSection == null -> BrowsePageState(initialLoading = true)
                            else -> state.page
                        }
                    }
                    val onRetryGenreGrid = remember(vm, activeGenreSection == null) {
                        if (activeGenreSection == null) vm::retryGenres else vm::retryInitialPage
                    }
                    BrowsePosterGridSection(
                        gridKey = genreGridKey,
                        sectionTitle = activeSection.title,
                        page = genrePage,
                        server = server,
                        hasFilters = true,
                        railBuckets = railBuckets,
                        sectionType = activeSection.type,
                        pendingFocusFlow = vm.pendingFocus,
                        railScrollIndexFlow = vm.railScrollIndex,
                        bigLetterFlow = vm.bigLetter,
                        savedScroll = vm.savedScroll(genreGridKey),
                        topTabsHaveFocus = topTabsHaveFocus,
                        upTarget = sortFocus,
                        focusedPosition = focusedPosition,
                        railEnter = railEnter,
                        vm = vm,
                        onFocusItem = onFocusItem,
                        onOpen = onOpenItem,
                        onOptions = onItemOptions,
                        onRetryInitial = onRetryGenreGrid,
                        onClearFilters = vm::clearFilters,
                        onScrollPositionChanged = onGenreGridScroll,
                        onScrolledChanged = onScrolledChanged,
                    )
                }

                state.bar.isInCollectionDetail -> {
                    val countText = formatBrowseCount(
                        totalSize = state.page.totalSize,
                        sectionType = activeSection.type,
                        unwatched = false,
                    )
                    BrowseCollectionHeader(
                        collectionTitle = state.activeCollectionTitle,
                        sectionTitle = activeSection.title,
                    )
                    BrowseDetailStrip(focused = focusedLine, countText = countText)
                    val colGridKey = "col:${state.bar.collectionKey}:${state.page.windowOffset}"
                    val onColGridScroll = remember(vm, colGridKey) {
                        { idx: Int, off: Int -> vm.rememberScroll(colGridKey, idx, off) }
                    }
                    BrowsePosterGridSection(
                        gridKey = colGridKey,
                        sectionTitle = state.activeCollectionTitle,
                        page = state.page,
                        server = server,
                        hasFilters = false,
                        railBuckets = emptyList(),
                        sectionType = activeSection.type,
                        pendingFocusFlow = vm.pendingFocus,
                        railScrollIndexFlow = null,
                        bigLetterFlow = vm.bigLetter,
                        savedScroll = vm.savedScroll(colGridKey),
                        topTabsHaveFocus = topTabsHaveFocus,
                        upTarget = null,
                        focusedPosition = focusedPosition,
                        railEnter = railEnter,
                        vm = vm,
                        onFocusItem = onFocusItem,
                        onOpen = onOpenItem,
                        onOptions = onItemOptions,
                        onRetryInitial = vm::retryInitialPage,
                        onClearFilters = vm::exitCollection,
                        onScrollPositionChanged = onColGridScroll,
                        onScrolledChanged = onScrolledChanged,
                    )
                }

                else -> {
                    val genres = if (state.bar.view == BrowseView.Genres) {
                        remember(activeGenreSection, activeGenreCounts, state.discoverGenres) { state.browseGenres }
                    } else {
                        null
                    }
                    val genresNote = if (state.bar.view == BrowseView.Genres && genres != null && genres.groups.isNotEmpty()) {
                        val discoverOnlyCount = remember(activeGenreSection, activeGenreCounts, state.discoverGenres) {
                            state.discoverOnlyGenreCount
                        }
                        remember(genres.groups.size, activeGenreCounts.isNotEmpty(), discoverOnlyCount) {
                            listOfNotNull(
                                BrowseCopy.genresHeader(genres.groups.size, activeGenreCounts.isNotEmpty()),
                                BrowseCopy.discoverExtra(discoverOnlyCount),
                            ).joinToString("   ")
                        }
                    } else {
                        null
                    }
                    val countText = when (state.bar.view) {
                        BrowseView.Genres -> null
                        BrowseView.Collections -> state.activeCollections?.let {
                            formatCount(it.size, "collection", "collections")
                        }
                        BrowseView.All, BrowseView.Unwatched -> formatBrowseCount(
                            totalSize = state.page.totalSize,
                            sectionType = activeSection.type,
                            unwatched = state.bar.view == BrowseView.Unwatched,
                        )
                    }

                    BrowseBar(
                        sections = state.sections.orEmpty(),
                        activeSection = activeSection,
                        sectionsOfType = sectionsOfActiveType,
                        bar = state.bar,
                        note = genresNote,
                        selectedViewFocus = viewFocus,
                        onSelectType = vm::selectType,
                        onOpenLibraryPicker = onOpenLibraryPicker,
                        onSelectView = vm::selectView,
                    )

                    when (state.bar.view) {
                        BrowseView.Genres -> {
                            val genresData = genres!!
                            val genresGridKey = "genres:${activeSection.id}"
                            val onGenresScroll = remember(vm, genresGridKey) {
                                { idx: Int, off: Int -> vm.rememberScroll(genresGridKey, idx, off) }
                            }
                            if (state.discoverGenresError) {
                                BrowseGenreSourceError("Could not load Discover genres", vm::retryDiscoverGenres)
                            }
                            if (state.genresError != null && genresData.groups.isNotEmpty()) {
                                BrowseGenreSourceError("Could not load server genres", vm::retryGenres)
                            }
                            BrowseGenresGridSection(
                                sectionId = activeSection.id,
                                sectionTitle = activeSection.title,
                                data = genresData,
                                counts = activeGenreCounts,
                                sectionType = activeSection.type,
                                loading = (genresData.groups.isEmpty() && (state.genresLoading || state.waitingForDiscoverGenres)) ||
                                    state.genreCountsLoading,
                                error = state.genresError.takeIf { genresData.groups.isEmpty() },
                                art = genreArt,
                                pendingFocusFlow = vm.pendingFocus,
                                savedScroll = vm.savedScroll(genresGridKey),
                                topTabsHaveFocus = topTabsHaveFocus,
                                onFocusGenre = onFocusGenre,
                                onSelectGenre = vm::openGenre,
                                onRetry = vm::retryGenres,
                                onFocusConsumed = vm::consumePendingFocus,
                                onScrollPositionChanged = onGenresScroll,
                                onScrolledChanged = onScrolledChanged,
                            )
                        }

                        BrowseView.Collections -> {
                            val colsGridKey = "collections:${activeSection.id}"
                            val onColsScroll = remember(vm, colsGridKey) {
                                { idx: Int, off: Int -> vm.rememberScroll(colsGridKey, idx, off) }
                            }
                            BrowseDetailStrip(focused = focusedLine, countText = countText)
                            BrowseCollectionsGridSection(
                                sectionId = activeSection.id,
                                sectionTitle = activeSection.title,
                                collections = state.activeCollections,
                                loading = state.collectionsLoading,
                                error = state.collectionsError,
                                server = server,
                                pendingFocusFlow = vm.pendingFocus,
                                savedScroll = vm.savedScroll(colsGridKey),
                                topTabsHaveFocus = topTabsHaveFocus,
                                onFocusCollection = onFocusCollection,
                                onSelectCollection = vm::openCollection,
                                onRetry = vm::retryCollections,
                                onFocusConsumed = vm::consumePendingFocus,
                                onScrollPositionChanged = onColsScroll,
                                onScrolledChanged = onScrolledChanged,
                            )
                        }

                        BrowseView.All, BrowseView.Unwatched -> {
                            BrowseDetailStrip(focused = focusedLine, countText = countText) {
                                if (state.bar.supportsSort) {
                                    BrowseSortChip(
                                        sort = state.bar.sort,
                                        upToViews = true,
                                        sortFocus = sortFocus,
                                        viewFocus = viewFocus,
                                        onClick = onOpenSortMenu,
                                    )
                                }
                            }
                            val libGridKey = "lib:${activeSection.id}:${state.bar.view}:${state.bar.sort}:${state.page.windowOffset}"
                            val onLibScroll = remember(vm, libGridKey) {
                                { idx: Int, off: Int -> vm.rememberScroll(libGridKey, idx, off) }
                            }
                            BrowsePosterGridSection(
                                gridKey = libGridKey,
                                sectionTitle = activeSection.title,
                                page = state.page,
                                server = server,
                                hasFilters = state.bar.view == BrowseView.Unwatched,
                                railBuckets = railBuckets,
                                sectionType = activeSection.type,
                                pendingFocusFlow = vm.pendingFocus,
                                railScrollIndexFlow = vm.railScrollIndex,
                                bigLetterFlow = vm.bigLetter,
                                savedScroll = vm.savedScroll(libGridKey),
                                topTabsHaveFocus = topTabsHaveFocus,
                                upTarget = sortFocus.takeIf { state.bar.supportsSort },
                                focusedPosition = focusedPosition,
                                railEnter = railEnter,
                                vm = vm,
                                onFocusItem = onFocusItem,
                                onOpen = onOpenItem,
                                onOptions = onItemOptions,
                                onRetryInitial = vm::retryInitialPage,
                                onClearFilters = vm::clearFilters,
                                onScrollPositionChanged = onLibScroll,
                                onScrolledChanged = onScrolledChanged,
                            )
                        }
                    }
                }
            }
        }

        TitleActionsSheet(
            target = titleSheet?.let { TitleActionTarget(it) },
            onClose = { titleSheet = null },
            catalog = app.catalogRepository,
            onOpen = onOpenItem,
            onPlay = null,
            restoreFocus = { vm.restoreFocusOnResume() },
        )

        // Sort sheet (capability-gated: hides Critic rating on sections without critic scores)
        if (activeSection != null) {
            val sortTitle = if (activeSection.type.equals("show", ignoreCase = true)) {
                "Sort shows by"
            } else {
                "Sort movies by"
            }
            val sortOptions = remember(state.activeSupportsCriticRating, state.bar.sort) {
                availableSortOptions(state.activeSupportsCriticRating).map { option ->
                    OptionItem(
                        id = option.sort.wireValue,
                        label = option.label,
                        sublabel = option.sublabel,
                        applied = state.bar.sort == option.sort,
                        onClick = {
                            sortMenuOpen = false
                            vm.selectSort(option.sort)
                        },
                    )
                }
            }
            OptionsSheet(
                open = sortMenuOpen,
                title = sortTitle,
                options = sortOptions,
                onDismiss = remember(vm) {
                    {
                        sortMenuOpen = false
                        vm.restoreFocusOnResume()
                    }
                },
            )

            // Secondary library picker when a server has multiple libraries of the active type
            val libraryOptions = remember(sectionsOfActiveType, activeSection.id) {
                sectionsOfActiveType.map { sec ->
                    OptionItem(
                        id = sec.id,
                        label = sec.title,
                        applied = sec.id == activeSection.id,
                        onClick = {
                            libraryPickerOpen = false
                            vm.selectSection(sec.id)
                        },
                    )
                }
            }
            OptionsSheet(
                open = libraryPickerOpen,
                title = "Choose library",
                options = libraryOptions,
                onDismiss = remember(vm) {
                    {
                        libraryPickerOpen = false
                        vm.restoreFocusOnResume()
                    }
                },
            )
        }
    }
}

@Composable
private fun BrowseSortChip(
    sort: LibrarySort,
    upToViews: Boolean,
    sortFocus: FocusRequester,
    viewFocus: FocusRequester,
    onClick: () -> Unit,
) {
    // Up from Sort goes to the selected view chip (never the account pill above it on the right).
    val chipModifier = remember(upToViews, sortFocus, viewFocus) {
        Modifier
            .focusRequester(sortFocus)
            .then(if (upToViews) Modifier.focusProperties { up = viewFocus } else Modifier)
    }
    Chip(
        label = sortChipLabel(sort),
        selected = false,
        trailingIcon = KitIcons.ChevronDown,
        onClick = onClick,
        modifier = chipModifier,
    )
}

internal suspend fun FocusRequester.requestFocusReliably(): Boolean {
    withFrameNanos { }
    if (runCatching { requestFocus() }.isSuccess) return true
    withFrameNanos { }
    return runCatching { requestFocus() }.isSuccess
}

@Composable
private fun BrowseGenreSourceError(message: String, retry: () -> Unit) {
    Row(
        modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(message, color = PlexColors.TextMutedAA)
        KitButton(label = Vocabulary.RETRY, onClick = retry)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowseGenresGridSection(
    sectionId: String,
    sectionTitle: String,
    data: GenreSectionData?,
    counts: Map<String, Int>,
    sectionType: String?,
    loading: Boolean,
    error: String?,
    art: GenreTileArt,
    pendingFocusFlow: StateFlow<PendingFocusTarget>,
    savedScroll: Pair<Int, Int>?,
    topTabsHaveFocus: Boolean,
    onFocusGenre: (GenreGroup) -> Unit,
    onSelectGenre: (GenreGroup) -> Unit,
    onRetry: () -> Unit,
    onFocusConsumed: () -> Unit,
    onScrollPositionChanged: (Int, Int) -> Unit,
    onScrolledChanged: (Boolean) -> Unit,
) {
    when {
        error != null -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            BrowseEmptyOrError(
                heading = "Could not load $sectionTitle",
                body = error,
                actionLabel = Vocabulary.RETRY,
                onAction = onRetry,
                isError = true,
                autoFocusAction = !topTabsHaveFocus,
            )
        }

        loading || data == null -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            SkeletonGroup {
                SkeletonGenreGrid(
                    columns = GENRE_COLUMNS,
                    rows = 3,
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 12.dp),
                )
            }
        }

        data.groups.isEmpty() -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            BrowseEmptyOrError(
                heading = "No genres in $sectionTitle",
                body = "Switch to All to browse titles directly.",
            )
        }

        else -> key(sectionId) {
            val grid = rememberLazyGridState(
                initialFirstVisibleItemIndex = savedScroll?.first ?: 0,
                initialFirstVisibleItemScrollOffset = savedScroll?.second ?: 0,
            )
            val itemRequesters = remember { HashMap<String, FocusRequester>() }
            val threshold = with(LocalDensity.current) { 8.dp.roundToPx() }
            val (singular, plural) = sectionNoun(sectionType)
            // B3: the three genres with the most titles get large tiles when the grid is counted.
            val largeCount = if (counts.isNotEmpty()) LARGE_GENRE_TILES else 0

            val currentOnScrollPositionChanged by rememberUpdatedState(onScrollPositionChanged)
            val currentOnScrolledChanged by rememberUpdatedState(onScrolledChanged)
            val currentOnFocusConsumed by rememberUpdatedState(onFocusConsumed)

            LaunchedEffect(grid, threshold) {
                snapshotFlow {
                    grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > threshold
                }.distinctUntilChanged().collect { scrolled ->
                    currentOnScrolledChanged(scrolled)
                }
            }

            LaunchedEffect(grid) {
                snapshotFlow { grid.isScrollInProgress }
                    .distinctUntilChanged()
                    .filter { !it }
                    .collect {
                        currentOnScrollPositionChanged(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                    }
            }

            DisposableEffect(grid) {
                onDispose {
                    currentOnScrollPositionChanged(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                }
            }

            LaunchedEffect(grid, pendingFocusFlow, topTabsHaveFocus, data.groups) {
                if (topTabsHaveFocus) return@LaunchedEffect
                pendingFocusFlow.collect { target ->
                    val slug = target.key?.removePrefix("genre:")
                        ?.takeIf { target.key.startsWith("genre:") } ?: return@collect
                    val idx = data.groups.indexOfFirst { it.slug == slug }
                    if (idx < 0) return@collect
                    withFrameNanos { }
                    if (grid.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
                        grid.scrollToItem(idx)
                        withFrameNanos { }
                    }
                    val requester = itemRequesters[slug] ?: run {
                        withFrameNanos { }
                        itemRequesters[slug]
                    }
                    if (requester?.requestFocusReliably() == true) {
                        currentOnFocusConsumed()
                    }
                }
            }

            CompositionLocalProvider(LocalBringIntoViewSpec provides KeepInViewSpec) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(GENRE_SPANS),
                    state = grid,
                    contentPadding = StandardGridContentPadding,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(
                        data.groups,
                        key = GenreItemKey,
                        span = { index, _ ->
                            GridItemSpan(if (index < largeCount) GENRE_SPANS / LARGE_GENRE_TILES else GENRE_SPANS / GENRE_COLUMNS)
                        },
                        contentType = { index, _ -> if (index < largeCount) "genre-large" else "genre" },
                    ) { index, group ->
                        val isLarge = index < largeCount
                        val count = counts[group.slug]
                        val countLabel = remember(count, isLarge, singular, plural) {
                            count?.let { if (isLarge) formatCount(it, singular, plural) else it.toString() }
                        }
                        val itemRequester = remember(group.slug) {
                            itemRequesters.getOrPut(group.slug) { FocusRequester() }
                        }
                        DisposableEffect(group.slug) {
                            itemRequesters[group.slug] = itemRequester
                            onDispose {
                                if (itemRequesters[group.slug] === itemRequester) {
                                    itemRequesters.remove(group.slug)
                                }
                            }
                        }
                        val onFocus = remember(group, onFocusGenre) { { onFocusGenre(group) } }
                        val onClick = remember(group, onSelectGenre) { { onSelectGenre(group) } }
                        val tileModifier = remember(itemRequester) { Modifier.focusRequester(itemRequester) }

                        BrowseGenreTile(
                            group = group,
                            index = index,
                            sectionId = sectionId,
                            art = art,
                            large = isLarge,
                            countLabel = countLabel,
                            onFocus = onFocus,
                            onClick = onClick,
                            modifier = tileModifier,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowseCollectionsGridSection(
    sectionId: String,
    sectionTitle: String,
    collections: List<MediaItem>?,
    loading: Boolean,
    error: String?,
    server: SelectedServer,
    pendingFocusFlow: StateFlow<PendingFocusTarget>,
    savedScroll: Pair<Int, Int>?,
    topTabsHaveFocus: Boolean,
    onFocusCollection: (MediaItem) -> Unit,
    onSelectCollection: (MediaItem) -> Unit,
    onRetry: () -> Unit,
    onFocusConsumed: () -> Unit,
    onScrollPositionChanged: (Int, Int) -> Unit,
    onScrolledChanged: (Boolean) -> Unit,
) {
    when {
        error != null -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            BrowseEmptyOrError(
                heading = "Could not load collections",
                body = error,
                actionLabel = Vocabulary.RETRY,
                onAction = onRetry,
                isError = true,
                autoFocusAction = !topTabsHaveFocus,
            )
        }

        loading || collections == null -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            SkeletonGroup {
                SkeletonPosterGrid(
                    columns = POSTER_COLUMNS,
                    rows = 2,
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 12.dp),
                )
            }
        }

        collections.isEmpty() -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            BrowseEmptyOrError(
                heading = "No collections in $sectionTitle",
                body = "Collections created on ${server.name} will appear here.",
            )
        }

        else -> key(sectionId) {
            val grid = rememberLazyGridState(
                initialFirstVisibleItemIndex = savedScroll?.first ?: 0,
                initialFirstVisibleItemScrollOffset = savedScroll?.second ?: 0,
            )
            val itemRequesters = remember { HashMap<String, FocusRequester>() }
            val density = LocalDensity.current
            val windowWidthPx = LocalWindowInfo.current.containerSize.width
            val threshold = with(density) { 8.dp.roundToPx() }
            val cellWidth = remember(windowWidthPx, density) {
                val maxWidth = if (windowWidthPx > 0) with(density) { windowWidthPx.toDp() } else 960.dp
                browsePosterCellWidth(maxWidth, showRail = false)
            }
            val (imgW, imgH) = remember(cellWidth, density) {
                quantizedPosterTranscodeSize(with(density) { cellWidth.roundToPx() })
            }

            val currentOnScrollPositionChanged by rememberUpdatedState(onScrollPositionChanged)
            val currentOnScrolledChanged by rememberUpdatedState(onScrolledChanged)
            val currentOnFocusConsumed by rememberUpdatedState(onFocusConsumed)

            LaunchedEffect(grid, threshold) {
                snapshotFlow {
                    grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > threshold
                }.distinctUntilChanged().collect { scrolled ->
                    currentOnScrolledChanged(scrolled)
                }
            }

            LaunchedEffect(grid) {
                snapshotFlow { grid.isScrollInProgress }
                    .distinctUntilChanged()
                    .filter { !it }
                    .collect {
                        currentOnScrollPositionChanged(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                    }
            }

            DisposableEffect(grid) {
                onDispose {
                    currentOnScrollPositionChanged(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                }
            }

            LaunchedEffect(grid, pendingFocusFlow, topTabsHaveFocus, collections) {
                if (topTabsHaveFocus) return@LaunchedEffect
                pendingFocusFlow.collect { target ->
                    val restoreKey = target.key?.removePrefix("collection:")
                        ?.takeIf { target.key.startsWith("collection:") } ?: return@collect
                    val idx = collections.indexOfFirst { it.ratingKey == restoreKey }
                    if (idx < 0) return@collect
                    withFrameNanos { }
                    if (grid.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
                        grid.scrollToItem(idx)
                        withFrameNanos { }
                    }
                    val requester = itemRequesters[restoreKey] ?: run {
                        withFrameNanos { }
                        itemRequesters[restoreKey]
                    }
                    if (requester?.requestFocusReliably() == true) {
                        currentOnFocusConsumed()
                    }
                }
            }

            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides KeepInViewSpec) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(POSTER_COLUMNS),
                        state = grid,
                        contentPadding = StandardGridContentPadding,
                        horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapPoster),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        itemsIndexed(
                            collections,
                            key = CollectionItemKey,
                            contentType = CollectionItemContentType,
                        ) { index, col ->
                            val display = remember(col) { formatBrowsePosterDisplay(col) }
                            val posterUrl = remember(server, col.posterPath, imgW, imgH) {
                                buildTranscodePhotoUrl(server.baseUrl, col.posterPath, server.accessToken, imgW, imgH)
                            }
                            val edge = isRightEdge(index, collections.size, POSTER_COLUMNS)
                            val itemRequester = remember(col.ratingKey) {
                                itemRequesters.getOrPut(col.ratingKey) { FocusRequester() }
                            }
                            DisposableEffect(col.ratingKey) {
                                itemRequesters[col.ratingKey] = itemRequester
                                onDispose {
                                    if (itemRequesters[col.ratingKey] === itemRequester) {
                                        itemRequesters.remove(col.ratingKey)
                                    }
                                }
                            }
                            val onFocus = remember(col, onFocusCollection) { { onFocusCollection(col) } }
                            val onClick = remember(col, onSelectCollection) { { onSelectCollection(col) } }
                            val cardModifier = remember(itemRequester, edge) {
                                Modifier
                                    .focusRequester(itemRequester)
                                    .then(if (edge) CancelRightFocusModifier else Modifier)
                            }

                            BrowseCollectionCard(
                                title = col.title,
                                subtitle = display.subtitle,
                                imageUrl = posterUrl,
                                onFocus = onFocus,
                                onClick = onClick,
                                width = cellWidth,
                                modifier = cardModifier,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowsePosterGridSection(
    gridKey: String,
    sectionTitle: String,
    page: BrowsePageState,
    server: SelectedServer,
    hasFilters: Boolean,
    railBuckets: List<FirstCharacter>,
    sectionType: String?,
    pendingFocusFlow: StateFlow<PendingFocusTarget>,
    railScrollIndexFlow: StateFlow<Int?>?,
    bigLetterFlow: StateFlow<Pair<String, Int>?>,
    savedScroll: Pair<Int, Int>?,
    topTabsHaveFocus: Boolean,
    upTarget: FocusRequester?,
    focusedPosition: MutableIntState,
    railEnter: MutableIntState,
    vm: BrowseViewModel,
    onFocusItem: (MediaItem, Int) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onOptions: (MediaItem) -> Unit,
    onRetryInitial: () -> Unit,
    onClearFilters: () -> Unit,
    onScrollPositionChanged: (Int, Int) -> Unit,
    onScrolledChanged: (Boolean) -> Unit,
) {
    val showRail = railBuckets.isNotEmpty()
    val onEnterRail = remember(railEnter) { { railEnter.intValue++; Unit } }
    val onRestJump = remember(vm) { { bucket: FirstCharacter -> vm.jumpToLetter(bucket, takeFocus = false) } }
    val onLeaveRail = remember(vm) { { bucket: FirstCharacter -> vm.jumpToLetter(bucket, takeFocus = true) } }
    val onLoadMore = remember(vm) { { vm.loadNextPage() } }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(end = if (showRail) PlexDimensions.SafeHorizontal else 0.dp, bottom = if (showRail) 12.dp else 0.dp),
    ) {
        Box(Modifier.weight(1f).fillMaxHeight()) {
            BrowsePosterGridBody(
                gridKey = gridKey,
                sectionTitle = sectionTitle,
                page = page,
                server = server,
                hasFilters = hasFilters,
                showRail = showRail,
                pendingFocusFlow = pendingFocusFlow,
                railScrollIndexFlow = railScrollIndexFlow,
                savedScroll = savedScroll,
                topTabsHaveFocus = topTabsHaveFocus,
                upTarget = upTarget,
                onEnterRail = onEnterRail,
                onFocusItem = onFocusItem,
                onOpen = onOpen,
                onOptions = onOptions,
                onLoadMore = onLoadMore,
                onRetryInitial = onRetryInitial,
                onRetryLoadMore = vm::retryLoadMore,
                onClearFilters = onClearFilters,
                onBackToStart = vm::backToStart,
                onFocusConsumed = vm::consumePendingFocus,
                onRailScrollConsumed = vm::consumeRailScroll,
                onScrollPositionChanged = onScrollPositionChanged,
                onScrolledChanged = onScrolledChanged,
            )
            if (showRail) BrowseBigLetter(jumpFlow = bigLetterFlow)
        }
        if (showRail) {
            BrowseLetterRail(
                buckets = railBuckets,
                focusedPosition = focusedPosition,
                enterRequests = railEnter,
                sectionType = sectionType,
                onRestJump = onRestJump,
                onLeave = onLeaveRail,
                onBack = vm::restoreFocusOnResume,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BrowsePosterGridBody(
    gridKey: String,
    sectionTitle: String,
    page: BrowsePageState,
    server: SelectedServer,
    hasFilters: Boolean,
    showRail: Boolean,
    pendingFocusFlow: StateFlow<PendingFocusTarget>,
    railScrollIndexFlow: StateFlow<Int?>?,
    savedScroll: Pair<Int, Int>?,
    topTabsHaveFocus: Boolean,
    upTarget: FocusRequester?,
    onEnterRail: () -> Unit,
    onFocusItem: (MediaItem, Int) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onOptions: (MediaItem) -> Unit,
    onLoadMore: () -> Unit,
    onRetryInitial: () -> Unit,
    onRetryLoadMore: () -> Unit,
    onClearFilters: () -> Unit,
    onBackToStart: () -> Unit,
    onFocusConsumed: () -> Unit,
    onRailScrollConsumed: () -> Unit,
    onScrollPositionChanged: (Int, Int) -> Unit,
    onScrolledChanged: (Boolean) -> Unit,
) {
    val gridPadding = Modifier.padding(start = PlexDimensions.SafeHorizontal, end = if (showRail) 12.dp else PlexDimensions.SafeHorizontal)
    when {
        page.initialError != null -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            BrowseEmptyOrError(
                heading = "Could not load $sectionTitle",
                body = page.initialError,
                actionLabel = Vocabulary.RETRY,
                onAction = onRetryInitial,
                isError = true,
                autoFocusAction = !topTabsHaveFocus,
            )
        }

        page.initialLoading -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            SkeletonGroup {
                SkeletonPosterGrid(
                    columns = POSTER_COLUMNS,
                    rows = 2,
                    modifier = gridPadding.padding(vertical = 8.dp),
                )
            }
        }

        page.items.isEmpty() -> {
            LaunchedEffect(Unit) { onScrolledChanged(false) }
            if (hasFilters) {
                BrowseEmptyOrError(
                    heading = "Nothing matches these filters",
                    body = "Try removing a filter, or clear them all.",
                    icon = KitIcons.Search,
                    actionLabel = "Clear filters",
                    onAction = onClearFilters,
                    autoFocusAction = !topTabsHaveFocus,
                )
            } else {
                BrowseEmptyOrError(
                    heading = "No titles in $sectionTitle",
                    body = "Titles added to $sectionTitle will appear here.",
                )
            }
        }

        else -> key(gridKey) {
            val grid = rememberLazyGridState(
                initialFirstVisibleItemIndex = savedScroll?.first ?: 0,
                initialFirstVisibleItemScrollOffset = savedScroll?.second ?: 0,
            )
            val itemRequesters = remember { HashMap<String, FocusRequester>() }
            val loadMoreRetryFocus = remember { FocusRequester() }
            val density = LocalDensity.current
            val windowWidthPx = LocalWindowInfo.current.containerSize.width
            val threshold = with(density) { 8.dp.roundToPx() }
            val headerCount = if (page.windowOffset > 0) 1 else 0

            val cellWidth = remember(windowWidthPx, showRail, density) {
                val maxWidth = if (windowWidthPx > 0) with(density) { windowWidthPx.toDp() } else 960.dp
                browsePosterCellWidth(maxWidth, showRail)
            }
            val (imgW, imgH) = remember(cellWidth, density) {
                quantizedPosterTranscodeSize(with(density) { cellWidth.roundToPx() })
            }

            // Shared grid-level modifiers so edge and first-row cards reuse stable instances.
            val railEnterModifier = remember(onEnterRail) {
                Modifier.onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionRight) {
                        onEnterRail()
                        true
                    } else {
                        false
                    }
                }
            }
            val firstRowUpModifier = remember(upTarget) {
                if (upTarget != null) Modifier.focusProperties { up = upTarget } else Modifier
            }

            val currentOnScrollPositionChanged by rememberUpdatedState(onScrollPositionChanged)
            val currentOnScrolledChanged by rememberUpdatedState(onScrolledChanged)
            val currentOnLoadMore by rememberUpdatedState(onLoadMore)
            val currentOnFocusConsumed by rememberUpdatedState(onFocusConsumed)
            val currentOnRailScrollConsumed by rememberUpdatedState(onRailScrollConsumed)

            LaunchedEffect(grid, threshold) {
                snapshotFlow {
                    grid.firstVisibleItemIndex > 0 || grid.firstVisibleItemScrollOffset > threshold
                }.distinctUntilChanged().collect { scrolled ->
                    currentOnScrolledChanged(scrolled)
                }
            }

            LaunchedEffect(grid) {
                snapshotFlow { grid.isScrollInProgress }
                    .distinctUntilChanged()
                    .filter { !it }
                    .collect {
                        currentOnScrollPositionChanged(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                    }
            }

            DisposableEffect(grid) {
                onDispose {
                    currentOnScrollPositionChanged(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
                }
            }

            LaunchedEffect(grid, page.items.size, page.hasMore, page.loadingMore, page.loadMoreError, headerCount) {
                if (!page.hasMore || page.loadingMore || page.loadMoreError != null) return@LaunchedEffect
                snapshotFlow {
                    grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                }.distinctUntilChanged().collect { lastVisible ->
                    if (lastVisible >= page.items.size + headerCount - LOAD_MORE_THRESHOLD) {
                        currentOnLoadMore()
                    }
                }
            }

            // Focus restoration driven solely by StateFlow + per-item FocusRequester map (zero grid recomposition).
            LaunchedEffect(grid, pendingFocusFlow, topTabsHaveFocus, page.items, page.loadMoreError, headerCount) {
                if (topTabsHaveFocus) return@LaunchedEffect
                pendingFocusFlow.collect { target ->
                    if (target.isEmpty) return@collect
                    if (target.key == LOAD_MORE_RETRY_FOCUS_KEY) {
                        if (page.loadMoreError == null) return@collect
                        withFrameNanos { }
                        val footerIdx = page.items.size + headerCount
                        if (grid.layoutInfo.visibleItemsInfo.none { it.index == footerIdx }) {
                            grid.scrollToItem(footerIdx)
                            withFrameNanos { }
                        }
                        if (loadMoreRetryFocus.requestFocusReliably()) {
                            currentOnFocusConsumed()
                        }
                        return@collect
                    }
                    val targetIdx = when {
                        target.key != null -> {
                            val idx = page.items.indexOfFirst { it.ratingKey == target.key }
                            if (idx >= 0) idx else target.index?.coerceIn(0, page.items.lastIndex)
                        }
                        target.index != null -> target.index.coerceIn(0, page.items.lastIndex)
                        else -> null
                    } ?: return@collect
                    withFrameNanos { }
                    val gridIdx = targetIdx + headerCount
                    if (grid.layoutInfo.visibleItemsInfo.none { it.index == gridIdx }) {
                        grid.scrollToItem(gridIdx)
                        withFrameNanos { }
                    }
                    val targetKey = page.items.getOrNull(targetIdx)?.ratingKey ?: return@collect
                    val requester = itemRequesters[targetKey] ?: run {
                        withFrameNanos { }
                        itemRequesters[targetKey]
                    }
                    if (requester?.requestFocusReliably() == true) {
                        currentOnFocusConsumed()
                    }
                }
            }

            // B2 letter jump from the rail: a cut to the letter's row, focus stays on the rail.
            LaunchedEffect(grid, railScrollIndexFlow, page.items.size, headerCount) {
                if (railScrollIndexFlow == null) return@LaunchedEffect
                railScrollIndexFlow.collect { target ->
                    if (target != null && page.items.isNotEmpty()) {
                        withFrameNanos { }
                        val gridIdx = target.coerceIn(0, page.items.lastIndex) + headerCount
                        grid.scrollToItem(gridIdx - gridIdx % POSTER_COLUMNS)
                        currentOnRailScrollConsumed()
                    }
                }
            }

            Box(Modifier.fillMaxSize()) {
                CompositionLocalProvider(LocalBringIntoViewSpec provides KeepInViewSpec) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(POSTER_COLUMNS),
                        state = grid,
                        contentPadding = if (showRail) PosterGridWithRailContentPadding else StandardGridContentPadding,
                        horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapPoster),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (page.windowOffset > 0) {
                            item(key = "window-start", span = { GridItemSpan(maxLineSpan) }, contentType = "window-start") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Text(
                                        text = if (!page.activeLetter.isNullOrBlank()) {
                                            "Showing from ${page.activeLetter}"
                                        } else {
                                            "Showing from title ${page.windowOffset + 1}"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = PlexColors.TextMutedAA,
                                    )
                                    KitButton(
                                        label = "Back to start",
                                        variant = KitButtonVariant.Ghost,
                                        onClick = onBackToStart,
                                    )
                                }
                            }
                        }

                        itemsIndexed(
                            page.items,
                            key = PosterItemKey,
                            contentType = PosterItemContentType,
                        ) { index, item ->
                            val display = remember(item) { formatBrowsePosterDisplay(item) }
                            val posterUrl = remember(server, item.posterPath, imgW, imgH) {
                                buildTranscodePhotoUrl(server.baseUrl, item.posterPath, server.accessToken, imgW, imgH)
                            }
                            val edge = isRightEdge(index, page.items.size, POSTER_COLUMNS)
                            val firstRow = headerCount == 0 && index < POSTER_COLUMNS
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
                            val onFocus = remember(item, index, onFocusItem) { { onFocusItem(item, index) } }
                            val onClick = remember(item, onOpen) { { onOpen(item) } }
                            val onHold = remember(item, onOptions) { { onOptions(item) } }
                            // Right at the last column enters the letter rail; without a rail it stops.
                            val itemModifier = remember(
                                itemRequester,
                                edge,
                                showRail,
                                firstRow,
                                railEnterModifier,
                                firstRowUpModifier,
                            ) {
                                Modifier
                                    .focusRequester(itemRequester)
                                    .then(
                                        when {
                                            edge && showRail -> railEnterModifier
                                            edge -> CancelRightFocusModifier
                                            else -> Modifier
                                        },
                                    )
                                    .then(if (firstRow) firstRowUpModifier else Modifier)
                            }

                            BrowsePosterCard(
                                title = item.primaryTitle,
                                subtitle = display.subtitle,
                                imageUrl = posterUrl,
                                onFocus = onFocus,
                                onClick = onClick,
                                onOptions = onHold,
                                watched = display.watched,
                                progressFraction = display.progressFraction,
                                width = cellWidth,
                                modifier = itemModifier,
                            )
                        }

                        if (page.loadingMore) {
                            item(key = "loading-more", span = { GridItemSpan(maxLineSpan) }, contentType = "footer") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    PlexSpinner(size = 28.dp, strokeWidth = 2.5.dp)
                                }
                            }
                        } else if (page.loadMoreError != null) {
                            item(key = "load-more-error", span = { GridItemSpan(maxLineSpan) }, contentType = "footer") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp)
                                        .semantics { liveRegion = LiveRegionMode.Assertive },
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterHorizontally),
                                ) {
                                    Text(
                                        text = page.loadMoreError,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = PlexColors.TextMutedAA,
                                    )
                                    KitButton(
                                        label = Vocabulary.RETRY,
                                        variant = KitButtonVariant.Primary,
                                        onClick = onRetryLoadMore,
                                        modifier = Modifier.focusRequester(loadMoreRetryFocus),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
