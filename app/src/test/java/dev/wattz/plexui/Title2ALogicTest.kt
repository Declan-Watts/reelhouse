package dev.wattz.plexui

import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.LibraryPage
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.MutationState
import dev.wattz.plexui.data.PlexCredit
import dev.wattz.plexui.data.PlexMediaDto
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexPartDto
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.PlexStreamDto
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.ShowHeader
import dev.wattz.plexui.data.WatchlistSnapshot
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.detail.DetailDataBackend
import dev.wattz.plexui.ui.detail.DetailViewModel
import dev.wattz.plexui.ui.detail.ScopedMarkKind
import dev.wattz.plexui.ui.detail.TitleFocusEffect
import dev.wattz.plexui.ui.detail.TitleFocusState
import dev.wattz.plexui.ui.detail.TitleFocusZone
import dev.wattz.plexui.ui.detail.TitleNavKey
import dev.wattz.plexui.ui.detail.TitleTab
import dev.wattz.plexui.ui.detail.availableTitleTabs
import dev.wattz.plexui.ui.detail.buildScopedMarkPlan
import dev.wattz.plexui.ui.detail.castInitials
import dev.wattz.plexui.ui.detail.deriveShowActionContext
import dev.wattz.plexui.ui.detail.extractTitleMediaBadges
import dev.wattz.plexui.ui.detail.extractTitleRatings
import dev.wattz.plexui.ui.detail.formatAudioSubtitleSummary
import dev.wattz.plexui.ui.detail.formatDirectorStudioLine
import dev.wattz.plexui.ui.detail.formatEpisodeHeading
import dev.wattz.plexui.ui.detail.orderSeasonsSpecialsLast
import dev.wattz.plexui.ui.detail.pickSeasonAnchorEpisode
import dev.wattz.plexui.ui.detail.reduceTitleFocus
import dev.wattz.plexui.ui.detail.resolveBackdropPath
import dev.wattz.plexui.ui.detail.resolveEffectiveActiveTab
import dev.wattz.plexui.ui.detail.resolveShowLanding
import dev.wattz.plexui.ui.detail.usesSeasonDropdown
import dev.wattz.plexui.ui.kit.ShowActionState
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertTrue
import org.junit.Test

class Title2ALogicTest {
    private fun episode(
        key: String,
        season: Int,
        number: Int,
        title: String = "Episode $number",
        viewCount: Int = 0,
        viewOffset: Long = 0L,
        duration: Long = 54 * 60_000L,
    ) = PlexMetadataDto(
        ratingKey = key,
        type = "episode",
        title = title,
        parentIndex = season,
        index = number,
        viewCount = viewCount,
        viewOffset = viewOffset,
        duration = duration,
    )

    private fun season(key: String, index: Int, episodes: List<PlexMetadataDto>) = PlexSeason(
        metadata = PlexMetadataDto(
            ratingKey = key,
            type = "season",
            title = if (index == 0) "Specials" else "Season $index",
            index = index,
            leafCount = episodes.size,
            viewedLeafCount = episodes.count { it.isWatched },
        ),
        episodes = episodes,
    )

    @Test
    fun focusMapFollowsConcept48Contract() {
        val tabs = listOf(TitleTab.Episodes, TitleTab.MoreLikeThis, TitleTab.CastAndCrew, TitleTab.Details)
        val initial = TitleFocusState(
            zone = TitleFocusZone.Actions,
            activeTab = TitleTab.Episodes,
            availableTabs = tabs,
            hasSecondContentRow = true,
        )

        // Actions -> Down lands on active tab's anchor (ContentRow0)
        val downToAnchor = reduceTitleFocus(initial, TitleNavKey.Down)
        assertEquals(TitleFocusZone.ContentRow0, downToAnchor.state.zone)
        assertEquals(TitleFocusEffect.FocusTabAnchor(TitleTab.Episodes), downToAnchor.effect)

        // ContentRow0 -> Down goes to second row (season picker -> rail or cast -> More with)
        val downToSecond = reduceTitleFocus(downToAnchor.state, TitleNavKey.Down)
        assertEquals(TitleFocusZone.ContentRow1, downToSecond.state.zone)
        assertEquals(TitleFocusEffect.FocusSecondContentRow, downToSecond.effect)

        // Back from anywhere in content scrolls to top and focuses primary action
        val backFromContent = reduceTitleFocus(downToSecond.state, TitleNavKey.Back)
        assertEquals(TitleFocusZone.Actions, backFromContent.state.zone)
        assertEquals(TitleFocusEffect.ScrollTopAndFocusPrimary, backFromContent.effect)

        // Back from Actions pops the screen
        val backFromActions = reduceTitleFocus(backFromContent.state, TitleNavKey.Back)
        assertEquals(TitleFocusEffect.PopScreen, backFromActions.effect)

        // ContentRow0 -> Up goes to Tabs
        val upToTabs = reduceTitleFocus(downToAnchor.state, TitleNavKey.Up)
        assertEquals(TitleFocusZone.Tabs, upToTabs.state.zone)
        assertEquals(TitleFocusEffect.FocusTab(TitleTab.Episodes), upToTabs.effect)

        // Tabs -> Right switches tab
        val nextTab = reduceTitleFocus(upToTabs.state, TitleNavKey.Right)
        assertEquals(TitleTab.MoreLikeThis, nextTab.state.activeTab)
        assertEquals(TitleFocusEffect.FocusTab(TitleTab.MoreLikeThis), nextTab.effect)

        // Tabs -> Up goes back to primary action
        val upToActions = reduceTitleFocus(nextTab.state, TitleNavKey.Up)
        assertEquals(TitleFocusZone.Actions, upToActions.state.zone)
        assertEquals(TitleFocusEffect.FocusPrimaryAction, upToActions.effect)

        // Details tab: Down from tab row stays (nothing focusable)
        val onDetailsTab = TitleFocusState(TitleFocusZone.Tabs, TitleTab.Details, tabs, false)
        val downOnDetails = reduceTitleFocus(onDetailsTab, TitleNavKey.Down)
        assertEquals(TitleFocusZone.Tabs, downOnDetails.state.zone)
        assertEquals(TitleFocusEffect.Stay, downOnDetails.effect)
    }

    @Test
    fun entryResolutionHandlesPlainSeasonAndEpisodeEntries() {
        val s0 = season("s0", 0, listOf(episode("e01", 0, 1, "Special One")))
        val s1 = season(
            "s1",
            1,
            listOf(
                episode("e11", 1, 1, viewCount = 1),
                episode("e12", 1, 2, "Lovesick Danny", viewOffset = 5 * 60_000L),
                episode("e13", 1, 3),
            ),
        )
        val s2 = season("s2", 2, listOf(episode("e21", 2, 1), episode("e22", 2, 2)))
        val ordered = orderSeasonsSpecialsLast(listOf(s0, s2, s1))
        assertEquals(listOf("s1", "s2", "s0"), ordered.map { it.metadata.ratingKey })

        // Plain entry anchors Continue target (S1 E2)
        val plain = resolveShowLanding(TitleEntry("show1"), ordered, onDeckEpisode = s1.episodes[1])
        assertEquals("s1", plain.seasonKey)
        assertEquals("e12", plain.episodeKey)
        assertFalse(plain.openDetails)

        // Season entry opens that season on its first playable episode
        val fromSeason = resolveShowLanding(TitleEntry("show1", seasonKey = "s2"), ordered, onDeckEpisode = s1.episodes[1])
        assertEquals("s2", fromSeason.seasonKey)
        assertEquals("e21", fromSeason.episodeKey)
        assertFalse(fromSeason.openDetails)

        // Episode entry anchors that episode and opens details both with explicit flag and from itemOpenRoute
        val fromEpisode = resolveShowLanding(
            TitleEntry("show1", episodeKey = "e22", openDetails = true),
            ordered,
            onDeckEpisode = s1.episodes[1],
        )
        assertEquals("s2", fromEpisode.seasonKey)
        assertEquals("e22", fromEpisode.episodeKey)
        assertTrue(fromEpisode.openDetails)

        val fromEpisodeRoute = resolveShowLanding(
            TitleEntry("show1", episodeKey = "e22"),
            ordered,
            onDeckEpisode = s1.episodes[1],
        )
        assertEquals("s2", fromEpisodeRoute.seasonKey)
        assertEquals("e22", fromEpisodeRoute.episodeKey)
        assertTrue(fromEpisodeRoute.openDetails)

        // Manual season switch remembers focused episode or picks first playable
        assertEquals("e13", pickSeasonAnchorEpisode(s1, rememberedEpisodeKey = "e13")?.ratingKey)
        assertEquals("e12", pickSeasonAnchorEpisode(s1, rememberedEpisodeKey = null)?.ratingKey)
    }

    @Test
    fun seasonPickerThresholdSwitchesAboveSixSeasons() {
        val sixSeasons = (1..6).map { season("s$it", it, listOf(episode("e$it", it, 1))) }
        val elevenSeasons = (1..11).map { season("s$it", it, listOf(episode("e$it", it, 1))) }
        assertFalse(usesSeasonDropdown(sixSeasons))
        assertTrue(usesSeasonDropdown(elevenSeasons))
    }

    @Test
    fun scopedMarkConfirmCountMatchesExactRequestList() {
        val episodes = (1..13).map { num ->
            when {
                num <= 3 -> episode("e$num", 1, num, viewCount = 1)
                num == 4 -> episode("e4", 1, 4, "Lovesick Danny", viewOffset = 5 * 60_000L)
                else -> episode("e$num", 1, num)
            }
        }
        val plan = buildScopedMarkPlan(
            kind = ScopedMarkKind.Season,
            scopeLabel = "Season 1",
            showTitle = "Below Deck Mediterranean",
            scopeEpisodes = episodes,
            targetWatched = true,
        )
        assertNotNull(plan)
        assertEquals(10, plan!!.episodesToWrite.size)
        assertEquals("Mark Season 1 watched?", plan.confirmTitle)
        assertEquals("Mark 10 watched", plan.confirmActionLabel)
        assertTrue(plan.confirmBody.contains("10 episodes"))
        assertTrue(plan.confirmBody.contains("S1 E4 loses its resume point."))
        assertEquals((4..13).map { "e$it" }, plan.episodesToWrite.map { it.ratingKey })

        // Unwatched mark targets the 3 watched + 1 in-progress episode
        val unwatchedPlan = buildScopedMarkPlan(
            kind = ScopedMarkKind.Season,
            scopeLabel = "Season 1",
            showTitle = "Below Deck Mediterranean",
            scopeEpisodes = episodes,
            targetWatched = false,
        )
        assertNotNull(unwatchedPlan)
        assertEquals(4, unwatchedPlan!!.episodesToWrite.size)
        assertEquals("Mark 4 unwatched", unwatchedPlan.confirmActionLabel)
    }

    @Test
    fun showActionContextAppliesOptimisticOverlayAndRatingsAndBadges() {
        val s1 = season(
            "s1",
            1,
            listOf(
                episode("e1", 1, 1, "Pilot", viewCount = 1),
                episode("e2", 1, 2, "Lovesick Danny", viewOffset = 5 * 60_000L, duration = 54 * 60_000L),
                episode("e3", 1, 3, "Next One"),
            ),
        )
        val show = PlexMetadataDto(
            ratingKey = "show1",
            type = "show",
            title = "Below Deck Mediterranean",
            leafCount = 3,
            viewedLeafCount = 1,
            ratingImage = "rottentomatoes://image.rating.ripe",
            rating = 9.2,
            audienceRatingImage = "rottentomatoes://image.rating.upright",
            audienceRating = 9.5,
            directors = listOf(PlexCredit(tag = "Denis Villeneuve")),
            studio = "Legendary Pictures",
            media = listOf(
                PlexMediaDto(
                    videoResolution = "1080",
                    audioChannels = 6,
                    audioProfile = "eac3 atmos",
                    parts = listOf(
                        PlexPartDto(
                            streams = listOf(
                                PlexStreamDto(streamType = 2, selected = true, language = "English", channels = 6, profile = "eac3 atmos"),
                                PlexStreamDto(streamType = 3, selected = true, language = "English", forced = true),
                                PlexStreamDto(streamType = 3, language = "English", hearingImpaired = true),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val before = deriveShowActionContext(show, listOf(s1), s1.episodes[1])
        assertEquals(ShowActionState.InProgress, before.state)
        assertEquals("Resume S1 E2", before.buttonLabel)
        assertEquals("49 min left", before.buttonSublabel)
        assertEquals("Continue S1 E2 · Lovesick Danny", before.headingLine)

        // Pending single-episode watched mark advances target to E3 immediately
        val overlay = MutationState(pending = LibraryMutation.Watched("e2", true))
        val after = deriveShowActionContext(show, listOf(s1), s1.episodes[1], overlay)
        assertEquals(ShowActionState.NextUnwatched, after.state)
        assertEquals("Play S1 E3", after.buttonLabel)
        assertEquals(2, after.watchedCount)

        // Ratings, media badges, audio/sub summary, director/studio, initials
        val ratings = extractTitleRatings(show)
        assertEquals(listOf("92%", "95%"), ratings.map { it.valueText })
        assertEquals(listOf("1080p", "Dolby Atmos", "5.1", "CC"), extractTitleMediaBadges(show))
        assertEquals("English · Dolby Atmos 5.1 · Subtitles English (Forced), 1 more", formatAudioSubtitleSummary(show))
        assertEquals("Directed by Denis Villeneuve · Legendary Pictures", formatDirectorStudioLine(show))
        assertEquals("TC", castInitials("Timothée Chalamet"))
        assertEquals("Z", castInitials("Zendaya"))
        assertEquals(listOf(TitleTab.Details), availableTitleTabs(false, false, false, false, false, true))
        assertNull(buildScopedMarkPlan(ScopedMarkKind.Show, "Show", "X", emptyList(), true))
    }

    @Test
    fun showKeepsEpisodesTabDuringLoadFailure() {
        assertEquals(
            listOf(TitleTab.Episodes, TitleTab.CastAndCrew),
            availableTitleTabs(true, false, false, false, true, false, episodesError = "Couldn't load episodes."),
        )
        assertEquals(
            listOf(TitleTab.CastAndCrew),
            availableTitleTabs(false, false, false, false, true, false, episodesError = "Couldn't load episodes."),
        )
    }

    @Test
    fun moviePrefersFirstTabUntilUserPicksOne() {
        val tabs = listOf(TitleTab.MoreLikeThis, TitleTab.CastAndCrew)
        assertEquals(TitleTab.MoreLikeThis, resolveEffectiveActiveTab(TitleTab.CastAndCrew, tabs, userPickedTab = false))
        assertEquals(TitleTab.CastAndCrew, resolveEffectiveActiveTab(TitleTab.CastAndCrew, tabs, userPickedTab = true))
    }

    @Test
    fun headingVocabularyEffectiveTabAndBackdropFallbackHold() {
        assertEquals("S1 E4 · Lovesick Danny", formatEpisodeHeading(episode("26044", 1, 4, "Lovesick Danny")))
        assertEquals("Special 1 · Pilot", formatEpisodeHeading(episode("26001", 0, 1, "Pilot")))

        assertEquals(
            TitleTab.CastAndCrew,
            resolveEffectiveActiveTab(TitleTab.MoreLikeThis, listOf(TitleTab.CastAndCrew, TitleTab.Details)),
        )
        assertEquals(
            TitleTab.Details,
            resolveEffectiveActiveTab(TitleTab.Details, listOf(TitleTab.CastAndCrew, TitleTab.Details)),
        )

        assertEquals("/art.jpg", resolveBackdropPath("/art.jpg", "/seed-art.jpg", "/poster.jpg", "/seed-poster.jpg"))
        assertEquals("/poster.jpg", resolveBackdropPath(null, "  ", "/poster.jpg", "/seed-poster.jpg"))
        assertEquals("/seed-poster.jpg", resolveBackdropPath(null, null, null, "/seed-poster.jpg"))
        assertNull(resolveBackdropPath(null, null, null, null))
    }

    @Test
    fun tvDetailViewModelStagesHeaderBeforeEpisodesResolvesUnnormalizedEpisodeAndUsesExactWatchedKeys() = runBlocking {
        val server = SelectedServer(
            id = "srv-1",
            name = "Media",
            baseUrl = "https://plex.example.test",
            accessToken = "tok-1",
        )
        val ep4 = episode("26044", 1, 4, "Lovesick Danny", viewOffset = 325_530L)
        val ep5 = episode("26045", 1, 5, "My Big Fat Greek Threesome")
        val show = PlexMetadataDto(
            ratingKey = "19517",
            type = "show",
            title = "Below Deck Mediterranean",
            childCount = 11,
        )
        val s1 = season("s1", 1, listOf(episode("26041", 1, 1, viewCount = 1), ep4, ep5))
        val episodesGate = CompletableDeferred<List<PlexSeason>>()
        val enqueuedMutations = mutableListOf<LibraryMutation>()
        val canceledKeys = mutableListOf<String>()
        val bulkWrittenKeys = mutableListOf<String>()
        var failEpisodesOnce = false

        val backend = object : DetailDataBackend {
            override val watchlistState: StateFlow<WatchlistSnapshot> = MutableStateFlow(WatchlistSnapshot(loaded = true))
            override val mutationState: StateFlow<MutationState> = MutableStateFlow(MutationState())
            override suspend fun getOrCreateClientId(): String = "client-1"
            override suspend fun fetchShowHeader(server: SelectedServer, clientId: String, key: String): ShowHeader =
                if (key == "26045") ShowHeader(metadata = ep5, onDeckEpisode = null)
                else ShowHeader(metadata = show, onDeckEpisode = ep4)
            override suspend fun resolveEntry(server: SelectedServer, clientId: String, anyKey: String): TitleEntry =
                TitleEntry(key = "19517", seasonKey = "s1", episodeKey = anyKey, openDetails = false)
            override suspend fun fetchShowEpisodes(server: SelectedServer, clientId: String, showKey: String): List<PlexSeason> {
                if (failEpisodesOnce) {
                    failEpisodesOnce = false
                    throw IllegalStateException("offline")
                }
                return episodesGate.await()
            }
            override suspend fun related(item: MediaItem): List<MediaItem> = emptyList()
            override suspend fun membership(discoverKey: String): Membership = Membership.NotMember
            override suspend fun addToWatchlist(item: MediaItem) = Unit
            override suspend fun enqueueMutation(mutation: LibraryMutation) {
                enqueuedMutations.add(mutation)
            }
            override fun undoMutation(): Boolean = enqueuedMutations.removeLastOrNull() != null
            override fun retryMutation(): Boolean = true
            override fun cancelWatched(key: String): Boolean {
                canceledKeys.add(key)
                return true
            }
            override suspend fun markEpisodes(
                episodes: List<PlexMetadataDto>,
                watched: Boolean,
                onProgress: (done: Int, total: Int) -> Unit,
            ) {
                episodes.forEachIndexed { idx, ep ->
                    bulkWrittenKeys.add(ep.ratingKey)
                    onProgress(idx + 1, episodes.size)
                }
            }
            override suspend fun sections(): List<LibrarySection> = emptyList()
            override suspend fun fetchByActor(sectionId: String, actorId: String, offset: Int, limit: Int): LibraryPage =
                LibraryPage(emptyList(), 0, 0)
        }

        val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // Un-normalized episode entry (e.g. Recently Added or direct episode link) resolves entry,
            // publishes header + entryEpisode immediately before episodes load, and stages episodes.
            val vm = DetailViewModel(
                backend = backend,
                server = server,
                ratingKey = "26045",
                initialEntry = TitleEntry("26045"),
                scopeOverride = vmScope,
            )
            vm.refresh()
            yield()

            val staged = vm.uiState.value
            assertFalse(staged.isLoadingHeader)
            assertTrue(staged.isLoadingEpisodes)
            assertFalse(staged.episodesLoaded)
            assertEquals("19517", staged.metadata?.ratingKey)
            assertEquals("26044", staged.onDeckEpisode?.ratingKey)
            assertEquals("26045", staged.entryEpisode?.ratingKey)
            assertEquals("19517", staged.resolvedEntry.key)
            assertEquals("26045", staged.resolvedEntry.episodeKey)

            // Landing already resolves episode 26045 + openDetails even before seasons finish.
            val stagedLanding = resolveShowLanding(staged.resolvedEntry, staged.seasons, staged.onDeckEpisode)
            assertEquals("26045", stagedLanding.episodeKey)
            assertTrue(stagedLanding.openDetails)

            // Complete episodes deferred: seasons populate and loading clears.
            episodesGate.complete(listOf(s1))
            yield()
            val settled = vm.uiState.value
            assertFalse(settled.isLoadingEpisodes)
            assertTrue(settled.episodesLoaded)
            assertEquals(1, settled.seasons.size)

            // Single-episode watched action queues ONLY that episode's ratingKey (never show/season).
            var queuedToast = ""
            vm.enqueueWatched(
                targetKey = ep4.ratingKey,
                watched = true,
                toastLabel = "Marked S1 E4 watched",
                onQueued = { queuedToast = it },
                onError = {},
            )
            yield()
            assertEquals("Marked S1 E4 watched", queuedToast)
            assertEquals(listOf(LibraryMutation.Watched("26044", true)), enqueuedMutations)

            // Playback cancellation cancels ONLY the target episode key.
            vm.cancelPendingWatchedForPlayback("26044")
            assertEquals(listOf("26044"), canceledKeys)
            assertTrue(vm.undoPendingMutation())
            assertTrue(enqueuedMutations.isEmpty())

            // Scoped mark executes exact 1:1 episode keys.
            val plan = buildScopedMarkPlan(ScopedMarkKind.Season, "Season 1", show.title, s1.episodes, true)!!
            var bulkDoneMsg = ""
            vm.executeScopedMark(plan) { msg, _ -> bulkDoneMsg = msg }
            yield()
            assertEquals(listOf("26044", "26045"), bulkWrittenKeys)
            assertEquals("Marked 2 episodes watched", bulkDoneMsg)

            // Episodes failure preserves header and recovers via retryEpisodes().
            failEpisodesOnce = true
            vm.retryEpisodes()
            yield()
            assertEquals("19517", vm.uiState.value.metadata?.ratingKey)
            assertEquals("Couldn't load episodes from Media.", vm.uiState.value.episodesError)
            vm.retryEpisodes()
            yield()
            assertNull(vm.uiState.value.episodesError)
        } finally {
            vmScope.cancel()
        }
    }

    @Test
    fun tvNormalizedNonOnDeckEpisodeLoadsIndependentlyOfSeasonRail() = runBlocking {
        val server = SelectedServer(
            id = "srv-1",
            name = "Media",
            baseUrl = "https://plex.example.test",
            accessToken = "tok-1",
        )
        val epOnDeck = episode("26044", 1, 4, "Lovesick Danny", viewOffset = 325_530L)
        val epRecent = episode("26099", 2, 7, "Anchor Down").copy(summary = "Rough seas ahead.")
        val show = PlexMetadataDto(
            ratingKey = "19517",
            type = "show",
            title = "Below Deck Mediterranean",
            childCount = 11,
        )
        val fetchedMetadataKeys = mutableListOf<String>()
        val backend = object : DetailDataBackend {
            override val watchlistState: StateFlow<WatchlistSnapshot> = MutableStateFlow(WatchlistSnapshot(loaded = true))
            override val mutationState: StateFlow<MutationState> = MutableStateFlow(MutationState())
            override suspend fun getOrCreateClientId(): String = "client-1"
            override suspend fun fetchShowHeader(server: SelectedServer, clientId: String, key: String): ShowHeader =
                ShowHeader(metadata = show, onDeckEpisode = epOnDeck)
            override suspend fun resolveEntry(server: SelectedServer, clientId: String, anyKey: String): TitleEntry =
                TitleEntry(key = "19517", seasonKey = "s2", episodeKey = anyKey, openDetails = true)
            override suspend fun fetchShowEpisodes(server: SelectedServer, clientId: String, showKey: String): List<PlexSeason> =
                throw IllegalStateException("season rail failed")
            override suspend fun fetchMetadata(server: SelectedServer, clientId: String, ratingKey: String): PlexMetadataDto {
                fetchedMetadataKeys.add(ratingKey)
                if (fetchedMetadataKeys.size == 1) error("targeted metadata failed")
                return epRecent
            }
            override suspend fun related(item: MediaItem): List<MediaItem> = emptyList()
            override suspend fun membership(discoverKey: String): Membership = Membership.NotMember
            override suspend fun addToWatchlist(item: MediaItem) = Unit
            override suspend fun enqueueMutation(mutation: LibraryMutation) = Unit
            override fun undoMutation(): Boolean = false
            override fun retryMutation(): Boolean = false
            override fun cancelWatched(key: String): Boolean = false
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
                ratingKey = "19517",
                initialEntry = TitleEntry(key = "19517", seasonKey = "s2", episodeKey = "26099", openDetails = true),
                scopeOverride = vmScope,
            )
            vm.refresh()
            yield()

            assertEquals("Couldn't load this episode.", vm.uiState.value.entryEpisodeError)
            assertEquals(null, vm.uiState.value.entryEpisode)
            vm.retryEntryEpisode()
            yield()

            val state = vm.uiState.value
            assertEquals(null, state.entryEpisodeError)
            assertEquals("19517", state.metadata?.ratingKey)
            assertEquals("26044", state.onDeckEpisode?.ratingKey)
            assertEquals("26099", state.entryEpisode?.ratingKey)
            assertEquals("Anchor Down", state.entryEpisode?.title)
            assertEquals(listOf("26099", "26099"), fetchedMetadataKeys)
            assertEquals("Couldn't load episodes from Media.", state.episodesError)
            assertTrue(state.seasons.isEmpty())

            // Matching On Deck episode does not issue a redundant fetchMetadata call.
            fetchedMetadataKeys.clear()
            val onDeckVm = DetailViewModel(
                backend = backend,
                server = server,
                ratingKey = "19517",
                initialEntry = TitleEntry(key = "19517", seasonKey = "s1", episodeKey = "26044", openDetails = true),
                scopeOverride = vmScope,
            )
            onDeckVm.refresh()
            yield()
            assertTrue(fetchedMetadataKeys.isEmpty())
            assertEquals("26044", onDeckVm.uiState.value.onDeckEpisode?.ratingKey)
        } finally {
            vmScope.cancel()
        }
    }
}
