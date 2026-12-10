package dev.wattz.plexui.ui.watchlist

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.WatchlistSnapshot
import dev.wattz.plexui.data.catalogResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
sealed interface SuggestionsLoadState {
    data object Loading : SuggestionsLoadState
    @Immutable
    data class Loaded(val items: List<MediaItem>) : SuggestionsLoadState
    data object Failed : SuggestionsLoadState
}

@Immutable
data class WatchlistUiState(
    val isLoading: Boolean = true,
    val hasLoaded: Boolean = false,
    val ready: List<MediaItem> = emptyList(),
    val waiting: List<MediaItem> = emptyList(),
    val unknown: List<MediaItem> = emptyList(),
    val hasTimestamps: Boolean = false,
    val sort: WatchlistSort = WatchlistSort.Saved,
    val errorMessage: String? = null,
    val retryingAvailability: Boolean = false,
    val suggestionsState: SuggestionsLoadState = SuggestionsLoadState.Loading,
    val savingSuggestionKeys: Set<String> = emptySet(),
    /** Suggestions saved from the empty state this visit (W12: the card shows Saved until Undo). */
    val savedSuggestionKeys: Set<String> = emptySet(),
    /** Card keys currently on the watchlist. */
    val watchlistKeys: Set<String> = emptySet(),
    val failedRemovalId: Long = 0L,
) {
    val trendingSuggestions: List<MediaItem>
        get() = (suggestionsState as? SuggestionsLoadState.Loaded)?.items.orEmpty()

    val isEmpty: Boolean
        get() = hasLoaded && ready.isEmpty() && waiting.isEmpty() && unknown.isEmpty() && errorMessage == null

    internal val groups: WatchlistGroups
        get() = WatchlistGroups(
            ready = ready,
            waiting = waiting,
            unknown = unknown,
            hasTimestamps = hasTimestamps,
        )
}

/** W12 empty state: Trending fills the whole row (7 posters, the shared grid count). */
internal const val SUGGESTION_COUNT = 7

class WatchlistViewModel(
    private val catalogRepository: CatalogRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WatchlistUiState())
    val uiState: StateFlow<WatchlistUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var sortJob: Job? = null
    private var suggestionsJob: Job? = null
    private var suggestionsStarted = false
    private var enrichedByKey: Map<String, MediaItem> = emptyMap()
    private var sourceItems: List<MediaItem> = emptyList()
    private var lastReportedFailure: Throwable? = null

    init {
        observeWatchlistStore()
        observeMutations()
    }

    private fun observeWatchlistStore() {
        viewModelScope.launch {
            catalogRepository.watchlistStore.state.collect { snapshot ->
                applySnapshot(snapshot)
            }
        }
    }

    private fun observeMutations() {
        viewModelScope.launch {
            catalogRepository.mutations.state.collect { mutationState ->
                val failure = mutationState.failure
                if (failure != null &&
                    failure.action is LibraryMutation.RemoveWatchlist &&
                    failure.error !== lastReportedFailure
                ) {
                    lastReportedFailure = failure.error
                    _uiState.update { it.copy(failedRemovalId = it.failedRemovalId + 1L) }
                } else if (failure == null) {
                    lastReportedFailure = null
                }
            }
        }
    }

    private suspend fun applySnapshot(snapshot: WatchlistSnapshot) {
        if (!snapshot.loaded && snapshot.items.isEmpty() && !_uiState.value.hasLoaded) {
            return
        }
        var needsAvailabilityEnrich = false
        val merged = snapshot.items.map { raw ->
            val key = watchlistCardKey(raw)
            val cached = enrichedByKey[key]
            if (cached != null) {
                cached.copy(
                    onWatchlist = true,
                    watchlistedAt = raw.watchlistedAt ?: cached.watchlistedAt,
                )
            } else {
                needsAvailabilityEnrich = true
                raw
            }
        }
        publishGrouped(merged, isLoaded = snapshot.loaded || _uiState.value.hasLoaded)
        if (needsAvailabilityEnrich && loadJob?.isActive != true) {
            load(silent = true)
        }
    }

    fun load(silent: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (!_uiState.value.hasLoaded && !silent) {
                _uiState.update { it.copy(isLoading = true, errorMessage = null) }
            }
            val startVersion = catalogRepository.watchlistStore.state.value.version
            val result = try {
                Result.success(catalogRepository.watchlist())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }

            if (result.isSuccess) {
                val items = result.getOrThrow()
                enrichedByKey = enrichedByKey + items.associateBy(::watchlistCardKey)
                val currentSnapshot = catalogRepository.watchlistStore.state.value
                if (currentSnapshot.version != startVersion) {
                    applySnapshot(currentSnapshot)
                } else {
                    publishGrouped(items, isLoaded = true)
                }
            } else if (!_uiState.value.hasLoaded) {
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = "Could not load your watchlist.",
                    )
                }
            }
        }
    }

    fun retryAvailability() {
        val sample = _uiState.value.unknown.firstOrNull() ?: return
        if (_uiState.value.retryingAvailability) return
        viewModelScope.launch {
            _uiState.update { it.copy(retryingAvailability = true) }
            try {
                catalogResult { catalogRepository.availability(sample, refresh = true) }
                val items = catalogResult { catalogRepository.watchlist() }.getOrNull()
                if (items != null) {
                    enrichedByKey = items.associateBy(::watchlistCardKey)
                    publishGrouped(items, isLoaded = true)
                }
            } finally {
                _uiState.update { it.copy(retryingAvailability = false) }
            }
        }
    }

    fun setSort(sort: WatchlistSort) {
        if (_uiState.value.sort == sort) return
        _uiState.update { it.copy(sort = sort) }
        val items = sourceItems
        sortJob?.cancel()
        sortJob = viewModelScope.launch {
            val grouped = withContext(Dispatchers.Default) { groupWatchlistItems(items, sort) }
            _uiState.update { state ->
                if (state.sort != sort) {
                    state
                } else {
                    state.copy(
                        ready = grouped.ready,
                        waiting = grouped.waiting,
                        unknown = grouped.unknown,
                        hasTimestamps = grouped.hasTimestamps,
                    )
                }
            }
        }
    }

    fun removeItem(item: MediaItem) {
        viewModelScope.launch {
            runCatching {
                catalogRepository.mutations.enqueue(LibraryMutation.RemoveWatchlist(item))
            }
        }
    }

    fun undoRemoval(): Boolean = catalogRepository.mutations.undo()

    fun retryRemoval(): Boolean = catalogRepository.mutations.retry()

    fun saveSuggestion(item: MediaItem, onSaved: () -> Unit, onError: () -> Unit) {
        val key = watchlistCardKey(item)
        if (key in _uiState.value.savingSuggestionKeys) return
        viewModelScope.launch {
            _uiState.update { it.copy(savingSuggestionKeys = it.savingSuggestionKeys + key) }
            try {
                catalogRepository.addToWatchlist(item)
                _uiState.update { it.copy(savedSuggestionKeys = it.savedSuggestionKeys + key) }
                onSaved()
                load(silent = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                onError()
            } finally {
                _uiState.update { it.copy(savingSuggestionKeys = it.savingSuggestionKeys - key) }
            }
        }
    }

    /** Undo on the "Saved" toast: takes the suggestion off the watchlist again. */
    fun undoSuggestion(item: MediaItem) {
        val key = watchlistCardKey(item)
        _uiState.update { it.copy(savedSuggestionKeys = it.savedSuggestionKeys - key) }
        viewModelScope.launch {
            catalogResult { catalogRepository.removeFromWatchlist(item) }
            load(silent = true)
        }
    }

    fun retryTrendingSuggestions() {
        suggestionsStarted = true
        loadTrendingSuggestions()
    }

    private fun loadTrendingSuggestions() {
        suggestionsJob?.cancel()
        suggestionsJob = viewModelScope.launch {
            _uiState.update { it.copy(suggestionsState = SuggestionsLoadState.Loading) }
            val result = catalogResult { catalogRepository.trending() }
            _uiState.update { state ->
                if (result.isSuccess) {
                    state.copy(
                        suggestionsState = SuggestionsLoadState.Loaded(
                            selectWatchlistSuggestions(result.getOrThrow(), SUGGESTION_COUNT),
                        ),
                    )
                } else {
                    state.copy(suggestionsState = SuggestionsLoadState.Failed)
                }
            }
        }
    }

    private suspend fun publishGrouped(items: List<MediaItem>, isLoaded: Boolean) {
        sourceItems = items
        val sort = _uiState.value.sort
        val (grouped, keys) = withContext(Dispatchers.Default) {
            groupWatchlistItems(items, sort) to items.mapTo(HashSet(items.size * 2), ::watchlistCardKey)
        }
        val latestSort = _uiState.value.sort
        val finalGrouped = if (latestSort == sort) {
            grouped
        } else {
            withContext(Dispatchers.Default) { groupWatchlistItems(items, latestSort) }
        }
        _uiState.update { current ->
            current.copy(
                isLoading = false,
                hasLoaded = isLoaded,
                ready = finalGrouped.ready,
                waiting = finalGrouped.waiting,
                unknown = finalGrouped.unknown,
                hasTimestamps = finalGrouped.hasTimestamps,
                watchlistKeys = keys,
                errorMessage = null,
            )
        }
        // Only fetch Trending suggestions when the watchlist is actually empty.
        if (isLoaded && items.isEmpty() && !suggestionsStarted) {
            suggestionsStarted = true
            loadTrendingSuggestions()
        }
    }

    companion object {
        fun factory(catalogRepository: CatalogRepository): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return WatchlistViewModel(catalogRepository) as T
                }
            }
    }
}
