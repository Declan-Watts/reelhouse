package dev.wattz.plexui.ui.search

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.excludeServerSearchMatches
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SearchSource
import dev.wattz.plexui.data.StagedSearch
import dev.wattz.plexui.data.rankSearchResults
import dev.wattz.plexui.ui.kit.formatRuntime

internal const val SEARCH_RESULT_LIMIT = 30

internal enum class SearchScope(val id: String, val label: String) {
    All("all", "All"),
    Movies("movie", "Movies"),
    Shows("show", "TV Shows"),
}

@Immutable
internal data class SearchResults(
    val onServer: List<MediaItem>,
    val notDownloaded: List<MediaItem>,
) {
    val isEmpty: Boolean get() = onServer.isEmpty() && notDownloaded.isEmpty()
}

internal fun splitSearchResults(items: List<MediaItem>, query: String): SearchResults {
    val title = query.trim()
    val (onServer, notDownloaded) = items.partition { it.isInLibrary }
    return SearchResults(
        onServer.sortedByDescending { it.title.equals(title, ignoreCase = true) },
        notDownloaded.sortedByDescending { it.title.equals(title, ignoreCase = true) },
    )
}

internal fun filterSearchItemsByScope(items: List<MediaItem>, scope: SearchScope): List<MediaItem> =
    when (scope) {
        SearchScope.All -> items
        SearchScope.Movies -> items.filter { it.type.equals("movie", ignoreCase = true) }
        SearchScope.Shows -> items.filter {
            it.type.equals("show", ignoreCase = true) ||
                it.type.equals("season", ignoreCase = true) ||
                it.type.equals("episode", ignoreCase = true)
        }
    }

internal fun rankAndFilterSearchItems(query: String, items: List<MediaItem>): List<MediaItem> =
    rankSearchResults(query, items)

@Immutable
internal sealed interface SourceDisplayState {
    @Immutable
    data object Loading : SourceDisplayState
    @Immutable
    data class Loaded(val items: List<MediaItem>) : SourceDisplayState
    @Immutable
    data object Failed : SourceDisplayState
}

@Immutable
internal data class StagedSearchViewState(
    val server: SourceDisplayState,
    val catalog: SourceDisplayState,
    val isUpdating: Boolean,
    val atCap: Boolean,
    val catalogHasUnknownAvailability: Boolean,
    val hasAnyResults: Boolean,
    val bothLoadedAndEmpty: Boolean,
)

internal fun deriveStagedSearchView(
    staged: StagedSearch?,
    previousServer: List<MediaItem>,
    previousCatalog: List<MediaItem>,
    scope: SearchScope,
): StagedSearchViewState {
    val serverPending = staged == null || staged.server is SearchSource.Pending
    val catalogPending = staged == null || staged.catalog is SearchSource.Pending

    val rawServerItems = (staged?.server as? SearchSource.Loaded)?.items
    val rawCatalogItems = (staged?.catalog as? SearchSource.Loaded)?.items

    val hasPrevious = previousServer.isNotEmpty() || previousCatalog.isNotEmpty()
    val isUpdating = (serverPending || catalogPending) && hasPrevious

    val serverState: SourceDisplayState = when (val src = staged?.server) {
        null, SearchSource.Pending ->
            if (hasPrevious) SourceDisplayState.Loaded(filterSearchItemsByScope(previousServer, scope))
            else SourceDisplayState.Loading
        is SearchSource.Failed -> SourceDisplayState.Failed
        is SearchSource.Loaded -> SourceDisplayState.Loaded(filterSearchItemsByScope(src.items, scope))
    }

    val rawCatalogState: SourceDisplayState = when (val src = staged?.catalog) {
        null, SearchSource.Pending ->
            if (hasPrevious) SourceDisplayState.Loaded(filterSearchItemsByScope(previousCatalog, scope))
            else SourceDisplayState.Loading
        is SearchSource.Failed -> SourceDisplayState.Failed
        is SearchSource.Loaded -> SourceDisplayState.Loaded(filterSearchItemsByScope(src.items, scope))
    }

    val displayedServer = (serverState as? SourceDisplayState.Loaded)?.items.orEmpty()
    val catalogState = if (rawCatalogState is SourceDisplayState.Loaded) {
        SourceDisplayState.Loaded(excludeServerSearchMatches(rawCatalogState.items, displayedServer))
    } else rawCatalogState
    val displayedCatalog = (catalogState as? SourceDisplayState.Loaded)?.items.orEmpty()
    val totalRaw = (rawServerItems?.size ?: 0) + (rawCatalogItems?.size ?: 0)
    val atCap = !serverPending && !catalogPending && totalRaw >= SEARCH_RESULT_LIMIT
    val catalogHasUnknown = displayedCatalog.any { it.availability is MediaAvailability.Unknown }
    val hasAny = displayedServer.isNotEmpty() || displayedCatalog.isNotEmpty()
    val bothLoadedAndEmpty =
        staged?.server is SearchSource.Loaded &&
            staged.catalog is SearchSource.Loaded &&
            !hasAny

    return StagedSearchViewState(
        server = serverState,
        catalog = catalogState,
        isUpdating = isUpdating,
        atCap = atCap,
        catalogHasUnknownAvailability = catalogHasUnknown,
        hasAnyResults = hasAny,
        bothLoadedAndEmpty = bothLoadedAndEmpty,
    )
}

internal fun isSubmitFocusReady(
    staged: StagedSearch?,
    activeSearchSeq: Long,
    submittedSearchSeq: Long,
    scope: SearchScope,
): Boolean {
    if (staged == null || submittedSearchSeq <= 0L || activeSearchSeq != submittedSearchSeq) {
        return false
    }
    return when (val server = staged.server) {
        SearchSource.Pending -> false
        is SearchSource.Loaded -> {
            if (filterSearchItemsByScope(server.items, scope).isNotEmpty()) {
                true
            } else {
                staged.catalog !is SearchSource.Pending
            }
        }
        is SearchSource.Failed -> staged.catalog !is SearchSource.Pending
    }
}

internal fun shouldCatalogReceiveFirstFocus(
    server: SourceDisplayState,
    catalog: SourceDisplayState,
): Boolean {
    val serverItems = (server as? SourceDisplayState.Loaded)?.items.orEmpty()
    if (serverItems.isNotEmpty()) return false
    val catalogItems = (catalog as? SourceDisplayState.Loaded)?.items.orEmpty()
    return when (server) {
        is SourceDisplayState.Loaded -> true
        SourceDisplayState.Failed -> catalogItems.isNotEmpty()
        SourceDisplayState.Loading -> false
    }
}

internal fun searchResultItemKey(section: String, item: MediaItem): String =
    "${section}_${item.type}_${item.ratingKey}"

/** S1/S2 result layout: one best match, then the server row, then the catalog row, never repeating it. */
@Immutable
internal data class SearchResultLayout(
    val best: MediaItem?,
    val server: List<MediaItem>,
    val catalog: List<MediaItem>,
)

private const val BEST_PROGRESS_WINDOW = 5

private fun sameTitle(item: MediaItem, query: String): Boolean =
    item.primaryTitle.trim().equals(query, ignoreCase = true) || item.title.trim().equals(query, ignoreCase = true)

/**
 * Picks the best match. On your server wins: a title you are part way through (among the top
 * [BEST_PROGRESS_WINDOW] ranked hits), then an exact title, then the top hit. Only when nothing is
 * on your server does the catalog supply it (exact title first).
 */
internal fun layoutSearchResults(
    query: String,
    server: List<MediaItem>,
    catalog: List<MediaItem>,
): SearchResultLayout {
    val q = query.trim()
    val best = server.take(BEST_PROGRESS_WINDOW).firstOrNull { it.isPartiallyWatched }
        ?: server.firstOrNull { sameTitle(it, q) }
        ?: server.firstOrNull()
        ?: catalog.firstOrNull { sameTitle(it, q) }
        ?: catalog.firstOrNull()
    return SearchResultLayout(
        best = best,
        server = server.filter { it !== best },
        catalog = catalog.filter { it !== best },
    )
}

internal enum class BestActionKind { Resume, Play, Episodes, Details }

@Immutable
internal data class BestAction(
    val kind: BestActionKind,
    /** Library key to play; null when OK opens the title page. */
    val playKey: String?,
    val sublabel: String?,
)

/** What OK does on the best match: Resume or Play a film or episode, otherwise open its page. */
internal fun bestMatchAction(item: MediaItem): BestAction {
    val key = item.libraryRatingKey
    val playable = key != null && (item.type.equals("movie", ignoreCase = true) || item.isEpisode)
    return when {
        playable && item.isPartiallyWatched -> BestAction(BestActionKind.Resume, key, item.remainingLabel)
        playable -> BestAction(BestActionKind.Play, key, formatRuntime(item.durationMs))
        key != null -> BestAction(BestActionKind.Episodes, null, null)
        else -> BestAction(BestActionKind.Details, null, null)
    }
}

/** Results dim to 60% while they belong to an older query or a source is refreshing (no skeletons). */
internal fun searchResultsDimmed(trimmedQuery: String, shownQuery: String, isUpdating: Boolean): Boolean =
    trimmedQuery.isNotEmpty() && (isUpdating || !trimmedQuery.equals(shownQuery, ignoreCase = true))

private fun editDistance(a: String, b: String): Int {
    var prev = IntArray(b.length + 1) { it }
    for (i in 1..a.length) {
        val cur = IntArray(b.length + 1)
        cur[0] = i
        for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
        }
        prev = cur
    }
    return prev[b.length]
}

/** "Did you mean" for a query with no matches: the closest candidate within two edits, if any. */
internal fun didYouMean(query: String, candidates: List<String>): String? {
    val q = query.trim().lowercase()
    if (q.length < 3) return null
    return candidates
        .asSequence()
        .map { it.trim().lowercase() }
        .filter { it.isNotEmpty() && it != q }
        .map { it to editDistance(q, it) }
        .filter { (candidate, distance) -> distance <= 2 && distance <= candidate.length / 2 }
        .minByOrNull { it.second }
        ?.first
}
