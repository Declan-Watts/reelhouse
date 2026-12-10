package dev.wattz.plexui.ui.detail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.LibraryPage
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.MutationState
import dev.wattz.plexui.data.PlexCredit
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.SessionStore
import dev.wattz.plexui.data.ShowHeader
import dev.wattz.plexui.data.WatchlistSnapshot
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.toMediaItem
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.TitleSeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal interface DetailDataBackend {
    val watchlistState: StateFlow<WatchlistSnapshot>
    val mutationState: StateFlow<MutationState>
    suspend fun getOrCreateClientId(): String
    suspend fun fetchShowHeader(server: SelectedServer, clientId: String, key: String): ShowHeader
    suspend fun resolveEntry(server: SelectedServer, clientId: String, anyKey: String): TitleEntry
    suspend fun fetchShowEpisodes(server: SelectedServer, clientId: String, showKey: String): List<PlexSeason>
    suspend fun fetchMetadata(server: SelectedServer, clientId: String, ratingKey: String): PlexMetadataDto =
        fetchShowHeader(server, clientId, ratingKey).metadata
    suspend fun related(item: MediaItem): List<MediaItem>
    suspend fun membership(discoverKey: String): Membership
    suspend fun addToWatchlist(item: MediaItem)
    suspend fun enqueueMutation(mutation: LibraryMutation)
    fun undoMutation(): Boolean
    fun retryMutation(): Boolean
    fun cancelWatched(key: String): Boolean
    suspend fun markEpisodes(
        episodes: List<PlexMetadataDto>,
        watched: Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
    )
    suspend fun sections(): List<LibrarySection>
    suspend fun fetchByActor(sectionId: String, actorId: String, offset: Int, limit: Int): LibraryPage
}

private class LiveDetailDataBackend(
    private val api: PlexServerApi,
    private val catalog: CatalogRepository,
    private val sessionStore: SessionStore,
) : DetailDataBackend {
    override val watchlistState: StateFlow<WatchlistSnapshot> get() = catalog.watchlistStore.state
    override val mutationState: StateFlow<MutationState> get() = catalog.mutations.state
    override suspend fun getOrCreateClientId(): String = sessionStore.getOrCreateClientId()
    override suspend fun fetchShowHeader(server: SelectedServer, clientId: String, key: String): ShowHeader =
        api.fetchShowHeader(server, clientId, key)
    override suspend fun resolveEntry(server: SelectedServer, clientId: String, anyKey: String): TitleEntry =
        api.resolveEntry(server, clientId, anyKey)
    override suspend fun fetchShowEpisodes(server: SelectedServer, clientId: String, showKey: String): List<PlexSeason> =
        api.fetchShowEpisodes(server, clientId, showKey)
    override suspend fun fetchMetadata(server: SelectedServer, clientId: String, ratingKey: String): PlexMetadataDto =
        api.fetchMetadata(server, clientId, ratingKey)
    override suspend fun related(item: MediaItem): List<MediaItem> = catalog.related(item)
    override suspend fun membership(discoverKey: String): Membership = catalog.membership(discoverKey)
    override suspend fun addToWatchlist(item: MediaItem) = catalog.addToWatchlist(item)
    override suspend fun enqueueMutation(mutation: LibraryMutation) = catalog.mutations.enqueue(mutation)
    override fun undoMutation(): Boolean = catalog.mutations.undo()
    override fun retryMutation(): Boolean = catalog.mutations.retry()
    override fun cancelWatched(key: String): Boolean = catalog.mutations.cancelWatched(key)
    override suspend fun markEpisodes(
        episodes: List<PlexMetadataDto>,
        watched: Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
    ) = catalog.markEpisodes(episodes, watched, onProgress)
    override suspend fun sections(): List<LibrarySection> = catalog.sections()
    override suspend fun fetchByActor(sectionId: String, actorId: String, offset: Int, limit: Int): LibraryPage =
        catalog.fetchByActor(sectionId, actorId, offset, limit)
}

internal const val DETAIL_RESUME_REFRESH_TTL_MS = 3_000L

internal fun computeEffectiveMetadata(
    metadata: PlexMetadataDto?,
    mutationState: MutationState,
): PlexMetadataDto? = metadata?.let {
    if (it.isShow) it else applyWatchedOverlayToMetadata(it, mutationState)
}

@Immutable
internal data class BulkMarkProgress(
    val completed: Int,
    val total: Int,
    val watched: Boolean,
)

@Immutable
internal data class DetailUiState(
    val seed: TitleSeed? = null,
    val resolvedEntry: TitleEntry,
    val metadata: PlexMetadataDto? = null,
    val onDeckEpisode: PlexMetadataDto? = null,
    val entryEpisode: PlexMetadataDto? = null,
    val entryEpisodeError: String? = null,
    val seasons: List<PlexSeason> = emptyList(),
    val isLoadingHeader: Boolean = true,
    val isLoadingEpisodes: Boolean = false,
    val episodesLoaded: Boolean = false,
    val episodesError: String? = null,
    val error: String? = null,
    val watchlistSnapshot: WatchlistSnapshot = WatchlistSnapshot(),
    val isUpdatingWatchlist: Boolean = false,
    val mutationState: MutationState = MutationState(),
    val bulkMarkProgress: BulkMarkProgress? = null,
    val related: List<MediaItem> = emptyList(),
    val moreWithActorName: String? = null,
    val moreWithActorId: String? = null,
    val moreWithItems: List<MediaItem> = emptyList(),
    /** Actor id whose "More with" lookup has finished (with or without matches). */
    val moreWithCheckedId: String? = null,
    val effectiveMetadata: PlexMetadataDto? = computeEffectiveMetadata(metadata, mutationState),
    val effectiveSeasons: List<PlexSeason> = applyWatchedOverlayToSeasons(seasons, mutationState),
) {
    val isShow: Boolean
        get() = metadata?.isShow ?: (seed?.type.equals("show", ignoreCase = true) ||
            seed?.type.equals("season", ignoreCase = true) ||
            seed?.type.equals("episode", ignoreCase = true))

    fun membershipFor(discoverKey: String?): Membership {
        val key = discoverKey?.trim()?.takeIf { it.isNotEmpty() } ?: return Membership.Unknown
        return watchlistSnapshot.membership(key)
    }
}

internal class DetailViewModel(
    private val backend: DetailDataBackend,
    private val server: SelectedServer,
    private val ratingKey: String,
    private val initialEntry: TitleEntry = TitleEntry(ratingKey),
    seed: TitleSeed? = null,
    scopeOverride: CoroutineScope? = null,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : ViewModel() {
    constructor(
        api: PlexServerApi,
        catalog: CatalogRepository,
        sessionStore: SessionStore,
        server: SelectedServer,
        ratingKey: String,
        initialEntry: TitleEntry = TitleEntry(ratingKey),
        seed: TitleSeed? = null,
    ) : this(
        backend = LiveDetailDataBackend(api, catalog, sessionStore),
        server = server,
        ratingKey = ratingKey,
        initialEntry = initialEntry,
        seed = seed,
    )

    private val vmScope: CoroutineScope = scopeOverride ?: viewModelScope

    private val state = MutableStateFlow(
        DetailUiState(
            seed = seed,
            resolvedEntry = initialEntry,
            watchlistSnapshot = backend.watchlistState.value,
            mutationState = backend.mutationState.value,
        ),
    )
    val uiState = state.asStateFlow()

    private var loadJob: Job? = null
    private var episodesJob: Job? = null
    private var entryEpisodeJob: Job? = null
    private var relatedJob: Job? = null
    private var watchlistCheckJob: Job? = null
    private var actorJob: Job? = null
    private var loadGeneration = 0L
    private var actorGeneration = 0L
    private var lastLoadedAtMs = Long.MIN_VALUE
    private var playbackPendingRefresh = false

    init {
        vmScope.launch {
            backend.watchlistState.collect { snapshot ->
                state.update { current ->
                    if (current.watchlistSnapshot == snapshot) current
                    else current.copy(watchlistSnapshot = snapshot)
                }
            }
        }
        vmScope.launch {
            backend.mutationState.collect { mutations ->
                state.update { current ->
                    if (current.mutationState == mutations) current
                    else current.copy(
                        mutationState = mutations,
                        effectiveMetadata = computeEffectiveMetadata(current.metadata, mutations),
                        effectiveSeasons = applyWatchedOverlayToSeasons(current.seasons, mutations),
                    )
                }
            }
        }
    }

    /** Refreshes on ON_RESUME unless data was loaded within [DETAIL_RESUME_REFRESH_TTL_MS] with no playback since. */
    fun refreshOnResume() {
        val current = state.value
        val fresh = current.metadata != null &&
            current.error == null &&
            (!current.isShow || (current.episodesLoaded && current.episodesError == null)) &&
            lastLoadedAtMs != Long.MIN_VALUE &&
            (clockMs() - lastLoadedAtMs) in 0L until DETAIL_RESUME_REFRESH_TTL_MS
        if (fresh && !playbackPendingRefresh) return
        refresh()
    }

    fun refresh() {
        if (state.value.bulkMarkProgress != null) return
        val gen = ++loadGeneration
        loadJob?.cancel()
        entryEpisodeJob?.cancel()
        loadJob = vmScope.launch {
            val hadMetadata = state.value.metadata != null
            state.update { it.copy(error = null, isLoadingHeader = !hadMetadata) }
            try {
                val clientId = backend.getOrCreateClientId()
                val currentEntry = state.value.resolvedEntry
                var header = backend.fetchShowHeader(server, clientId, currentEntry.key)
                var resolved = currentEntry
                var resolvedEntryEpisode: PlexMetadataDto? = null

                if (!header.metadata.isShow && header.metadata.type != "movie") {
                    if (header.metadata.isEpisode) {
                        resolvedEntryEpisode = header.metadata
                    }
                    val normalized = backend.resolveEntry(server, clientId, currentEntry.key)
                    resolved = normalized.copy(
                        seasonKey = currentEntry.seasonKey ?: normalized.seasonKey,
                        episodeKey = currentEntry.episodeKey ?: normalized.episodeKey,
                        openDetails = currentEntry.openDetails || normalized.openDetails,
                    )
                    header = backend.fetchShowHeader(server, clientId, resolved.key)
                }

                if (gen != loadGeneration) return@launch
                val isShow = header.metadata.isShow
                lastLoadedAtMs = clockMs()
                playbackPendingRefresh = false
                state.update { current ->
                    val nextMetadata = if (header.metadata == current.metadata) current.metadata else header.metadata
                    val nextOnDeck = if (header.onDeckEpisode == current.onDeckEpisode) current.onDeckEpisode else header.onDeckEpisode
                    val nextEffectiveMetadata = if (nextMetadata === current.metadata) {
                        current.effectiveMetadata
                    } else {
                        computeEffectiveMetadata(nextMetadata, current.mutationState)
                    }
                    current.copy(
                        resolvedEntry = resolved,
                        metadata = nextMetadata,
                        effectiveMetadata = nextEffectiveMetadata,
                        onDeckEpisode = nextOnDeck,
                        entryEpisode = resolvedEntryEpisode ?: current.entryEpisode?.takeIf { ep -> ep.ratingKey == resolved.episodeKey },
                        entryEpisodeError = null,
                        isLoadingHeader = false,
                        isLoadingEpisodes = isShow && !current.episodesLoaded,
                        episodesError = null,
                        error = null,
                    )
                }

                if (isShow) {
                    loadEpisodes(clientId, header.metadata.ratingKey)
                    val targetEpisodeKey = resolved.episodeKey?.trim()?.takeIf { it.isNotEmpty() }
                    val alreadyHaveEpisode = targetEpisodeKey != null && (
                        resolvedEntryEpisode?.ratingKey == targetEpisodeKey ||
                            header.onDeckEpisode?.ratingKey == targetEpisodeKey ||
                            state.value.entryEpisode?.ratingKey == targetEpisodeKey
                        )
                    if (targetEpisodeKey != null && !alreadyHaveEpisode) {
                        loadEntryEpisode(targetEpisodeKey, gen)
                    }
                }
                loadCatalogSidecars(header.metadata.toMediaItem())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (gen != loadGeneration) return@launch
                state.update {
                    it.copy(
                        isLoadingHeader = false,
                        error = "Could not load details from ${server.name}.",
                    )
                }
            }
        }
    }

    fun retryEntryEpisode() {
        val key = state.value.resolvedEntry.episodeKey?.trim()?.takeIf { it.isNotEmpty() } ?: return
        loadEntryEpisode(key, loadGeneration)
    }

    private fun loadEntryEpisode(episodeKey: String, gen: Long) {
        entryEpisodeJob?.cancel()
        state.update { it.copy(entryEpisodeError = null) }
        entryEpisodeJob = vmScope.launch {
            try {
                val loaded = backend.fetchMetadata(server, backend.getOrCreateClientId(), episodeKey)
                if (gen != loadGeneration) return@launch
                check(loaded.isEpisode && loaded.ratingKey == episodeKey)
                state.update { it.copy(entryEpisode = loaded, entryEpisodeError = null) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (gen == loadGeneration) state.update { it.copy(entryEpisodeError = "Couldn't load this episode.") }
            }
        }
    }

    private fun loadEpisodes(clientId: String, showKey: String) {
        episodesJob?.cancel()
        episodesJob = vmScope.launch {
            val hadSeasons = state.value.seasons.isNotEmpty()
            state.update { it.copy(isLoadingEpisodes = !hadSeasons, episodesError = null) }
            try {
                val loaded = orderSeasonsSpecialsLast(backend.fetchShowEpisodes(server, clientId, showKey))
                lastLoadedAtMs = clockMs()
                state.update { current ->
                    val unchanged = loaded == current.seasons
                    val nextSeasons = if (unchanged) current.seasons else loaded
                    val nextEffectiveSeasons = if (unchanged) {
                        current.effectiveSeasons
                    } else {
                        applyWatchedOverlayToSeasons(nextSeasons, current.mutationState)
                    }
                    current.copy(
                        seasons = nextSeasons,
                        effectiveSeasons = nextEffectiveSeasons,
                        isLoadingEpisodes = false,
                        episodesLoaded = true,
                        episodesError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.update {
                    it.copy(
                        isLoadingEpisodes = false,
                        episodesError = "Couldn't load episodes from ${server.name}.",
                    )
                }
            }
        }
    }

    fun retryEpisodes() {
        val showKey = state.value.metadata?.takeIf { it.isShow }?.ratingKey ?: return
        vmScope.launch {
            loadEpisodes(backend.getOrCreateClientId(), showKey)
        }
    }

    private fun loadCatalogSidecars(item: MediaItem) {
        if (state.value.related.isEmpty()) {
            relatedJob?.cancel()
            relatedJob = vmScope.launch {
                catalogResult { backend.related(item) }.onSuccess { related ->
                    state.update { it.copy(related = related) }
                }
            }
        }
        val discoverKey = item.discoverRatingKey ?: return
        if (state.value.membershipFor(discoverKey) == Membership.Unknown) {
            watchlistCheckJob?.cancel()
            watchlistCheckJob = vmScope.launch {
                catalogResult { backend.membership(discoverKey) }
            }
        }
    }

    fun toggleWatchlist(onResult: (toastText: String, undoable: Boolean, assertive: Boolean) -> Unit) {
        val current = state.value
        val item = current.metadata?.toMediaItem() ?: return
        val discoverKey = item.discoverRatingKey ?: return
        if (current.isUpdatingWatchlist) return

        val membership = current.membershipFor(discoverKey)
        if (membership == Membership.Unknown) return

        if (membership == Membership.Member) {
            vmScope.launch {
                try {
                    backend.enqueueMutation(LibraryMutation.RemoveWatchlist(item))
                    onResult("Removed from your watchlist", true, false)
                } catch (_: Exception) {
                    onResult("Couldn't remove from your watchlist.", false, true)
                }
            }
            return
        }

        // If a pending removal for this exact title is in the Undo window, cancelling it restores it cleanly.
        val pendingRemove = current.mutationState.pending as? LibraryMutation.RemoveWatchlist
        if (pendingRemove != null && pendingRemove.key == discoverKey) {
            backend.undoMutation()
            onResult("Saved to your watchlist", false, false)
            return
        }

        state.update { it.copy(isUpdatingWatchlist = true) }
        vmScope.launch {
            val result = catalogResult { backend.addToWatchlist(item) }
            state.update { it.copy(isUpdatingWatchlist = false) }
            if (result.isSuccess) {
                onResult("Saved to your watchlist", false, false)
            } else {
                onResult("Couldn't save to your watchlist. Try again.", false, true)
            }
        }
    }

    fun enqueueWatched(
        targetKey: String,
        watched: Boolean,
        toastLabel: String,
        onQueued: (String) -> Unit,
        onError: (String) -> Unit,
    ) {
        vmScope.launch {
            try {
                backend.enqueueMutation(LibraryMutation.Watched(targetKey, watched))
                onQueued(toastLabel)
            } catch (_: Exception) {
                onError("Couldn't update watched status.")
            }
        }
    }

    fun undoPendingMutation(): Boolean = backend.undoMutation()

    fun retryFailedMutation(): Boolean = backend.retryMutation()

    fun cancelPendingWatchedForPlayback(targetKey: String) {
        playbackPendingRefresh = true
        backend.cancelWatched(targetKey)
    }

    fun executeScopedMark(
        plan: ScopedMarkPlan,
        onFinished: (message: String, assertive: Boolean) -> Unit,
    ) {
        if (state.value.bulkMarkProgress != null) return
        val total = plan.episodesToWrite.size
        if (total == 0) return

        state.update { it.copy(bulkMarkProgress = BulkMarkProgress(0, total, plan.targetWatched)) }
        vmScope.launch {
            var completedCount = 0
            try {
                backend.markEpisodes(plan.episodesToWrite, plan.targetWatched) { done, _ ->
                    completedCount = done
                    state.update {
                        it.copy(bulkMarkProgress = BulkMarkProgress(done, total, plan.targetWatched))
                    }
                }
                state.update { it.copy(bulkMarkProgress = null) }
                refresh()
                val verb = if (plan.targetWatched) "watched" else "unwatched"
                val unit = if (total == 1) "episode" else "episodes"
                onFinished("Marked $total $unit $verb", false)
            } catch (e: CancellationException) {
                state.update { it.copy(bulkMarkProgress = null) }
                throw e
            } catch (_: Exception) {
                state.update { it.copy(bulkMarkProgress = null) }
                refresh()
                onFinished("Marked $completedCount of $total. Couldn't finish.", true)
            }
        }
    }

    fun loadMoreWithActor(actor: PlexCredit?) {
        val actorId = actor?.id?.trim()?.takeIf { it.isNotEmpty() }
        val actorName = actor?.tag?.trim()?.takeIf { it.isNotEmpty() }
        if (actorId == null || actorName == null) {
            return
        }
        if (state.value.moreWithActorId == actorId) return

        val gen = ++actorGeneration
        actorJob?.cancel()
        actorJob = vmScope.launch {
            val currentKey = state.value.metadata?.ratingKey ?: ratingKey
            val desiredType = if (state.value.isShow) "show" else "movie"
            val items = catalogResult {
                val sections = backend.sections()
                val matching = sections.filter { it.type.equals(desiredType, ignoreCase = true) }
                    .ifEmpty { sections }
                val collected = mutableListOf<MediaItem>()
                val seen = HashSet<String>()
                for (section in matching) {
                    val page = backend.fetchByActor(section.id, actorId, offset = 0, limit = 20)
                    for (item in page.items) {
                        val key = item.libraryRatingKey ?: item.ratingKey
                        if (key != currentKey && seen.add(key)) {
                            collected.add(item)
                        }
                    }
                    if (collected.size >= 15) break
                }
                collected.take(15)
            }.getOrDefault(emptyList())

            if (gen == actorGeneration) {
                state.update {
                    it.copy(
                        moreWithActorName = if (items.isNotEmpty()) actorName else null,
                        moreWithActorId = if (items.isNotEmpty()) actorId else null,
                        moreWithItems = items,
                        moreWithCheckedId = actorId,
                    )
                }
            }
        }
    }
}
