package dev.wattz.plexui.ui.browse

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.FirstCharacter
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.LibraryPage
import dev.wattz.plexui.data.LibraryQuery
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.LibrarySort
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SavedBrowseState
import dev.wattz.plexui.data.WatchState
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatCount
import dev.wattz.plexui.ui.kit.formatTimeLeft
import dev.wattz.plexui.ui.kit.showProgressLabel

internal const val BROWSE_PAGE_SIZE = 60

internal enum class BrowseView(val wireValue: String, val label: String) {
    Genres("genres", "Genres"),
    All("all", "All"),
    Unwatched("unwatched", "Unwatched"),
    Collections("collections", "Collections"),
    ;

    companion object {
        fun fromWire(value: String?): BrowseView =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: Genres
    }
}

@Immutable
internal data class BrowseSortOption(
    val sort: LibrarySort,
    val label: String,
    val sublabel: String? = null,
)

internal val AllBrowseSortOptions: List<BrowseSortOption> = listOf(
    BrowseSortOption(LibrarySort.Title, "Title"),
    BrowseSortOption(LibrarySort.Added, "Recently added"),
    BrowseSortOption(LibrarySort.Released, "Release date", "Newest first"),
    BrowseSortOption(LibrarySort.CriticRating, "Critic rating", "Titles without a score go last"),
)

internal fun librarySortFromWire(value: String?): LibrarySort =
    LibrarySort.entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) } ?: LibrarySort.Title

internal fun sortLabel(sort: LibrarySort): String =
    AllBrowseSortOptions.first { it.sort == sort }.label

internal fun sortChipLabel(sort: LibrarySort): String = "Sort: ${sortLabel(sort)}"

internal fun availableSortOptions(supportsCriticRating: Boolean): List<BrowseSortOption> =
    if (supportsCriticRating) {
        AllBrowseSortOptions
    } else {
        AllBrowseSortOptions.filterNot { it.sort == LibrarySort.CriticRating }
    }

internal fun coerceSortForCapabilities(sort: LibrarySort, supportsCriticRating: Boolean): LibrarySort =
    if (sort == LibrarySort.CriticRating && !supportsCriticRating) LibrarySort.Title else sort

/** Pure Browse bar & navigation state (CONCEPT 4.4). */
@Immutable
internal data class BrowseBarState(
    val sectionId: String? = null,
    val view: BrowseView = BrowseView.Genres,
    val sort: LibrarySort = LibrarySort.Title,
    val genreSlug: String? = null,
    val genreUnwatched: Boolean = false,
    val collectionKey: String? = null,
    val collectionTitle: String? = null,
) {
    val isInGenreResults: Boolean get() = genreSlug != null
    val isInCollectionDetail: Boolean get() = collectionKey != null

    val effectiveUnwatched: Boolean
        get() = when {
            isInCollectionDetail -> false
            isInGenreResults -> genreUnwatched
            view == BrowseView.Unwatched -> true
            else -> false
        }

    val supportsSort: Boolean
        get() = when {
            isInCollectionDetail -> false
            isInGenreResults -> true
            view == BrowseView.All || view == BrowseView.Unwatched -> true
            else -> false
        }

    val supportsAz: Boolean
        get() = supportsSort && sort == LibrarySort.Title

    fun toLibraryQuery(genreTagIds: List<String> = emptyList()): LibraryQuery = LibraryQuery(
        sort = sort,
        unwatched = effectiveUnwatched,
        genreIds = if (isInGenreResults) genreTagIds else emptyList(),
    )

    fun toSavedBrowseState(): SavedBrowseState? {
        val sec = sectionId ?: return null
        return SavedBrowseState(
            sectionId = sec,
            view = view.wireValue,
            sort = sort.wireValue,
            unwatched = effectiveUnwatched,
            genreSlug = genreSlug,
            collectionKey = collectionKey,
            offset = 0,
            focusedKey = null,
        )
    }

    companion object {
        fun fromSaved(saved: SavedBrowseState, sections: List<LibrarySection>): BrowseBarState {
            val validSection = sections.firstOrNull { it.id == saved.sectionId } ?: sections.firstOrNull()
            val view = BrowseView.fromWire(saved.view)
            val sort = librarySortFromWire(saved.sort)
            val genreSlug = saved.genreSlug?.takeIf { it.isNotBlank() }
            val collectionKey = if (genreSlug == null) saved.collectionKey?.takeIf { it.isNotBlank() } else null
            return BrowseBarState(
                sectionId = validSection?.id,
                view = if (collectionKey != null) BrowseView.Collections else view,
                sort = sort,
                genreSlug = genreSlug,
                genreUnwatched = genreSlug != null && saved.unwatched,
                collectionKey = collectionKey,
            )
        }
    }
}

internal sealed interface BrowseBarAction {
    data class SelectSection(val sectionId: String, val supportsCriticRating: Boolean = false) : BrowseBarAction
    data class SelectType(
        val type: String,
        val sections: List<LibrarySection>,
        val rememberedByType: Map<String, String> = emptyMap(),
        val supportsCriticRating: Boolean = false,
    ) : BrowseBarAction
    data class SelectView(val view: BrowseView) : BrowseBarAction
    data class SelectSort(val sort: LibrarySort, val supportsCriticRating: Boolean) : BrowseBarAction
    data class OpenGenre(val genreSlug: String, val sectionId: String? = null) : BrowseBarAction
    data object ToggleGenreUnwatched : BrowseBarAction
    data object ExitGenre : BrowseBarAction
    data class OpenCollection(val collectionKey: String, val collectionTitle: String) : BrowseBarAction
    data object ExitCollection : BrowseBarAction
    data object ClearFilters : BrowseBarAction
    data class ApplyCapabilities(val supportsCriticRating: Boolean) : BrowseBarAction
}

internal fun reduceBrowseBar(state: BrowseBarState, action: BrowseBarAction): BrowseBarState = when (action) {
    is BrowseBarAction.SelectSection -> {
        if (state.sectionId == action.sectionId && !state.isInGenreResults && !state.isInCollectionDetail) {
            state
        } else {
            state.copy(
                sectionId = action.sectionId,
                sort = coerceSortForCapabilities(state.sort, action.supportsCriticRating),
                genreSlug = null,
                genreUnwatched = false,
                collectionKey = null,
                collectionTitle = null,
            )
        }
    }

    is BrowseBarAction.SelectType -> {
        val matching = action.sections.filter { it.type.equals(action.type, ignoreCase = true) }
        val remembered = action.rememberedByType[action.type.lowercase()]
        val target = matching.firstOrNull { it.id == remembered } ?: matching.firstOrNull()
        if (target == null) {
            state
        } else {
            state.copy(
                sectionId = target.id,
                sort = coerceSortForCapabilities(state.sort, action.supportsCriticRating),
                genreSlug = null,
                genreUnwatched = false,
                collectionKey = null,
                collectionTitle = null,
            )
        }
    }

    is BrowseBarAction.SelectView -> state.copy(
        view = action.view,
        genreSlug = null,
        genreUnwatched = false,
        collectionKey = null,
        collectionTitle = null,
    )

    is BrowseBarAction.SelectSort -> {
        if (!state.supportsSort) state
        else state.copy(sort = coerceSortForCapabilities(action.sort, action.supportsCriticRating))
    }

    is BrowseBarAction.OpenGenre -> state.copy(
        sectionId = action.sectionId ?: state.sectionId,
        view = BrowseView.Genres,
        genreSlug = action.genreSlug,
        genreUnwatched = false,
        collectionKey = null,
        collectionTitle = null,
    )

    is BrowseBarAction.ToggleGenreUnwatched -> {
        if (!state.isInGenreResults) state
        else state.copy(genreUnwatched = !state.genreUnwatched)
    }

    is BrowseBarAction.ExitGenre -> state.copy(
        genreSlug = null,
        genreUnwatched = false,
    )

    is BrowseBarAction.OpenCollection -> state.copy(
        view = BrowseView.Collections,
        genreSlug = null,
        genreUnwatched = false,
        collectionKey = action.collectionKey,
        collectionTitle = action.collectionTitle,
    )

    is BrowseBarAction.ExitCollection -> state.copy(
        collectionKey = null,
        collectionTitle = null,
    )

    is BrowseBarAction.ClearFilters -> when {
        state.isInGenreResults && state.genreUnwatched -> state.copy(genreUnwatched = false)
        state.isInGenreResults -> state.copy(genreSlug = null, genreUnwatched = false, view = BrowseView.All)
        state.view == BrowseView.Unwatched -> state.copy(view = BrowseView.All)
        else -> state.copy(view = BrowseView.All, sort = LibrarySort.Title, genreSlug = null, genreUnwatched = false)
    }

    is BrowseBarAction.ApplyCapabilities -> state.copy(
        sort = coerceSortForCapabilities(state.sort, action.supportsCriticRating),
    )
}

internal fun resolveGenreGroup(groups: List<GenreGroup>, slugOrTagId: String?): GenreGroup? {
    val needle = slugOrTagId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return groups.firstOrNull { it.slug.equals(needle, ignoreCase = true) }
        ?: groups.firstOrNull { needle in it.tagIds }
}

/** Paged grid state with stop rules and mid-page failure retention (CONCEPT 4.4). */
@Immutable
internal data class BrowsePageState(
    val items: List<MediaItem> = emptyList(),
    val windowOffset: Int = 0,
    val totalSize: Int? = null,
    val nextOffset: Int? = null,
    val initialLoading: Boolean = false,
    val loadingMore: Boolean = false,
    val initialError: String? = null,
    val loadMoreError: String? = null,
    val activeLetter: String? = null,
) {
    val hasMore: Boolean get() = nextOffset != null
    val seenKeys: Set<String> get() = items.mapTo(LinkedHashSet()) { it.ratingKey }
}

internal fun applyFirstBrowsePage(
    page: LibraryPage,
    windowOffset: Int = 0,
    activeLetter: String? = null,
): BrowsePageState {
    val deduped = page.items.distinctBy { it.ratingKey }
    val next = page.nextOffset?.takeIf { deduped.isNotEmpty() && it > windowOffset }
    return BrowsePageState(
        items = deduped,
        windowOffset = windowOffset,
        totalSize = page.totalSize,
        nextOffset = next,
        initialLoading = false,
        loadingMore = false,
        initialError = null,
        loadMoreError = null,
        activeLetter = activeLetter,
    )
}

internal fun appendBrowsePage(current: BrowsePageState, page: LibraryPage): BrowsePageState {
    val existingKeys = current.items.mapTo(HashSet()) { it.ratingKey }
    val added = page.items.filter { it.ratingKey.isNotBlank() && existingKeys.add(it.ratingKey) }
    val merged = if (added.isEmpty()) current.items else current.items + added
    val next = if (added.isEmpty()) null else page.nextOffset?.takeIf { nextCursor ->
        val total = page.totalSize ?: current.totalSize
        nextCursor > current.windowOffset + current.items.size && (total == null || nextCursor < total)
    }
    return current.copy(
        items = merged,
        totalSize = page.totalSize ?: current.totalSize,
        nextOffset = next,
        loadingMore = false,
        loadMoreError = null,
    )
}

internal fun failBrowseLoadMore(current: BrowsePageState, message: String): BrowsePageState =
    current.copy(
        loadingMore = false,
        loadMoreError = message,
    )

internal sealed interface BrowseLetterJump {
    data class AlreadyLoaded(val localIndex: Int) : BrowseLetterJump
    data class FetchFrom(val fetchOffset: Int, val targetLocalIndex: Int) : BrowseLetterJump
}

internal fun resolveLetterJump(
    windowOffset: Int,
    loadedCount: Int,
    bucketOffset: Int,
    pageSize: Int = BROWSE_PAGE_SIZE,
): BrowseLetterJump {
    val safeBucket = bucketOffset.coerceAtLeast(0)
    if (loadedCount > 0 && safeBucket in windowOffset until (windowOffset + loadedCount)) {
        return BrowseLetterJump.AlreadyLoaded(localIndex = safeBucket - windowOffset)
    }
    if (safeBucket < pageSize) {
        return BrowseLetterJump.FetchFrom(fetchOffset = 0, targetLocalIndex = safeBucket)
    }
    return BrowseLetterJump.FetchFrom(fetchOffset = safeBucket, targetLocalIndex = 0)
}

internal fun normalizeFirstCharacters(buckets: List<FirstCharacter>): List<FirstCharacter> {
    if (buckets.isEmpty()) return emptyList()
    val valid = buckets.filter { it.label.isNotBlank() && it.count > 0 && it.offset >= 0 }
    val hash = valid.filter { it.label == "#" }
    val rest = valid.filterNot { it.label == "#" }
    return hash + rest
}

internal fun sectionNoun(sectionType: String?): Pair<String, String> =
    if (sectionType.equals("show", ignoreCase = true)) "show" to "shows" else "movie" to "movies"

internal fun formatBrowseCount(
    totalSize: Int?,
    sectionType: String?,
    unwatched: Boolean,
): String? {
    if (totalSize == null || totalSize < 0) return null
    val isShow = sectionType.equals("show", ignoreCase = true)
    return when {
        unwatched && isShow -> "${formatCount(totalSize, "unwatched show", "unwatched shows")} · Not started"
        unwatched -> formatCount(totalSize, "unwatched movie", "unwatched movies")
        isShow -> formatCount(totalSize, "show", "shows")
        else -> formatCount(totalSize, "movie", "movies")
    }
}

internal fun formatGenresCount(mergedCount: Int, @Suppress("UNUSED_PARAMETER") rawCount: Int = mergedCount): String =
    formatCount(mergedCount, "genre", "genres")

@Immutable
internal data class BrowsePosterDisplay(
    val subtitle: String?,
    val watched: Boolean,
    val progressFraction: Float,
)

internal fun formatBrowsePosterDisplay(item: MediaItem): BrowsePosterDisplay {
    val yearText = item.year?.takeIf { it > 0 }?.toString()
    if (item.type.equals("collection", ignoreCase = true)) {
        val count = item.childCount?.takeIf { it > 0 }?.let { formatCount(it, "title", "titles") }
        return BrowsePosterDisplay(subtitle = count, watched = false, progressFraction = 0f)
    }
    if (item.type.equals("show", ignoreCase = true)) {
        val sp = item.showProgress
        val watched = sp != null && sp.total > 0 && sp.viewed >= sp.total
        val progress = if (sp != null && sp.total > 0 && sp.viewed > 0 && sp.viewed < sp.total) {
            (sp.viewed.toFloat() / sp.total.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val stateLabel = if (sp != null) {
            showProgressLabel(sp.viewed, sp.total, item.childCount)
        } else {
            showProgressLabel(0, 0, item.childCount)
        }
        val subtitle = listOfNotNull(yearText, stateLabel).joinToString(" · ").ifBlank { null }
        return BrowsePosterDisplay(subtitle = subtitle, watched = watched, progressFraction = progress)
    }

    return when (val ws = item.watchState) {
        is WatchState.InProgress -> {
            val remaining = ws.duration?.let { (it - ws.offset).coerceAtLeast(0L) }
                ?.let { formatTimeLeft(it) }
            val progress = ws.duration?.takeIf { it > 0L }
                ?.let { (ws.offset.toFloat() / it.toFloat()).coerceIn(0f, 1f) }
                ?: item.progressFraction
            val subtitle = listOfNotNull(yearText, remaining).joinToString(" · ").ifBlank { null }
            BrowsePosterDisplay(subtitle = subtitle, watched = false, progressFraction = progress)
        }

        WatchState.Watched -> {
            val subtitle = listOfNotNull(yearText, Vocabulary.WATCHED).joinToString(" · ")
            BrowsePosterDisplay(subtitle = subtitle, watched = true, progressFraction = 0f)
        }

        WatchState.Unwatched -> {
            BrowsePosterDisplay(subtitle = yearText, watched = false, progressFraction = 0f)
        }
    }
}
