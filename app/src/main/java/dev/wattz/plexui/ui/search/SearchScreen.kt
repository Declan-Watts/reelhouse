package dev.wattz.plexui.ui.search

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.WatchState
import dev.wattz.plexui.data.applyMutationOverlay
import dev.wattz.plexui.ui.LocalShellState
import dev.wattz.plexui.ui.LocalTopTabsHaveFocus
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.browse.LocalBrowseNavigation
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.home.cardImageUrl
import dev.wattz.plexui.ui.kit.Chip
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.TitleActionTarget
import dev.wattz.plexui.ui.kit.TitleActionsSheet
import dev.wattz.plexui.ui.kit.PosterCard
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatEpisodeCode
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

private val SearchPaneGap = 30.dp
private val SearchPosterHeight = SearchPosterWidth * 1.5f
private val SearchRowGap = 10.dp
private val RecentChipsPadding = PaddingValues(vertical = 4.dp)

/** Stable, pruned holder for result-item [FocusRequester]s so child rows stay skippable and bounded. */
@Stable
internal class FocusRequesterStore {
    private val map = HashMap<String, FocusRequester>()

    val size: Int get() = map.size

    operator fun get(key: String): FocusRequester? = map[key]

    fun getOrPut(key: String): FocusRequester = map.getOrPut(key) { FocusRequester() }

    fun retainAll(activeKeys: Set<String>) {
        map.keys.retainAll(activeKeys)
    }
}

/**
 * Search tab (S1 keyboard beside results, S2 best match first). The letter grid on the left is
 * the first path; OK on the query line opens the system keyboard or voice. Results on the right:
 * best match, then one row (On your server | Not on your server). Typing dims the old results to
 * 60% until the new ones land; no skeletons. [onPlay] runs Resume/Play from the best match.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchScreen(
    app: PlexUiApp,
    server: SelectedServer,
    onOpen: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
    onPlay: ((PlayRequest) -> Unit)? = null,
) {
    key(server.id) {
        val vm: SearchViewModel = viewModel(
            key = "search_${server.id}",
            factory = SearchViewModel.factory(app.catalogRepository, app.sessionStore),
        )
        val state by vm.uiState.collectAsStateWithLifecycle()
        val recentSearches by vm.recentSearches.collectAsStateWithLifecycle()
        val navigate = LocalBrowseNavigation.current
        val shellState = LocalShellState.current
        val tabsHaveFocus = LocalTopTabsHaveFocus.current
        val keyboard = LocalSoftwareKeyboardController.current
        val reducedMotion = rememberReducedMotion()
        val lowSpec = isLowSpecTv()
        val scrollState = rememberScrollState()
        val scrollThresholdPx = with(LocalDensity.current) { 8.dp.roundToPx() }

        val field = rememberTextFieldState(initialText = state.query)
        val fieldFocus = remember { FocusRequester() }
        val resultsFocus = remember { FocusRequester() }
        val keyRequesters = remember {
            ALL_SEARCH_KEYS.associate { it.id to FocusRequester() }
        }
        val resultFocusRequesters = remember { FocusRequesterStore() }
        var lastKeyId by rememberSaveable { mutableStateOf(SEARCH_FIRST_KEY) }
        var editing by remember { mutableStateOf(false) }
        var resultsHaveFocus by remember { mutableStateOf(false) }
        var pendingFocusFirstResult by remember { mutableStateOf(false) }
        var pendingRestoreFocus by remember { mutableStateOf(false) }
        val focusedScope = remember { MutableStateFlow<SearchScope?>(null) }
        // The open Hold OK sheet: result key (for focus) and title.
        var options by remember { mutableStateOf<Pair<String, MediaItem>?>(null) }
        val openOptions: (String, MediaItem) -> Unit = remember { { itemKey, item -> options = itemKey to item } }
        val imeVisible = WindowInsets.isImeVisible
        var imeWasVisible by remember { mutableStateOf(false) }

        fun focusLastKey(): Boolean = runCatching { keyRequesters.getValue(lastKeyId).requestFocus() }.getOrDefault(false)

        LaunchedEffect(scrollState, scrollThresholdPx) {
            snapshotFlow { scrollState.value > scrollThresholdPx }
                .collect { shellState.headerScrolled = it }
        }

        LaunchedEffect(field) {
            snapshotFlow { field.text.toString() }
                .collect { text -> if (text != vm.uiState.value.query) vm.onQueryChanged(text) }
        }

        LaunchedEffect(state.query) {
            if (field.text.toString() != state.query) field.setTextAndPlaceCursorAtEnd(state.query)
        }

        // Scope chips follow focus after the settle without recomposing SearchScreen on glide.
        LaunchedEffect(focusedScope, vm) {
            focusedScope.collectLatest { target ->
                if (target == null) return@collectLatest
                delay(PlexMotion.Settle.toLong())
                vm.setScope(target)
            }
        }

        // The system keyboard closing (Back or Search) hands focus to the results (S1 f4).
        LaunchedEffect(imeVisible) {
            if (imeVisible) {
                imeWasVisible = true
            } else if (imeWasVisible) {
                imeWasVisible = false
                if (editing) {
                    editing = false
                    if (vm.uiState.value.trimmedQuery.isNotEmpty()) pendingFocusFirstResult = true
                }
            }
        }

        LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
            vm.loadDiscovery(forceTrending = false)
            if (vm.focusedResultKey != null && !tabsHaveFocus) pendingRestoreFocus = true
        }

        val view = state.view
        // Sheet actions (mark watched, ...) show at once on the result cards (R5-HOLD).
        val mutationState by app.catalogRepository.mutations.state.collectAsStateWithLifecycle()
        val serverItems = remember((view.server as? SourceDisplayState.Loaded)?.items, mutationState) {
            applyMutationOverlay((view.server as? SourceDisplayState.Loaded)?.items.orEmpty(), mutationState)
        }
        val catalogItems = (view.catalog as? SourceDisplayState.Loaded)?.items.orEmpty()
        val waitingFirst = view.server == SourceDisplayState.Loading && view.catalog == SourceDisplayState.Loading
        val showDiscovery = state.trimmedQuery.isEmpty() || waitingFirst
        val dimmed = searchResultsDimmed(state.trimmedQuery, state.shownQuery, view.isUpdating) || (state.trimmedQuery.isNotEmpty() && waitingFirst)
        val updating = dimmed || (state.trimmedQuery.isNotEmpty() &&
            (view.server == SourceDisplayState.Loading || view.catalog == SourceDisplayState.Loading))
        val layout = remember(state.shownQuery, serverItems, catalogItems) {
            layoutSearchResults(state.shownQuery, serverItems, catalogItems)
        }
        val activeResultKeys = remember(state.trending, layout) {
            buildSet {
                state.trending.forEach { add(searchResultItemKey("trending", it)) }
                layout.best?.let { add(searchResultItemKey("best", it)) }
                layout.server.forEach { add(searchResultItemKey("server", it)) }
                layout.catalog.forEach { add(searchResultItemKey("catalog", it)) }
            }
        }
        LaunchedEffect(activeResultKeys) {
            resultFocusRequesters.retainAll(activeResultKeys)
        }
        val dimAlpha = animateFloatAsState(
            targetValue = if (dimmed) PlexMotion.DimAlpha else 1f,
            animationSpec = tween(if (reducedMotion || lowSpec) 0 else PlexMotion.SwapIn, easing = LinearEasing),
            label = "searchDim",
        )
        val submitFocusReady = isSubmitFocusReady(state.staged, state.activeSearchSeq, state.submittedSearchSeq, state.scope)

        LaunchedEffect(pendingFocusFirstResult, submitFocusReady, state.staged, state.scope) {
            if (!pendingFocusFirstResult) return@LaunchedEffect
            if (submitFocusReady || (state.submittedSearchSeq == 0L && !dimmed)) {
                withFrameNanos {}
                pendingFocusFirstResult = false
                runCatching { resultsFocus.requestFocus() }
            }
        }

        LaunchedEffect(pendingRestoreFocus, serverItems.size, catalogItems.size, state.trending.size) {
            if (!pendingRestoreFocus || tabsHaveFocus) return@LaunchedEffect
            val requester = vm.focusedResultKey?.let { resultFocusRequesters[it] }
            withFrameNanos {}
            pendingRestoreFocus = false
            if (requester == null || !runCatching { requester.requestFocus() }.getOrDefault(false)) {
                runCatching { resultsFocus.requestFocus() }
            }
        }

        // Back from the results returns to the letter grid on the last key used, then the tab.
        // (The system keyboard takes Back first while it is up, so no IME check is needed.)
        BackHandler(enabled = resultsHaveFocus && options == null) { focusLastKey() }

        val openItem: (String, MediaItem) -> Unit = { itemKey, item ->
            editing = false
            keyboard?.hide()
            vm.recordFocusedResult(itemKey)
            vm.recordResultOpened()
            onOpen(item)
        }
        val runBest: (String, MediaItem) -> Unit = { itemKey, item ->
            val action = bestMatchAction(item)
            val play = onPlay
            if (action.playKey != null && play != null) {
                vm.recordFocusedResult(itemKey)
                vm.recordResultOpened()
                play(PlayRequest(action.playKey))
            } else {
                openItem(itemKey, item)
            }
        }
        // Voice: resolve off the main thread so Search tab open never stalls on PackageManager IPC.
        val context = LocalContext.current
        val voiceAvailable by produceState(initialValue = false, context) {
            value = withContext(Dispatchers.IO) {
                context.packageManager
                    .queryIntentActivities(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH), 0)
                    .isNotEmpty()
            }
        }
        val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
            val spoken = voiceSearchQuery(result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS))
                ?: return@rememberLauncherForActivityResult
            field.setTextAndPlaceCursorAtEnd(spoken)
            vm.submitQuery(spoken)
            pendingFocusFirstResult = true
        }
        val pressKey: (SearchKey) -> Unit = { key ->
            lastKeyId = key.id
            if (key.kind == SearchKeyKind.Voice) {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, SearchCopy.VOICE_PROMPT)
                try {
                    voice.launch(intent)
                } catch (_: ActivityNotFoundException) {
                    // The recognizer went away since we looked; the grid still works.
                }
            } else {
                val next = applySearchKey(field.text.toString(), key)
                if (next != field.text.toString()) field.setTextAndPlaceCursorAtEnd(next)
            }
        }

        Row(
            modifier = modifier
                .fillMaxSize()
                .imePadding()
                // Down from the tabs lands on the letter grid (the last key used), not a result.
                .focusProperties {
                    onEnter = {
                        if (requestedFocusDirection == FocusDirection.Down) focusLastKey()
                    }
                }
                .focusGroup()
                .padding(start = PlexDimensions.SafeHorizontal, end = PlexDimensions.SafeHorizontal, top = 16.dp),
        ) {
            Column(modifier = Modifier.width(SearchLeftWidth)) {
                SearchField(
                    field = field,
                    focus = fieldFocus,
                    editing = editing,
                    onEdit = {
                        editing = true
                        keyboard?.show()
                    },
                    onLeave = {
                        editing = false
                        keyboard?.hide()
                    },
                    onSubmit = {
                        editing = false
                        keyboard?.hide()
                        val submitted = field.text.toString()
                        vm.submitQuery(submitted)
                        if (submitted.isNotBlank()) pendingFocusFirstResult = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                // Always shown: WindowInsets.isImeVisible defaults to true until the window sends
                // insets, which this activity never gets on some Google TVs, so hiding on it lost the grid.
                // The system keyboard covers the screen when it is up anyway.
                Spacer(Modifier.height(14.dp))
                SearchKeyboard(
                    keyRequesters = keyRequesters,
                    rightTarget = resultsFocus,
                    onKey = pressKey,
                    onKeyFocused = { lastKeyId = it.id },
                    modifier = Modifier.fillMaxWidth(),
                    voiceAvailable = voiceAvailable,
                    reducedMotion = reducedMotion,
                    lowSpec = lowSpec,
                )
            }
            Spacer(Modifier.width(SearchPaneGap))
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Row(
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchScope.entries.forEach { option ->
                        Chip(
                            label = option.label,
                            selected = state.scope == option,
                            onClick = { vm.setScope(option) },
                            modifier = Modifier.onFocusChanged { focus ->
                                if (focus.isFocused) focusedScope.value = option
                                else if (focusedScope.value == option) focusedScope.value = null
                            },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    if (updating) {
                        Text(
                            text = SearchCopy.UPDATING,
                            style = MaterialTheme.typography.bodyMedium,
                            color = PlexColors.TextMutedAA,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .onFocusChanged { resultsHaveFocus = it.hasFocus }
                        .focusRequester(resultsFocus)
                        // Left from the first result column returns to the last key used.
                        .focusProperties {
                            onExit = {
                                if (requestedFocusDirection == FocusDirection.Left) focusLastKey()
                            }
                        }
                        .focusGroup()
                        .graphicsLayer {
                            alpha = dimAlpha.value
                            compositingStrategy = CompositingStrategy.ModulateAlpha
                        }
                        .verticalScroll(scrollState)
                        .padding(bottom = PlexDimensions.SafeTop),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    val trendingRow: @Composable () -> Unit = {
                        TrendingSection(
                            state = state.trendingState,
                            server = server,
                            resultFocusRequesters = resultFocusRequesters,
                            onRetry = vm::retryTrending,
                            onFocusItem = vm::recordFocusedResult,
                            onOpenItem = openItem,
                            onOptions = openOptions,
                        )
                    }
                    when {
                        showDiscovery -> {
                            if (recentSearches.isNotEmpty()) {
                                RecentSearches(
                                    recent = recentSearches,
                                    onPick = { recent ->
                                        editing = false
                                        keyboard?.hide()
                                        vm.selectRecentSearch(recent)
                                        pendingFocusFirstResult = true
                                    },
                                    onClear = {
                                        vm.clearRecentSearches()
                                        focusLastKey()
                                    },
                                )
                            }
                            trendingRow()
                        }

                        view.bothLoadedAndEmpty -> {
                            NoResults(
                                query = state.trimmedQuery,
                                scope = state.scope,
                                suggestion = remember(state.trimmedQuery, recentSearches, state.trending) {
                                    didYouMean(state.trimmedQuery, recentSearches + state.trending.map { it.primaryTitle })
                                },
                                onShowAll = { vm.setScope(SearchScope.All) },
                                onSuggestion = { suggestion ->
                                    vm.selectRecentSearch(suggestion)
                                    pendingFocusFirstResult = true
                                },
                                onBrowse = { navigate.open(null) },
                            )
                            trendingRow()
                        }

                        else -> {
                            layout.best?.let { best ->
                                val itemKey = searchResultItemKey("best", best)
                                val requester = remember(itemKey) { resultFocusRequesters.getOrPut(itemKey) }
                                val action = remember(best) { bestMatchAction(best) }
                                SearchBestMatchCard(
                                    item = best,
                                    onServer = best.isInLibrary,
                                    action = action,
                                    server = server,
                                    onFocus = { vm.recordFocusedResult(itemKey) },
                                    onClick = { runBest(itemKey, best) },
                                    onOptions = { options = itemKey to best },
                                    modifier = Modifier.focusRequester(requester),
                                )
                            }
                            ResultsRow(
                                serverState = view.server,
                                catalogState = view.catalog,
                                server = server,
                                serverItems = layout.server,
                                catalogItems = layout.catalog,
                                resultFocusRequesters = resultFocusRequesters,
                                onRetry = vm::retry,
                                onFocusItem = vm::recordFocusedResult,
                                onOpenItem = openItem,
                                onOptions = openOptions,
                            )
                            val unknownSample = catalogItems.firstOrNull { it.availability is MediaAvailability.Unknown }
                            if (view.catalogHasUnknownAvailability && unknownSample != null) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Text(
                                        text = if (state.availabilityRetrying) Vocabulary.CHECKING_YOUR_SERVER else Vocabulary.COULDNT_CHECK_YOUR_SERVER,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = PlexColors.TextMutedAA,
                                    )
                                    // Stays mounted while retrying so focus is not dropped.
                                    KitButton(
                                        label = Vocabulary.RETRY,
                                        variant = KitButtonVariant.Ghost,
                                        enabled = !state.availabilityRetrying,
                                        onClick = { vm.retryAvailability(unknownSample) },
                                    )
                                }
                            }
                            if (view.atCap) {
                                Text(
                                    text = SearchCopy.capNote(SEARCH_RESULT_LIMIT),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = PlexColors.TextMutedAA,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        }
                    }
                }
            }
        }

        val open = options
        TitleActionsSheet(
            target = open?.let { TitleActionTarget(it.second) },
            onClose = { options = null },
            catalog = app.catalogRepository,
            onOpen = { item -> open?.let { openItem(it.first, item) } },
            onPlay = onPlay?.let { play ->
                { request: PlayRequest ->
                    open?.let { vm.recordFocusedResult(it.first) }
                    vm.recordResultOpened()
                    play(request)
                }
            },
            subtitle = ::searchCardSubtitle,
            restoreFocus = { open?.let { runCatching { resultFocusRequesters[it.first]?.requestFocus() } } },
            extras = { target ->
                val action = bestMatchAction(target.item)
                val play = onPlay
                if (action.kind == BestActionKind.Resume && action.playKey != null && play != null) {
                    listOf(
                        OptionItem("start-over", SearchCopy.START_OVER, icon = KitIcons.StartOver) {
                            options = null
                            open?.let { vm.recordFocusedResult(it.first) }
                            play(PlayRequest(action.playKey, fromStart = true))
                        },
                    )
                } else {
                    emptyList()
                }
            },
        )
    }
}

@Composable
private fun RecentSearches(
    recent: List<String>,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SearchRowHeading(SearchCopy.RECENT, aside = null)
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = RecentChipsPadding,
            modifier = Modifier.trackDpadHold(),
        ) {
            items(recent, key = { "recent_$it" }, contentType = { "recent" }) { entry ->
                Chip(label = entry, selected = false, onClick = { onPick(entry) })
            }
            item(key = "recent_clear", contentType = "recent") {
                Chip(label = SearchCopy.CLEAR, selected = false, icon = KitIcons.Close, onClick = onClear)
            }
        }
    }
}

@Composable
private fun TrendingSection(
    state: TrendingLoadState,
    server: SelectedServer,
    resultFocusRequesters: FocusRequesterStore,
    onRetry: () -> Unit,
    onFocusItem: (String) -> Unit,
    onOpenItem: (String, MediaItem) -> Unit,
    onOptions: (String, MediaItem) -> Unit,
) {
    when (state) {
        TrendingLoadState.Loading -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SearchRowHeading(SearchCopy.TRENDING, aside = null)
            Spacer(Modifier.height(SearchPosterHeight))
        }

        TrendingLoadState.Failed -> Column(
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SearchRowHeading(SearchCopy.TRENDING, aside = null)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(SearchCopy.TRENDING_FAILED, style = MaterialTheme.typography.bodyLarge, color = PlexColors.TextMutedAA)
                KitButton(label = Vocabulary.RETRY, variant = KitButtonVariant.Secondary, onClick = onRetry)
            }
        }

        is TrendingLoadState.Loaded -> {
            if (state.items.isEmpty()) return
            // One "Not on your server" label for the row instead of a cloud on every poster (S1 f1).
            val allMissing = remember(state.items) { state.items.all { it.availability is MediaAvailability.NotInLibrary } }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SearchRowHeading(SearchCopy.TRENDING, aside = if (allMissing) Vocabulary.GROUP_NOT_ON_YOUR_SERVER else null)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(SearchRowGap),
                    modifier = Modifier.trackDpadHold(),
                ) {
                    items(state.items, key = { "${it.type}/${it.ratingKey}" }, contentType = { "poster" }) { item ->
                        val itemKey = searchResultItemKey("trending", item)
                        SearchPoster(
                            item = item,
                            server = server,
                            notOnServer = !allMissing && item.availability is MediaAvailability.NotInLibrary,
                            requester = remember(itemKey) { resultFocusRequesters.getOrPut(itemKey) },
                            onFocus = { onFocusItem(itemKey) },
                            onClick = { onOpenItem(itemKey, item) },
                            onOptions = { onOptions(itemKey, item) },
                        )
                    }
                }
            }
        }
    }
}

private sealed interface RowEntry {
    val key: String
    data class Poster(val section: String, val item: MediaItem, val label: String?, val labelIcon: Boolean) : RowEntry {
        override val key = searchResultItemKey(section, item)
    }
    data class Failure(val section: String, val label: String, val text: String) : RowEntry {
        override val key = "failed_$section"
    }
    data object Divider : RowEntry {
        override val key = "divider"
    }
}

/** One results row: On your server first, a thin divider, then Not on your server (S1 f3). */
@Composable
private fun ResultsRow(
    serverState: SourceDisplayState,
    catalogState: SourceDisplayState,
    server: SelectedServer,
    serverItems: List<MediaItem>,
    catalogItems: List<MediaItem>,
    resultFocusRequesters: FocusRequesterStore,
    onRetry: () -> Unit,
    onFocusItem: (String) -> Unit,
    onOpenItem: (String, MediaItem) -> Unit,
    onOptions: (String, MediaItem) -> Unit,
) {
    val entries = remember(serverState, catalogState, serverItems, catalogItems) {
        val serverPart: List<RowEntry> = when (serverState) {
            SourceDisplayState.Failed -> listOf(RowEntry.Failure("server", Vocabulary.GROUP_ON_YOUR_SERVER, SearchCopy.SERVER_FAILED))
            else -> serverItems.mapIndexed { i, item ->
                RowEntry.Poster("server", item, Vocabulary.GROUP_ON_YOUR_SERVER.takeIf { i == 0 }, labelIcon = false)
            }
        }
        val catalogPart: List<RowEntry> = when (catalogState) {
            SourceDisplayState.Failed -> listOf(RowEntry.Failure("catalog", Vocabulary.GROUP_NOT_ON_YOUR_SERVER, SearchCopy.CATALOG_FAILED))
            else -> catalogItems.mapIndexed { i, item ->
                RowEntry.Poster("catalog", item, Vocabulary.GROUP_NOT_ON_YOUR_SERVER.takeIf { i == 0 }, labelIcon = true)
            }
        }
        buildList {
            addAll(serverPart)
            if (serverPart.isNotEmpty() && catalogPart.isNotEmpty()) add(RowEntry.Divider)
            addAll(catalogPart)
        }
    }
    if (entries.isEmpty()) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(SearchRowGap),
        modifier = Modifier.trackDpadHold(),
    ) {
        itemsIndexed(entries, key = { _, entry -> entry.key }, contentType = { _, entry -> entry::class }) { _, entry ->
            when (entry) {
                is RowEntry.Poster -> SearchGroupSlot(entry.label, SearchPosterWidth, labelIcon = entry.labelIcon) {
                    SearchPoster(
                        item = entry.item,
                        server = server,
                        notOnServer = false,
                        requester = remember(entry.key) { resultFocusRequesters.getOrPut(entry.key) },
                        onFocus = { onFocusItem(entry.key) },
                        onClick = { onOpenItem(entry.key, entry.item) },
                        onOptions = { onOptions(entry.key, entry.item) },
                    )
                }

                is RowEntry.Failure -> Column(
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(entry.label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.TextPrimary)
                    Text(entry.text, style = MaterialTheme.typography.bodyLarge, color = PlexColors.TextMutedAA)
                    KitButton(label = Vocabulary.RETRY, variant = KitButtonVariant.Secondary, onClick = onRetry)
                }

                RowEntry.Divider -> SearchGroupDivider(SearchPosterHeight)
            }
        }
    }
}

@Composable
private fun SearchPoster(
    item: MediaItem,
    server: SelectedServer,
    notOnServer: Boolean,
    requester: FocusRequester,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onOptions: () -> Unit,
) {
    PosterCard(
        title = searchCardTitle(item),
        subtitle = searchCardSubtitle(item),
        imageUrl = cardImageUrl(server, item.posterPath, SearchPosterWidth, SearchPosterHeight),
        onClick = onClick,
        onFocus = onFocus,
        onOptions = onOptions,
        watched = item.watchState == WatchState.Watched,
        progressFraction = item.progressFraction,
        notOnServer = notOnServer,
        badgeLabel = searchCardBadgeLabel(item),
        width = SearchPosterWidth,
        reserveSubtitleLine = true,
        modifier = Modifier.focusRequester(requester),
    )
}

/** No matches: one plain sentence, a way out, and Trending stays under it (S1 f5). */
@Composable
private fun NoResults(
    query: String,
    scope: SearchScope,
    suggestion: String?,
    onShowAll: () -> Unit,
    onSuggestion: (String) -> Unit,
    onBrowse: () -> Unit,
) {
    Column(
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(SearchCopy.noMatches(query, scope), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, color = PlexColors.TextPrimary)
        Text(SearchCopy.NO_MATCHES_LINE, style = MaterialTheme.typography.titleMedium, color = PlexColors.TextSoft)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (scope != SearchScope.All) {
                Chip(label = SearchCopy.SHOW_ALL, selected = false, onClick = onShowAll)
            }
            if (suggestion != null) {
                Text(SearchCopy.DID_YOU_MEAN, style = MaterialTheme.typography.titleMedium, color = PlexColors.TextMutedAA)
                Chip(label = suggestion, selected = false, onClick = { onSuggestion(suggestion) })
            }
            Chip(label = SearchCopy.BROWSE_GENRES, selected = false, onClick = onBrowse)
        }
    }
}

internal fun searchCardTitle(item: MediaItem): String =
    if (item.isEpisode && item.title.isNotBlank()) item.title else item.primaryTitle

internal fun searchCardBadgeLabel(item: MediaItem): String? =
    if (item.isEpisode) "Episode" else null

internal fun searchCardSubtitle(item: MediaItem): String? {
    val lower = item.type.lowercase()
    if (lower == "episode") {
        val code = formatEpisodeCode(item.seasonNumber, item.episodeNumber)
        val show = item.showTitle?.takeIf { it.isNotBlank() }
        val parts = listOfNotNull(code, show)
        return parts.joinToString(" · ").ifEmpty { "Episode" }
    }
    val parts = buildList {
        item.year?.let { add(it.toString()) }
        when (lower) {
            "movie" -> add("Movie")
            "show" -> add("Show")
            "season" -> add("Season")
        }
    }
    return parts.joinToString(" · ").takeIf { it.isNotEmpty() }
}
