package dev.wattz.plexui.ui.home

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.LibraryGenre
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.dedupeAcrossRows
import dev.wattz.plexui.data.extractDiscoverRatingKey
import dev.wattz.plexui.data.genreGroupFor
import dev.wattz.plexui.data.topPickCandidates
import dev.wattz.plexui.ui.components.CardBadge
import dev.wattz.plexui.ui.components.isUnreleased
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatCount
import dev.wattz.plexui.ui.titleEntry
import java.time.LocalDate

internal const val ROW_WATCHLIST = "watchlist"
internal const val ROW_TOP_PICKS = "top_picks"
internal const val ROW_TRENDING = "home.trending-plex"
internal const val ROW_GENRE_FOR_YOU_PREFIX = "genre_for_you_"
internal const val ROW_BECAUSE_YOU_WATCHED = "because_you_watched"
internal const val ROW_EXPLORE_GENRES = "explore_genres"
internal const val ROW_DOWNLOADS = "downloads"
internal const val NEW_WATCHLIST_WINDOW_SECONDS = 7L * 24L * 60L * 60L

@Immutable
data class HomeGenre(
    val sectionId: String,
    val genreId: String,
    val title: String,
)

enum class HomeMediaRowKind {
    CONTINUE_WATCHING,
    ON_DECK,
    WATCHLIST,
    TOP_PICKS,
    RECENTLY_ADDED,
    DISCOVER,
    BECAUSE_YOU_WATCHED,
    GENRE_FOR_YOU,
}

/** Candidates for one "{Genre} for you" row, before cross-row dedupe. */
@Immutable
data class HomeGenreRow(val slug: String, val label: String, val items: List<MediaItem>)

@Immutable
sealed interface HomeRow {
    val id: String
    val title: String

    @Immutable
    data class Media(
        val row: MediaRow,
        val kind: HomeMediaRowKind,
        val groupLabels: Map<String, String> = emptyMap(),
    ) : HomeRow {
        override val id: String get() = row.id
        override val title: String get() = row.title
    }

    @Immutable
    data class Genres(
        val genres: List<HomeGenre>,
        override val id: String = ROW_EXPLORE_GENRES,
        override val title: String = "Explore genres",
    ) : HomeRow

    /** Titles on their way to Plex (relay on the Plex box). Ends with a "See all" card. */
    @Immutable
    data class Downloads(
        val items: List<DownloadItem>,
        override val id: String = ROW_DOWNLOADS,
        override val title: String = Vocabulary.DOWNLOADS_ROW,
    ) : HomeRow
}

/** Puts the Downloading row right after Continue Watching (first when there is none). */
internal fun withDownloadsRow(rows: List<HomeRow>, downloads: HomeRow.Downloads?): List<HomeRow> {
    if (downloads == null || downloads.items.isEmpty()) return rows
    val at = rows.indexOfFirst { it.id == PlexServerApi.ROW_CONTINUE_WATCHING } + 1
    return rows.toMutableList().apply { add(at, downloads) }
}

/**
 * Reuses previous [HomeRow] instances when equal so startup publishes do not force
 * unchanged rows and cards to recompose.
 */
internal fun stabilizeHomeRows(
    previous: List<HomeRow>,
    next: List<HomeRow>,
): List<HomeRow> {
    if (previous.isEmpty()) return next
    val previousById = previous.associateBy { it.id }
    val stabilized = next.map { row ->
        previousById[row.id]?.takeIf { it == row } ?: row
    }
    return if (stabilized.size == previous.size &&
        stabilized.indices.all { stabilized[it] === previous[it] }
    ) {
        previous
    } else {
        stabilized
    }
}

internal fun findFocusedRowIndex(rows: List<HomeRow>, focusedRowId: String?): Int {
    if (focusedRowId == null) return -1
    return rows.indexOfFirst { it.id == focusedRowId }
}

internal enum class HomeBackAction {
    ReturnToBand,
    FallThroughToShell,
}

/**
 * Pure Back decision on Home (H1, same rule on TV and web): Back from any row returns to the
 * Tonight band's first card; Back from the band falls through to MainShell (the tabs).
 */
internal fun homeBackAction(
    hasBand: Boolean,
    outsideBand: Boolean,
    tabsHaveFocus: Boolean,
    accountMenuOpen: Boolean,
    optionsOpen: Boolean,
): HomeBackAction =
    if (hasBand && outsideBand && !tabsHaveFocus && !accountMenuOpen && !optionsOpen) {
        HomeBackAction.ReturnToBand
    } else {
        HomeBackAction.FallThroughToShell
    }

/**
 * TopTabs on Home are reachable only at the top (Up from Spotlight, or at rest when no Spotlight exists).
 * Once focus moves down into the rows, TopTabs slides off-screen and cannot capture Up focus.
 */
internal fun areHomeTopTabsReachable(
    isHomeTab: Boolean,
    inRows: Boolean,
    tabsHaveFocus: Boolean,
): Boolean = !isHomeTab || tabsHaveFocus || !inRows

/** Maps a Home row index (0-based in [HomeUiState.rows]) to its index inside the unified LazyColumn. */
internal fun homeRowLazyIndex(rowIndex: Int, hasHeaderSpacer: Boolean): Int =
    if (hasHeaderSpacer) rowIndex + 1 else rowIndex

/**
 * Progress in [0f, 1f] of sliding TopTabs and the Tonight band off-screen as the first row rises
 * from its rest offset to [PlexDimensions.SafeTop].
 */
internal fun homeHeaderSlideProgress(
    firstVisibleItemIndex: Int,
    firstVisibleItemScrollOffset: Int,
    row0ScrollDistancePx: Float,
): Float {
    if (row0ScrollDistancePx <= 0f) return 0f
    if (firstVisibleItemIndex > 0) return 1f
    return (firstVisibleItemScrollOffset.toFloat() / row0ScrollDistancePx).coerceIn(0f, 1f)
}

internal fun homeHeaderTranslationYPx(progress: Float, headerHeightPx: Float): Float =
    -progress.coerceIn(0f, 1f) * headerHeightPx.coerceAtLeast(0f)

/**
 * Stable item keys for a Home row: keyed by ratingKey rather than position so items keep
 * their composition state if earlier items shift, while disambiguating duplicates if any occur.
 */
internal fun homeRowItemKeys(rowId: String, items: List<MediaItem>): List<String> {
    val seenCounts = HashMap<String, Int>(items.size)
    return items.map { item ->
        val count = (seenCounts[item.ratingKey] ?: 0) + 1
        seenCounts[item.ratingKey] = count
        if (count == 1) "${rowId}_${item.ratingKey}" else "${rowId}_${item.ratingKey}#$count"
    }
}

/**
 * "Now" for the 7-day New badge, floored to the hour so it stays equal while rows arrive one by one:
 * an unchanged rail then skips recomposition. An hour is invisible on a 7-day window.
 */
internal fun homeBadgeNowEpochSec(nowMs: Long): Long = nowMs / 3_600_000L * 3_600L

internal fun isAddedWithinLast7Days(libraryAddedAtEpochSec: Long?, nowEpochSec: Long): Boolean {
    if (libraryAddedAtEpochSec == null || libraryAddedAtEpochSec <= 0L) return false
    return libraryAddedAtEpochSec >= nowEpochSec - NEW_WATCHLIST_WINDOW_SECONDS
}

/** Pill label on a Home poster: New or Coming soon on the watchlist, On your server in genre rows. */
internal fun homeBadgeLabel(
    item: MediaItem,
    rowKind: HomeMediaRowKind,
    nowEpochSec: Long,
    today: LocalDate = LocalDate.now(),
): String? = when (rowKind) {
    HomeMediaRowKind.WATCHLIST -> when {
        item.isInLibrary -> Vocabulary.NEW.takeIf { isAddedWithinLast7Days(item.libraryAddedAt, nowEpochSec) }
        item.isUnreleased(today) -> CardBadge.ComingSoon.label
        else -> null
    }
    HomeMediaRowKind.GENRE_FOR_YOU -> Vocabulary.ON_YOUR_SERVER.takeIf { item.isInLibrary }
    else -> null
}

internal fun relatedSeedDiscoverKey(item: MediaItem): String? =
    (if (item.isEpisode || item.isSeason) extractDiscoverRatingKey(item.grandparentGuid) else null)
        ?: item.discoverRatingKey

internal fun selectRelatedSeed(libraryRows: List<MediaRow>): MediaItem? {
    val continueWatching = libraryRows.firstOrNull { it.id == PlexServerApi.ROW_CONTINUE_WATCHING }?.items.orEmpty()
    val onDeck = libraryRows.firstOrNull { it.id == PlexServerApi.ROW_ON_DECK }?.items.orEmpty()
    val candidates = continueWatching + onDeck
    return candidates.firstOrNull { relatedSeedDiscoverKey(it) != null }
}

internal fun collectHomeGenres(
    genresBySection: List<Pair<LibrarySection, List<LibraryGenre>>>,
): List<HomeGenre> {
    val seenTitles = HashSet<String>()
    return buildList {
        for ((section, genres) in genresBySection) {
            for (genre in genres) {
                val normalized = genre.title.trim()
                if (normalized.isEmpty()) continue
                if (seenTitles.add(normalized.lowercase())) {
                    add(HomeGenre(sectionId = section.id, genreId = genre.id, title = normalized))
                }
            }
        }
    }
}

/** Explore genres with the user's top genres first, the rest in their usual order. */
internal fun orderHomeGenres(genres: List<HomeGenre>, topSlugs: List<String>): List<HomeGenre> {
    if (topSlugs.isEmpty() || genres.size <= 1) return genres
    val rank = HashMap<String, Int>(topSlugs.size * 2)
    topSlugs.forEachIndexed { index, slug -> rank[slug] = index }
    val ranked = ArrayList<Pair<HomeGenre, Int>>(genres.size)
    for (genre in genres) {
        val order = genreGroupFor(genre.title)?.slug?.let(rank::get) ?: Int.MAX_VALUE
        ranked.add(genre to order)
    }
    // MutableList.sortBy is TimSort (stable), preserving original order for tied ranks.
    ranked.sortBy { it.second }
    return ranked.map { it.first }
}

/**
 * Assembles Home rows in design order (Round 7), dropping any empty row:
 * Continue Watching, On Deck, Your watchlist, Top picks for you, Trending now,
 * Because you watched {title}, {Genre} for you (up to 3), other Discover rows,
 * Recently Added, Explore genres. A title shows in at most one of Top picks,
 * Because you watched and the genre rows.
 */
internal fun assembleHomeRows(
    libraryRows: List<MediaRow>,
    watchlist: List<MediaItem> = emptyList(),
    discoverRows: List<MediaRow> = emptyList(),
    becauseYouWatchedTitle: String? = null,
    relatedItems: List<MediaItem> = emptyList(),
    genres: List<HomeGenre> = emptyList(),
    topPickSeeds: List<List<MediaItem>> = emptyList(),
    genreRows: List<HomeGenreRow> = emptyList(),
    watched: Set<String> = emptySet(),
    topGenreSlugs: List<String> = emptyList(),
): List<HomeRow> = buildList {
    val libraryById = libraryRows.associateBy { it.id }
    fun poster(id: String, title: String, items: List<MediaItem>, kind: HomeMediaRowKind) {
        if (items.isNotEmpty()) add(HomeRow.Media(MediaRow(id, title, CardStyle.POSTER_2_3, items), kind))
    }

    libraryById[PlexServerApi.ROW_CONTINUE_WATCHING]
        ?.takeIf { it.items.isNotEmpty() }
        ?.let { add(HomeRow.Media(it, HomeMediaRowKind.CONTINUE_WATCHING)) }

    libraryById[PlexServerApi.ROW_ON_DECK]
        ?.takeIf { it.items.isNotEmpty() }
        ?.let { add(HomeRow.Media(it, HomeMediaRowKind.ON_DECK)) }

    poster(ROW_WATCHLIST, Vocabulary.HOME_YOUR_WATCHLIST, watchlist, HomeMediaRowKind.WATCHLIST)

    val seedTitle = becauseYouWatchedTitle?.trim()?.takeIf { it.isNotEmpty() }
    val topPicks = topPickCandidates(topPickSeeds, genreRows.firstOrNull()?.items.orEmpty(), watched)
    val deduped = dedupeAcrossRows(
        listOf(topPicks, if (seedTitle != null) relatedItems else emptyList()) + genreRows.map { it.items },
    )
    poster(ROW_TOP_PICKS, Vocabulary.HOME_TOP_PICKS, deduped[0], HomeMediaRowKind.TOP_PICKS)

    discoverRows.firstOrNull { it.id == ROW_TRENDING && it.items.isNotEmpty() }
        ?.let { add(HomeRow.Media(it.copy(title = Vocabulary.HOME_TRENDING_NOW), HomeMediaRowKind.DISCOVER)) }

    poster(ROW_BECAUSE_YOU_WATCHED, "Because you watched $seedTitle", deduped[1], HomeMediaRowKind.BECAUSE_YOU_WATCHED)

    genreRows.forEachIndexed { i, row ->
        poster(ROW_GENRE_FOR_YOU_PREFIX + row.slug, Vocabulary.homeGenreForYou(row.label), deduped[i + 2],
            HomeMediaRowKind.GENRE_FOR_YOU)
    }

    for (row in discoverRows) {
        if (row.id != ROW_TRENDING && row.items.isNotEmpty()) add(HomeRow.Media(row, HomeMediaRowKind.DISCOVER))
    }

    libraryById[PlexServerApi.ROW_RECENTLY_ADDED]
        ?.takeIf { it.items.isNotEmpty() }
        ?.let { recent ->
            val groups = groupRecentlyAdded(recent.items)
            add(HomeRow.Media(recent.copy(items = groups.map { it.item }), HomeMediaRowKind.RECENTLY_ADDED,
                groups.mapNotNull { group -> group.label?.let { group.item.ratingKey to it } }.toMap()))
        }

    if (genres.isNotEmpty()) {
        add(HomeRow.Genres(genres = orderHomeGenres(genres, topGenreSlugs)))
    }
}

internal data class RecentGroup(val item: MediaItem, val addedAt: Long, val label: String?)

private fun MediaItem.canonicalKey(): String = titleEntry().key

internal fun groupRecentlyAdded(items: List<MediaItem>): List<RecentGroup> =
    items.groupBy { it.canonicalKey() }.values.map { members ->
        val newest = members.distinctBy { it.ratingKey }.sortedByDescending { it.libraryAddedAt ?: 0L }
        val seasons = newest.filter { it.isSeason }
        val episodes = newest.filter { it.isEpisode }
        val item = seasons.firstOrNull() ?: newest.first()
        val seasonNumber = item.episodeNumber ?: item.seasonNumber
        val label = when {
            seasons.size > 1 -> formatCount(seasons.size, "new season", "new seasons")
            seasons.size == 1 -> when (seasonNumber) {
                0 -> "Specials added"
                null -> "New season"
                else -> "Season $seasonNumber added"
            }
            episodes.size > 1 -> formatCount(episodes.size, "new episode", "new episodes")
            episodes.size == 1 -> "New episode"
            else -> null
        }
        RecentGroup(item, newest.first().libraryAddedAt ?: 0L, label)
    }.sortedByDescending { it.addedAt }
