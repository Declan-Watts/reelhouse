package dev.wattz.plexui.ui.browse

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.DiscoverGenre
import dev.wattz.plexui.data.DiscoverGenreShelf
import dev.wattz.plexui.data.DiscoverShelfContents
import dev.wattz.plexui.data.FirstCharacter
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.LibraryQuery
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.LibrarySort
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.applyMutationOverlay
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.discoverShelfItems
import dev.wattz.plexui.data.mergeBrowseGenres
import dev.wattz.plexui.data.tmdb.TmdbCard
import dev.wattz.plexui.data.tmdb.TmdbFilter
import dev.wattz.plexui.data.tmdb.TmdbGenreMap
import dev.wattz.plexui.data.tmdb.TmdbKind
import dev.wattz.plexui.data.tmdb.TmdbLibrary
import dev.wattz.plexui.data.tmdb.TmdbRow
import dev.wattz.plexui.data.tmdb.dedupeTmdbRows
import dev.wattz.plexui.data.tmdb.resolveTmdbCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal const val LOAD_MORE_RETRY_FOCUS_KEY = "browse:load-more-retry"
private const val GENRE_COUNT_PARALLEL = 6

@Immutable
internal data class GenreSectionData(
    val groups: List<GenreGroup>,
    val rawCount: Int,
)

@Immutable
internal sealed interface BrowseShelfState {
    @Immutable data object Loading : BrowseShelfState
    @Immutable data object Failed : BrowseShelfState
    @Immutable data class Loaded(val contents: DiscoverShelfContents) : BrowseShelfState
}

@Immutable
internal data class TmdbDisplayRow(
    val row: TmdbRow,
    val cards: List<TmdbCard>,
)

@Immutable
internal data class PendingFocusTarget(
    val key: String? = null,
    val index: Int? = null,
) {
    val isEmpty: Boolean get() = key == null && index == null
}

@Immutable
internal data class PrecomputedBrowseGenres(
    val sectionId: String?,
    val serverGroups: List<GenreGroup>?,
    val counts: Map<String, Int>,
    val discoverGenres: List<DiscoverGenre>?,
    val data: GenreSectionData,
    val discoverOnlyCount: Int,
)

internal fun precomputeBrowseGenres(
    sectionId: String?,
    serverGroups: List<GenreGroup>?,
    counts: Map<String, Int>,
    discoverGenres: List<DiscoverGenre>?,
): PrecomputedBrowseGenres {
    val server = orderGenresByCount(serverGroups.orEmpty(), counts)
    val merged = mergeBrowseGenres(server, discoverGenres.orEmpty())
    val data = GenreSectionData(merged, merged.size)
    return PrecomputedBrowseGenres(
        sectionId = sectionId,
        serverGroups = serverGroups,
        counts = counts,
        discoverGenres = discoverGenres,
        data = data,
        discoverOnlyCount = merged.size - (serverGroups?.size ?: 0),
    )
}

internal fun arePlexShelvesSettled(
    discoverShelves: Map<DiscoverGenreShelf, BrowseShelfState>,
    plexShelves: Boolean,
): Boolean {
    if (!plexShelves) return true
    return DiscoverGenreShelf.entries.none { shelf ->
        val state = discoverShelves[shelf]
        state == null || state == BrowseShelfState.Loading
    }
}

internal fun computeDedupedTmdbRows(
    discoverShelves: Map<DiscoverGenreShelf, BrowseShelfState>,
    tmdbRows: Map<TmdbRow, List<TmdbCard>>,
    plexShelves: Boolean,
): List<TmdbDisplayRow> {
    if (!arePlexShelvesSettled(discoverShelves, plexShelves) || tmdbRows.isEmpty()) return emptyList()
    val plexItems = if (plexShelves) {
        discoverShelves.values.flatMap { (it as? BrowseShelfState.Loaded)?.contents?.items.orEmpty() }
    } else {
        emptyList()
    }
    val ordered = TmdbRow.entries.mapNotNull { row -> tmdbRows[row]?.let { row to it } }
    return dedupeTmdbRows(plexItems, ordered).mapNotNull { (row, cards) ->
        cards.takeIf { it.isNotEmpty() }?.let { TmdbDisplayRow(row, it) }
    }
}

@Immutable
internal data class BrowseUiState(
    val sections: List<LibrarySection>? = null,
    val sectionsLoading: Boolean = true,
    val sectionsError: String? = null,
    val bar: BrowseBarState = BrowseBarState(),
    val genresBySection: Map<String, GenreSectionData> = emptyMap(),
    val genresLoading: Boolean = false,
    val genresError: String? = null,
    val discoverGenres: List<DiscoverGenre>? = null,
    val discoverGenresError: Boolean = false,
    val discoverShelves: Map<DiscoverGenreShelf, BrowseShelfState> = emptyMap(),
    /** TMDB rows that loaded with titles. A failed or empty row is simply absent. */
    val tmdbRows: Map<TmdbRow, List<TmdbCard>> = emptyMap(),
    /** Ready-to-render TMDB rows deduped against Plex shelves on Dispatchers.Default. */
    val dedupedTmdbRows: List<TmdbDisplayRow> = emptyList(),
    val plexShelvesSettled: Boolean = false,
    val tmdbLoading: Boolean = false,
    val tmdbKind: TmdbKind = TmdbKind.Movie,
    val tmdbEnabled: Boolean = false,
    /** TMDB-only genres whose rows came back empty: they fall back to the library grid. */
    val tmdbEmptySlugs: Set<String> = emptySet(),
    val showServerGenre: Boolean = false,
    val collectionsBySection: Map<String, List<MediaItem>> = emptyMap(),
    val collectionsLoading: Boolean = false,
    val collectionsError: String? = null,
    val criticSupportBySection: Map<String, Boolean> = emptyMap(),
    val page: BrowsePageState = BrowsePageState(),
    val firstCharacters: List<FirstCharacter> = emptyList(),
    val lastGenreSlugBySection: Map<String, String> = emptyMap(),
    val lastCollectionKeyBySection: Map<String, String> = emptyMap(),
    val rememberedSectionByType: Map<String, String> = emptyMap(),
    val gridVersion: Int = 0,
    /** B3: titles per server genre slug, per section. Absent until counted (or when counting failed). */
    val genreCountsBySection: Map<String, Map<String, Int>> = emptyMap(),
    val genreCountsPending: Set<String> = emptySet(),
    /** Precomputed genre order/merge cache populated off-main when inputs update. */
    val precomputedBrowseGenres: PrecomputedBrowseGenres? = null,
) {
    val activeSection: LibrarySection? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        sections?.firstOrNull { it.id == bar.sectionId } ?: sections?.firstOrNull()
    }

    val activeGenreSection: GenreSectionData? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        activeSection?.id?.let { genresBySection[it] }
    }

    val activeGenreGroup: GenreGroup? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        activeGenreSection?.let { resolveGenreGroup(it.groups, bar.genreSlug) }
    }

    val activeGenreCounts: Map<String, Int> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        activeSection?.id?.let { genreCountsBySection[it] }.orEmpty()
    }

    val genreCountsLoading: Boolean
        get() = activeSection?.id?.let { it in genreCountsPending } == true

    private val resolvedBrowseGenres: PrecomputedBrowseGenres by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val secId = activeSection?.id
        val serverGroups = activeGenreSection?.groups
        val counts = activeGenreCounts
        val cached = precomputedBrowseGenres
        if (cached != null &&
            cached.sectionId == secId &&
            cached.serverGroups === serverGroups &&
            cached.counts === counts &&
            cached.discoverGenres === discoverGenres
        ) {
            cached
        } else {
            precomputeBrowseGenres(secId, serverGroups, counts, discoverGenres)
        }
    }

    /** Server genres by title count (most first), then the Plex Discover only genres. */
    val browseGenres: GenreSectionData
        get() = resolvedBrowseGenres.data

    /** Plex Discover only genres in the grid (listed after the server genres). */
    val discoverOnlyGenreCount: Int
        get() = resolvedBrowseGenres.discoverOnlyCount

    val waitingForDiscoverGenres: Boolean get() = discoverGenres == null && !discoverGenresError

    /** Genres Plex Discover lacks (Biography, Sport, ...) get a TMDB-only genre page when TMDB is on. */
    private val tmdbOnlyGenre: DiscoverGenre? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val group = activeGenreGroup ?: return@lazy null
        if (!tmdbEnabled || waitingForDiscoverGenres || group.slug in tmdbEmptySlugs) return@lazy null
        if (TmdbGenreMap.filter(group.slug, TmdbKind.forPlexType(activeSection?.type)) == null) return@lazy null
        DiscoverGenre(group.slug, group.label, plexShelves = false)
    }

    val discoverGenre: DiscoverGenre? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val slug = activeGenreGroup?.slug ?: bar.genreSlug ?: return@lazy null
        discoverGenres?.firstOrNull { it.group.slug.equals(slug, ignoreCase = true) } ?: tmdbOnlyGenre
    }

    val catalogueGenre: DiscoverGenre? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        discoverGenre?.takeUnless { showServerGenre }
    }

    val activeCollections: List<MediaItem>? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        activeSection?.id?.let { collectionsBySection[it] }
    }

    val activeCollectionTitle: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        bar.collectionTitle?.takeIf { it.isNotBlank() }
            ?: activeCollections?.firstOrNull { it.ratingKey == bar.collectionKey }?.title
            ?: "Collection"
    }

    val activeSupportsCriticRating: Boolean
        get() = activeSection?.id?.let { criticSupportBySection[it] } ?: false

    val sectionsOfActiveType: List<LibrarySection> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val type = activeSection?.type ?: return@lazy emptyList()
        sections.orEmpty().filter { it.type.equals(type, ignoreCase = true) }
    }
}

internal class BrowseViewModel(
    private val app: PlexUiApp,
    private val server: SelectedServer,
) : ViewModel() {
    private val catalog = app.catalogRepository
    private val sessionStore = app.sessionStore

    private val _uiState = MutableStateFlow(BrowseUiState(tmdbEnabled = app.tmdbApi.enabled))
    val uiState: StateFlow<BrowseUiState> = _uiState.asStateFlow()

    // Transient UI commands live outside BrowseUiState so focus restores, rail jumps, and the
    // center big-letter overlay never trigger full-screen BrowseScreen / 28-card grid recompositions.
    private val _pendingFocus = MutableStateFlow(PendingFocusTarget())
    val pendingFocus: StateFlow<PendingFocusTarget> = _pendingFocus.asStateFlow()

    private val _railScrollIndex = MutableStateFlow<Int?>(null)
    val railScrollIndex: StateFlow<Int?> = _railScrollIndex.asStateFlow()

    private val _bigLetter = MutableStateFlow<Pair<String, Int>?>(null)
    val bigLetter: StateFlow<Pair<String, Int>?> = _bigLetter.asStateFlow()

    private var pendingExternalGenre: BrowseGenre? = null
    private var genresJob: Job? = null
    private var genresJobSection: String? = null
    private var directoryJob: Job? = null
    private var shelfScope: Pair<String, String?>? = null
    private var shelfPlexEnabled: Boolean = true
    private val shelfJobs = mutableMapOf<DiscoverGenreShelf, Job>()
    private var tmdbJob: Job? = null
    private var resolveJob: Job? = null
    private var collectionsJob: Job? = null
    private var pageJob: Job? = null
    private var loadMoreJob: Job? = null
    private var azJob: Job? = null
    private var countsJob: Job? = null
    private var bigLetterNonce = 0
    private val probedCriticSections = mutableSetOf<String>()

    private var rawPage: BrowsePageState = BrowsePageState()
    private val pageSeenKeys = HashSet<String>()
    private var pageGeneration = 0L
    private var azGeneration = 0L
    private var initializedFromPrefs = false

    private sealed interface PostTransitionWork {
        data object None : PostTransitionWork
        data class LoadDiscover(
            val scope: Pair<String, String?>,
            val genre: DiscoverGenre,
            val kind: TmdbKind,
            val filter: TmdbFilter?,
            val startShelves: Boolean,
            val alsoLoadGenresSectionId: String?,
        ) : PostTransitionWork
        data class LoadGrid(
            val sectionId: String,
            val targetLocalIndex: Int?,
            val alsoLoadCollectionsSectionId: String? = null,
        ) : PostTransitionWork
        data class LoadGenres(val sectionId: String) : PostTransitionWork
        data class LoadCollections(val sectionId: String) : PostTransitionWork
    }

    init {
        observeMutations()
        retryDiscoverGenres()
        loadSections()
    }

    private fun observeMutations() {
        viewModelScope.launch {
            catalog.mutations.state.drop(1).collect { mutationState ->
                val currentRaw = rawPage
                if (currentRaw.items.isEmpty()) return@collect
                val gen = pageGeneration
                val overlaid = withContext(Dispatchers.Default) {
                    applyMutationOverlay(currentRaw.items, mutationState)
                }
                // A load-more page may have landed meanwhile; writing this stale overlay would drop it.
                if (gen != pageGeneration || rawPage !== currentRaw) return@collect
                _uiState.update { state ->
                    if (state.page.items == overlaid) state
                    else state.copy(page = state.page.copy(items = overlaid))
                }
            }
        }
    }

    fun openExternalGenre(destination: BrowseGenre) {
        pendingExternalGenre = destination
        val sections = _uiState.value.sections
        if (sections != null) {
            applyPendingExternalGenre(sections)
        }
    }

    fun retrySections() {
        loadSections()
    }

    fun retryGenres() {
        val sec = _uiState.value.activeSection ?: return
        loadGenres(sec.id, force = true)
    }

    fun retryDiscoverGenres() {
        if (directoryJob?.isActive == true) return
        _uiState.update { it.copy(discoverGenresError = false) }
        directoryJob = viewModelScope.launch {
            val result = catalogResult {
                app.plexDiscoverApi.fetchGenreDirectory(
                    checkNotNull(sessionStore.currentAuthToken()),
                    sessionStore.getOrCreateClientId(),
                )
            }
            val loadedDiscover = result.getOrNull()
            val snapshot = _uiState.value
            val precomputed = withContext(Dispatchers.Default) {
                precomputeBrowseGenres(
                    sectionId = snapshot.activeSection?.id,
                    serverGroups = snapshot.activeGenreSection?.groups,
                    counts = snapshot.activeGenreCounts,
                    discoverGenres = loadedDiscover,
                )
            }
            _uiState.update { state ->
                val secId = state.activeSection?.id
                val cache = if (secId == precomputed.sectionId &&
                    state.activeGenreSection?.groups === precomputed.serverGroups &&
                    state.activeGenreCounts === precomputed.counts
                ) {
                    precomputed
                } else {
                    state.precomputedBrowseGenres
                }
                state.copy(
                    discoverGenres = loadedDiscover,
                    discoverGenresError = result.isFailure,
                    precomputedBrowseGenres = cache,
                )
            }
            if (_uiState.value.bar.isInGenreResults) resolveActiveBar()
        }
    }

    fun retryShelf(shelf: DiscoverGenreShelf) {
        val scope = shelfScope ?: return
        if (_uiState.value.discoverShelves[shelf] != BrowseShelfState.Failed) return
        _pendingFocus.value = PendingFocusTarget(key = "${shelf.key}:retry")
        _uiState.update {
            it.copy(
                discoverShelves = it.discoverShelves + (shelf to BrowseShelfState.Loading),
                plexShelvesSettled = false,
                dedupedTmdbRows = emptyList(),
            )
        }
        launchShelfFetch(scope, shelf)
    }

    fun focusDiscoverBack() {
        _pendingFocus.value = PendingFocusTarget(key = DISCOVER_BACK_LINK)
    }

    fun openServerGenre() {
        val current = _uiState.value
        if (current.activeGenreGroup?.tagIds.isNullOrEmpty()) return
        anchorKey = null
        _pendingFocus.value = PendingFocusTarget(index = 0)
        resolveActiveBar { state -> state.copy(showServerGenre = true) }
    }

    fun exitServerGenre() {
        cancelGridJobs()
        anchorKey = DISCOVER_SERVER_LINK
        _pendingFocus.value = PendingFocusTarget(key = DISCOVER_SERVER_LINK)
        resolveActiveBar { state ->
            state.copy(
                showServerGenre = false,
                gridVersion = state.gridVersion + 1,
            )
        }
    }

    fun retryCollections() {
        val sec = _uiState.value.activeSection ?: return
        loadCollections(sec.id, force = true)
    }

    fun retryInitialPage() {
        val currentPage = _uiState.value.page
        loadActiveGrid(
            offset = currentPage.windowOffset,
            activeLetter = currentPage.activeLetter,
            targetLocalIndex = if (currentPage.windowOffset > 0) 0 else null,
        )
    }

    fun retryLoadMore() {
        loadNextPage(fromRetry = true)
    }

    fun selectType(type: String) {
        val current = _uiState.value
        val sections = current.sections ?: return
        val targetSection = sections
            .filter { it.type.equals(type, ignoreCase = true) }
            .let { list ->
                val remembered = current.rememberedSectionByType[type.lowercase()]
                list.firstOrNull { it.id == remembered } ?: list.firstOrNull()
            } ?: return
        val supportsCritic = current.criticSupportBySection[targetSection.id] ?: false
        val nextBar = reduceBrowseBar(
            current.bar,
            BrowseBarAction.SelectType(
                type = type,
                sections = sections,
                rememberedByType = current.rememberedSectionByType,
                supportsCriticRating = supportsCritic,
            ),
        )
        applyBarChange(nextBar, rememberTypeSection = targetSection)
    }

    fun selectSection(sectionId: String) {
        val current = _uiState.value
        val target = current.sections?.firstOrNull { it.id == sectionId } ?: return
        val supportsCritic = current.criticSupportBySection[sectionId] ?: false
        val nextBar = reduceBrowseBar(
            current.bar,
            BrowseBarAction.SelectSection(sectionId, supportsCriticRating = supportsCritic),
        )
        applyBarChange(nextBar, rememberTypeSection = target)
    }

    fun selectView(view: BrowseView) {
        val nextBar = reduceBrowseBar(_uiState.value.bar, BrowseBarAction.SelectView(view))
        applyBarChange(nextBar)
    }

    fun selectSort(sort: LibrarySort) {
        val current = _uiState.value
        val nextBar = reduceBrowseBar(
            current.bar,
            BrowseBarAction.SelectSort(sort, supportsCriticRating = current.activeSupportsCriticRating),
        )
        applyBarChange(nextBar)
    }

    fun openGenre(group: GenreGroup) {
        val current = _uiState.value
        val secId = current.activeSection?.id
        anchorKey = null
        _pendingFocus.value = PendingFocusTarget(index = 0)
        val nextBar = reduceBrowseBar(current.bar, BrowseBarAction.OpenGenre(group.slug, secId))
        applyBarChange(
            nextBar = nextBar,
            extraUpdate = { state ->
                state.copy(
                    lastGenreSlugBySection = state.lastGenreSlugBySection + ((secId ?: "discover") to group.slug),
                )
            },
        )
    }

    fun toggleGenreUnwatched() {
        val nextBar = reduceBrowseBar(_uiState.value.bar, BrowseBarAction.ToggleGenreUnwatched)
        applyBarChange(nextBar)
    }

    fun exitGenre() {
        val current = _uiState.value
        val secId = current.activeSection?.id
        val restoreSlug = current.bar.genreSlug ?: secId?.let { current.lastGenreSlugBySection[it] }
        val nextBar = reduceBrowseBar(current.bar, BrowseBarAction.ExitGenre)
        anchorKey = null
        _pendingFocus.value = PendingFocusTarget(key = restoreSlug?.let { "genre:$it" })
        applyBarChange(nextBar)
    }

    fun openCollection(collection: MediaItem) {
        val current = _uiState.value
        val secId = current.activeSection?.id ?: return
        anchorKey = null
        _pendingFocus.value = PendingFocusTarget(index = 0)
        val nextBar = reduceBrowseBar(
            current.bar,
            BrowseBarAction.OpenCollection(collection.ratingKey, collection.title),
        )
        applyBarChange(
            nextBar = nextBar,
            extraUpdate = { state ->
                state.copy(
                    lastCollectionKeyBySection = state.lastCollectionKeyBySection + (secId to collection.ratingKey),
                )
            },
        )
    }

    fun exitCollection() {
        val current = _uiState.value
        val secId = current.activeSection?.id
        val restoreKey = current.bar.collectionKey ?: secId?.let { current.lastCollectionKeyBySection[it] }
        val nextBar = reduceBrowseBar(current.bar, BrowseBarAction.ExitCollection)
        anchorKey = null
        _pendingFocus.value = PendingFocusTarget(key = restoreKey?.let { "collection:$it" })
        applyBarChange(nextBar)
    }

    fun clearFilters() {
        val nextBar = reduceBrowseBar(_uiState.value.bar, BrowseBarAction.ClearFilters)
        applyBarChange(nextBar)
    }

    // Focus anchor and grid scroll are only read when a grid mounts or Browse resumes, so they live
    // outside uiState: a focus move or scroll pixel must not recompose the whole Browse screen.
    private var anchorKey: String? = null
    private val scrollByGridKey = mutableMapOf<String, Pair<Int, Int>>()

    fun rememberAnchor(key: String) {
        anchorKey = key
    }

    fun rememberScroll(gridKey: String, index: Int, offset: Int) {
        scrollByGridKey[gridKey] = index to offset
    }

    fun savedScroll(gridKey: String): Pair<Int, Int>? = scrollByGridKey[gridKey]

    fun consumePendingFocus() {
        if (!_pendingFocus.value.isEmpty) {
            _pendingFocus.value = PendingFocusTarget()
        }
    }

    fun restoreFocusOnResume() {
        val anchor = anchorKey ?: return
        _pendingFocus.value = PendingFocusTarget(key = anchor)
    }

    /**
     * Letter jump from the rail. [takeFocus] false (focus rested on a letter) cuts the grid to that
     * letter and keeps focus on the rail; true (Left or OK) also moves focus to its first title.
     */
    fun jumpToLetter(bucket: FirstCharacter, takeFocus: Boolean = true) {
        val current = _uiState.value
        if (!current.bar.supportsAz) return
        if (!takeFocus) {
            _bigLetter.value = bucket.label to ++bigLetterNonce
        }
        when (val jump = resolveLetterJump(current.page.windowOffset, current.page.items.size, bucket.offset)) {
            is BrowseLetterJump.AlreadyLoaded -> {
                val targetItem = current.page.items.getOrNull(jump.localIndex)
                anchorKey = targetItem?.ratingKey
                if (takeFocus) {
                    _railScrollIndex.value = null
                    _pendingFocus.value = PendingFocusTarget(
                        key = targetItem?.ratingKey,
                        index = jump.localIndex,
                    )
                } else {
                    _railScrollIndex.value = jump.localIndex
                }
                if (current.page.windowOffset > 0 && current.page.activeLetter != bucket.label) {
                    rawPage = rawPage.copy(activeLetter = bucket.label)
                    _uiState.update { state ->
                        state.copy(page = state.page.copy(activeLetter = bucket.label))
                    }
                }
            }

            is BrowseLetterJump.FetchFrom -> {
                loadActiveGrid(
                    offset = jump.fetchOffset,
                    activeLetter = bucket.label,
                    targetLocalIndex = jump.targetLocalIndex,
                    takeFocus = takeFocus,
                )
            }
        }
    }

    fun consumeRailScroll() {
        if (_railScrollIndex.value != null) {
            _railScrollIndex.value = null
        }
    }

    fun backToStart() {
        if (_uiState.value.page.windowOffset == 0) return
        loadActiveGrid(offset = 0, activeLetter = null, targetLocalIndex = 0)
    }

    fun loadNextPage(fromRetry: Boolean = false) {
        val current = _uiState.value
        val page = current.page
        val nextOffset = page.nextOffset ?: return
        if (page.initialLoading || page.loadingMore) return
        val sec = current.activeSection ?: return
        val previousSize = page.items.size
        val seenSnapshot = HashSet(pageSeenKeys)

        val gen = pageGeneration
        loadMoreJob?.cancel()
        _uiState.update { it.copy(page = it.page.copy(loadingMore = true, loadMoreError = null)) }

        loadMoreJob = viewModelScope.launch {
            val result = catalogResult {
                if (current.bar.isInCollectionDetail) {
                    val colKey = current.bar.collectionKey ?: error("Missing collection key")
                    catalog.fetchCollectionPage(colKey, offset = nextOffset, limit = BROWSE_PAGE_SIZE, seenKeys = seenSnapshot)
                } else {
                    val tagIds = current.activeGenreGroup?.tagIds.orEmpty()
                    val query = current.bar.toLibraryQuery(tagIds)
                    catalog.fetchLibraryPage(sec.id, query, offset = nextOffset, limit = BROWSE_PAGE_SIZE, seenKeys = seenSnapshot)
                }
            }
            if (gen != pageGeneration) return@launch
            result.fold(
                onSuccess = { fetched ->
                    val currentRaw = rawPage
                    val (appendedRaw, appended) = withContext(Dispatchers.Default) {
                        val nextRaw = appendBrowsePage(currentRaw, fetched)
                        val overlaid = catalog.applyMutationOverlay(nextRaw.items)
                        val nextDisplayed = if (overlaid === nextRaw.items) nextRaw else nextRaw.copy(items = overlaid)
                        nextRaw to nextDisplayed
                    }
                    if (gen != pageGeneration) return@launch
                    rawPage = appendedRaw
                    for (i in currentRaw.items.size until appendedRaw.items.size) {
                        pageSeenKeys.add(appendedRaw.items[i].ratingKey)
                    }
                    val firstNew = if (fromRetry && appended.items.size > previousSize) {
                        appended.items.getOrNull(previousSize)
                    } else {
                        null
                    }
                    if (firstNew != null) {
                        anchorKey = firstNew.ratingKey
                        _pendingFocus.value = PendingFocusTarget(
                            key = firstNew.ratingKey,
                            index = previousSize,
                        )
                    }
                    _uiState.update { state -> state.copy(page = appended) }
                },
                onFailure = {
                    if (fromRetry) {
                        _pendingFocus.value = PendingFocusTarget(key = LOAD_MORE_RETRY_FOCUS_KEY)
                    }
                    _uiState.update { state ->
                        state.copy(page = failBrowseLoadMore(state.page, "Couldn't load more"))
                    }
                },
            )
        }
    }

    private fun cancelGridJobs() {
        pageJob?.cancel()
        loadMoreJob?.cancel()
        azJob?.cancel()
        pageGeneration++
        azGeneration++
        rawPage = BrowsePageState()
        pageSeenKeys.clear()
        _railScrollIndex.value = null
        _bigLetter.value = null
    }

    private fun loadSections() {
        viewModelScope.launch {
            _uiState.update { it.copy(sectionsLoading = true, sectionsError = null) }
            val result = catalogResult { catalog.sections() }.map { list ->
                withContext(Dispatchers.Default) {
                    list.sortedBy { !it.type.equals("movie", ignoreCase = true) }
                }
            }
            result.fold(
                onSuccess = { list ->
                    val saved = if (!initializedFromPrefs) {
                        initializedFromPrefs = true
                        runCatching { sessionStore.browseState.first() }.getOrNull()
                    } else {
                        null
                    }
                    val initialBar = when {
                        pendingExternalGenre != null -> _uiState.value.bar
                        saved != null && list.isNotEmpty() -> BrowseBarState.fromSaved(saved, list)
                        else -> BrowseBarState(sectionId = list.firstOrNull()?.id, view = BrowseView.Genres)
                    }
                    val remembered = buildMap {
                        list.forEach { sec ->
                            val key = sec.type.lowercase()
                            if (key !in this) put(key, sec.id)
                        }
                        initialBar.sectionId?.let { id ->
                            list.firstOrNull { it.id == id }?.let { put(it.type.lowercase(), it.id) }
                        }
                    }
                    val existingDiscover = _uiState.value.discoverGenres
                    val precomputed = if (existingDiscover != null) {
                        withContext(Dispatchers.Default) {
                            precomputeBrowseGenres(
                                sectionId = initialBar.sectionId,
                                serverGroups = null,
                                counts = emptyMap(),
                                discoverGenres = existingDiscover,
                            )
                        }
                    } else {
                        null
                    }
                    if (pendingExternalGenre != null) {
                        _uiState.update { state ->
                            state.copy(
                                sections = list,
                                sectionsLoading = false,
                                sectionsError = null,
                                bar = initialBar,
                                rememberedSectionByType = remembered,
                                precomputedBrowseGenres = precomputed ?: state.precomputedBrowseGenres,
                            )
                        }
                        applyPendingExternalGenre(list)
                    } else {
                        resolveActiveBar { state ->
                            state.copy(
                                sections = list,
                                sectionsLoading = false,
                                sectionsError = null,
                                bar = initialBar,
                                rememberedSectionByType = remembered,
                                precomputedBrowseGenres = precomputed ?: state.precomputedBrowseGenres,
                            )
                        }
                    }
                },
                onFailure = {
                    _uiState.update {
                        it.copy(
                            sectionsLoading = false,
                            sectionsError = "${server.name} did not answer.",
                        )
                    }
                },
            )
        }
    }

    private fun applyPendingExternalGenre(sections: List<LibrarySection>) {
        val dest = pendingExternalGenre ?: return
        pendingExternalGenre = null
        val section = sections.firstOrNull { it.id == dest.sectionId } ?: sections.firstOrNull() ?: return
        val nextBar = BrowseBarState(
            sectionId = section.id,
            view = BrowseView.Genres,
            sort = _uiState.value.bar.sort,
            genreSlug = dest.genreId,
            genreUnwatched = false,
        )
        applyBarChange(nextBar, rememberTypeSection = section)
    }

    private fun applyBarChange(
        nextBar: BrowseBarState,
        rememberTypeSection: LibrarySection? = null,
        extraUpdate: (BrowseUiState) -> BrowseUiState = { it },
    ) {
        cancelGridJobs()
        resolveActiveBar(persistBarAfter = true) { state ->
            val updated = extraUpdate(state)
            val remembered = if (rememberTypeSection != null) {
                updated.rememberedSectionByType + (rememberTypeSection.type.lowercase() to rememberTypeSection.id)
            } else {
                updated.rememberedSectionByType
            }
            updated.copy(
                bar = nextBar,
                showServerGenre = updated.showServerGenre &&
                    nextBar.sectionId == updated.bar.sectionId && nextBar.genreSlug == updated.bar.genreSlug,
                rememberedSectionByType = remembered,
                firstCharacters = emptyList(),
                gridVersion = updated.gridVersion + 1,
            )
        }
    }

    private fun persistBar(bar: BrowseBarState) {
        val saved = bar.toSavedBrowseState()
        viewModelScope.launch {
            runCatching { sessionStore.saveBrowseState(saved) }
        }
    }

    /**
     * Coalesces bar/genre/collection/Discover state transitions and their initial Loading flags
     * into a SINGLE [_uiState.update] call before launching any asynchronous fetches.
     */
    private fun resolveActiveBar(
        persistBarAfter: Boolean = false,
        baseTransform: (BrowseUiState) -> BrowseUiState = { it },
    ) {
        var work: PostTransitionWork = PostTransitionWork.None
        var barToPersist: BrowseBarState? = null
        var promoteDiscoverFocus = false

        _uiState.update { prev ->
            work = PostTransitionWork.None
            barToPersist = null
            promoteDiscoverFocus = false

            var state = baseTransform(prev)
            val sec = state.activeSection

            if (state.bar.isInGenreResults) {
                val resolved = state.activeGenreGroup
                if (resolved != null && resolved.slug != state.bar.genreSlug) {
                    val normalized = state.bar.copy(genreSlug = resolved.slug)
                    state = state.copy(bar = normalized)
                    barToPersist = normalized
                } else if (persistBarAfter) {
                    barToPersist = state.bar
                }

                val needGenresSecId = if (sec != null && state.activeGenreSection == null && state.genresError == null) {
                    sec.id
                } else {
                    null
                }
                if (needGenresSecId != null) {
                    state = state.copy(genresLoading = true, genresError = null)
                }

                val discover = state.catalogueGenre
                if (discover != null) {
                    promoteDiscoverFocus = true
                    val scopeSlug = if (discover.plexShelves) discover.slug else "tmdb:${discover.slug}"
                    val scope = scopeSlug to sec?.type
                    val kind = TmdbKind.forPlexType(scope.second)
                    val filter = TmdbGenreMap.filter(discover.group.slug, kind)
                    val tmdbOn = app.tmdbApi.enabled && filter != null
                    val startShelves = scope != shelfScope
                    if (startShelves) {
                        val initialShelves = if (discover.plexShelves) {
                            DiscoverGenreShelf.entries.associateWith { BrowseShelfState.Loading }
                        } else {
                            emptyMap()
                        }
                        state = state.copy(
                            discoverShelves = initialShelves,
                            tmdbRows = emptyMap(),
                            dedupedTmdbRows = emptyList(),
                            plexShelvesSettled = !discover.plexShelves,
                            tmdbLoading = tmdbOn,
                            tmdbKind = kind,
                        )
                    }
                    work = PostTransitionWork.LoadDiscover(
                        scope = scope,
                        genre = discover,
                        kind = kind,
                        filter = filter,
                        startShelves = startShelves,
                        alsoLoadGenresSectionId = needGenresSecId,
                    )
                } else if (sec != null && state.activeGenreSection != null && !state.waitingForDiscoverGenres) {
                    state = state.copy(
                        page = BrowsePageState(
                            initialLoading = true,
                            windowOffset = 0,
                            totalSize = null,
                            activeLetter = null,
                        ),
                    )
                    work = PostTransitionWork.LoadGrid(sectionId = sec.id, targetLocalIndex = 0)
                } else if (needGenresSecId != null) {
                    work = PostTransitionWork.LoadGenres(needGenresSecId)
                }
                return@update state
            }

            if (persistBarAfter) {
                barToPersist = state.bar
            }
            if (sec == null) return@update state

            when {
                state.bar.isInCollectionDetail -> {
                    val needCols = sec.id.takeIf { state.collectionsBySection[it] == null }
                    state = state.copy(
                        collectionsLoading = if (needCols != null) true else state.collectionsLoading,
                        collectionsError = if (needCols != null) null else state.collectionsError,
                        page = BrowsePageState(
                            initialLoading = true,
                            windowOffset = 0,
                            totalSize = null,
                            activeLetter = null,
                        ),
                    )
                    work = PostTransitionWork.LoadGrid(
                        sectionId = sec.id,
                        targetLocalIndex = 0,
                        alsoLoadCollectionsSectionId = needCols,
                    )
                }

                state.bar.view == BrowseView.Genres -> {
                    if (state.genresBySection[sec.id] == null) {
                        state = state.copy(genresLoading = true, genresError = null)
                    }
                    work = PostTransitionWork.LoadGenres(sec.id)
                }

                state.bar.view == BrowseView.Collections -> {
                    if (state.collectionsBySection[sec.id] == null) {
                        state = state.copy(collectionsLoading = true, collectionsError = null)
                    }
                    work = PostTransitionWork.LoadCollections(sec.id)
                }

                else -> {
                    state = state.copy(
                        page = BrowsePageState(
                            initialLoading = true,
                            windowOffset = 0,
                            totalSize = null,
                            activeLetter = null,
                        ),
                    )
                    work = PostTransitionWork.LoadGrid(sectionId = sec.id, targetLocalIndex = null)
                }
            }
            state
        }

        barToPersist?.let(::persistBar)

        if (promoteDiscoverFocus) {
            val currentFocus = _pendingFocus.value
            if (currentFocus.index == 0 && currentFocus.key == null) {
                _pendingFocus.value = PendingFocusTarget(key = DISCOVER_BACK_LINK)
            }
        }

        when (val action = work) {
            PostTransitionWork.None -> Unit

            is PostTransitionWork.LoadDiscover -> {
                action.alsoLoadGenresSectionId?.let { loadGenres(it, force = false, alreadyMarkedLoading = true) }
                if (action.startShelves) {
                    startDiscoverShelvesFetches(action.scope, action.genre, action.kind, action.filter)
                }
            }

            is PostTransitionWork.LoadGrid -> {
                probeCriticSupportIfNeeded(action.sectionId)
                action.alsoLoadCollectionsSectionId?.let { loadCollections(it, force = false, alreadyMarkedLoading = true) }
                loadActiveGrid(
                    offset = 0,
                    activeLetter = null,
                    targetLocalIndex = action.targetLocalIndex,
                    alreadyMarkedLoading = true,
                )
            }

            is PostTransitionWork.LoadGenres -> {
                probeCriticSupportIfNeeded(action.sectionId)
                loadGenres(action.sectionId, force = false, alreadyMarkedLoading = true)
            }

            is PostTransitionWork.LoadCollections -> {
                probeCriticSupportIfNeeded(action.sectionId)
                loadCollections(action.sectionId, force = false, alreadyMarkedLoading = true)
            }
        }
    }

    private fun probeCriticSupportIfNeeded(sectionId: String) {
        if (!probedCriticSections.add(sectionId)) return
        viewModelScope.launch {
            val result = catalogResult {
                catalog.fetchLibraryPage(
                    sectionId = sectionId,
                    query = LibraryQuery(sort = LibrarySort.CriticRating),
                    offset = 0,
                    limit = 1,
                )
            }
            val supported = result.getOrNull()?.items?.any { it.rating != null } == true
            _uiState.update { state ->
                val map = state.criticSupportBySection + (sectionId to supported)
                val coercedBar = if (state.bar.sectionId == sectionId) {
                    reduceBrowseBar(state.bar, BrowseBarAction.ApplyCapabilities(supported))
                } else {
                    state.bar
                }
                state.copy(criticSupportBySection = map, bar = coercedBar)
            }
        }
    }

    private fun loadGenres(sectionId: String, force: Boolean, alreadyMarkedLoading: Boolean = false) {
        val existing = _uiState.value.genresBySection[sectionId]
        if (existing != null && !force) {
            countGenres(sectionId, existing.groups)
            return
        }
        if (genresJob?.isActive == true && genresJobSection == sectionId && !force) return
        genresJobSection = sectionId
        genresJob?.cancel()
        if (!alreadyMarkedLoading) {
            _uiState.update { it.copy(genresLoading = true, genresError = null) }
        }
        genresJob = viewModelScope.launch {
            val mergedResult = catalogResult {
                val groups = catalog.genreGroups(sectionId)
                GenreSectionData(groups = groups, rawCount = groups.size)
            }
            if (_uiState.value.activeSection?.id != sectionId) return@launch
            mergedResult.fold(
                onSuccess = { data ->
                    val snapshot = _uiState.value
                    val counts = snapshot.genreCountsBySection[sectionId].orEmpty()
                    val precomputed = withContext(Dispatchers.Default) {
                        precomputeBrowseGenres(
                            sectionId = sectionId,
                            serverGroups = data.groups,
                            counts = counts,
                            discoverGenres = snapshot.discoverGenres,
                        )
                    }
                    _uiState.update { state ->
                        val bar = if (state.bar.isInGenreResults) {
                            val resolved = resolveGenreGroup(data.groups, state.bar.genreSlug)
                            if (resolved != null) state.bar.copy(genreSlug = resolved.slug) else state.bar
                        } else {
                            state.bar
                        }
                        val cache = if (state.activeSection?.id == sectionId &&
                            state.discoverGenres === precomputed.discoverGenres
                        ) {
                            precomputed
                        } else {
                            state.precomputedBrowseGenres
                        }
                        state.copy(
                            genresBySection = state.genresBySection + (sectionId to data),
                            genresLoading = false,
                            genresError = null,
                            bar = bar,
                            precomputedBrowseGenres = cache,
                        )
                    }
                    countGenres(sectionId, data.groups)
                    if (_uiState.value.bar.isInGenreResults) resolveActiveBar()
                },
                onFailure = {
                    _uiState.update {
                        it.copy(
                            genresLoading = false,
                            genresError = "${server.name} did not answer.",
                        )
                    }
                },
            )
        }
    }

    /**
     * B3: how many titles each server genre holds (one tiny page request per genre, six at a time).
     * The grid waits for the counts so tiles never reorder under focus; a failed count leaves that
     * genre uncounted (listed after the counted ones).
     */
    private fun countGenres(sectionId: String, groups: List<GenreGroup>) {
        val state = _uiState.value
        if (state.genreCountsBySection[sectionId] != null || sectionId in state.genreCountsPending || groups.isEmpty()) return
        countsJob?.cancel()
        _uiState.update { it.copy(genreCountsPending = it.genreCountsPending + sectionId) }
        countsJob = viewModelScope.launch {
            val permits = Semaphore(GENRE_COUNT_PARALLEL)
            val counts = groups.filter { it.tagIds.isNotEmpty() }.map { group ->
                async {
                    permits.withPermit {
                        val page = catalogResult {
                            catalog.fetchLibraryPage(sectionId, LibraryQuery(genreIds = group.tagIds), offset = 0, limit = 1)
                        }.getOrNull()
                        page?.totalSize?.let { group.slug to it }
                    }
                }
            }.awaitAll().filterNotNull().toMap()
            val snapshot = _uiState.value
            val sectionGroups = snapshot.genresBySection[sectionId]?.groups
            val precomputed = withContext(Dispatchers.Default) {
                precomputeBrowseGenres(
                    sectionId = sectionId,
                    serverGroups = sectionGroups,
                    counts = counts,
                    discoverGenres = snapshot.discoverGenres,
                )
            }
            _uiState.update { current ->
                val cache = if (current.activeSection?.id == sectionId &&
                    current.genresBySection[sectionId]?.groups === precomputed.serverGroups &&
                    current.discoverGenres === precomputed.discoverGenres
                ) {
                    precomputed
                } else {
                    current.precomputedBrowseGenres
                }
                current.copy(
                    genreCountsBySection = current.genreCountsBySection + (sectionId to counts),
                    genreCountsPending = current.genreCountsPending - sectionId,
                    precomputedBrowseGenres = cache,
                )
            }
        }
        countsJob?.invokeOnCompletion { cause ->
            if (cause != null) _uiState.update { it.copy(genreCountsPending = it.genreCountsPending - sectionId) }
        }
    }

    private fun startDiscoverShelvesFetches(
        scope: Pair<String, String?>,
        genre: DiscoverGenre,
        kind: TmdbKind,
        filter: TmdbFilter?,
    ) {
        shelfJobs.values.forEach { it.cancel() }
        shelfJobs.clear()
        tmdbJob?.cancel()
        shelfScope = scope
        shelfPlexEnabled = genre.plexShelves
        if (genre.plexShelves) {
            DiscoverGenreShelf.entries.forEach { launchShelfFetch(scope, it) }
        }
        if (app.tmdbApi.enabled && filter != null) {
            launchTmdbRowsFetch(scope, genre, kind, filter)
        }
    }

    /** Popular, Top rated and New from TMDB, badged against the server. Any failure leaves the rows out. */
    private fun launchTmdbRowsFetch(
        scope: Pair<String, String?>,
        genre: DiscoverGenre,
        kind: TmdbKind,
        filter: TmdbFilter,
    ) {
        tmdbJob = viewModelScope.launch {
            val library = async { catalogResult { catalog.tmdbLibrary() }.getOrDefault(TmdbLibrary()) }
            val pages = TmdbRow.entries.map { row ->
                async { row to catalogResult { app.tmdbApi.discover(kind, filter, row.sort, page = 1) }.getOrNull() }
            }.awaitAll()
            val known = library.await()
            val rows = withContext(Dispatchers.Default) {
                pages.mapNotNull { (row, page) ->
                    val titles = page?.titles?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    row to titles.map { TmdbCard(it, known.availability(it)) }
                }.toMap()
            }
            if (scope != shelfScope) return@launch

            if (rows.isEmpty() && !genre.plexShelves) {
                // Nothing from TMDB: show the library grid, as before TMDB rows existed.
                shelfScope = null
                resolveActiveBar {
                    it.copy(
                        tmdbRows = emptyMap(),
                        dedupedTmdbRows = emptyList(),
                        tmdbLoading = false,
                        tmdbEmptySlugs = it.tmdbEmptySlugs + genre.slug,
                    )
                }
                return@launch
            }

            var shelvesSnapshot = _uiState.value.discoverShelves
            var settled = arePlexShelvesSettled(shelvesSnapshot, genre.plexShelves)
            var deduped = if (settled && rows.isNotEmpty()) {
                withContext(Dispatchers.Default) {
                    computeDedupedTmdbRows(shelvesSnapshot, rows, genre.plexShelves)
                }
            } else {
                emptyList()
            }
            if (scope != shelfScope) return@launch

            // Recompute if a Plex shelf settled while dedupeTmdbRows was running on Default.
            val latestShelves = _uiState.value.discoverShelves
            if (latestShelves !== shelvesSnapshot) {
                shelvesSnapshot = latestShelves
                settled = arePlexShelvesSettled(shelvesSnapshot, genre.plexShelves)
                if (settled && rows.isNotEmpty()) {
                    deduped = withContext(Dispatchers.Default) {
                        computeDedupedTmdbRows(shelvesSnapshot, rows, genre.plexShelves)
                    }
                    if (scope != shelfScope) return@launch
                }
            }

            _uiState.update {
                it.copy(
                    tmdbRows = rows,
                    dedupedTmdbRows = deduped,
                    plexShelvesSettled = settled,
                    tmdbLoading = false,
                )
            }
        }
    }

    /** Opens a TMDB card on the server, else on Plex Discover; [onMissing] when Plex has no match. */
    fun openTmdbCard(card: TmdbCard, onOpen: (MediaItem) -> Unit, onMissing: () -> Unit) {
        if (resolveJob?.isActive == true) return
        resolveJob = viewModelScope.launch {
            resolveTmdbCard(catalog, card)?.let(onOpen) ?: onMissing()
        }
    }

    private fun launchShelfFetch(scope: Pair<String, String?>, shelf: DiscoverGenreShelf) {
        shelfJobs[shelf]?.cancel()
        shelfJobs[shelf] = viewModelScope.launch {
            val result = catalogResult<BrowseShelfState> {
                val contents = app.plexDiscoverApi.fetchGenreShelf(
                    checkNotNull(sessionStore.currentAuthToken()),
                    sessionStore.getOrCreateClientId(),
                    scope.first,
                    shelf,
                )
                val cards = withContext(Dispatchers.Default) {
                    discoverShelfItems(contents.items, scope.second)
                }
                val matches = catalog.enrichAvailability(cards)
                BrowseShelfState.Loaded(contents.copy(items = matches))
            }
            if (scope != shelfScope) return@launch

            val shelfState = result.getOrDefault(BrowseShelfState.Failed)
            var currentState = _uiState.value
            var nextShelves = currentState.discoverShelves + (shelf to shelfState)
            var settled = arePlexShelvesSettled(nextShelves, shelfPlexEnabled)
            var tmdbSnapshot = currentState.tmdbRows
            var deduped = if (settled && tmdbSnapshot.isNotEmpty()) {
                withContext(Dispatchers.Default) {
                    computeDedupedTmdbRows(nextShelves, tmdbSnapshot, shelfPlexEnabled)
                }
            } else {
                emptyList()
            }
            if (scope != shelfScope) return@launch

            // Recompute if another shelf or TMDB finished while dedupeTmdbRows was running.
            val latest = _uiState.value
            if (latest.discoverShelves !== currentState.discoverShelves || latest.tmdbRows !== tmdbSnapshot) {
                currentState = latest
                nextShelves = currentState.discoverShelves + (shelf to shelfState)
                settled = arePlexShelvesSettled(nextShelves, shelfPlexEnabled)
                tmdbSnapshot = currentState.tmdbRows
                deduped = if (settled && tmdbSnapshot.isNotEmpty()) {
                    withContext(Dispatchers.Default) {
                        computeDedupedTmdbRows(nextShelves, tmdbSnapshot, shelfPlexEnabled)
                    }
                } else {
                    emptyList()
                }
                if (scope != shelfScope) return@launch
            }

            _uiState.update { state ->
                val mergedShelves = state.discoverShelves + (shelf to shelfState)
                val nowSettled = arePlexShelvesSettled(mergedShelves, shelfPlexEnabled)
                state.copy(
                    discoverShelves = mergedShelves,
                    plexShelvesSettled = nowSettled,
                    dedupedTmdbRows = if (nowSettled) deduped else emptyList(),
                )
            }
        }
    }

    private fun loadCollections(sectionId: String, force: Boolean, alreadyMarkedLoading: Boolean = false) {
        val existing = _uiState.value.collectionsBySection[sectionId]
        if (existing != null && !force) return
        collectionsJob?.cancel()
        if (!alreadyMarkedLoading) {
            _uiState.update { it.copy(collectionsLoading = true, collectionsError = null) }
        }
        collectionsJob = viewModelScope.launch {
            val result = catalogResult { catalog.fetchCollections(sectionId) }
            if (_uiState.value.activeSection?.id != sectionId) return@launch
            result.fold(
                onSuccess = { list ->
                    _uiState.update { state ->
                        state.copy(
                            collectionsBySection = state.collectionsBySection + (sectionId to list),
                            collectionsLoading = false,
                            collectionsError = null,
                        )
                    }
                },
                onFailure = {
                    _uiState.update {
                        it.copy(
                            collectionsLoading = false,
                            collectionsError = "${server.name} did not answer.",
                        )
                    }
                },
            )
        }
    }

    private fun loadActiveGrid(
        offset: Int,
        activeLetter: String?,
        targetLocalIndex: Int?,
        takeFocus: Boolean = true,
        alreadyMarkedLoading: Boolean = false,
    ) {
        val current = _uiState.value
        val sec = current.activeSection ?: return
        val gen = ++pageGeneration
        pageJob?.cancel()
        loadMoreJob?.cancel()
        rawPage = BrowsePageState()
        pageSeenKeys.clear()

        if (!alreadyMarkedLoading) {
            _uiState.update {
                it.copy(
                    page = BrowsePageState(
                        initialLoading = true,
                        windowOffset = offset,
                        totalSize = if (offset > 0) it.page.totalSize else null,
                        activeLetter = activeLetter,
                    ),
                )
            }
        }

        val genreTagIds = if (current.bar.isInGenreResults) {
            current.activeGenreGroup?.tagIds ?: listOfNotNull(current.bar.genreSlug)
        } else {
            emptyList()
        }

        if (current.bar.supportsAz && offset == 0) {
            loadFirstCharacters(sec.id, current.bar.toLibraryQuery(genreTagIds))
        }

        pageJob = viewModelScope.launch {
            val result = catalogResult {
                if (current.bar.isInCollectionDetail) {
                    val colKey = current.bar.collectionKey ?: error("Missing collection key")
                    catalog.fetchCollectionPage(colKey, offset = offset, limit = BROWSE_PAGE_SIZE)
                } else {
                    val query = current.bar.toLibraryQuery(genreTagIds)
                    catalog.fetchLibraryPage(sec.id, query, offset = offset, limit = BROWSE_PAGE_SIZE)
                }
            }
            if (gen != pageGeneration) return@launch
            result.fold(
                onSuccess = { fetched ->
                    val (nextRaw, nextPage) = withContext(Dispatchers.Default) {
                        val raw = applyFirstBrowsePage(fetched, windowOffset = offset, activeLetter = activeLetter)
                        val overlaid = catalog.applyMutationOverlay(raw.items)
                        val displayed = if (overlaid === raw.items) raw else raw.copy(items = overlaid)
                        raw to displayed
                    }
                    if (gen != pageGeneration) return@launch
                    rawPage = nextRaw
                    pageSeenKeys.clear()
                    nextRaw.items.forEach { pageSeenKeys.add(it.ratingKey) }
                    val focusItem = targetLocalIndex?.let { idx ->
                        nextPage.items.getOrNull(idx.coerceIn(0, (nextPage.items.size - 1).coerceAtLeast(0)))
                    }
                    focusItem?.let { anchorKey = it.ratingKey }
                    if (!takeFocus) {
                        _railScrollIndex.value = targetLocalIndex
                    } else if (focusItem != null) {
                        _pendingFocus.value = PendingFocusTarget(
                            key = focusItem.ratingKey,
                            index = targetLocalIndex,
                        )
                    }
                    _uiState.update { state -> state.copy(page = nextPage) }
                },
                onFailure = {
                    _uiState.update { state ->
                        state.copy(
                            page = BrowsePageState(
                                windowOffset = offset,
                                activeLetter = activeLetter,
                                initialLoading = false,
                                initialError = "${server.name} did not answer. Your filters are kept.",
                            ),
                        )
                    }
                },
            )
        }
    }

    private fun loadFirstCharacters(sectionId: String, query: LibraryQuery) {
        val gen = ++azGeneration
        azJob?.cancel()
        azJob = viewModelScope.launch {
            val result = catalogResult { catalog.fetchFirstCharacters(sectionId, query) }
            if (gen != azGeneration) return@launch
            val buckets = withContext(Dispatchers.Default) {
                normalizeFirstCharacters(result.getOrDefault(emptyList()))
            }
            if (gen != azGeneration) return@launch
            _uiState.update { it.copy(firstCharacters = buckets) }
        }
    }

    companion object {
        fun factory(app: PlexUiApp, server: SelectedServer): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    BrowseViewModel(app, server) as T
            }
    }
}
