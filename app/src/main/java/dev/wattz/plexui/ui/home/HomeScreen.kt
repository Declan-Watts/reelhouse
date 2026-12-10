package dev.wattz.plexui.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.decode.DataSource
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.DownloadsRepository
import dev.wattz.plexui.data.DownloadsResult
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MutationCommit
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.WatchState
import dev.wattz.plexui.data.homeDownloads
import dev.wattz.plexui.ui.LocalTopTabFocusState
import dev.wattz.plexui.ui.LocalTopTabsHaveFocus
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.components.GenreTile
import dev.wattz.plexui.ui.components.GenreTileArt
import dev.wattz.plexui.ui.components.KeepScrollPositionSpec
import dev.wattz.plexui.ui.components.RowPivotBringIntoViewSpec
import dev.wattz.plexui.ui.downloads.DownloadsHomeRail
import dev.wattz.plexui.ui.downloads.HOME_DOWNLOADS_REFRESH_MS
import dev.wattz.plexui.ui.downloads.LocalOpenDownloads
import dev.wattz.plexui.ui.downloads.downloadsRowKeys
import dev.wattz.plexui.ui.downloads.rememberDownloadViewer
import dev.wattz.plexui.ui.downloads.rememberDownloads
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.LandscapeCard
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.TitleAction
import dev.wattz.plexui.ui.kit.TitleActionTarget
import dev.wattz.plexui.ui.kit.TitleActionsSheet
import dev.wattz.plexui.ui.kit.rememberTitleActionRunner
import dev.wattz.plexui.ui.kit.titlePlayKey
import dev.wattz.plexui.ui.kit.PosterCard
import dev.wattz.plexui.ui.kit.PosterRow
import dev.wattz.plexui.ui.kit.SkeletonBlock
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.kit.SkeletonLandscapeRow
import dev.wattz.plexui.ui.kit.ToastHost
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatEpisodeJoined
import dev.wattz.plexui.ui.kit.rememberToastController
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val HomeSpotlightRow = "spotlight"
internal const val HOME_DOWNLOADS_START_DELAY_MS = 700L
internal const val HomeRowScrollLowSpecMs = 110

/**
 * Shared scroll geometry between HomeScreen and MainShell's TopTabs so both slide off-screen
 * together in graphicsLayer without recomposing on scroll frames.
 */
@Stable
class HomeHeaderChrome {
    var slideHeightPx by mutableFloatStateOf(0f)
    var row0ScrollPx by mutableFloatStateOf(0f)
    var inRows by mutableStateOf(false)

    /** Set by HomeScreen: moves focus from the top tabs into Home (Spotlight, else first card). */
    var enterFromTabs: (() -> Boolean)? = null
}

/**
 * Keeps focus on the top tab bar only when the user deliberately moved focus there (or the shell
 * is restoring Account/tab focus), never when Android's automatic window focus lands on TopTabs
 * during cold start or first Home entry.
 */
internal fun shouldPreserveHomeTabFocus(
    tabsHaveFocus: Boolean,
    userFocusedTabs: Boolean,
    restoringTabFocus: Boolean = false,
): Boolean = restoringTabFocus || (tabsHaveFocus && userFocusedTabs)

internal fun homeVerticalNestedPrefetchCount(lowSpec: Boolean): Int = if (lowSpec) 1 else 3

internal fun homeHorizontalNestedPrefetchCount(lowSpec: Boolean): Int = if (lowSpec) 2 else 4

internal fun homeVerticalRowScrollDurationMs(lowSpec: Boolean): Int =
    if (lowSpec) HomeRowScrollLowSpecMs else PlexMotion.Row

private val HomeTabsHeight = 84.dp
private val HomeRowSpacing = 16.dp
private const val HeroNoBandGap = 24f

private val VerticalRowScrollTweenStandard: TweenSpec<Float> = tween(
    durationMillis = PlexMotion.Row,
    easing = PlexMotion.EnterEasing,
)
private val VerticalRowScrollTweenLowSpec: TweenSpec<Float> = tween(
    durationMillis = HomeRowScrollLowSpecMs,
    easing = PlexMotion.EnterEasing,
)

private val EmptyWatchlist: List<MediaItem> = emptyList()
private val HomeRowKey: (Int, HomeRow) -> Any = { _, row -> row.id }
private val HomeRowContentType: (Int, HomeRow) -> Any = { _, row ->
    when (row) {
        is HomeRow.Genres -> "genres"
        is HomeRow.Media -> row.row.cardStyle
        is HomeRow.Downloads -> "downloads"
    }
}
private val MediaCardKey: (Pair<String, MediaItem>) -> Any = { it.first }
private val GenreCardKey: (HomeGenre) -> Any = { it.focusKey }
private val GenreContentType: (HomeGenre) -> Any = { "genre" }

private sealed interface HomeScrollCommand {
    data object Top : HomeScrollCommand
    data class Row(val rowId: String) : HomeScrollCommand
}

@Stable
private class BooleanFlag(var value: Boolean)

private data class ContinueOptions(
    val item: MediaItem,
    val index: Int,
    val anchor: HomeFocusAnchor,
    val continueWatching: Boolean,
)

@Immutable
private data class HomeDownloadsState(
    val row: HomeRow.Downloads? = null,
    val watchlist: List<MediaItem> = emptyList(),
)

private data class RemovalRecoverySnapshot(
    val continueItems: List<MediaItem>,
    val removed: ContinueOptions?,
    val restoreAfterUndo: Boolean,
    val committed: MutationCommit?,
    val idle: Boolean,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberHomeLazyListState(): LazyListState {
    val lowSpec = isLowSpecTv()
    val prefetch = remember(lowSpec) {
        LazyListPrefetchStrategy(nestedPrefetchItemCount = homeVerticalNestedPrefetchCount(lowSpec))
    }
    return rememberLazyListState(prefetchStrategy = prefetch)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    app: PlexUiApp,
    viewModel: HomeViewModel,
    accountMenuOpen: Boolean,
    onPlay: (PlayRequest) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onExploreGenre: (HomeGenre) -> Unit,
    onSwitchServer: () -> Unit = {},
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberHomeLazyListState(),
    headerChrome: HomeHeaderChrome = remember { HomeHeaderChrome() },
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val downloadsState = remember(app) { mutableStateOf(HomeDownloadsState()) }
    HomeDownloadsBridge(app = app, target = downloadsState)
    val downloads = downloadsState.value
    val downloadsRow = downloads.row
    val band by viewModel.band.collectAsStateWithLifecycle()
    // The band's resume card is not repeated in Continue Watching (H1).
    val rows = remember(state.rows, downloadsRow, band) {
        withDownloadsRow(withoutBandResume(state.rows, band), downloadsRow)
    }
    val openDownloads = LocalOpenDownloads.current
    val hasBand = !band.isEmpty
    val tabsHaveFocus = LocalTopTabsHaveFocus.current
    val tabFocusState = LocalTopTabFocusState.current
    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    val windowHasFocus = LocalWindowInfo.current.isWindowFocused
    val mutations = app.catalogRepository.mutations
    val toast = rememberToastController()
    val scope = rememberCoroutineScope()
    val firstCard = remember { FocusRequester() }
    val firstCardAttached = remember { BooleanFlag(false) }
    val firstAction = remember { FocusRequester() }
    val bandFocus = remember(viewModel) { BandFocusState() }
    val restoreHero = remember { FocusRequester() }
    val fallback = remember { FocusRequester() }
    var options by remember { mutableStateOf<ContinueOptions?>(null) }
    var removed by remember { mutableStateOf<ContinueOptions?>(null) }
    var removalNeighbor by remember { mutableStateOf<String?>(null) }
    var restoreAfterUndo by remember { mutableStateOf(false) }
    var restoreAnchor by remember(viewModel) { mutableStateOf(viewModel.focusAnchor) }
    var restoreGeneration by remember { mutableIntStateOf(0) }
    var routeRestorePending by remember { mutableStateOf(true) }
    var railReady by remember { mutableStateOf(false) }
    var routeResumed by remember { mutableStateOf(false) }
    val focusedRowRef = remember(viewModel) { mutableStateOf(viewModel.focusAnchor?.rowId) }
    // The focused card anywhere on Home; read only via snapshotFlow / derivedStateOf in HomeHeroLayer.
    val heroFocus = remember(viewModel) { mutableStateOf(viewModel.focusAnchor) }
    // Isolated State<Boolean> objects: NEVER read .value in HomeScreen root scope!
    val focusInBandState = remember(viewModel) {
        mutableStateOf(viewModel.focusAnchor?.rowId.let { it == null || it == HomeSpotlightRow })
    }
    val inRowsState = remember(viewModel) {
        mutableStateOf(
            viewModel.focusAnchor?.rowId?.let { it != HomeSpotlightRow } ?: false,
        )
    }
    val spotlightEnterAllowed = remember(viewModel) {
        BooleanFlag(!Snapshot.withoutReadObservation { inRowsState.value })
    }
    val scrollCommands = remember(viewModel) {
        MutableSharedFlow<HomeScrollCommand>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }
    // Header layout for this screen; the focused row sits on hero.rowLine (just under the hero text).
    val windowSize = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val maxWidth = with(density) { windowSize.width.toDp() }
    val maxHeight = with(density) { windowSize.height.toDp() }
    val hero = remember(windowSize, density) {
        with(density) { heroGeometry(windowSize.width.toDp().value, windowSize.height.toDp().value) }
    }
    val rowLinePx = with(density) { hero.rowLine.dp.roundToPx() }
    val currentRows by rememberUpdatedState(rows)
    val currentHasBand by rememberUpdatedState(hasBand)
    val currentReducedMotion by rememberUpdatedState(reducedMotion)
    val currentLowSpec by rememberUpdatedState(lowSpec)
    // Read live inside long-lived collectors: Home composed while the tabs had focus
    // (returning from another tab) must still scroll once focus moves into the rows.
    val currentTabsHaveFocus by rememberUpdatedState(tabsHaveFocus)
    val currentAccountMenuOpen by rememberUpdatedState(accountMenuOpen)
    val currentRemoved by rememberUpdatedState(removed)
    val currentRestoreAfterUndo by rememberUpdatedState(restoreAfterUndo)
    val nowEpochSec = remember(state.rows) { homeBadgeNowEpochSec(System.currentTimeMillis()) }

    fun setFocusedRow(rowId: String?) {
        focusedRowRef.value = rowId
        val nowInBand = rowId == HomeSpotlightRow
        if (focusInBandState.value != nowInBand) focusInBandState.value = nowInBand
    }

    fun setInRowsState(nowInRows: Boolean) {
        if (inRowsState.value != nowInRows) inRowsState.value = nowInRows
        if (headerChrome.inRows != nowInRows) headerChrome.inRows = nowInRows
        spotlightEnterAllowed.value = !nowInRows
    }

    fun restore(anchor: HomeFocusAnchor?) {
        restoreAnchor = anchor
        routeRestorePending = true
        railReady = false
        restoreGeneration++
    }

    fun withVerticalPosition(anchor: HomeFocusAnchor): HomeFocusAnchor {
        val first = listState.firstVisibleItemIndex
        return anchor.copy(
            verticalRowId = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }?.key as? String,
            verticalOffset = listState.firstVisibleItemScrollOffset,
        )
    }

    val returnToBand = remember(firstAction, scrollCommands, headerChrome) {
        {
            setFocusedRow(HomeSpotlightRow)
            setInRowsState(false)
            runCatching { firstAction.requestFocus() }
            scrollCommands.tryEmit(HomeScrollCommand.Top)
            Unit
        }
    }

    // Up from the first row: back to the band card that last held focus, page back at the top.
    val upToBand = remember(firstAction, bandFocus, scrollCommands, headerChrome) {
        {
            setFocusedRow(HomeSpotlightRow)
            setInRowsState(false)
            val moved = bandFocus.requestLastFocused()
            if (!moved) runCatching { firstAction.requestFocus() }
            scrollCommands.tryEmit(HomeScrollCommand.Top)
            Unit
        }
    }
    val upInterceptModifier = remember(upToBand) {
        Modifier.onPreviewKeyEvent { event ->
            if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionUp) {
                upToBand()
                true
            } else {
                false
            }
        }
    }

    DisposableEffect(headerChrome, hasBand) {
        val hasPick = hasBand
        headerChrome.enterFromTabs = {
            // Down from the tabs always lands at the top of Home, whatever row was focused before
            // the user left for another tab (the stale row anchor used to block the band).
            setFocusedRow(if (hasPick) HomeSpotlightRow else currentRows.firstOrNull()?.id)
            setInRowsState(false)
            routeRestorePending = false
            scope.launch { listState.scrollToItem(0, 0) }
            runCatching { (if (hasPick) firstAction else firstCard).requestFocus() }.getOrDefault(false)
        }
        onDispose { headerChrome.enterFromTabs = null }
    }

    LaunchedEffect(viewModel) {
        if (state.hasSavedRows && !viewModel.startupPaint.drawn) {
            withFrameNanos { }
            withFrameNanos { }
        }
        if (state.hasSavedRows && !viewModel.startupPaint.firstArtworkReady) {
            withTimeoutOrNull(400L) {
                snapshotFlow { viewModel.startupPaint.firstArtworkReady }.first { it }
            }
        }
        viewModel.ensureStarted()
    }

    val rememberFocus = remember(viewModel, listState, headerChrome) {
        { anchor: HomeFocusAnchor ->
            val previousRow = focusedRowRef.value
            // Google TV header: every row (the first too) scrolls up to sit just under the hero text
            // when it takes focus; the tabs and band slide away, Up from the first row returns to the
            // band. Without a band the first row stays where it is.
            heroFocus.value = anchor
            val isRow = anchor.rowId != HomeSpotlightRow
            val nextInRows = isRow && (currentHasBand || currentRows.firstOrNull()?.id != anchor.rowId)
            val rowChanged = previousRow != anchor.rowId
            if (rowChanged && !routeRestorePending) {
                scrollCommands.tryEmit(
                    if (nextInRows) HomeScrollCommand.Row(anchor.rowId) else HomeScrollCommand.Top,
                )
            }
            setFocusedRow(anchor.rowId)
            if (!routeRestorePending) {
                setInRowsState(nextInRows)
            }
            val target = restoreAnchor
            if (!routeRestorePending || target == null || (anchor.rowId == target.rowId && anchor.key == target.key)) {
                val previousAnchor = viewModel.focusAnchor
                viewModel.focusAnchor = if (rowChanged || previousAnchor == null) {
                    withVerticalPosition(anchor)
                } else {
                    anchor.copy(
                        verticalRowId = previousAnchor.verticalRowId,
                        verticalOffset = previousAnchor.verticalOffset,
                    )
                }
            }
        }
    }

    HomeBackHandler(
        hasBand = hasBand,
        focusInBand = focusInBandState,
        tabsHaveFocus = tabsHaveFocus,
        accountMenuOpen = accountMenuOpen,
        optionsOpen = options != null,
        onReturnToBand = returnToBand,
    )

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        routeResumed = true
        restore(viewModel.focusAnchor)
        viewModel.onResume()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { routeResumed = false }

    // Undo / Retry toasts for sheet actions come from the shared runner (R5-HOLD).
    val titleActions = rememberTitleActionRunner(
        catalog = app.catalogRepository,
        toast = toast,
        onUndo = { action ->
            if (action is LibraryMutation.RemoveContinueWatching && action.key == currentRemoved?.item?.libraryRatingKey) {
                restoreAfterUndo = true
            }
        },
        onEnqueueFailed = { action ->
            if (action is LibraryMutation.RemoveContinueWatching) {
                currentRemoved?.anchor?.let(::restore)
                removed = null
            }
        },
    )

    val continueRow = state.rows.firstOrNull { it.id == PlexServerApi.ROW_CONTINUE_WATCHING } as? HomeRow.Media
    val continueItems = continueRow?.row?.items.orEmpty()
    // The row as shown: without the band's resume card, so indexes match what the viewer saw.
    val shownContinueItems = (rows.firstOrNull { it.id == PlexServerApi.ROW_CONTINUE_WATCHING } as? HomeRow.Media)
        ?.row?.items.orEmpty()
    val currentContinueItems by rememberUpdatedState(continueItems)
    val currentShownContinueItems by rememberUpdatedState(shownContinueItems)
    LaunchedEffect(mutations) {
        combine(
            snapshotFlow { Triple(currentContinueItems, currentRemoved, currentRestoreAfterUndo) },
            mutations.state
                .map { Triple(it.failure, it.committed, it.pending == null && it.inFlight.isEmpty()) }
                .distinctUntilChanged(),
        ) { (cw, removal, afterUndo), (_, committed, idle) ->
            RemovalRecoverySnapshot(cw, removal, afterUndo, committed, idle)
        }.collect { snap ->
            val removal = snap.removed ?: return@collect
            val key = removal.item.ratingKey
            val hasCard = snap.continueItems.any { it.ratingKey == key }
            if (!hasCard && removalNeighbor == null) {
                val shown = currentShownContinueItems
                val index = removal.index.coerceAtMost(shown.lastIndex)
                val nearest = homeRowItemKeys(PlexServerApi.ROW_CONTINUE_WATCHING, shown).getOrNull(index)
                    ?.takeIf { removal.anchor.rowId != HomeSpotlightRow }
                removalNeighbor = nearest.orEmpty()
                restore(nearest?.let { removal.anchor.copy(key = it) })
            } else if (hasCard && (removalNeighbor != null || snap.restoreAfterUndo)) {
                val current = viewModel.focusAnchor
                val onNeighbor = current?.rowId == removal.anchor.rowId && current.key == removalNeighbor
                val onSpotlightFallback = removalNeighbor == "" && current?.rowId == HomeSpotlightRow
                if (snap.restoreAfterUndo || (!currentTabsHaveFocus && !currentAccountMenuOpen && (onNeighbor || onSpotlightFallback))) {
                    restore(removal.anchor)
                }
                removed = null
                removalNeighbor = null
            } else if ((snap.committed?.action as? LibraryMutation.RemoveContinueWatching)?.key == key &&
                snap.idle && !hasCard
            ) {
                removed = null
                removalNeighbor = null
            }
        }
    }

    val open = remember(onOpen, viewModel, listState) {
        { item: MediaItem ->
            viewModel.focusAnchor?.let { viewModel.focusAnchor = withVerticalPosition(it) }
            onOpen(item)
        }
    }

    val play = remember(onPlay, viewModel, listState) {
        { request: PlayRequest ->
            viewModel.focusAnchor?.let { viewModel.focusAnchor = withVerticalPosition(it) }
            viewModel.expectPlayback(request.ratingKey)
            onPlay(request)
        }
    }

    val openOptions = remember(listState) {
        { item: MediaItem, index: Int, anchor: HomeFocusAnchor, continueWatching: Boolean ->
            options = ContinueOptions(item, index, withVerticalPosition(anchor), continueWatching)
        }
    }

    val markRestored = remember { { routeRestorePending = false } }

    val openAllDownloads = remember(openDownloads, viewModel, listState) {
        {
            viewModel.focusAnchor?.let { viewModel.focusAnchor = withVerticalPosition(it) }
            openDownloads?.invoke()
            Unit
        }
    }

    LaunchedEffect(
        restoreGeneration,
        routeRestorePending,
        state.isLoading,
        rows,
        hasBand,
        tabFocusState,
        accountMenuOpen,
        options,
        routeResumed,
        windowHasFocus,
        rowLinePx,
    ) {
        if (!routeRestorePending || !routeResumed || !windowHasFocus || state.isLoading || accountMenuOpen || options != null) {
            return@LaunchedEffect
        }
        if (shouldPreserveHomeTabFocus(
                tabsHaveFocus = tabFocusState.hasFocus,
                userFocusedTabs = tabFocusState.userFocused,
                restoringTabFocus = tabFocusState.restoring,
            )
        ) {
            setInRowsState(false)
            listState.scrollToItem(0, 0)
            routeRestorePending = false
            return@LaunchedEffect
        }
        val anchor = restoreAnchor
        val rowIndex = findFocusedRowIndex(rows, anchor?.rowId)
        val hasHeaderSpacer = hasBand || rows.isNotEmpty()
        if (rowIndex >= 0 && rows[rowIndex].hasAnchor(anchor?.key)) {
            val restoredInRows = hasBand || rowIndex > 0
            setInRowsState(restoredInRows)
            setFocusedRow(rows[rowIndex].id)
            if (restoredInRows) {
                listState.scrollToItem(homeRowLazyIndex(rowIndex, hasHeaderSpacer), -rowLinePx)
            } else {
                listState.scrollToItem(0, 0)
            }
            railReady = true
            return@LaunchedEffect
        }
        setInRowsState(false)
        setFocusedRow(if (hasBand) HomeSpotlightRow else rows.firstOrNull()?.id)
        if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
            listState.scrollToItem(0, 0)
        }
        val requester = when {
            state.errorMessage != null -> fallback
            anchor?.rowId == HomeSpotlightRow && hasBand -> restoreHero
            hasBand -> firstAction
            rows.isNotEmpty() -> firstCard
            else -> fallback
        }
        var didFocus = false
        repeat(6) {
            withFrameNanos { }
            didFocus = runCatching { requester.requestFocus() }.getOrDefault(false)
            if (!didFocus && requester == restoreHero) {
                didFocus = runCatching { firstAction.requestFocus() }.getOrDefault(false)
            }
            if (didFocus) return@repeat
        }
        if (didFocus) {
            routeRestorePending = false
        }
    }

    LaunchedEffect(listState, scrollCommands, rowLinePx) {
        scrollCommands.collectLatest { command ->
            if (routeRestorePending || currentTabsHaveFocus || currentAccountMenuOpen) return@collectLatest
            val activeRows = currentRows
            if (activeRows.isEmpty()) return@collectLatest
            val hasHeaderSpacer = currentHasBand || activeRows.isNotEmpty()
            val reduced = currentReducedMotion
            val held = DpadHold.isHeld()
            val scrollSpec = if (currentLowSpec) VerticalRowScrollTweenLowSpec else VerticalRowScrollTweenStandard
            when (command) {
                HomeScrollCommand.Top -> {
                    if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) {
                        return@collectLatest
                    }
                    if (reduced || held) {
                        listState.scrollToItem(0, 0)
                    } else {
                        val headerInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == 0 }
                        if (headerInfo != null) {
                            val delta = headerInfo.offset.toFloat()
                            if (delta != 0f) {
                                listState.animateScrollBy(value = delta, animationSpec = scrollSpec)
                            }
                        } else {
                            listState.animateScrollToItem(0, 0)
                        }
                    }
                }
                is HomeScrollCommand.Row -> {
                    val rowIndex = findFocusedRowIndex(activeRows, command.rowId)
                    if (rowIndex !in activeRows.indices) return@collectLatest
                    val targetLazyIndex = homeRowLazyIndex(rowIndex, hasHeaderSpacer)
                    if (reduced) {
                        listState.scrollToItem(targetLazyIndex, -rowLinePx)
                    } else {
                        val itemInfo = listState.layoutInfo.visibleItemsInfo
                            .firstOrNull { it.index == targetLazyIndex }
                        if (itemInfo != null) {
                            if (held) {
                                listState.scrollToItem(targetLazyIndex, -rowLinePx)
                            } else {
                                val delta = (itemInfo.offset - rowLinePx).toFloat()
                                if (delta != 0f) {
                                    listState.animateScrollBy(value = delta, animationSpec = scrollSpec)
                                }
                            }
                        } else if (held) {
                            listState.scrollToItem(targetLazyIndex, -rowLinePx)
                        } else {
                            listState.animateScrollToItem(targetLazyIndex, -rowLinePx)
                        }
                    }
                }
            }
        }
    }

    val startupPaint = viewModel.startupPaint
    val onArtworkLoaded = remember(startupPaint) { startupPaint::recordArtworkLoaded }
    // Rows start below the band at rest (below the hero text when there is no band).
    val headerSpacerHeight = if (hasBand) hero.headerHeight.dp else (hero.textBottom + HeroNoBandGap).dp
    val slideHeightPx = with(density) { (HomeTabsHeight + 16.dp).toPx() }
    val row0ScrollPx = with(density) { (headerSpacerHeight - hero.rowLine.dp).coerceAtLeast(1.dp).toPx() }
    // Short-circuit before reading firstVisibleItemScrollOffset so rows 1..N trigger ZERO layer invalidations.
    val rowsProgressState = remember(listState, row0ScrollPx) {
        derivedStateOf {
            val idx = listState.firstVisibleItemIndex
            if (row0ScrollPx <= 0f) 0f
            else if (idx > 0) 1f
            else (listState.firstVisibleItemScrollOffset.toFloat() / row0ScrollPx).coerceIn(0f, 1f)
        }
    }
    val rowsProgress = remember(rowsProgressState) { { rowsProgressState.value } }
    val rowsClipPx = with(density) { (hero.rowLine.dp - 8.dp).toPx() }
    SideEffect {
        if (headerChrome.slideHeightPx != slideHeightPx) headerChrome.slideHeightPx = slideHeightPx
        if (headerChrome.row0ScrollPx != row0ScrollPx) headerChrome.row0ScrollPx = row0ScrollPx
    }

    val rowsClipModifier = remember(rowsProgress, rowsClipPx) {
        Modifier.fillMaxSize().drawWithContent {
            clipRect(top = rowsProgress() * rowsClipPx) { this@drawWithContent.drawContent() }
        }
    }
    val bandLayerModifier = remember(rowsProgress, row0ScrollPx) {
        Modifier.graphicsLayer {
            // The band rides up with the rows and fades before it reaches the hero text.
            val progress = rowsProgress()
            translationY = homeHeaderTranslationYPx(progress, row0ScrollPx)
            alpha = (1f - progress * 1.6f).coerceIn(0f, 1f)
        }
    }
    val canMoveDownToFirstCard = remember(firstCardAttached) { { firstCardAttached.value } }
    val onBandFocus = remember(rememberFocus) { { key: String -> rememberFocus(HomeFocusAnchor(HomeSpotlightRow, key)) } }
    val onBandOptions = remember(openOptions) {
        { item: MediaItem, focusKey: String, resume: Boolean ->
            openOptions(item, 0, HomeFocusAnchor(HomeSpotlightRow, focusKey), resume)
        }
    }
    val onBandFailure = remember(toast) { { message: String -> toast.show(message, assertive = true); Unit } }
    val allowBandEnter = remember(spotlightEnterAllowed) { { spotlightEnterAllowed.value } }
    val onToastFocusReleased = remember(viewModel) {
        { afterAction: Boolean ->
            if (!(afterAction && currentRestoreAfterUndo)) restore(viewModel.focusAnchor)
        }
    }

    val bottomPadding = (maxHeight - PlexDimensions.SafeTop - 150.dp).coerceAtLeast(360.dp)

    Box(
        modifier
            .fillMaxSize()
            .homeStartupPaint(startupPaint, state.hasSavedRows && state.rows.isNotEmpty()),
    ) {
        WarmHomeArtwork(app, state.server, state.warmArtwork, maxWidth, startupPaint)

        when {
            state.isLoading -> {
                SkeletonGroup {
                    Column(Modifier.padding(start = PlexDimensions.SafeHorizontal, top = hero.cardTop.dp)) {
                        Row(
                            Modifier.padding(bottom = 20.dp),
                            horizontalArrangement = Arrangement.spacedBy(BAND_GAP_DP.dp),
                        ) {
                            val cardHeight = hero.cardHeight.dp
                            SkeletonBlock(hero.resumeWidth.dp, cardHeight, radius = PlexDimensions.RadiusCard)
                            repeat(BAND_SIZE - 1) {
                                SkeletonBlock(hero.pickWidth.dp, cardHeight, radius = PlexDimensions.RadiusCard)
                            }
                        }
                        SkeletonLandscapeRow()
                    }
                }
            }
            rows.isEmpty() && !hasBand -> {
                Column(
                    Modifier.padding(
                        start = PlexDimensions.SafeHorizontal,
                        end = PlexDimensions.SafeHorizontal,
                        top = HomeTabsHeight + 28.dp,
                        bottom = 28.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        state.errorMessage ?: "Nothing to show yet on ${state.server.name}.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = PlexColors.TextMutedAA,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        KitButton(
                            if (state.errorMessage == null) "Refresh" else "Retry",
                            viewModel::loadHome,
                            modifier = Modifier.focusRequester(fallback),
                        )
                        if (state.errorMessage != null) KitButton("Switch server", onSwitchServer)
                    }
                }
            }
            else -> {
                Box(Modifier.fillMaxSize()) {
                    HomeHeroLayer(
                        app = app,
                        server = state.server,
                        band = band,
                        rows = rows,
                        focus = heroFocus,
                        geometry = hero,
                        previewsAllowedBase = routeResumed && windowHasFocus && !tabsHaveFocus && !accountMenuOpen &&
                            options == null,
                        inRowsState = inRowsState,
                        rowsProgress = rowsProgress,
                        onArtworkLoaded = onArtworkLoaded,
                    )
                    CompositionLocalProvider(LocalBringIntoViewSpec provides KeepScrollPositionSpec) {
                        LazyColumn(
                            // Rows that scroll above the focused row slide under the hero text and are
                            // clipped there (draw phase only; no layer).
                            modifier = rowsClipModifier,
                            state = listState,
                            contentPadding = PaddingValues(top = 0.dp, bottom = bottomPadding),
                        ) {
                            item(key = HomeSpotlightRow, contentType = "home_header_spacer") {
                                Spacer(Modifier.fillMaxWidth().height(headerSpacerHeight))
                            }
                            itemsIndexed(
                                items = rows,
                                key = HomeRowKey,
                                contentType = HomeRowContentType,
                            ) { rowIndex, homeRow ->
                                HomeRowRail(
                                    row = homeRow,
                                    server = state.server,
                                    app = app,
                                    nowEpochSec = nowEpochSec,
                                    firstCard = firstCard.takeIf { rowIndex == 0 },
                                    firstCardAttached = firstCardAttached.takeIf { rowIndex == 0 },
                                    anchor = restoreAnchor.takeIf {
                                        routeRestorePending && railReady && !accountMenuOpen && options == null &&
                                            it?.rowId == homeRow.id
                                    },
                                    restoreGeneration = restoreGeneration,
                                    onRestored = markRestored,
                                    onFocus = rememberFocus,
                                    onOpen = open,
                                    onPlay = play,
                                    onExploreGenre = onExploreGenre,
                                    onOptions = openOptions,
                                    onOpenDownloads = openAllDownloads,
                                    downloadWatchlist = if (homeRow is HomeRow.Downloads) downloads.watchlist else EmptyWatchlist,
                                    onArtworkLoaded = if (rowIndex == 0) onArtworkLoaded else null,
                                    modifier = Modifier
                                        .padding(bottom = HomeRowSpacing)
                                        .then(if (rowIndex == 0 && hasBand) upInterceptModifier else Modifier),
                                )
                            }
                        }
                    }

                    if (hasBand) {
                        TonightBandHeader(
                            app = app,
                            server = state.server,
                            band = band,
                            geometry = hero,
                            bandFocus = bandFocus,
                            firstAction = firstAction,
                            firstCard = firstCard.takeIf { rows.isNotEmpty() },
                            canMoveDownToFirstCard = canMoveDownToFirstCard,
                            restoreKey = restoreAnchor?.takeIf { it.rowId == HomeSpotlightRow }?.key,
                            restoreRequester = restoreHero,
                            onFocus = onBandFocus,
                            onPlay = play,
                            onOptions = onBandOptions,
                            onFailure = onBandFailure,
                            allowFocusEnter = allowBandEnter,
                            onArtworkLoaded = onArtworkLoaded,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .then(bandLayerModifier),
                        )
                    }

                    state.bannerMessage?.let { banner ->
                        HomeBanner(
                            banner = banner,
                            inRowsState = inRowsState,
                            hasBand = hasBand,
                            hero = hero,
                            modifier = Modifier.align(Alignment.TopEnd),
                        )
                    }
                }
            }
        }

        val menu = options
        TitleActionsSheet(
            target = menu?.let { TitleActionTarget(it.item, it.continueWatching) },
            onClose = { options = null },
            catalog = app.catalogRepository,
            onOpen = open,
            onPlay = play,
            runner = titleActions,
            subtitle = { formatEpisodeJoined(it.homeEpisodeCode(), it.homeTimeLeft()) },
            restoreFocus = { target ->
                // A removed card's neighbour takes focus through the removal recovery above.
                if (removed?.item != target.item && menu != null) restore(menu.anchor)
            },
            extras = { target ->
                val key = target.item.titlePlayKey()
                if (target.continueWatching && key != null && target.item.viewOffsetMs > 0) {
                    listOf(
                        OptionItem("start-over", Vocabulary.START_OVER, icon = KitIcons.StartOver) {
                            options = null
                            play(PlayRequest(key, fromStart = true))
                        },
                    )
                } else {
                    emptyList()
                }
            },
            beforeAction = { _, action ->
                if (action == TitleAction.RemoveContinueWatching) {
                    removalNeighbor = null
                    restoreAfterUndo = false
                    removed = menu
                }
            },
        )
        // Back or timeout on a focused toast returns to the card that took the removed one's place
        // (next, else previous), else the Spotlight; Undo of a removal restores its own card.
        ToastHost(
            controller = toast,
            onFocusReleased = onToastFocusReleased,
        )
    }
}

/** Delays Home's downloads/viewer fetches so T=0 cold-start artwork never contends with them. */
@Composable
private fun HomeDownloadsBridge(
    app: PlexUiApp,
    target: MutableState<HomeDownloadsState>,
) {
    var ready by remember(app) { mutableStateOf(false) }
    LaunchedEffect(app) {
        delay(HOME_DOWNLOADS_START_DELAY_MS)
        ready = true
    }
    if (!ready) return
    if (DownloadsRepository.enabled) HomeDownloadsObserver(app = app, target = target)
}

/** Computes Home's Downloads row off-main and dedupes so unchanged 15s polls cause zero recompositions. */
@Composable
private fun HomeDownloadsObserver(
    app: PlexUiApp,
    target: MutableState<HomeDownloadsState>,
) {
    val downloadsResult = rememberDownloads(app, HOME_DOWNLOADS_REFRESH_MS)
    val downloadViewer = rememberDownloadViewer(app)
    LaunchedEffect(app, downloadsResult, downloadViewer) {
        var last = target.value
        snapshotFlow { downloadsResult.value to downloadViewer.value }.collectLatest { (result, viewer) ->
            val next = withContext(Dispatchers.Default) {
                val row = (result as? DownloadsResult.Loaded)
                    ?.let { homeDownloads(it.snapshot, viewer::owns, System.currentTimeMillis()) }
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { HomeRow.Downloads(it) }
                HomeDownloadsState(
                    row = row,
                    watchlist = if (row != null) viewer.watchlist else emptyList(),
                )
            }
            if (next != last) {
                last = next
                target.value = next
            }
        }
    }
}

/** Isolated BackHandler so flipping [focusInBand] never recomposes [HomeScreen]. */
@Composable
private fun HomeBackHandler(
    hasBand: Boolean,
    focusInBand: State<Boolean>,
    tabsHaveFocus: Boolean,
    accountMenuOpen: Boolean,
    optionsOpen: Boolean,
    onReturnToBand: () -> Unit,
) {
    BackHandler(
        enabled = homeBackAction(
            hasBand = hasBand,
            outsideBand = !focusInBand.value,
            tabsHaveFocus = tabsHaveFocus,
            accountMenuOpen = accountMenuOpen,
            optionsOpen = optionsOpen,
        ) == HomeBackAction.ReturnToBand,
        onBack = onReturnToBand,
    )
}

/** Isolated banner so flipping [inRowsState] never recomposes [HomeScreen]. */
@Composable
private fun HomeBanner(
    banner: String,
    inRowsState: State<Boolean>,
    hasBand: Boolean,
    hero: HeroGeometry,
    modifier: Modifier = Modifier,
) {
    val inRows = inRowsState.value
    Text(
        banner,
        style = MaterialTheme.typography.labelMedium,
        color = PlexColors.TextMutedAA,
        modifier = modifier.padding(
            top = if (inRows || !hasBand) PlexDimensions.SafeTop else (hero.cardTop + hero.cardHeight).dp + 2.dp,
            end = PlexDimensions.SafeHorizontal,
        ),
    )
}

private fun HomeRow.hasAnchor(key: String?): Boolean = when (this) {
    is HomeRow.Media -> key in homeRowItemKeys(id, row.items)
    is HomeRow.Genres -> genres.any { it.focusKey == key }
    is HomeRow.Downloads -> key in downloadsRowKeys(id, items)
}

private val HomeGenre.focusKey: String get() = "${sectionId}_${genreId}"

private fun homeCardSubtitle(item: MediaItem): String? =
    formatEpisodeJoined(item.homeEpisodeCode(), item.title.takeIf { item.isEpisode })

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeRowRail(
    row: HomeRow,
    server: SelectedServer,
    app: PlexUiApp,
    nowEpochSec: Long,
    firstCard: FocusRequester?,
    firstCardAttached: BooleanFlag?,
    anchor: HomeFocusAnchor?,
    restoreGeneration: Int,
    onRestored: () -> Unit,
    onFocus: (HomeFocusAnchor) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onPlay: (PlayRequest) -> Unit,
    onExploreGenre: (HomeGenre) -> Unit,
    onOptions: (MediaItem, Int, HomeFocusAnchor, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onArtworkLoaded: ((DataSource) -> Unit)? = null,
    onOpenDownloads: () -> Unit = {},
    downloadWatchlist: List<MediaItem> = EmptyWatchlist,
) {
    val lowSpec = isLowSpecTv()
    val nestedPrefetch = homeHorizontalNestedPrefetchCount(lowSpec)
    val listState = rememberLazyListState(
        prefetchStrategy = remember(nestedPrefetch) { LazyListPrefetchStrategy(nestedPrefetch) },
    )
    val requester = remember { FocusRequester() }
    val bringIntoViewSpec = remember { RowPivotBringIntoViewSpec() }
    val keys = remember(row) {
        when (row) {
            is HomeRow.Media -> homeRowItemKeys(row.id, row.row.items)
            is HomeRow.Genres -> row.genres.map { it.focusKey }
            is HomeRow.Downloads -> downloadsRowKeys(row.id, row.items)
        }
    }

    LaunchedEffect(anchor, restoreGeneration, keys) {
        if (anchor == null) return@LaunchedEffect
        val index = keys.indexOf(anchor.key)
        if (index < 0) return@LaunchedEffect
        val first = keys.indexOf(anchor.horizontalItemKey).takeIf { it >= 0 } ?: anchor.horizontalIndex
        listState.scrollToItem(first.coerceIn(0, index), anchor.horizontalOffset)
        val layout = listState.layoutInfo
        val visible = layout.visibleItemsInfo.any {
            it.index == index && it.offset + it.size > layout.viewportStartOffset &&
                it.offset < layout.viewportEndOffset
        }
        if (!visible) listState.scrollToItem(index)
        bringIntoViewSpec.suppressed = true
        try {
            repeat(5) {
                withFrameNanos { }
                if (runCatching { requester.requestFocus() }.getOrDefault(false)) {
                    onRestored()
                    return@LaunchedEffect
                }
            }
        } finally {
            bringIntoViewSpec.suppressed = false
        }
    }

    val anchorFor = remember(row.id, keys, listState) {
        { key: String, itemIndex: Int ->
            val first = listState.firstVisibleItemIndex
            HomeFocusAnchor(
                rowId = row.id,
                key = key,
                horizontalIndex = first,
                horizontalOffset = listState.firstVisibleItemScrollOffset,
                horizontalItemKey = keys.getOrNull(first),
                itemIndex = itemIndex,
            )
        }
    }

    when (row) {
        is HomeRow.Media -> {
            val density = LocalDensity.current
            val isLandscape = row.row.cardStyle == CardStyle.LANDSCAPE_16_9
            val posterWidthPx = with(density) { PosterCardWidth.roundToPx() }
            val posterHeightPx = with(density) { PosterCardHeight.roundToPx() }
            val continueWidthPx = with(density) { HomeContinueWidth.roundToPx() }
            val continueHeightPx = with(density) { HomeContinueHeight.roundToPx() }
            val prefetchWidthPx = if (isLandscape) continueWidthPx else posterWidthPx
            val prefetchHeightPx = if (isLandscape) continueHeightPx else posterHeightPx
            val prefetchImageUrl = remember(server, isLandscape, posterWidthPx, posterHeightPx) {
                { entry: Pair<String, MediaItem> ->
                    val item = entry.second
                    if (isLandscape) {
                        homeImageUrl(server, item.landscapePath, HomeContinueImageWidth, HomeContinueImageHeight)
                    } else {
                        homeImageUrl(server, item.posterPath, posterWidthPx, posterHeightPx)
                    }
                }
            }
            // The disambiguated key remains stable if Plex repeats a rating key in a hub.
            val cards = remember(row, keys) { keys.zip(row.row.items) }
            val cardContentType = remember(row.row.cardStyle) { { _: Pair<String, MediaItem> -> row.row.cardStyle } }
            PosterRow(
                title = row.title,
                items = cards,
                key = MediaCardKey,
                listState = listState,
                contentType = cardContentType,
                bringIntoViewSpec = bringIntoViewSpec,
                prefetchImageUrl = prefetchImageUrl,
                prefetchWidthPx = prefetchWidthPx,
                prefetchHeightPx = prefetchHeightPx,
                modifier = modifier,
            ) { index, (key, item) ->
                if (index == 0 && firstCardAttached != null) {
                    DisposableEffect(firstCardAttached) {
                        firstCardAttached.value = true
                        onDispose { firstCardAttached.value = false }
                    }
                }
                val continueWatching = row.kind == HomeMediaRowKind.CONTINUE_WATCHING
                val playKey = item.playableKey().takeIf { continueWatching }
                val cardModifier = remember(index, key, firstCard, anchor?.key, requester, onFocus, anchorFor) {
                    var m: Modifier = Modifier
                    if (index == 0 && firstCard != null) m = m.focusRequester(firstCard)
                    if (key == anchor?.key) m = m.focusRequester(requester)
                    m.onFocusChanged { if (it.isFocused) onFocus(anchorFor(key, index)) }
                }
                val action = remember(playKey, item, onOpen, onPlay) {
                    { if (playKey == null) onOpen(item) else onPlay(PlayRequest(playKey)) }
                }
                val subtitle = remember(row.groupLabels, item) {
                    row.groupLabels[item.ratingKey] ?: homeCardSubtitle(item)
                }
                val watched = item.watchState is WatchState.Watched
                val notOnServer = item.availability is MediaAvailability.NotInLibrary
                // Hold OK / Menu opens the shared title sheet on every card (R5-HOLD).
                val optionsHandler = remember(item, index, key, continueWatching, onOptions, anchorFor) {
                    { onOptions(item, index, anchorFor(key, index), continueWatching) }
                }
                when (row.row.cardStyle) {
                    CardStyle.LANDSCAPE_16_9 -> {
                        val imageUrl = remember(server, item.landscapePath) {
                            homeImageUrl(server, item.landscapePath, HomeContinueImageWidth, HomeContinueImageHeight)
                        }
                        if (continueWatching) {
                            HomeContinueCard(
                                item = item,
                                server = server,
                                imageUrl = imageUrl,
                                onClick = action,
                                onOptions = optionsHandler,
                                modifier = cardModifier,
                                onArtworkLoaded = onArtworkLoaded,
                            )
                        } else {
                            val timeLeftLabel = remember(item) { item.homeTimeLeft() }
                            val episodeCodeLabel = remember(item) { item.homeEpisodeCode() }
                            LandscapeCard(
                                title = item.primaryTitle,
                                subtitle = subtitle,
                                imageUrl = imageUrl,
                                width = HomeContinueWidth,
                                height = HomeContinueHeight,
                                modifier = cardModifier,
                                onClick = action,
                                watched = watched,
                                onOptions = optionsHandler,
                                notOnServer = notOnServer,
                                progressFraction = item.progressFraction,
                                timeLeftLabel = timeLeftLabel,
                                episodeCodeLabel = episodeCodeLabel,
                                onArtworkLoaded = onArtworkLoaded,
                            )
                        }
                    }
                    CardStyle.POSTER_2_3 -> {
                        val imageUrl = remember(server, item.posterPath, posterWidthPx, posterHeightPx) {
                            homeImageUrl(server, item.posterPath, posterWidthPx, posterHeightPx)
                        }
                        val badgeLabel = remember(item, row.kind, nowEpochSec) {
                            homeBadgeLabel(item, row.kind, nowEpochSec)
                        }
                        PosterCard(
                            title = item.primaryTitle,
                            subtitle = subtitle,
                            imageUrl = imageUrl,
                            modifier = cardModifier,
                            onClick = action,
                            onOptions = optionsHandler,
                            watched = watched,
                            notOnServer = notOnServer,
                            progressFraction = item.progressFraction,
                            badgeLabel = badgeLabel,
                            onArtworkLoaded = onArtworkLoaded,
                        )
                    }
                }
            }
        }
        is HomeRow.Downloads -> DownloadsHomeRail(
            app = app,
            server = server,
            title = row.title,
            items = row.items,
            keys = keys,
            watchlist = downloadWatchlist,
            listState = listState,
            bringIntoViewSpec = bringIntoViewSpec,
            modifier = modifier,
            onOpen = onOpen,
            onOpenAll = onOpenDownloads,
            cardModifier = { index, key ->
                if (index == 0 && firstCardAttached != null) {
                    DisposableEffect(firstCardAttached) {
                        firstCardAttached.value = true
                        onDispose { firstCardAttached.value = false }
                    }
                }
                remember(index, key, firstCard, anchor?.key, requester, onFocus, anchorFor) {
                    var m: Modifier = Modifier
                    if (index == 0 && firstCard != null) m = m.focusRequester(firstCard)
                    if (key == anchor?.key) m = m.focusRequester(requester)
                    m.onFocusChanged { if (it.isFocused) onFocus(anchorFor(key, index)) }
                }
            },
        )
        is HomeRow.Genres -> {
            val art = remember(app, server) { GenreTileArt(app.catalogRepository, server) }
            PosterRow(
                title = row.title,
                items = row.genres,
                key = GenreCardKey,
                listState = listState,
                contentType = GenreContentType,
                bringIntoViewSpec = bringIntoViewSpec,
                modifier = modifier,
            ) { index, genre ->
                if (index == 0 && firstCardAttached != null) {
                    DisposableEffect(firstCardAttached) {
                        firstCardAttached.value = true
                        onDispose { firstCardAttached.value = false }
                    }
                }
                val cardModifier = remember(index, genre.focusKey, firstCard, anchor?.key, requester, onFocus, anchorFor) {
                    var m: Modifier = Modifier
                    if (index == 0 && firstCard != null) m = m.focusRequester(firstCard)
                    if (genre.focusKey == anchor?.key) m = m.focusRequester(requester)
                    m.onFocusChanged { if (it.isFocused) onFocus(anchorFor(genre.focusKey, index)) }
                }
                val clickGenre = remember(genre, onExploreGenre) { { onExploreGenre(genre) } }
                GenreTile(
                    name = genre.title,
                    index = index,
                    onClick = clickGenre,
                    art = art,
                    sectionId = genre.sectionId,
                    genreId = genre.genreId,
                    modifier = cardModifier,
                )
            }
        }
    }
}
