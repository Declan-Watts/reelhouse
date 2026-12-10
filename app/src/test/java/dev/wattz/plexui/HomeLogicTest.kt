package dev.wattz.plexui

import dev.wattz.plexui.data.CardStyle
import dev.wattz.plexui.data.LibraryGenre
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.MediaRow
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.ui.home.HomeBackAction
import dev.wattz.plexui.ui.home.HomeGenre
import dev.wattz.plexui.ui.home.HomeMediaRowKind
import dev.wattz.plexui.ui.home.HomeRow
import dev.wattz.plexui.ui.home.ROW_BECAUSE_YOU_WATCHED
import dev.wattz.plexui.ui.home.ROW_EXPLORE_GENRES
import dev.wattz.plexui.ui.home.ROW_WATCHLIST
import dev.wattz.plexui.ui.home.areHomeTopTabsReachable
import dev.wattz.plexui.ui.home.assembleHomeRows
import dev.wattz.plexui.ui.home.collectHomeGenres
import dev.wattz.plexui.ui.home.findFocusedRowIndex
import dev.wattz.plexui.ui.home.homeBackAction
import dev.wattz.plexui.ui.home.homeHeaderSlideProgress
import dev.wattz.plexui.ui.home.homeHeaderTranslationYPx
import dev.wattz.plexui.ui.home.homeRowItemKeys
import dev.wattz.plexui.ui.home.homeRowLazyIndex
import dev.wattz.plexui.ui.home.selectRelatedSeed
import dev.wattz.plexui.ui.home.stabilizeHomeRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLogicTest {
    @Test
    fun assemblesHomeRowsInSpecOrderAndDropsEmptyRows() {
        val cwItem = sampleItem(ratingKey = "cw-1", title = "Lovesick Danny", type = "episode", showTitle = "Severance")
        val onDeckItem = sampleItem(ratingKey = "od-1", title = "Episode 2", type = "episode", showTitle = "Silo")
        val readyItem = sampleItem(ratingKey = "wl-1", title = "Arrival", onWatchlist = true, libraryAddedAt = 1_800_000_000L)
        val recentItem = sampleItem(ratingKey = "ra-1", title = "Dune")
        val trendingItem = sampleItem(ratingKey = "tr-1", title = "Alien: Romulus", inLibrary = false)
        val comingSoonItem = sampleItem(ratingKey = "cs-1", title = "Dune: Messiah", inLibrary = false)
        val relatedItem = sampleItem(ratingKey = "rel-1", title = "Dark Matter", inLibrary = false)

        val rows = assembleHomeRows(
            libraryRows = listOf(
                MediaRow(PlexServerApi.ROW_RECENTLY_ADDED, "Recently Added", CardStyle.POSTER_2_3, listOf(recentItem)),
                MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, listOf(cwItem)),
                MediaRow(PlexServerApi.ROW_ON_DECK, "On Deck", CardStyle.POSTER_2_3, listOf(onDeckItem)),
            ),
            watchlist = listOf(readyItem),
            discoverRows = listOf(
                MediaRow("home.trending-plex", "Trending on Plex", CardStyle.POSTER_2_3, listOf(trendingItem)),
                MediaRow("home.empty", "Empty Hub", CardStyle.POSTER_2_3, emptyList()),
                MediaRow("home.coming-soon", "Coming Soon", CardStyle.POSTER_2_3, listOf(comingSoonItem)),
            ),
            becauseYouWatchedTitle = "Severance",
            relatedItems = listOf(relatedItem),
            genres = listOf(HomeGenre(sectionId = "1", genreId = "18", title = "Sci-Fi")),
        )

        assertEquals(
            listOf(
                PlexServerApi.ROW_CONTINUE_WATCHING,
                PlexServerApi.ROW_ON_DECK,
                ROW_WATCHLIST,
                "home.trending-plex",
                ROW_BECAUSE_YOU_WATCHED,
                "home.coming-soon",
                PlexServerApi.ROW_RECENTLY_ADDED,
                ROW_EXPLORE_GENRES,
            ),
            rows.map { it.id },
        )

        val becauseRow = rows[4] as HomeRow.Media
        assertEquals("Because you watched Severance", becauseRow.title)
        assertEquals(HomeMediaRowKind.BECAUSE_YOU_WATCHED, becauseRow.kind)
        assertTrue(rows[7] is HomeRow.Genres)
    }

    @Test
    fun assembleHomeRowsSkipsAllEmptySectionsGracefully() {
        val recentItem = sampleItem(ratingKey = "ra-1", title = "Dune")
        val rows = assembleHomeRows(
            libraryRows = listOf(
                MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, emptyList()),
                MediaRow(PlexServerApi.ROW_RECENTLY_ADDED, "Recently Added", CardStyle.POSTER_2_3, listOf(recentItem)),
            ),
            watchlist = emptyList(),
            discoverRows = emptyList(),
            becauseYouWatchedTitle = "Dune",
            relatedItems = emptyList(),
            genres = emptyList(),
        )

        assertEquals(listOf(PlexServerApi.ROW_RECENTLY_ADDED), rows.map { it.id })
    }

    @Test
    fun selectsRelatedSeedFromContinueWatchingUsingShowGuidForEpisodes() {
        val personalVideo = sampleItem(ratingKey = "1", title = "Home Movie", guid = "local://1")
        val episode = sampleItem(
            ratingKey = "2",
            type = "episode",
            title = "Trojan's Horse",
            showTitle = "Severance",
            guid = "plex://episode/ep123",
            grandparentGuid = "plex://show/show999",
        )
        val onDeckMovie = sampleItem(
            ratingKey = "3",
            title = "Dune",
            guid = "plex://movie/mov555",
        )

        val seed = selectRelatedSeed(
            listOf(
                MediaRow(
                    PlexServerApi.ROW_CONTINUE_WATCHING,
                    "Continue Watching",
                    CardStyle.LANDSCAPE_16_9,
                    listOf(personalVideo, episode),
                ),
                MediaRow(
                    PlexServerApi.ROW_ON_DECK,
                    "On Deck",
                    CardStyle.POSTER_2_3,
                    listOf(onDeckMovie),
                ),
            ),
        )
        assertEquals("Severance", seed?.primaryTitle)
        assertEquals("2", seed?.ratingKey)
    }

    @Test
    fun collectsGenresDeduplicatingByTitleCaseInsensitively() {
        val movies = LibrarySection("1", "Movies", "movie")
        val shows = LibrarySection("2", "TV Shows", "show")
        val collected = collectHomeGenres(
            listOf(
                movies to listOf(LibraryGenre("10", "Action"), LibraryGenre("11", "Sci-Fi")),
                shows to listOf(LibraryGenre("20", "action"), LibraryGenre("21", "Comedy")),
            ),
        )
        assertEquals(
            listOf(
                HomeGenre("1", "10", "Action"),
                HomeGenre("1", "11", "Sci-Fi"),
                HomeGenre("2", "21", "Comedy"),
            ),
            collected,
        )
    }

    @Test
    fun stabilizesHomeRowInstancesAndTracksFocusedRowByKey() {
        val cwItem = sampleItem(ratingKey = "cw-1", title = "Dune")
        val recentItem = sampleItem(ratingKey = "ra-1", title = "Arrival")
        val readyItem = sampleItem(ratingKey = "wl-1", title = "Silo", onWatchlist = true)

        val firstPublish = assembleHomeRows(
            libraryRows = listOf(
                MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, listOf(cwItem)),
                MediaRow(PlexServerApi.ROW_RECENTLY_ADDED, "Recently Added", CardStyle.POSTER_2_3, listOf(recentItem)),
            ),
        )
        assertEquals(1, findFocusedRowIndex(firstPublish, PlexServerApi.ROW_RECENTLY_ADDED))

        // Second publish inserts Your watchlist above Recently Added.
        val secondPublishRaw = assembleHomeRows(
            libraryRows = listOf(
                MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, listOf(cwItem)),
                MediaRow(PlexServerApi.ROW_RECENTLY_ADDED, "Recently Added", CardStyle.POSTER_2_3, listOf(recentItem)),
            ),
            watchlist = listOf(readyItem),
        )
        val secondPublish = stabilizeHomeRows(firstPublish, secondPublishRaw)

        // Unchanged rows keep the exact same object references across publishes.
        assertSame(firstPublish[0], secondPublish[0])
        assertSame(firstPublish[1], secondPublish[2])
        // Focus tracked by row id follows Recently Added to index 2 instead of staying at 1.
        assertEquals(2, findFocusedRowIndex(secondPublish, PlexServerApi.ROW_RECENTLY_ADDED))
        assertEquals(-1, findFocusedRowIndex(secondPublish, null))
        assertEquals(-1, findFocusedRowIndex(secondPublish, "missing"))

        // An identical subsequent publish returns the exact same list reference.
        val identicalPublish = stabilizeHomeRows(secondPublish, secondPublishRaw)
        assertSame(secondPublish, identicalPublish)

        // A changed row receives a new instance while unchanged rows stay reused.
        val updatedRecent = sampleItem(ratingKey = "ra-2", title = "Blade Runner")
        val thirdPublishRaw = assembleHomeRows(
            libraryRows = listOf(
                MediaRow(PlexServerApi.ROW_CONTINUE_WATCHING, "Continue Watching", CardStyle.LANDSCAPE_16_9, listOf(cwItem)),
                MediaRow(PlexServerApi.ROW_RECENTLY_ADDED, "Recently Added", CardStyle.POSTER_2_3, listOf(updatedRecent)),
            ),
            watchlist = listOf(readyItem),
        )
        val thirdPublish = stabilizeHomeRows(secondPublish, thirdPublishRaw)
        assertSame(secondPublish[0], thirdPublish[0])
        assertSame(secondPublish[1], thirdPublish[1])
        assertNotSame(secondPublish[2], thirdPublish[2])
    }

    @Test
    fun homeRowItemKeysStayStableAcrossInsertionsAndDisambiguateDuplicates() {
        val a = sampleItem(ratingKey = "10", title = "A")
        val b = sampleItem(ratingKey = "20", title = "B")
        val inserted = sampleItem(ratingKey = "30", title = "C")

        val before = homeRowItemKeys("cw", listOf(a, b))
        val after = homeRowItemKeys("cw", listOf(inserted, a, b))
        assertEquals(listOf("cw_10", "cw_20"), before)
        assertEquals(listOf("cw_30", "cw_10", "cw_20"), after)

        val dupes = homeRowItemKeys("cw", listOf(a, b, a))
        assertEquals(listOf("cw_10", "cw_20", "cw_10#2"), dupes)
    }

    @Test
    fun homeBackReturnsToBandFromRowsAndFallsThroughAtTop() {
        assertEquals(
            HomeBackAction.ReturnToBand,
            homeBackAction(
                hasBand = true,
                outsideBand = true,
                tabsHaveFocus = false,
                accountMenuOpen = false,
                optionsOpen = false,
            ),
        )
        // Pressing Back again while already on the band falls through to MainShell (TopTabs).
        assertEquals(
            HomeBackAction.FallThroughToShell,
            homeBackAction(
                hasBand = true,
                outsideBand = false,
                tabsHaveFocus = false,
                accountMenuOpen = false,
                optionsOpen = false,
            ),
        )
        // Without a band or when menus/tabs own focus, Back falls through.
        assertEquals(
            HomeBackAction.FallThroughToShell,
            homeBackAction(
                hasBand = false,
                outsideBand = true,
                tabsHaveFocus = false,
                accountMenuOpen = false,
                optionsOpen = false,
            ),
        )
        assertEquals(
            HomeBackAction.FallThroughToShell,
            homeBackAction(
                hasBand = true,
                outsideBand = true,
                tabsHaveFocus = false,
                accountMenuOpen = true,
                optionsOpen = false,
            ),
        )
        assertEquals(
            HomeBackAction.FallThroughToShell,
            homeBackAction(
                hasBand = true,
                outsideBand = true,
                tabsHaveFocus = false,
                accountMenuOpen = false,
                optionsOpen = true,
            ),
        )
    }

    @Test
    fun homeHeaderSlideAndTopTabsReachabilityFollowUnifiedScroll() {
        assertTrue(areHomeTopTabsReachable(isHomeTab = true, inRows = false, tabsHaveFocus = false))
        assertFalse(areHomeTopTabsReachable(isHomeTab = true, inRows = true, tabsHaveFocus = false))
        assertTrue(areHomeTopTabsReachable(isHomeTab = true, inRows = true, tabsHaveFocus = true))
        assertTrue(areHomeTopTabsReachable(isHomeTab = false, inRows = true, tabsHaveFocus = false))

        assertEquals(1, homeRowLazyIndex(rowIndex = 0, hasHeaderSpacer = true))
        assertEquals(3, homeRowLazyIndex(rowIndex = 2, hasHeaderSpacer = true))
        assertEquals(2, homeRowLazyIndex(rowIndex = 2, hasHeaderSpacer = false))

        assertEquals(0f, homeHeaderSlideProgress(0, 0, 281f), 0.0001f)
        assertEquals(0.5f, homeHeaderSlideProgress(0, 140, 280f), 0.0001f)
        assertEquals(1f, homeHeaderSlideProgress(0, 281, 281f), 0.0001f)
        assertEquals(1f, homeHeaderSlideProgress(1, 0, 281f), 0.0001f)
        assertEquals(0f, homeHeaderSlideProgress(0, 50, 0f), 0.0001f)

        assertEquals(0f, homeHeaderTranslationYPx(0f, 304f), 0.0001f)
        assertEquals(-152f, homeHeaderTranslationYPx(0.5f, 304f), 0.0001f)
        assertEquals(-304f, homeHeaderTranslationYPx(1f, 304f), 0.0001f)
        assertEquals(-304f, homeHeaderTranslationYPx(1.5f, 304f), 0.0001f)
    }

    private fun sampleItem(
        ratingKey: String,
        title: String,
        type: String = "movie",
        showTitle: String? = null,
        year: Int? = 2024,
        contentRating: String? = null,
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
        durationMs: Long = 0L,
        viewOffsetMs: Long = 0L,
        guid: String? = "plex://$type/$ratingKey",
        grandparentGuid: String? = null,
        inLibrary: Boolean = true,
        libraryRatingKey: String = ratingKey,
        onWatchlist: Boolean = false,
        genres: List<String> = emptyList(),
        libraryAddedAt: Long? = null,
    ) = MediaItem(
        ratingKey = ratingKey,
        type = type,
        title = title,
        showTitle = showTitle,
        summary = "",
        year = year,
        contentRating = contentRating,
        seasonNumber = seasonNumber,
        episodeNumber = episodeNumber,
        durationMs = durationMs,
        viewOffsetMs = viewOffsetMs,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        guid = guid,
        availability = if (inLibrary) MediaAvailability.InLibrary(libraryRatingKey) else MediaAvailability.NotInLibrary,
        onWatchlist = onWatchlist,
        grandparentGuid = grandparentGuid,
        genres = genres,
        libraryAddedAt = libraryAddedAt,
    )
}
