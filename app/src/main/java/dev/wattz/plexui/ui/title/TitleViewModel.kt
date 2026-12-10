package dev.wattz.plexui.ui.title

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.Availability
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.MutationState
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.WatchlistSnapshot
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.fetchDiscoverTitle
import dev.wattz.plexui.data.toMediaItem
import dev.wattz.plexui.ui.TitleSeed
import dev.wattz.plexui.ui.kit.AvailabilityDisplayState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal const val TITLE_RESUME_REFRESH_TTL_MS = 3_000L

@Immutable
internal data class TitleUiState(
    val seed: TitleSeed? = null,
    val metadata: PlexMetadataDto? = null,
    val libraryKey: String? = null,
    val availabilityState: AvailabilityDisplayState = AvailabilityDisplayState.UnknownPending,
    val watchlistSnapshot: WatchlistSnapshot = WatchlistSnapshot(),
    val isUpdatingWatchlist: Boolean = false,
    val mutationState: MutationState = MutationState(),
    val related: List<MediaItem> = emptyList(),
    val isLoading: Boolean = true,
    val loadError: String? = null,
) {
    fun membershipFor(discoverKey: String): Membership =
        watchlistSnapshot.membership(discoverKey)
}

internal class TitleViewModel(
    private val app: PlexUiApp,
    private val discoverKey: String,
    seed: TitleSeed? = null,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : ViewModel() {
    private val catalog = app.catalogRepository
    private val state = MutableStateFlow(
        TitleUiState(
            seed = seed,
            watchlistSnapshot = catalog.watchlistStore.state.value,
            mutationState = catalog.mutations.state.value,
        ),
    )
    val uiState = state.asStateFlow()

    private var loadJob: Job? = null
    private var relatedJob: Job? = null
    private var availabilityJob: Job? = null
    private var watchlistCheckJob: Job? = null
    private var lastLoadedAtMs = Long.MIN_VALUE

    init {
        viewModelScope.launch {
            catalog.watchlistStore.state.collect { snapshot ->
                state.update { current ->
                    if (current.watchlistSnapshot == snapshot) current
                    else current.copy(watchlistSnapshot = snapshot)
                }
            }
        }
        viewModelScope.launch {
            catalog.mutations.state.collect { mutations ->
                state.update { current ->
                    if (current.mutationState == mutations) current
                    else current.copy(mutationState = mutations)
                }
            }
        }
    }

    /** Refreshes on ON_RESUME unless metadata and availability were freshly loaded within [TITLE_RESUME_REFRESH_TTL_MS]. */
    fun refreshOnResume() {
        val current = state.value
        val fresh = current.metadata != null &&
            current.loadError == null &&
            current.availabilityState != AvailabilityDisplayState.UnknownFailed &&
            lastLoadedAtMs != Long.MIN_VALUE &&
            (clockMs() - lastLoadedAtMs) in 0L until TITLE_RESUME_REFRESH_TTL_MS
        if (fresh) return
        refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val hadMetadata = state.value.metadata != null
            state.update { it.copy(loadError = null, isLoading = !hadMetadata) }
            try {
                val session = app.sessionStore.sessionFlow.first()
                val token = requireNotNull(session.authToken)
                val clientId = app.sessionStore.getOrCreateClientId()
                val metadata = state.value.metadata ?: fetchDiscoverTitle(
                    app.httpClient,
                    token,
                    clientId,
                    app.deviceName,
                    discoverKey,
                    authRecovery = app.authRecoveryCoordinator,
                )
                val item = metadata.toDiscoverItem()
                lastLoadedAtMs = clockMs()

                // Fast path: already in the in-memory library index
                val cached = catalog.peekCachedAvailability(item)
                if (cached is MediaAvailability.InLibrary) {
                    state.update {
                        it.copy(
                            metadata = metadata,
                            libraryKey = cached.ratingKey,
                            availabilityState = AvailabilityDisplayState.Available,
                            isLoading = false,
                        )
                    }
                    return@launch
                }

                state.update { current ->
                    if (current.metadata === metadata && !current.isLoading && current.loadError == null) {
                        current
                    } else {
                        current.copy(metadata = metadata, isLoading = false, loadError = null)
                    }
                }

                // Check membership via shared WatchlistStore
                if (state.value.membershipFor(discoverKey) == Membership.Unknown) {
                    watchlistCheckJob?.cancel()
                    watchlistCheckJob = viewModelScope.launch {
                        catalogResult { catalog.membership(discoverKey) }
                    }
                }

                // Load related titles in parallel
                if (state.value.related.isEmpty()) {
                    relatedJob?.cancel()
                    relatedJob = viewModelScope.launch {
                        catalogResult { catalog.related(item) }.onSuccess { related ->
                            state.update { current ->
                                if (current.related == related) current else current.copy(related = related)
                            }
                        }
                    }
                }

                // Resolve availability in place without blocking buttons (CONCEPT 2.1, 4.7, 2A.6)
                checkAvailability(item, refresh = false)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.update {
                    it.copy(
                        isLoading = false,
                        loadError = "Could not load title details.",
                    )
                }
            }
        }
    }

    fun retryAvailability() {
        val item = state.value.metadata?.toDiscoverItem() ?: return
        checkAvailability(item, refresh = true)
    }

    private fun checkAvailability(item: MediaItem, refresh: Boolean) {
        availabilityJob?.cancel()
        state.update { it.copy(availabilityState = AvailabilityDisplayState.UnknownPending) }
        availabilityJob = viewModelScope.launch {
            val result = catalogResult { catalog.availability(item, refresh = refresh) }
            val availability = result.getOrNull()
            lastLoadedAtMs = clockMs()
            when (availability) {
                is Availability.Available -> {
                    state.update {
                        it.copy(
                            libraryKey = availability.key,
                            availabilityState = AvailabilityDisplayState.Available,
                        )
                    }
                }
                Availability.Missing -> {
                    state.update { it.copy(availabilityState = AvailabilityDisplayState.Missing) }
                }
                Availability.Unknown, null -> {
                    state.update { it.copy(availabilityState = AvailabilityDisplayState.UnknownFailed) }
                }
            }
        }
    }

    fun toggleWatchlist(onResult: (toastText: String, undoable: Boolean, assertive: Boolean) -> Unit) {
        val current = state.value
        val item = current.metadata?.toDiscoverItem() ?: return
        if (current.isUpdatingWatchlist) return

        val membership = current.membershipFor(discoverKey)
        if (membership == Membership.Unknown) return

        if (membership == Membership.Member) {
            viewModelScope.launch {
                try {
                    catalog.mutations.enqueue(LibraryMutation.RemoveWatchlist(item))
                    onResult("Removed from your watchlist", true, false)
                } catch (_: Exception) {
                    onResult("Couldn't remove from your watchlist.", false, true)
                }
            }
            return
        }

        val pendingRemove = current.mutationState.pending as? LibraryMutation.RemoveWatchlist
        if (pendingRemove != null && pendingRemove.key == discoverKey) {
            catalog.mutations.undo()
            onResult("Saved to your watchlist", false, false)
            return
        }

        state.update { it.copy(isUpdatingWatchlist = true) }
        viewModelScope.launch {
            val result = catalogResult { catalog.addToWatchlist(item) }
            state.update { it.copy(isUpdatingWatchlist = false) }
            if (result.isSuccess) {
                onResult("Saved to your watchlist", false, false)
            } else {
                onResult("Couldn't save to your watchlist. Try again.", false, true)
            }
        }
    }

    fun undoPendingMutation(): Boolean = catalog.mutations.undo()

    fun retryFailedMutation(): Boolean = catalog.mutations.retry()

    private fun PlexMetadataDto.toDiscoverItem(): MediaItem {
        val item = toMediaItem(availability = MediaAvailability.NotInLibrary)
        return item.copy(guid = item.guid?.takeIf { it.isNotBlank() } ?: "plex://$type/$discoverKey")
    }
}
