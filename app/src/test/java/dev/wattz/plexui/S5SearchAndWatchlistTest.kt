package dev.wattz.plexui

import dev.wattz.plexui.data.MAX_EPISODE_SEARCH_HITS
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SearchSource
import dev.wattz.plexui.data.StagedSearch
import dev.wattz.plexui.data.parseDiscoverItems
import dev.wattz.plexui.ui.search.SEARCH_RESULT_LIMIT
import dev.wattz.plexui.ui.search.SearchScope
import dev.wattz.plexui.ui.search.SearchUiState
import dev.wattz.plexui.ui.search.SourceDisplayState
import dev.wattz.plexui.ui.search.TrendingLoadState
import dev.wattz.plexui.ui.search.deriveStagedSearchView
import dev.wattz.plexui.ui.search.isSubmitFocusReady
import dev.wattz.plexui.ui.search.rankAndFilterSearchItems
import dev.wattz.plexui.ui.search.searchCardBadgeLabel
import dev.wattz.plexui.ui.search.searchCardSubtitle
import dev.wattz.plexui.ui.search.searchCardTitle
import dev.wattz.plexui.ui.search.shouldCatalogReceiveFirstFocus
import dev.wattz.plexui.ui.watchlist.SuggestionsLoadState
import dev.wattz.plexui.ui.watchlist.WatchlistSort
import dev.wattz.plexui.ui.watchlist.WatchlistUiState
import dev.wattz.plexui.ui.watchlist.groupWatchlistItems
import dev.wattz.plexui.ui.watchlist.nextFocusKeyAfterRemoval
import dev.wattz.plexui.ui.watchlist.selectWatchlistSuggestions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class S5SearchAndWatchlistTest {

    @Test
    fun relevanceDropsZeroTokenMatchesAndRanksTopGunAboveTopGear() {
        val items = listOf(
            sampleItem("1", "SPY x FAMILY"),
            sampleItem("2", "X-Men: First Class"),
            sampleItem("3", "Top Gear"),
            sampleItem("4", "Top Gun: Maverick"),
            sampleItem("5", "Top Gun"),
        )

        val nonsense = rankAndFilterSearchItems("zzzzqq", items)
        assertTrue(nonsense.isEmpty())

        val topGun = rankAndFilterSearchItems("Top Gun", items)
        assertEquals(listOf("Top Gun: Maverick", "Top Gun", "Top Gear"), topGun.map { it.title })
    }

    @Test
    fun stagedSearchShowsServerFirstWhileCatalogIsPendingAndHandlesSourceFailureSeparately() {
        val serverHit = sampleItem("s1", "Dune", availability = MediaAvailability.InLibrary("s1"))
        val stagedServerFirst = StagedSearch(
            generation = 1L,
            server = SearchSource.Loaded(listOf(serverHit)),
            catalog = SearchSource.Pending,
        )

        val view1 = deriveStagedSearchView(stagedServerFirst, emptyList(), emptyList(), SearchScope.All)
        assertEquals(SourceDisplayState.Loaded(listOf(serverHit)), view1.server)
        assertEquals(SourceDisplayState.Loading, view1.catalog)
        assertFalse(view1.bothLoadedAndEmpty)

        val stagedServerFailed = StagedSearch(
            generation = 2L,
            server = SearchSource.Failed(RuntimeException("timeout")),
            catalog = SearchSource.Loaded(listOf(sampleItem("c1", "Dune: Messiah", availability = MediaAvailability.Unknown))),
        )
        val view2 = deriveStagedSearchView(stagedServerFailed, emptyList(), emptyList(), SearchScope.All)
        assertEquals(SourceDisplayState.Failed, view2.server)
        assertTrue(view2.catalogHasUnknownAvailability)
        assertFalse(view2.bothLoadedAndEmpty)
    }

    @Test
    fun stagedSearchKeepsPreviousResultsWithUpdatingHintAndSignalsCapAt30() {
        val prev = listOf(sampleItem("1", "Dune"))
        val pendingNext = StagedSearch(2L, SearchSource.Pending, SearchSource.Pending)
        val updatingView = deriveStagedSearchView(pendingNext, prev, emptyList(), SearchScope.All)
        assertTrue(updatingView.isUpdating)
        assertEquals(SourceDisplayState.Loaded(prev), updatingView.server)

        val thirty = (1..SEARCH_RESULT_LIMIT).map { sampleItem("k$it", "Title $it") }
        val capped = StagedSearch(3L, SearchSource.Loaded(thirty), SearchSource.Loaded(emptyList()))
        val capView = deriveStagedSearchView(capped, emptyList(), emptyList(), SearchScope.All)
        assertTrue(capView.atCap)
    }

    @Test
    fun watchlistGroupsReadyWaitingAndUnknownAndRespectsTimestampVsTitleSort() {
        val readyOld = sampleItem(
            "d1",
            "Zodiac",
            availability = MediaAvailability.InLibrary("10"),
            libraryAddedAt = 1_700_000_000L,
        )
        val readyNew = sampleItem(
            "d2",
            "Arrival",
            availability = MediaAvailability.InLibrary("20"),
            libraryAddedAt = 1_800_000_000L,
        )
        val waitingFirst = sampleItem(
            "d3",
            "Interstellar",
            availability = MediaAvailability.NotInLibrary,
        )
        val waitingSecond = sampleItem(
            "d4",
            "Blade Runner",
            availability = MediaAvailability.NotInLibrary,
        )
        val unknownItem = sampleItem(
            "d5",
            "Dune: Messiah",
            availability = MediaAvailability.Unknown,
        )

        val untimestamped = groupWatchlistItems(
            listOf(readyOld, readyNew, waitingFirst, waitingSecond, unknownItem),
            WatchlistSort.Saved,
        )
        assertFalse(untimestamped.hasTimestamps)
        // Untimestamped default preserves provider/source order across Ready, Waiting and Unknown (Sol D3).
        assertEquals(listOf("Zodiac", "Arrival"), untimestamped.ready.map { it.title })
        assertEquals(listOf("Interstellar", "Blade Runner"), untimestamped.waiting.map { it.title })
        assertEquals(listOf("Dune: Messiah"), untimestamped.unknown.map { it.title })

        val byTitle = groupWatchlistItems(
            listOf(readyOld, readyNew, waitingFirst, waitingSecond, unknownItem),
            WatchlistSort.Title,
        )
        assertEquals(listOf("Arrival", "Zodiac"), byTitle.ready.map { it.title })
        assertEquals(listOf("Blade Runner", "Interstellar"), byTitle.waiting.map { it.title })

        // Ready respects watchlistedAt save order even when libraryAddedAt is reversed.
        val timestamped = groupWatchlistItems(
            listOf(
                readyOld.copy(watchlistedAt = 900L),
                readyNew.copy(watchlistedAt = 200L),
                waitingFirst.copy(watchlistedAt = 100L),
                waitingSecond.copy(watchlistedAt = 300L),
            ),
            WatchlistSort.Saved,
        )
        assertTrue(timestamped.hasTimestamps)
        assertEquals(listOf("Zodiac", "Arrival"), timestamped.ready.map { it.title })
        assertEquals(listOf("Blade Runner", "Interstellar"), timestamped.waiting.map { it.title })
    }

    @Test
    fun avatarFixtureCollapsesEpisodesIntoShowAndOnlySurfacesBetterMatchingEpisodesAfterShows() {
        val show = sampleItem("show-avatar", "Avatar: The Last Airbender", type = "show")
        val movie = sampleItem("movie-avatar", "Avatar", type = "movie")
        val epRoku = sampleEpisode("ep-1", "Avatar Roku", "Avatar: The Last Airbender", 1, 8)
        val epState = sampleEpisode("ep-2", "The Avatar State", "Avatar: The Last Airbender", 2, 1)
        val epReturns = sampleEpisode("ep-3", "The Avatar Returns", "Avatar: The Last Airbender", 1, 2)
        val epDay = sampleEpisode("ep-4", "Avatar Day", "Avatar: The Last Airbender", 2, 5)
        val epSiege = sampleEpisode("ep-5", "The Siege of the North, Part 2", "Avatar: The Last Airbender", 1, 20)
        val epBlueSpirit = sampleEpisode("ep-6", "The Blue Spirit", "Avatar: The Last Airbender", 1, 13)
        val fillerEpisodes = (7..32).map { n ->
            sampleEpisode("ep-$n", "Chapter $n", "Avatar: The Last Airbender", 1, n)
        }
        val fixture = listOf(show, movie, epRoku, epState, epReturns, epDay, epSiege, epBlueSpirit) + fillerEpisodes

        // Searching "avatar": one card per show (plus movie), zero episodes, never hitting 30 cap.
        val avatarResults = rankAndFilterSearchItems("avatar", fixture)
        assertEquals(listOf("show-avatar", "movie-avatar"), avatarResults.map { it.ratingKey })
        assertTrue(avatarResults.none { it.isEpisode })

        // Stop words like "the" must not cause "The Avatar State" to beat the show.
        val theAvatarResults = rankAndFilterSearchItems("the avatar", fixture)
        assertEquals(listOf("show-avatar", "movie-avatar"), theAvatarResults.map { it.ratingKey })

        // Searching "avatar day": shows and movies first, then "Avatar Day" episode hit after them.
        val avatarDayResults = rankAndFilterSearchItems("avatar day", fixture)
        assertEquals(listOf("show-avatar", "movie-avatar", "ep-4"), avatarDayResults.map { it.ratingKey })

        // Episode-only title query surfaces the matching episode.
        val blueSpiritResults = rankAndFilterSearchItems("blue spirit", fixture)
        assertEquals(listOf("ep-6"), blueSpiritResults.map { it.ratingKey })

        // Episode presentation labels episodes distinctly with their own title, code + show subtitle, and Episode badge.
        assertEquals("Avatar Day", searchCardTitle(epDay))
        assertEquals("S2 E5 · Avatar: The Last Airbender", searchCardSubtitle(epDay))
        assertEquals("Episode", searchCardBadgeLabel(epDay))
        assertNull(searchCardBadgeLabel(show))

        // Many matching episode titles across shows are capped to MAX_EPISODE_SEARCH_HITS after movies/shows.
        val pilotMovie = sampleItem("m-pilot", "The Pilot", type = "movie")
        val manyPilots = (1..10).map { i -> sampleEpisode("p-$i", "Pilot", "Show $i", 1, 1) }
        val pilotResults = rankAndFilterSearchItems("pilot", manyPilots + pilotMovie)
        assertEquals("m-pilot", pilotResults.first().ratingKey)
        assertEquals(MAX_EPISODE_SEARCH_HITS, pilotResults.count { it.isEpisode })
        assertEquals(1 + MAX_EPISODE_SEARCH_HITS, pilotResults.size)
    }

    @Test
    fun tvSubmitFocusMovesToSubmittedServerResultWhileCatalogIsStillPending() {
        val dune = sampleItem("s1", "Dune")
        val topGun = sampleItem("s2", "Top Gun")
        val catalogHit = sampleItem("c1", "Top Gun: Maverick", availability = MediaAvailability.NotInLibrary)

        // Stale snapshot from previous query must not satisfy submit for seq 2.
        val prevStaged = StagedSearch(1L, SearchSource.Loaded(listOf(dune)), SearchSource.Loaded(emptyList()))
        assertFalse(isSubmitFocusReady(prevStaged, activeSearchSeq = 1L, submittedSearchSeq = 2L, scope = SearchScope.All))

        // Server resolved for seq 2 while catalog is still pending (isUpdating is true because of previous results).
        val serverReadyCatalogPending = StagedSearch(2L, SearchSource.Loaded(listOf(topGun)), SearchSource.Pending)
        val view = deriveStagedSearchView(serverReadyCatalogPending, listOf(dune), emptyList(), SearchScope.All)
        assertTrue(view.isUpdating)
        assertTrue(isSubmitFocusReady(serverReadyCatalogPending, activeSearchSeq = 2L, submittedSearchSeq = 2L, scope = SearchScope.All))
        assertFalse(shouldCatalogReceiveFirstFocus(view.server, view.catalog))

        // Server settled empty while catalog is pending -> wait for catalog.
        val serverEmptyCatalogPending = StagedSearch(3L, SearchSource.Loaded(emptyList()), SearchSource.Pending)
        assertFalse(isSubmitFocusReady(serverEmptyCatalogPending, activeSearchSeq = 3L, submittedSearchSeq = 3L, scope = SearchScope.All))

        // Once catalog settles with a hit, focus is ready and routes to catalog.
        val serverEmptyCatalogLoaded = StagedSearch(3L, SearchSource.Loaded(emptyList()), SearchSource.Loaded(listOf(catalogHit)))
        assertTrue(isSubmitFocusReady(serverEmptyCatalogLoaded, activeSearchSeq = 3L, submittedSearchSeq = 3L, scope = SearchScope.All))
        val catalogView = deriveStagedSearchView(serverEmptyCatalogLoaded, emptyList(), emptyList(), SearchScope.All)
        assertTrue(shouldCatalogReceiveFirstFocus(catalogView.server, catalogView.catalog))

        // Server failed and catalog loaded with a hit -> catalog supplies first hit.
        val serverFailedCatalogLoaded = StagedSearch(4L, SearchSource.Failed(RuntimeException("500")), SearchSource.Loaded(listOf(catalogHit)))
        assertTrue(isSubmitFocusReady(serverFailedCatalogLoaded, activeSearchSeq = 4L, submittedSearchSeq = 4L, scope = SearchScope.All))
        val failedServerView = deriveStagedSearchView(serverFailedCatalogLoaded, emptyList(), emptyList(), SearchScope.All)
        assertTrue(shouldCatalogReceiveFirstFocus(failedServerView.server, failedServerView.catalog))

        // Both failed -> server Retry receives first focus.
        val bothFailed = StagedSearch(5L, SearchSource.Failed(RuntimeException("500")), SearchSource.Failed(RuntimeException("500")))
        assertTrue(isSubmitFocusReady(bothFailed, activeSearchSeq = 5L, submittedSearchSeq = 5L, scope = SearchScope.All))
        val bothFailedView = deriveStagedSearchView(bothFailed, emptyList(), emptyList(), SearchScope.All)
        assertFalse(shouldCatalogReceiveFirstFocus(bothFailedView.server, bothFailedView.catalog))
    }

    @Test
    fun watchlistSuggestionsSurfaceAvailableTrendingTitleWhenPresent() {
        val c1 = sampleItem("c1", "Cloud One", availability = MediaAvailability.NotInLibrary)
        val c2 = sampleItem("c2", "Cloud Two", availability = MediaAvailability.NotInLibrary)
        val c3 = sampleItem("c3", "Cloud Three", availability = MediaAvailability.NotInLibrary)
        val local4 = sampleItem("l4", "On Server Pick", availability = MediaAvailability.InLibrary("l4"))

        val selected = selectWatchlistSuggestions(listOf(c1, c2, c3, local4), 3)
        assertEquals(listOf("l4", "c1", "c2"), selected.map { it.ratingKey })
        assertEquals(listOf("c1", "c2", "c3"), selectWatchlistSuggestions(listOf(c1, c2, c3), 3).map { it.ratingKey })
    }

    @Test
    fun nextFocusKeyAfterRemovalSelectsNextOrPreviousSurvivingCard() {
        val keys = listOf("a", "b", "c")
        assertEquals("b", nextFocusKeyAfterRemoval(keys, "a"))
        assertEquals("c", nextFocusKeyAfterRemoval(keys, "b"))
        assertEquals("b", nextFocusKeyAfterRemoval(keys, "c"))
        assertNull(nextFocusKeyAfterRemoval(listOf("only"), "only"))
    }

    @Test
    fun discoverTrendingDecodesHexVodPartIdWithoutFailing() {
        val payload = """
            {
              "MediaContainer": {
                "title": "Trending on Plex",
                "size": 1,
                "Metadata": [
                  {
                    "ratingKey": "5d776824880197001ec9038e",
                    "type": "movie",
                    "title": "Perfume: The Story of a Murderer",
                    "year": 2006,
                    "guid": "plex://movie/5d776824880197001ec9038e",
                    "Media": [
                      {
                        "container": "mp4",
                        "videoCodec": "h264",
                        "Part": [
                          {
                            "id": "62d049ff700e44e586374771",
                            "key": "/streams/main.m3u8",
                            "container": "mp4"
                          }
                        ]
                      }
                    ]
                  }
                ]
              }
            }
        """.trimIndent()

        val items = parseDiscoverItems(payload)
        assertEquals(1, items.size)
        assertEquals("Perfume: The Story of a Murderer", items.first().title)
    }

    @Test
    fun trendingAndSuggestionsStatesDistinguishLoadingFailureAndLoaded() {
        val initialSearch = SearchUiState()
        assertEquals(TrendingLoadState.Loading, initialSearch.trendingState)
        assertTrue(initialSearch.trending.isEmpty())

        val failedSearch = initialSearch.copy(trendingState = TrendingLoadState.Failed)
        assertEquals(TrendingLoadState.Failed, failedSearch.trendingState)
        assertTrue(failedSearch.trending.isEmpty())

        val loadedItem = sampleItem("t1", "Dune")
        val loadedSearch = failedSearch.copy(trendingState = TrendingLoadState.Loaded(listOf(loadedItem)))
        assertEquals(listOf(loadedItem), loadedSearch.trending)

        val initialWatchlist = WatchlistUiState()
        assertEquals(SuggestionsLoadState.Loading, initialWatchlist.suggestionsState)
        val failedWatchlist = initialWatchlist.copy(suggestionsState = SuggestionsLoadState.Failed)
        assertEquals(SuggestionsLoadState.Failed, failedWatchlist.suggestionsState)
        assertTrue(failedWatchlist.trendingSuggestions.isEmpty())
        val loadedWatchlist = failedWatchlist.copy(suggestionsState = SuggestionsLoadState.Loaded(listOf(loadedItem)))
        assertEquals(listOf(loadedItem), loadedWatchlist.trendingSuggestions)
    }

    private fun sampleEpisode(
        key: String,
        title: String,
        showTitle: String,
        season: Int,
        episode: Int,
    ) = MediaItem(
        ratingKey = key,
        type = "episode",
        title = title,
        showTitle = showTitle,
        summary = "",
        year = 2006,
        contentRating = null,
        seasonNumber = season,
        episodeNumber = episode,
        durationMs = 1_400_000L,
        viewOffsetMs = 0L,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        grandparentRatingKey = "show-avatar",
        guid = "plex://episode/$key",
        availability = MediaAvailability.InLibrary(key),
        onWatchlist = false,
        libraryAddedAt = null,
    )

    private fun sampleItem(
        key: String,
        title: String,
        type: String = "movie",
        availability: MediaAvailability = MediaAvailability.InLibrary(key),
        libraryAddedAt: Long? = null,
    ) = MediaItem(
        ratingKey = key,
        type = type,
        title = title,
        showTitle = null,
        summary = "",
        year = 2024,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 0L,
        viewOffsetMs = 0L,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        guid = "plex://$type/$key",
        availability = availability,
        onWatchlist = true,
        libraryAddedAt = libraryAddedAt,
    )
}
