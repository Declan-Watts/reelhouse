package dev.wattz.plexui.ui.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.GenreAffinity
import dev.wattz.plexui.data.HomeArt
import dev.wattz.plexui.data.HomeSnapshot
import dev.wattz.plexui.data.HomeSnapshotStore
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MAX_TOP_PICK_SEEDS
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexAuthApi
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.SavedHomeGenre
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.ServerConnectionManager
import dev.wattz.plexui.data.ServerDiscovery
import dev.wattz.plexui.data.SessionStore
import dev.wattz.plexui.data.WatchedTitle
import dev.wattz.plexui.data.classifyPlexError
import dev.wattz.plexui.data.genreAffinity
import dev.wattz.plexui.data.homeArtDescriptor
import dev.wattz.plexui.data.homeWatchlist
import dev.wattz.plexui.data.isWatchedIn
import dev.wattz.plexui.data.mergeWatchHistory
import dev.wattz.plexui.data.userMessageForError
import dev.wattz.plexui.data.watchedKeys
import dev.wattz.plexui.data.watchnext.WatchNext
import dev.wattz.plexui.ui.player.playbackCleanup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal const val SECONDARY_PUBLISH_COALESCE_MS = 100L
internal const val SNAPSHOT_PERSIST_DEBOUNCE_MS = 750L

@Immutable
data class HomeUiState(
    val server: SelectedServer,
    val isLoading: Boolean = true,
    val rows: List<HomeRow> = emptyList(),
    val errorMessage: String? = null,
    val bannerMessage: String? = null,
    val warmArtwork: List<HomeArt> = emptyList(),
    val hasSavedRows: Boolean = false,
)

@Immutable
internal data class HomeFocusAnchor(
    val rowId: String,
    val key: String,
    val horizontalIndex: Int = 0,
    val horizontalOffset: Int = 0,
    val horizontalItemKey: String? = null,
    val verticalRowId: String? = null,
    val verticalOffset: Int = 0,
    val itemIndex: Int = -1,
)

// A completed startup read can carry a cache miss plus any already-started artwork warm-up.
@Immutable
internal data class HomeStartupSnapshot(
    val snapshot: HomeSnapshot?,
    val paint: HomeStartupPaint = HomeStartupPaint(),
)

@Immutable
internal data class WatchNextSignature(
    val serverId: String,
    val ratingKey: String,
    val viewOffsetMs: Long,
    val durationMs: Long,
    val landscapePath: String?,
    val posterPath: String?,
)

internal fun watchNextSignature(serverId: String, continueItems: List<MediaItem>): List<WatchNextSignature> =
    continueItems.map { item ->
        WatchNextSignature(
            serverId = serverId,
            ratingKey = item.ratingKey,
            viewOffsetMs = item.viewOffsetMs,
            durationMs = item.durationMs,
            landscapePath = item.landscapePath,
            posterPath = item.posterPath,
        )
    }

private data class RecommendationSeedData(
    val watched: List<WatchedTitle>,
    val watchedSet: Set<String>,
    val affinity: List<GenreAffinity>,
)

private sealed interface BannerOverride {
    data object Keep : BannerOverride
    data class Set(val message: String?) : BannerOverride
}

class HomeViewModel internal constructor(
    initialServer: SelectedServer,
    private val authToken: String?,
    private val serverApi: PlexServerApi,
    private val authApi: PlexAuthApi,
    private val discovery: ServerDiscovery,
    private val sessionStore: SessionStore,
    private val catalogRepository: CatalogRepository,
    private val homeSnapshotStore: HomeSnapshotStore? = null,
    private val connectionManager: ServerConnectionManager? = null,
    private val onlineState: StateFlow<Boolean>? = null,
    startupSnapshot: HomeStartupSnapshot? = null,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState(server = initialServer))
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()
    private val _band = MutableStateFlow(TonightBand())
    internal val band = _band.asStateFlow()
    internal var focusAnchor: HomeFocusAnchor? = null
    internal val startupPaint = startupSnapshot?.paint ?: HomeStartupPaint()
    private var stoppedKey: String? = null
    private var playbackExpected = false
    private var loadedAt = 0L
    private val removedKeys = mutableSetOf<String>()

    private var loadJob: Job? = null
    private var publishJob: Job? = null
    private var persistJob: Job? = null
    private var publishServer: SelectedServer = initialServer
    private var pendingImmediatePublish = false
    private var pendingBannerOverride: BannerOverride = BannerOverride.Keep
    private var lastWatchNextSignature: List<WatchNextSignature>? = null

    private var snapshotAttempted = startupSnapshot != null
    private var loadStarted = false
    private val watchlistStarted = MutableStateFlow(false)
    private var lastWatchlistVersion = -1L

    private var cachedLibraryRows: List<MediaRow> = emptyList()
    private var cachedWatchlist: List<MediaItem> = emptyList()
    private var cachedDiscoverRows: List<MediaRow> = emptyList()
    private var cachedBecauseYouWatchedTitle: String? = null
    private var cachedRelatedItems: List<MediaItem> = emptyList()
    private var cachedGenres: List<HomeGenre> = emptyList()
    private var cachedTopPickSeeds: List<List<MediaItem>> = emptyList()
    private var cachedGenreRows: List<HomeGenreRow> = emptyList()
    private var cachedTopGenreSlugs: List<String> = emptyList()
    private var cachedWatched: Set<String> = emptySet()

    init {
        startupSnapshot?.snapshot?.let { hydrateSnapshotSync(it, initialServer) }
        viewModelScope.launch {
            var first = true
            var committedSequence = catalogRepository.mutations.state.value.committed?.sequence
            catalogRepository.mutations.state.collect { state ->
                if (first) {
                    first = false
                    if (state.pending == null && state.inFlight.isEmpty()) return@collect
                }
                if (!isCurrentScope()) return@collect
                val commit = state.committed
                val removal = commit?.action as? LibraryMutation.RemoveContinueWatching
                if (commit != null && commit.sequence != committedSequence) {
                    committedSequence = commit.sequence
                    if (removal != null && commit.serverId == _uiState.value.server.id) {
                        removedKeys.add(removal.key)
                        cachedLibraryRows = cachedLibraryRows.filterRemoved()
                        schedulePersistSnapshot(publishServer)
                    }
                }
                if (cachedLibraryRows.isNotEmpty()) {
                    schedulePublish(server = publishServer, immediate = true)
                }
            }
        }
        viewModelScope.launch {
            watchlistStarted.first { it }
            catalogRepository.watchlistStore.state.collectLatest { state ->
                if (!(state.loaded || state.items.isNotEmpty() || state.absentKeys.isNotEmpty())) return@collectLatest
                if (!isCurrentScope()) return@collectLatest
                val items = runCatchingNonCancellation { catalogRepository.watchlist() }.getOrNull()
                    ?: return@collectLatest
                if (state.version != catalogRepository.watchlistStore.state.value.version || !isCurrentScope()) {
                    return@collectLatest
                }
                val homeItems = withContext(computeDispatcher) { homeWatchlist(items) }
                applyWatchlist(homeItems, state.version)
            }
        }
        if (onlineState != null) {
            viewModelScope.launch {
                var wasOnline = onlineState.value
                onlineState.collect { online ->
                    if (!wasOnline && online &&
                        (_uiState.value.errorMessage != null || _uiState.value.bannerMessage != null)
                    ) {
                        loadHome()
                    }
                    wasOnline = online
                }
            }
        }
    }

    internal fun undoHomeMutation() {
        catalogRepository.mutations.undo()
    }

    private suspend fun isCurrentScope(): Boolean {
        val session = sessionStore.sessionFlow.first()
        return session.authToken == authToken && session.selectedServer?.id == _uiState.value.server.id
    }

    private fun applyWatchlist(watchlist: List<MediaItem>, version: Long) {
        if (version < lastWatchlistVersion) return
        lastWatchlistVersion = version
        if (cachedWatchlist == watchlist) return
        cachedWatchlist = watchlist
        if (cachedLibraryRows.isNotEmpty()) {
            schedulePublish(server = publishServer, immediate = false)
            schedulePersistSnapshot(publishServer)
        }
    }

    internal fun expectPlayback(key: String) {
        catalogRepository.mutations.cancelWatched(key)
        removedKeys.remove(key)
        stoppedKey = key
        playbackExpected = true
    }

    internal fun ensureStarted() {
        if (!loadStarted) loadHome()
    }

    internal fun onResume() {
        val stop = takeHomePlaybackStop(_uiState.value.server.id)
        if (playbackExpected || stop != null) {
            if (stop != null) stoppedKey = stop.ratingKey
            playbackExpected = false
            loadJob?.cancel()
            loadJob = viewModelScope.launch {
                val completed = withTimeoutOrNull(2_000) {
                    if (stop == null) playbackCleanup.awaitPrevious() else stop.awaitStopped()
                    true
                } ?: false
                if (!completed && stop == null) playbackCleanup.awaitPrevious()
                if (!completed && stop != null) {
                    cachedLibraryRows = cachedLibraryRows.map { row ->
                        if (row.id != PlexServerApi.ROW_CONTINUE_WATCHING) row
                        else row.copy(items = row.items.map { item ->
                            if (item.libraryRatingKey != stop.ratingKey) item
                            else item.copy(viewOffsetMs = stop.positionMs,
                                durationMs = stop.durationMs.takeIf { it > 0L } ?: item.durationMs)
                        })
                    }
                    schedulePublish(server = publishServer, immediate = true)
                    stop.awaitStopped()
                }
                if (cachedLibraryRows.isEmpty()) loadHome() else refreshContinueWatching()
            }
            return
        }
        if (loadStarted && System.currentTimeMillis() - loadedAt > 60_000) {
            if (loadJob?.isActive != true) loadHome()
        }
    }

    private suspend fun refreshContinueWatching() {
        val server = _uiState.value.server
        val clientId = sessionStore.getOrCreateClientId()
        val result = runCatchingNonCancellation { serverApi.fetchContinueWatching(server, clientId) }
        if (result.isFailure) {
            _uiState.update { it.copy(bannerMessage = "Could not refresh Continue Watching.") }
            return
        }
        val row = result.getOrNull()
        stoppedKey?.let(removedKeys::remove)
        stoppedKey = null
        val otherRows = cachedLibraryRows.filterNot { it.id == PlexServerApi.ROW_CONTINUE_WATCHING }
        cachedLibraryRows = (listOfNotNull(row) + otherRows).filterRemoved()
        val activeServer = connectionManager?.currentServerFor(server) ?: server
        publishServer = activeServer
        schedulePublish(
            server = activeServer,
            immediate = true,
            bannerOverride = BannerOverride.Set(null),
        )
        schedulePersistSnapshot(activeServer)
    }

    private fun storeSnapshotFields(snapshot: HomeSnapshot, server: SelectedServer) {
        publishServer = server
        cachedLibraryRows = snapshot.libraryRows
        cachedWatchlist = snapshot.watchlist.ifEmpty { snapshot.readyFromWatchlist }
        cachedDiscoverRows = snapshot.discoverRows
        cachedBecauseYouWatchedTitle = snapshot.becauseYouWatchedTitle
        cachedRelatedItems = snapshot.relatedItems
        cachedGenres = snapshot.genres.map { HomeGenre(it.sectionId, it.genreId, it.title) }
        cachedTopPickSeeds = snapshot.topPickSeeds.map { it.items }
        cachedGenreRows = snapshot.genreRows.map { HomeGenreRow(it.id, it.title, it.items) }
        cachedTopGenreSlugs = snapshot.topGenreSlugs
    }

    /** Synchronous hydration for [init] so Frame 0 renders saved rows without a skeleton flash. */
    private fun hydrateSnapshotSync(snapshot: HomeSnapshot, server: SelectedServer) {
        storeSnapshotFields(snapshot, server)
        applyLoadedRowsSync(
            server = server,
            bannerMessage = null,
            warmArtwork = startupHomeArtwork(snapshot),
            hasSavedRows = true,
        )
    }

    /** Off-main hydration when [loadHome] reads a snapshot asynchronously. */
    private suspend fun hydrateSnapshotAsync(snapshot: HomeSnapshot, server: SelectedServer) {
        storeSnapshotFields(snapshot, server)
        val warmArtwork = withContext(computeDispatcher) { startupHomeArtwork(snapshot) }
        applyLoadedRowsOffMain(
            server = server,
            bannerMessage = null,
            warmArtwork = warmArtwork,
            hasSavedRows = true,
        )
    }

    fun loadHome() {
        loadStarted = true
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val initialServer = connectionManager?.currentServerFor(_uiState.value.server)
                ?: _uiState.value.server

            if (!snapshotAttempted && _uiState.value.rows.isEmpty()) {
                val snapshot = authToken?.let { homeSnapshotStore?.load(initialServer.id, it) }
                snapshotAttempted = true
                if (snapshot != null) hydrateSnapshotAsync(snapshot, initialServer)
            }

            if (_uiState.value.rows.isEmpty()) {
                _uiState.update { it.copy(isLoading = true, errorMessage = null, bannerMessage = null) }
            }

            var activeServer = initialServer
            publishServer = activeServer
            var libraryLoaded = false

            fun publish(immediate: Boolean = false) {
                if (!libraryLoaded) return
                publishServer = activeServer
                schedulePublish(
                    server = activeServer,
                    immediate = immediate,
                    bannerOverride = BannerOverride.Set(null),
                )
                schedulePersistSnapshot(activeServer)
            }

            fun startSecondaryLoads() = listOf(
                launch {
                    watchlistStarted.value = true
                    val store = catalogRepository.watchlistStore
                    val initialVersion = store.state.value.version
                    val items = runCatchingNonCancellation { catalogRepository.watchlist() }.getOrNull()
                        ?: return@launch
                    if (isCurrentScope() && initialVersion == store.state.value.version) {
                        val homeItems = withContext(computeDispatcher) { homeWatchlist(items) }
                        applyWatchlist(homeItems, initialVersion)
                    }
                },
                launch {
                    val rows = runCatchingNonCancellation { catalogRepository.discoverRows() }.getOrNull()
                        ?: return@launch
                    cachedDiscoverRows = rows
                    publish(immediate = false)
                },
                launch {
                    val genres = runCatchingNonCancellation { loadHomeGenres() }.getOrNull()
                        ?: return@launch
                    cachedGenres = genres
                    publish(immediate = false)
                },
            )

            val clientId = sessionStore.getOrCreateClientId()

            var failure: Throwable? = null
            val primaryAttempt = runCatchingNonCancellation { serverApi.fetchHomeRows(activeServer, clientId) }
            val resolvedLibrary = if (primaryAttempt.isSuccess) {
                activeServer = connectionManager?.currentServerFor(activeServer) ?: activeServer
                primaryAttempt.getOrThrow()
            } else {
                failure = primaryAttempt.exceptionOrNull()
                if (connectionManager == null) {
                    val refreshedServer = refreshServerConnection(activeServer, clientId)
                    if (refreshedServer != null) {
                        activeServer = refreshedServer
                        val retryAttempt = runCatchingNonCancellation {
                            serverApi.fetchHomeRows(refreshedServer, clientId)
                        }
                        if (retryAttempt.isSuccess) {
                            catalogRepository.invalidateCache()
                            retryAttempt.getOrThrow()
                        } else {
                            failure = retryAttempt.exceptionOrNull()
                            null
                        }
                    } else {
                        null
                    }
                } else {
                    null
                }
            }

            if (resolvedLibrary == null) {
                if (cachedLibraryRows.isNotEmpty()) watchlistStarted.value = true
                val isOnline = onlineState?.value ?: true
                val kind = classifyPlexError(failure, isOnline)
                val message = userMessageForError(kind, initialServer.name)
                if (_uiState.value.rows.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            errorMessage = message,
                            bannerMessage = null,
                        )
                    }
                } else {
                    val staleBanner = if (!isOnline) {
                        "Offline. Showing saved library."
                    } else {
                        "Could not reach ${initialServer.name}. Showing saved library."
                    }
                    _uiState.update { it.copy(isLoading = false, bannerMessage = staleBanner) }
                }
                return@launch
            }

            cachedLibraryRows = resolvedLibrary.filterRemoved()
            loadedAt = System.currentTimeMillis()
            libraryLoaded = true
            publish(immediate = true)
            // Give the visible artwork a head start before Discover fans out into PMS indexes.
            delay(250)
            startSecondaryLoads()
            loadRecommendations { publish(immediate = false) }

            // Silently attempt to upgrade off a Plex Relay if the relay cooldown elapsed.
            if (connectionManager != null) {
                launch {
                    val upgraded = runCatchingNonCancellation {
                        connectionManager.reprobeIfRelay(activeServer, clientId)
                    }.getOrNull()
                    if (upgraded != null) {
                        activeServer = upgraded
                        publishServer = upgraded
                        _uiState.update { it.copy(server = upgraded) }
                    }
                }
            }

            val relatedSeed = selectRelatedSeed(resolvedLibrary)
            if (relatedSeed != null) {
                launch {
                    val related = runCatchingNonCancellation {
                        catalogRepository.relatedCached(relatedSeed, RELATED_CANDIDATES)
                    }.getOrNull()
                        ?: return@launch
                    cachedBecauseYouWatchedTitle = relatedSeed.primaryTitle
                    cachedRelatedItems = related
                    publish(immediate = false)
                }
            } else {
                cachedBecauseYouWatchedTitle = null
                cachedRelatedItems = emptyList()
                publish(immediate = false)
            }
        }
    }

    /**
     * Top picks and "{Genre} for you" from the user's watch history. Each row loads on its own
     * and a failed or empty row stays hidden. Heavy history/affinity math runs on [computeDispatcher].
     */
    private fun CoroutineScope.loadRecommendations(publish: () -> Unit) = launch {
        val continueWatching = cachedLibraryRows
            .firstOrNull { it.id == PlexServerApi.ROW_CONTINUE_WATCHING }?.items.orEmpty()
        val history = runCatchingNonCancellation { catalogRepository.watchHistory() }.getOrDefault(emptyList())
        val nowEpochSec = System.currentTimeMillis() / 1_000L
        val computed = withContext(computeDispatcher) {
            val watched = mergeWatchHistory(continueWatching, history)
            val watchedSet = watchedKeys(watched)
            val affinity = genreAffinity(watched, nowEpochSec)
            RecommendationSeedData(watched, watchedSet, affinity)
        }
        val watched = computed.watched
        val watchedSet = computed.watchedSet
        val affinity = computed.affinity
        cachedWatched = watchedSet
        cachedTopGenreSlugs = affinity.map { it.slug }
        cachedGenreRows = cachedGenreRows.filter { row -> row.slug in cachedTopGenreSlugs }
        publish()
        launch {
            cachedTopPickSeeds = watched.take(MAX_TOP_PICK_SEEDS).map { title ->
                async {
                    val related = runCatchingNonCancellation {
                        catalogRepository.relatedCached(title.seed, RELATED_CANDIDATES)
                    }.getOrDefault(emptyList())
                    withContext(computeDispatcher) {
                        related.filterNot { it.isWatchedIn(watchedSet) }
                    }
                }
            }.awaitAll()
            publish()
        }
        for (genre in affinity) {
            launch {
                val items = runCatchingNonCancellation { catalogRepository.genreRecommendations(genre, watchedSet) }
                    .getOrNull() ?: return@launch
                val loaded = HomeGenreRow(genre.slug, genre.label, items)
                cachedGenreRows = affinity.mapNotNull { a ->
                    if (a.slug == genre.slug) loaded else cachedGenreRows.firstOrNull { it.slug == a.slug }
                }
                publish()
            }
        }
    }

    private suspend fun loadHomeGenres(): List<HomeGenre> = coroutineScope {
        val sections = catalogRepository.sections()
            .sortedBy { !it.type.equals("movie", ignoreCase = true) }
        if (sections.isEmpty()) return@coroutineScope emptyList()
        val pairs = sections.map { section ->
            async {
                val genres = runCatchingNonCancellation { catalogRepository.genres(section.id) }
                    .getOrDefault(emptyList())
                section to genres
            }
        }.awaitAll()
        withContext(computeDispatcher) { collectHomeGenres(pairs) }
    }

    private fun List<MediaRow>.filterRemoved(): List<MediaRow> = filterRemovedWith(removedKeys)

    private fun List<MediaRow>.filterRemovedWith(removed: Set<String>): List<MediaRow> {
        if (removed.isEmpty()) return this
        return map { row ->
            if (row.id == PlexServerApi.ROW_CONTINUE_WATCHING) {
                row.copy(items = row.items.filterNot { it.ratingKey in removed })
            } else {
                row
            }
        }
    }

    /**
     * Schedules an off-main row assembly and state publish. Immediate publishes (primary library,
     * Continue Watching refresh, user mutations) run right away; secondary loads coalesce within
     * [SECONDARY_PUBLISH_COALESCE_MS] so Home does not recompose 10x during the first 2 seconds.
     */
    private fun schedulePublish(
        server: SelectedServer,
        immediate: Boolean,
        bannerOverride: BannerOverride = BannerOverride.Keep,
    ) {
        publishServer = server
        if (bannerOverride is BannerOverride.Set) {
            pendingBannerOverride = bannerOverride
        }
        if (immediate) {
            pendingImmediatePublish = true
        }
        val runImmediately = pendingImmediatePublish
        publishJob?.cancel()
        publishJob = viewModelScope.launch {
            if (!runImmediately) {
                delay(SECONDARY_PUBLISH_COALESCE_MS)
            }
            val targetServer = publishServer
            val targetBanner = when (val override = pendingBannerOverride) {
                BannerOverride.Keep -> _uiState.value.bannerMessage
                is BannerOverride.Set -> override.message
            }
            applyLoadedRowsOffMain(server = targetServer, bannerMessage = targetBanner)
            pendingImmediatePublish = false
            pendingBannerOverride = BannerOverride.Keep
        }
    }

    private fun applyLoadedRowsSync(
        server: SelectedServer,
        bannerMessage: String? = _uiState.value.bannerMessage,
        warmArtwork: List<HomeArt> = _uiState.value.warmArtwork,
        hasSavedRows: Boolean = _uiState.value.hasSavedRows,
    ) {
        val overlaid = cachedLibraryRows.filterRemoved().map { row ->
            row.copy(items = catalogRepository.applyMutationOverlay(row.items, row.id))
        }
        val rows = if (overlaid.isEmpty()) emptyList() else assembleHomeRows(
            libraryRows = overlaid,
            watchlist = cachedWatchlist,
            discoverRows = cachedDiscoverRows,
            becauseYouWatchedTitle = cachedBecauseYouWatchedTitle,
            relatedItems = cachedRelatedItems,
            genres = cachedGenres,
            topPickSeeds = cachedTopPickSeeds,
            genreRows = cachedGenreRows,
            watched = cachedWatched,
            topGenreSlugs = cachedTopGenreSlugs,
        )
        _band.value = tonightBand(rows, System.currentTimeMillis() / 1_000L)
        _uiState.update {
            it.copy(
                server = server,
                isLoading = false,
                rows = stabilizeHomeRows(it.rows, rows),
                errorMessage = null,
                bannerMessage = bannerMessage,
                warmArtwork = warmArtwork,
                hasSavedRows = hasSavedRows,
            )
        }
    }

    private suspend fun applyLoadedRowsOffMain(
        server: SelectedServer,
        bannerMessage: String? = _uiState.value.bannerMessage,
        warmArtwork: List<HomeArt> = _uiState.value.warmArtwork,
        hasSavedRows: Boolean = _uiState.value.hasSavedRows,
    ) {
        val removedSnapshot = removedKeys.toSet()
        val libraryRows = cachedLibraryRows
        val watchlist = cachedWatchlist
        val discoverRows = cachedDiscoverRows
        val becauseTitle = cachedBecauseYouWatchedTitle
        val relatedItems = cachedRelatedItems
        val genres = cachedGenres
        val topPickSeeds = cachedTopPickSeeds
        val genreRows = cachedGenreRows
        val watched = cachedWatched
        val topGenreSlugs = cachedTopGenreSlugs
        val previousRows = _uiState.value.rows
        val nowEpochSec = System.currentTimeMillis() / 1_000L

        val (stabilizedRows, nextBand) = withContext(computeDispatcher) {
            val overlaid = libraryRows.filterRemovedWith(removedSnapshot).map { row ->
                row.copy(items = catalogRepository.applyMutationOverlay(row.items, row.id))
            }
            val assembled = if (overlaid.isEmpty()) emptyList() else assembleHomeRows(
                libraryRows = overlaid,
                watchlist = watchlist,
                discoverRows = discoverRows,
                becauseYouWatchedTitle = becauseTitle,
                relatedItems = relatedItems,
                genres = genres,
                topPickSeeds = topPickSeeds,
                genreRows = genreRows,
                watched = watched,
                topGenreSlugs = topGenreSlugs,
            )
            val band = tonightBand(assembled, nowEpochSec)
            val stabilized = stabilizeHomeRows(previousRows, assembled)
            stabilized to band
        }

        _band.value = nextBand
        _uiState.update {
            val finalRows = if (it.rows === previousRows) {
                stabilizedRows
            } else {
                stabilizeHomeRows(it.rows, stabilizedRows)
            }
            it.copy(
                server = server,
                isLoading = false,
                rows = finalRows,
                errorMessage = null,
                bannerMessage = bannerMessage,
                warmArtwork = warmArtwork,
                hasSavedRows = hasSavedRows,
            )
        }
    }

    private fun publishWatchNextIfChanged(server: SelectedServer, continueItems: List<MediaItem>) {
        val signature = watchNextSignature(server.id, continueItems)
        if (signature == lastWatchNextSignature) return
        lastWatchNextSignature = signature
        WatchNext.publish(server, continueItems)
    }

    private fun schedulePersistSnapshot(server: SelectedServer = publishServer) {
        if (cachedLibraryRows.isEmpty()) return
        val continueItems = cachedLibraryRows
            .firstOrNull { it.id == PlexServerApi.ROW_CONTINUE_WATCHING }
            ?.items
            ?.filterNot { it.ratingKey in removedKeys }
            .orEmpty()
        publishWatchNextIfChanged(server, continueItems)
        val store = homeSnapshotStore ?: return
        val token = authToken ?: return
        persistJob?.cancel()
        persistJob = viewModelScope.launch {
            delay(SNAPSHOT_PERSIST_DEBOUNCE_MS)
            if (cachedLibraryRows.isEmpty()) return@launch
            val activeServer = publishServer
            val removedSnapshot = removedKeys.toSet()
            val libraryRows = cachedLibraryRows
            val discoverRows = cachedDiscoverRows
            val becauseTitle = cachedBecauseYouWatchedTitle
            val relatedItems = cachedRelatedItems
            val genres = cachedGenres
            val watchlist = cachedWatchlist
            val topPickSeeds = cachedTopPickSeeds
            val genreRows = cachedGenreRows
            val topGenreSlugs = cachedTopGenreSlugs
            val firstBandItem = _band.value.cards.firstOrNull()?.item
            val snapshot = withContext(computeDispatcher) {
                val filteredLibrary = libraryRows.filterRemovedWith(removedSnapshot)
                val cwItems = filteredLibrary
                    .firstOrNull { it.id == PlexServerApi.ROW_CONTINUE_WATCHING }
                    ?.items
                    .orEmpty()
                HomeSnapshot(
                    serverId = activeServer.id,
                    savedAtMs = System.currentTimeMillis(),
                    libraryRows = filteredLibrary,
                    discoverRows = discoverRows,
                    becauseYouWatchedTitle = becauseTitle,
                    relatedItems = relatedItems,
                    genres = genres.map { SavedHomeGenre(it.sectionId, it.genreId, it.title) },
                    watchlist = watchlist,
                    topPickSeeds = topPickSeeds.mapIndexed { i, items ->
                        MediaRow("seed_$i", "", CardStyle.POSTER_2_3, items)
                    },
                    genreRows = genreRows.map { MediaRow(it.slug, it.label, CardStyle.POSTER_2_3, it.items) },
                    topGenreSlugs = topGenreSlugs,
                    heroArt = homeArtDescriptor(firstBandItem?.artPath, HomeBackdropWidth, HomeBackdropHeight),
                    heroLogo = homeArtDescriptor(firstBandItem?.clearLogoPath, HomeLogoWidth, HomeLogoHeight),
                    continueArt = cwItems.take(4).mapNotNull {
                        homeArtDescriptor(it.landscapePath ?: it.artPath, HomeContinueImageWidth, HomeContinueImageHeight)
                    },
                )
            }
            store.save(snapshot, token)
        }
    }

    private suspend fun refreshServerConnection(
        current: SelectedServer,
        clientId: String,
    ): SelectedServer? {
        val token = authToken?.takeIf { it.isNotBlank() } ?: return null
        return runCatchingNonCancellation {
            val servers = authApi.fetchServers(clientId, token)
            val match = servers.firstOrNull { it.id == current.id } ?: return null
            val resolved = discovery.resolveConnection(match, clientId) ?: return null
            sessionStore.saveSelectedServer(resolved)
            resolved
        }.getOrNull()
    }

    companion object {
        internal fun factory(
            initialServer: SelectedServer,
            authToken: String?,
            serverApi: PlexServerApi,
            authApi: PlexAuthApi,
            discovery: ServerDiscovery,
            sessionStore: SessionStore,
            catalogRepository: CatalogRepository,
            homeSnapshotStore: HomeSnapshotStore? = null,
            connectionManager: ServerConnectionManager? = null,
            onlineState: StateFlow<Boolean>? = null,
            startupSnapshot: HomeStartupSnapshot? = null,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HomeViewModel(
                    initialServer = initialServer,
                    authToken = authToken,
                    serverApi = serverApi,
                    authApi = authApi,
                    discovery = discovery,
                    sessionStore = sessionStore,
                    catalogRepository = catalogRepository,
                    homeSnapshotStore = homeSnapshotStore,
                    connectionManager = connectionManager,
                    onlineState = onlineState,
                    startupSnapshot = startupSnapshot,
                ) as T
            }
        }
    }
}

/** Related titles fetched per seed; extra beyond a row's 20 lets later rows fill after dedupe. */
private const val RELATED_CANDIDATES = 40

private inline fun <T> runCatchingNonCancellation(block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
