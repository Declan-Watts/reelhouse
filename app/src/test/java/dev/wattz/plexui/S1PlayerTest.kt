package dev.wattz.plexui

import dev.wattz.plexui.data.PlexMarker
import dev.wattz.plexui.data.PlexStreamDto
import dev.wattz.plexui.data.TranscodeDecision
import dev.wattz.plexui.data.TranscodeStreamDecision
import dev.wattz.plexui.ui.kit.PlaybackModeKind
import dev.wattz.plexui.ui.player.PostPlayCard
import dev.wattz.plexui.ui.player.SelectionResult
import dev.wattz.plexui.ui.player.SubtitleRefresh
import dev.wattz.plexui.ui.player.awaitSourceReadiness
import dev.wattz.plexui.ui.player.decisionReason
import dev.wattz.plexui.ui.player.decisionStreamLabel
import dev.wattz.plexui.ui.player.orderedTracks
import dev.wattz.plexui.ui.player.playbackMode
import dev.wattz.plexui.ui.player.pollSubtitleTracks
import dev.wattz.plexui.ui.player.postPlayCard
import dev.wattz.plexui.ui.player.postPlayWindow
import dev.wattz.plexui.ui.player.stepScrub
import dev.wattz.plexui.ui.player.switchStreamSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.Locale

class S1PlayerTest {
    @Test
    fun subtitlePollingContinuesAfterTransientErrorsAndWaitsForANewTrack() = runTest {
        var reads = 0
        val result = pollSubtitleTracks(setOf(7L)) {
            when (++reads) {
                1 -> throw IOException("Metadata temporarily unavailable")
                2 -> setOf(7L)
                else -> setOf(7L, 8L)
            }
        }
        assertEquals(SubtitleRefresh.ADDED, result)
        assertEquals(3, reads)
    }

    @Test
    fun subtitleRefreshRetryUsesTheOriginalBaselineAfterAllReadsFail() = runTest {
        val previousTrackIds = setOf(7L)
        var failedReads = 0
        assertEquals(SubtitleRefresh.FAILED, pollSubtitleTracks(previousTrackIds) {
            failedReads++
            throw IOException("Metadata unavailable")
        })
        assertEquals(4, failedReads)
        assertEquals(SubtitleRefresh.PENDING, pollSubtitleTracks(previousTrackIds) { setOf(7L) })
        assertEquals(SubtitleRefresh.ADDED, pollSubtitleTracks(previousTrackIds) { setOf(7L, 8L) })
    }

    @Test
    fun prepareWaitsForReadyAndReturnsOnAStalledSource() = runTest {
        val first = CompletableDeferred<Unit>()
        val awaiting = async { awaitSourceReadiness(first) }
        delay(4_000)
        assertFalse(awaiting.isCompleted)
        first.complete(Unit)
        assertTrue(awaiting.await())

        val stalled = CompletableDeferred<Unit>()
        assertFalse(awaitSourceReadiness(stalled))
        assertTrue(stalled.complete(Unit))
    }

    @Test
    fun scrubKeepsOriginAcrossRepeatsAndDirectionChanges() {
        val first = checkNotNull(stepScrub(null, 30_000, 500_000, 1, 0, false))
        assertEquals(40_000L, first.preview)
        assertSame(first, stepScrub(first, 31_000, 500_000, 1, 80, true))
        val second = checkNotNull(stepScrub(first, 31_000, 500_000, 1, 1_000, true))
        assertEquals(60_000L, second.preview)
        val reverse = checkNotNull(stepScrub(second, 31_000, 500_000, -1, 2_000, false))
        assertEquals(30_000L, reverse.preview)
        val last = checkNotNull(stepScrub(reverse, 31_000, 500_000, -1, 3_000, true))
        assertEquals(0L, last.preview)
        assertEquals(30_000L, last.origin)
        assertNull(stepScrub(null, 30_000, 500_000, 1, 3_100, true))
        assertEquals(500_000L, stepScrub(null, 495_000, 500_000, 1, 0, false)?.preview)
    }

    @Test
    fun markersDistinguishIntroNonFinalCreditsAndPostPlay() {
        val intro = PlexMarker("intro", 2_000, 8_000)
        val credits = PlexMarker("credits", 10_000, 12_000)
        val final = PlexMarker("credits", 18_000, 20_000, true)
        val markers = listOf(final, credits, intro)
        assertEquals(intro, postPlayWindow(markers, 2_000, true, false, false).skip)
        assertNull(postPlayWindow(markers, 8_000, true, false, false).skip)
        assertEquals(credits, postPlayWindow(markers, 11_000, true, false, false).skip)
        assertTrue(postPlayWindow(markers, 18_000, true, false, false).visible)
        assertTrue(postPlayWindow(markers, 22_000, true, false, false).visible)
        assertFalse(postPlayWindow(markers, 17_999, true, false, false).visible)
        assertFalse(postPlayWindow(markers, 18_000, true, false, true).visible)
        assertTrue(postPlayWindow(markers, 20_000, true, true, true).visible)
        assertTrue(postPlayWindow(emptyList(), 20_000, true, true, false).visible)
        assertEquals(final, postPlayWindow(markers, 18_000, false, false, false).skip)
    }

    @Test
    fun upNextHandlesPendingLastEpisodeAutoplayCreditsAndInactivity() {
        assertEquals(PostPlayCard.Hidden, postPlayCard(false, true, true, true, false, 0))
        assertEquals(PostPlayCard.Waiting, postPlayCard(true, false, false, true, false, 0))
        assertEquals(PostPlayCard.NoNext, postPlayCard(true, false, true, true, false, 0))
        assertEquals(PostPlayCard.Manual, postPlayCard(true, true, true, false, false, 0))
        assertEquals(PostPlayCard.Manual, postPlayCard(true, true, true, true, true, 0))
        assertEquals(PostPlayCard.Countdown, postPlayCard(true, true, true, true, false, 2))
        assertEquals(PostPlayCard.StillWatching, postPlayCard(true, true, true, true, false, 3))
    }

    @Test
    fun labelsPrioritizePlaybackAndLocaleAndDisambiguateTracks() {
        fun subtitle(id: Long, language: String, tag: String, forced: Boolean = false, title: String? = null) =
            PlexStreamDto(id = id, streamType = 3, language = language, languageTag = tag,
                codec = "srt", forced = forced, title = title)
        val english = subtitle(1, "English", "en-US", title = "SDH")
        val spanish = subtitle(2, "Spanish", "es-ES")
        val french = subtitle(3, "French", "fr")
        val forcedEnglish = subtitle(4, "English", "en-US", forced = true)
        val duplicate = spanish.copy(id = 5)
        val rows = orderedTracks(listOf(forcedEnglish, french, spanish, english, duplicate), english, Locale.forLanguageTag("es"))
        assertEquals(listOf(1L, 2L, 5L, 3L, 4L), rows.map { it.id })
        assertEquals("English (US) · SDH", rows[0].label)
        assertEquals("English (US) · Forced", rows.last().label)
        assertTrue(rows[1].detail!!.contains("Track 1"))
        assertTrue(rows[2].detail!!.contains("Track 2"))
    }

    @Test
    fun modeReadsActiveDecisionEvidence() {
        val copy = TranscodeStreamDecision(1, "copy", "h264")
        val audio = TranscodeStreamDecision(2, "transcode", "aac")
        val video = TranscodeStreamDecision(1, "transcode", "h264")
        val decision = TranscodeDecision(null, null, null, null, null, null, null, listOf(copy), null, null)
        assertEquals(PlaybackModeKind.DirectPlay, playbackMode(true, decision))
        assertEquals(PlaybackModeKind.Unknown, playbackMode(false, null))
        assertEquals(PlaybackModeKind.DirectStream, playbackMode(false, decision))
        assertEquals(PlaybackModeKind.ConvertingAudio, playbackMode(false, decision.copy(streams = listOf(copy, audio))))
        assertEquals(PlaybackModeKind.ConvertingVideo, playbackMode(false, decision.copy(streams = listOf(video, audio))))
    }

    @Test
    fun infoUsesStructuredDecisionDataInsteadOfRawPlexReason() {
        val copy = TranscodeStreamDecision(1, "copy", "h264")
        val audio = TranscodeStreamDecision(2, "transcode", "aac")
        val burn = TranscodeStreamDecision(3, "burn", null)
        val decision = TranscodeDecision(
            null, null, null, null, null, "Direct play not available; Conversion OK.", null, listOf(copy, audio), null, null,
        )
        assertEquals("H.264 (copied)", decisionStreamLabel(copy))
        assertEquals("AAC (converted)", decisionStreamLabel(audio))
        assertEquals("The server is converting the audio for playback.", decisionReason(decision))
        assertEquals("The server is adding subtitles to the picture.", decisionReason(decision.copy(streams = listOf(burn))))
        assertNull(decisionReason(decision.copy(streams = emptyList())))
    }

    @Test
    fun transactionCommitsOnlyAfterReadyAndRestoresAfterTimeout() = runTest {
        val events = mutableListOf<String>()
        suspend fun execute(ready: suspend () -> Unit, restore: suspend () -> Unit) = switchStreamSelection(
            beforeWrite = { events += "stop old" },
            write = { events += "PUT new" },
            compensate = { events += "PUT old" },
            prepare = ready,
            persist = { events += "persist" },
            beforeRollback = { events += "stop new" },
            restore = restore,
            deadlineMs = 15,
        )
        assertEquals(SelectionResult.Committed, execute({ events += "ready" }, { error("Unexpected rollback") }))
        assertEquals(listOf("stop old", "PUT new", "ready", "persist"), events)
        events.clear()
        assertEquals(SelectionResult.RolledBack, execute({ awaitCancellation() }, { events += "old ready" }))
        assertEquals(listOf("stop old", "PUT new", "stop new", "PUT old", "old ready"), events)
        events.clear()
        assertEquals(SelectionResult.Failed, execute({ throw IOException() }, { throw IOException() }))
        assertEquals(listOf("stop old", "PUT new", "stop new", "PUT old"), events)
    }

    @Test
    fun supersededSelectionCompensatesWithoutRestarting() = runTest {
        val events = mutableListOf<String>()
        val ready = CompletableDeferred<Unit>()
        val job = launch {
            switchStreamSelection(
                beforeWrite = { events += "stop old" },
                write = { events += "PUT new" },
                compensate = { events += "PUT old" },
                prepare = { ready.complete(Unit); awaitCancellation() },
                persist = { error("Unexpected commit") },
                beforeRollback = { error("Unexpected rollback start") },
                restore = { error("Unexpected restore") },
            )
        }
        ready.await()
        job.cancel()
        job.join()
        assertEquals(listOf("stop old", "PUT new", "PUT old"), events)
    }
}
