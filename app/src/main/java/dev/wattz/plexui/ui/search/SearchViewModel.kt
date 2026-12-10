package dev.wattz.plexui.ui.search

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SearchSource
import dev.wattz.plexui.data.SessionStore
import dev.wattz.plexui.data.StagedSearch
import dev.wattz.plexui.data.catalogResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
internal sealed interface TrendingLoadState {
    @Immutable
    data object Loading : TrendingLoadState
    @Immutable
    data class Loaded(val items: List<MediaItem>) : TrendingLoadState
    @Immutable
    data object Failed : TrendingLoadState
}

@Immutable
internal data class SearchUiState(
    val query: String = "",
    val scope: SearchScope = SearchScope.All,
    val staged: StagedSearch? = null,
    val previousServer: List<MediaItem> = emptyList(),
    val previousCatalog: List<MediaItem> = emptyList(),
    val trendingState: TrendingLoadState = TrendingLoadState.Loading,
    /** The query the shown snapshot belongs to; results dim while it differs from [query]. */
    val shownQuery: String = "",
    val availabilityRetrying: Boolean = false,
    val submitRequestId: Long = 0L,
    val activeSearchSeq: Long = 0L,
    val submittedSearchSeq: Long = 0L,
    val view: StagedSearchViewState = deriveStagedSearchView(
        staged = staged,
        previousServer = previousServer,
        previousCatalog = previousCatalog,
        scope = scope,
    ),
) {
    val trimmedQuery: String get() = query.trim()

    val trending: List<MediaItem>
        get() = (trendingState as? TrendingLoadState.Loaded)?.items.orEmpty()
}

internal class SearchViewModel(
    private val catalogRepository: CatalogRepository,
    private val sessionStore: SessionStore,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    val recentSearches: StateFlow<List<String>> = sessionStore.recentSearches.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )

    /** Kept off [SearchUiState] so moving D-pad focus across results causes 0 screen recompositions. */
    var focusedResultKey: String? = null
        private set

    private var searchJob: Job? = null
    private var trendingJob: Job? = null
    private var latestGeneration: Long = 0L
    private var searchSequence: Long = 0L
    private var waitingDebounce: Boolean = false
    private var activeQueryExecuted: String = ""

    init {
        loadDiscovery(forceTrending = true)
    }

    fun loadDiscovery(forceTrending: Boolean = false) {
        if (forceTrending || _uiState.value.trendingState !is TrendingLoadState.Loaded) {
            loadTrending()
        }
    }

    fun retryTrending() {
        loadTrending()
    }

    private fun loadTrending() {
        trendingJob?.cancel()
        trendingJob = viewModelScope.launch {
            _uiState.update { it.copy(trendingState = TrendingLoadState.Loading) }
            val result = catalogResult { catalogRepository.trending() }
            _uiState.update { state ->
                if (result.isSuccess) {
                    state.copy(trendingState = TrendingLoadState.Loaded(result.getOrThrow()))
                } else {
                    state.copy(trendingState = TrendingLoadState.Failed)
                }
            }
        }
    }

    fun onQueryChanged(nextQuery: String) {
        val prevTrimmed = _uiState.value.trimmedQuery
        val nextTrimmed = nextQuery.trim()
        if (nextTrimmed.isEmpty()) {
            searchJob?.cancel()
            waitingDebounce = false
            activeQueryExecuted = ""
            focusedResultKey = null
            _uiState.update {
                it.copy(
                    query = nextQuery,
                    staged = null,
                    previousServer = emptyList(),
                    previousCatalog = emptyList(),
                    activeSearchSeq = 0L,
                    submittedSearchSeq = 0L,
                    shownQuery = "",
                    view = EmptySearchViewState,
                )
            }
            return
        }
        _uiState.update { it.copy(query = nextQuery) }
        if (nextTrimmed == prevTrimmed && activeQueryExecuted == nextTrimmed) return
        runStagedSearch(nextTrimmed, debounceMs = SEARCH_DEBOUNCE_MS)
    }

    fun submitQuery(rawQuery: String = _uiState.value.query) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { sessionStore.recordRecentSearch(trimmed) }
        val currentState = _uiState.value
        val currentStaged = currentState.staged
        val needsFreshRun = activeQueryExecuted != trimmed ||
            waitingDebounce ||
            currentStaged == null ||
            currentStaged.server is SearchSource.Failed ||
            currentStaged.catalog is SearchSource.Failed ||
            currentState.activeSearchSeq != searchSequence
        val targetSeq = if (needsFreshRun) {
            runStagedSearch(trimmed, debounceMs = 0L)
        } else {
            searchSequence
        }
        _uiState.update {
            it.copy(
                query = rawQuery,
                submitRequestId = it.submitRequestId + 1L,
                submittedSearchSeq = targetSeq,
            )
        }
    }

    fun selectRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { sessionStore.recordRecentSearch(trimmed) }
        focusedResultKey = null
        val targetSeq = runStagedSearch(trimmed, debounceMs = 0L)
        _uiState.update {
            it.copy(
                query = trimmed,
                submitRequestId = it.submitRequestId + 1L,
                submittedSearchSeq = targetSeq,
            )
        }
    }

    fun clearQuery() {
        searchJob?.cancel()
        waitingDebounce = false
        activeQueryExecuted = ""
        focusedResultKey = null
        _uiState.update {
            it.copy(
                query = "",
                staged = null,
                previousServer = emptyList(),
                previousCatalog = emptyList(),
                activeSearchSeq = 0L,
                submittedSearchSeq = 0L,
                shownQuery = "",
                view = EmptySearchViewState,
            )
        }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { sessionStore.clearRecentSearches() }
    }

    fun setScope(scope: SearchScope) {
        _uiState.update { current ->
            if (current.scope == scope) current
            else current.copy(
                scope = scope,
                view = deriveStagedSearchView(
                    staged = current.staged,
                    previousServer = current.previousServer,
                    previousCatalog = current.previousCatalog,
                    scope = scope,
                ),
            )
        }
    }

    fun recordFocusedResult(key: String) {
        focusedResultKey = key
    }

    fun recordResultOpened(query: String = _uiState.value.trimmedQuery) {
        val trimmed = query.trim()
        if (trimmed.isNotEmpty()) {
            viewModelScope.launch { sessionStore.recordRecentSearch(trimmed) }
        }
    }

    fun retry() {
        val trimmed = _uiState.value.trimmedQuery
        if (trimmed.isEmpty()) return
        runStagedSearch(trimmed, debounceMs = 0L)
    }

    fun retryAvailability(sampleItem: MediaItem) {
        val trimmed = _uiState.value.trimmedQuery
        if (trimmed.isEmpty() || _uiState.value.availabilityRetrying) return
        viewModelScope.launch {
            _uiState.update { it.copy(availabilityRetrying = true) }
            try {
                catalogResult { catalogRepository.availability(sampleItem, refresh = true) }
                runStagedSearch(trimmed, debounceMs = 0L)
            } finally {
                _uiState.update { it.copy(availabilityRetrying = false) }
            }
        }
    }

    private fun runStagedSearch(trimmed: String, debounceMs: Long): Long {
        searchJob?.cancel()
        val seq = ++searchSequence
        waitingDebounce = debounceMs > 0L
        activeQueryExecuted = trimmed
        searchJob = viewModelScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            waitingDebounce = false
            try {
                catalogRepository.searchStaged(trimmed).collect { snapshot ->
                    if (snapshot.generation < latestGeneration) return@collect
                    latestGeneration = snapshot.generation
                    _uiState.update { current ->
                        val nextPrevServer = (snapshot.server as? SearchSource.Loaded)?.items ?: current.previousServer
                        val nextPrevCatalog = (snapshot.catalog as? SearchSource.Loaded)?.items ?: current.previousCatalog
                        val nextView = deriveStagedSearchView(
                            staged = snapshot,
                            previousServer = nextPrevServer,
                            previousCatalog = nextPrevCatalog,
                            scope = current.scope,
                        )
                        current.copy(
                            staged = snapshot,
                            shownQuery = trimmed,
                            activeSearchSeq = seq,
                            previousServer = nextPrevServer,
                            previousCatalog = nextPrevCatalog,
                            view = nextView,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                val failed = SearchSource.Failed(e)
                _uiState.update { current ->
                    val failedStaged = StagedSearch(++latestGeneration, failed, failed)
                    current.copy(
                        staged = failedStaged,
                        shownQuery = trimmed,
                        activeSearchSeq = seq,
                        view = deriveStagedSearchView(
                            staged = failedStaged,
                            previousServer = current.previousServer,
                            previousCatalog = current.previousCatalog,
                            scope = current.scope,
                        ),
                    )
                }
            }
        }
        return seq
    }

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 250L
        private val EmptySearchViewState = deriveStagedSearchView(
            staged = null,
            previousServer = emptyList(),
            previousCatalog = emptyList(),
            scope = SearchScope.All,
        )

        fun factory(
            catalogRepository: CatalogRepository,
            sessionStore: SessionStore,
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SearchViewModel(catalogRepository, sessionStore) as T
            }
        }
    }
}
