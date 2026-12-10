package dev.wattz.plexui

import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.LibraryPage
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.MutationState
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.SearchSource
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.ShowHeader
import dev.wattz.plexui.data.StagedSearch
import dev.wattz.plexui.data.WatchlistSnapshot
import dev.wattz.plexui.data.toMediaItem
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.detail.DETAIL_RESUME_REFRESH_TTL_MS
import dev.wattz.plexui.ui.detail.DetailDataBackend
import dev.wattz.plexui.ui.detail.DetailUiState
import dev.wattz.plexui.ui.detail.DetailViewModel
import dev.wattz.plexui.ui.detail.EpisodeAnchorRef
import dev.wattz.plexui.ui.detail.TitleLogoHeight
import dev.wattz.plexui.ui.detail.TitleLogoWidth
import dev.wattz.plexui.ui.detail.applyWatchedOverlayToMetadata
import dev.wattz.plexui.ui.detail.applyWatchedOverlayToSeasons
import dev.wattz.plexui.ui.detail.deriveShowActionContext
import dev.wattz.plexui.ui.detail.episodeStillPath
import dev.wattz.plexui.ui.detail.titleLogoUrl
import dev.wattz.plexui.ui.home.HomeLogoHeight
import dev.wattz.plexui.ui.home.HomeLogoWidth
import dev.wattz.plexui.ui.home.homeImageUrl
import dev.wattz.plexui.ui.search.DeleteRepeatPacer
import dev.wattz.plexui.ui.search.FocusRequesterStore
import dev.wattz.plexui.ui.search.LAST_COLUMN_KEY_IDS
import dev.wattz.plexui.ui.search.SEARCH_KEY_ROWS
import dev.wattz.plexui.ui.search.SEARCH_KEY_ROWS_WITH_VOICE
import dev.wattz.plexui.ui.search.SEARCH_VOICE_KEY
import dev.wattz.plexui.ui.search.SearchScope
import dev.wattz.plexui.ui.search.SearchUiState
import dev.wattz.plexui.ui.search.SourceDisplayState
import dev.wattz.plexui.ui.search.isLastSearchKeyColumn
import dev.wattz.plexui.ui.search.visibleSearchKeyRows
import dev.wattz.plexui.ui.theme.PlexMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailAndSearchPerfTest {

    private val server = SelectedServer(
        id = "srv-perf",
        name = "Perf Server",
        baseUrl = "https://plex.example.test:32400",
        accessToken = "tok-perf",
    )

    @Test
    fun titleLogoDimensionsAndUrlMatchHomeWarmCacheKey() {
        assertEquals(HomeLogoWidth, TitleLogoWidth)
        assertEquals(HomeLogoHeight, TitleLogoHeight)
        assertEquals(420, TitleLogoWidth)
        assertEquals(126, TitleLogoHeight)

        val path = "/library/metadata/101/clearLogo/7"
        assertEquals(
            homeImageUrl(server, path, HomeLogoWidth, HomeLogoHeight),
            titleLogoUrl(server, path),
        )
    }

    @Test
    fun detailUiStatePrecomputesOverlaysAndFastPathsEmptyMutations() {
        val ep1 = episode("e1", 1, 1, viewCount = 0)
        val ep2 = episode("e2", 1, 2, viewCount = 0)
        val show = PlexMetadataDto(ratingKey = "s", type = "show", title = "Show")
        val seasons = listOf(season("s1", 1, listOf(ep1, ep2)))

        // Empty MutationState fast-paths return identical references with zero allocation.
        val emptyMutations = MutationState()
        assertSame(seasons, applyWatchedOverlayToSeasons(seasons, emptyMutations))
        assertSame(ep1, applyWatchedOverlayToMetadata(ep1, emptyMutations))

        val state = DetailUiState(
            resolvedEntry = TitleEntry("s"),
            metadata = show,
            seasons = seasons,
            mutationState = MutationState(pending = LibraryMutation.Watched("e1", true)),
        )
        // Stored fields return the exact same reference across repeated reads.
        assertSame(state.effectiveMetadata, state.effectiveMetadata)
        assertSame(state.effectiveSeasons, state.effectiveSeasons)
        assertTrue(state.effectiveSeasons.single().episodes.first().isWatched)

        // Passing already-overlaid seasons matches fresh overlay derivation identically.
        val direct = deriveShowActionContext(show, seasons, null, state.mutationState)
        val reused = deriveShowActionContext(
            metadata = show,
            seasons = state.effectiveSeasons,
            onDeckEpisode = null,
            mutations = state.mutationState,
            seasonsAlreadyOverlaid = true,
        )
        assertEquals(direct, reused)
    }

    @Test
    fun detailViewModelRefreshOnResumeGuardsTtlButRefreshesAfterPlaybackAndPreservesIdentity() = runBlocking {
        var nowMs = 10_000L
        var headerFetches = 0
        var episodeFetches = 0
        val show = PlexMetadataDto(ratingKey = "show1", type = "show", title = "Severance")
        val s1 = season("s1", 1, listOf(episode("e1", 1, 1), episode("e2", 1, 2)))

        val backend = object : DetailDataBackend {
            override val watchlistState: StateFlow<WatchlistSnapshot> = MutableStateFlow(WatchlistSnapshot(loaded = true))
            override val mutationState: StateFlow<MutationState> = MutableStateFlow(MutationState())
            override suspend fun getOrCreateClientId(): String = "client-1"
            override suspend fun fetchShowHeader(server: SelectedServer, clientId: String, key: String): ShowHeader {
                headerFetches++
                return ShowHeader(metadata = show, onDeckEpisode = s1.episodes.first())
            }
            override suspend fun resolveEntry(server: SelectedServer, clientId: String, anyKey: String): TitleEntry =
                TitleEntry(key = "show1")
            override suspend fun fetchShowEpisodes(server: SelectedServer, clientId: String, showKey: String): List<PlexSeason> {
                episodeFetches++
                return listOf(
                    // Return fresh equal copy each time to verify identity preservation when unchanged.
                    season("s1", 1, listOf(episode("e1", 1, 1), episode("e2", 1, 2))),
                )
            }
            override suspend fun related(item: MediaItem): List<MediaItem> = emptyList()
            override suspend fun membership(discoverKey: String): Membership = Membership.NotMember
            override suspend fun addToWatchlist(item: MediaItem) = Unit
            override suspend fun enqueueMutation(mutation: LibraryMutation) = Unit
            override fun undoMutation(): Boolean = false
            override fun retryMutation(): Boolean = false
            override fun cancelWatched(key: String): Boolean = true
            override suspend fun markEpisodes(
                episodes: List<PlexMetadataDto>,
                watched: Boolean,
                onProgress: (done: Int, total: Int) -> Unit,
            ) = Unit
            override suspend fun sections(): List<LibrarySection> = emptyList()
            override suspend fun fetchByActor(sectionId: String, actorId: String, offset: Int, limit: Int): LibraryPage =
                LibraryPage(emptyList(), 0, 0)
        }

        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = DetailViewModel(
                backend = backend,
                server = server,
                ratingKey = "show1",
                scopeOverride = vmScope,
                clockMs = { nowMs },
            )
            // First ON_RESUME loads header and episodes.
            vm.refreshOnResume()
            yield()
            assertEquals(1, headerFetches)
            assertEquals(1, episodeFetches)
            val initialSeasons = vm.uiState.value.effectiveSeasons

            // Second ON_RESUME within 3s without playback is skipped.
            nowMs += DETAIL_RESUME_REFRESH_TTL_MS - 1L
            vm.refreshOnResume()
            yield()
            assertEquals(1, headerFetches)
            assertEquals(1, episodeFetches)

            // Launching playback forces refresh on next ON_RESUME even within 3s.
            vm.cancelPendingWatchedForPlayback("e1")
            vm.refreshOnResume()
            yield()
            assertEquals(2, headerFetches)
            assertEquals(2, episodeFetches)
            // Equal seasons preserve list reference so Compose skips episode list re-diff.
            assertSame(initialSeasons, vm.uiState.value.effectiveSeasons)

            // After TTL expires, ON_RESUME refreshes again.
            nowMs += DETAIL_RESUME_REFRESH_TTL_MS + 1L
            vm.refreshOnResume()
            yield()
            assertEquals(3, headerFetches)
            assertEquals(3, episodeFetches)
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun episodeStillPathMatchesMediaItemLandscapeFallbackWithoutAllocatingMediaItem() {
        val withThumb = episode("e1", 1, 1).copy(thumb = "/thumb/1", art = "/art/1", grandparentArt = "/gp/1")
        val withArtOnly = episode("e2", 1, 2).copy(thumb = " ", art = "/art/2", grandparentArt = "/gp/2")
        val withGpOnly = episode("e3", 1, 3).copy(thumb = null, art = "", grandparentArt = "/gp/3")
        val empty = episode("e4", 1, 4)

        listOf(withThumb, withArtOnly, withGpOnly, empty).forEach { ep ->
            assertEquals(ep.toMediaItem().landscapePath, ep.episodeStillPath())
        }
    }

    @Test
    fun searchKeysPrecomputeRowsAndLastColumnSetWithoutReallocation() {
        assertSame(SEARCH_KEY_ROWS, visibleSearchKeyRows(voiceAvailable = false))
        assertSame(SEARCH_KEY_ROWS_WITH_VOICE, visibleSearchKeyRows(voiceAvailable = true))

        val expectedLastIds = SEARCH_KEY_ROWS.map { it.last().id }.toSet() + SEARCH_VOICE_KEY.id
        assertEquals(expectedLastIds, LAST_COLUMN_KEY_IDS)
        SEARCH_KEY_ROWS.forEach { row ->
            assertTrue(isLastSearchKeyColumn(row.last()))
            assertFalse(isLastSearchKeyColumn(row.first()))
        }
        assertTrue(isLastSearchKeyColumn(SEARCH_VOICE_KEY))
    }

    @Test
    fun deleteRepeatPacerFiresImmediatelyAndPacesHeldRepeatsAt80Ms() {
        val pacer = DeleteRepeatPacer(PlexMotion.KeyRepeatPaceMs)
        assertTrue(pacer.shouldFire(isKeyDown = true, repeatCount = 0, eventTimeMs = 1_000L))
        assertFalse(pacer.shouldFire(isKeyDown = true, repeatCount = 1, eventTimeMs = 1_040L))
        assertFalse(pacer.shouldFire(isKeyDown = true, repeatCount = 2, eventTimeMs = 1_079L))
        assertTrue(pacer.shouldFire(isKeyDown = true, repeatCount = 3, eventTimeMs = 1_080L))
        assertFalse(pacer.shouldFire(isKeyDown = false, repeatCount = 0, eventTimeMs = 1_200L))
        pacer.reset()
        assertTrue(pacer.shouldFire(isKeyDown = true, repeatCount = 1, eventTimeMs = 1_100L))
    }

    @Test
    fun searchUiStateStoresPrecomputedViewAndFocusStoresPruneStaleKeys() {
        val hit = mediaItem("m1", "Dune")
        val state = SearchUiState(
            query = "dune",
            scope = SearchScope.All,
            staged = StagedSearch(1L, SearchSource.Loaded(listOf(hit)), SearchSource.Loaded(emptyList())),
        )
        // Stored view returns the identical instance on repeated reads.
        assertSame(state.view, state.view)
        assertEquals(SourceDisplayState.Loaded(listOf(hit)), state.view.server)

        // FocusRequesterStore reuses requesters and prunes stale keys.
        val store = FocusRequesterStore()
        val r1 = store.getOrPut("best_movie_1")
        assertSame(r1, store.getOrPut("best_movie_1"))
        store.getOrPut("server_movie_2")
        assertEquals(2, store.size)
        store.retainAll(setOf("best_movie_1"))
        assertEquals(1, store.size)
        assertNotNull(store["best_movie_1"])
        assertNull(store["server_movie_2"])

        // EpisodeAnchorRef reuses requesters and prunes stale season keys.
        val anchorRef = EpisodeAnchorRef("e1")
        val epReq = anchorRef.requesterFor("e1")
        assertSame(epReq, anchorRef.requesterFor("e1"))
        anchorRef.requesterFor("e2")
        anchorRef.retainKeys(setOf("e1"))
        assertSame(epReq, anchorRef.requesterFor("e1"))
    }

    private fun episode(
        key: String,
        season: Int,
        number: Int,
        viewCount: Int = 0,
    ) = PlexMetadataDto(
        ratingKey = key,
        type = "episode",
        title = "Episode $number",
        parentIndex = season,
        index = number,
        viewCount = viewCount,
        duration = 45 * 60_000L,
    )

    private fun season(key: String, index: Int, episodes: List<PlexMetadataDto>) = PlexSeason(
        metadata = PlexMetadataDto(
            ratingKey = key,
            type = "season",
            title = "Season $index",
            index = index,
            leafCount = episodes.size,
            viewedLeafCount = episodes.count { it.isWatched },
        ),
        episodes = episodes,
    )

    private fun mediaItem(key: String, title: String) = MediaItem(
        ratingKey = key,
        type = "movie",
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
        guid = "plex://movie/$key",
        availability = MediaAvailability.InLibrary(key),
    )
}
