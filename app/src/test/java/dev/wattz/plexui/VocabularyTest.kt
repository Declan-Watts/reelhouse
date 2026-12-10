package dev.wattz.plexui

import dev.wattz.plexui.ui.kit.AvailabilityDisplayState
import dev.wattz.plexui.ui.kit.MediaBadgeInput
import dev.wattz.plexui.ui.kit.MembershipDisplayState
import dev.wattz.plexui.ui.kit.PlaybackModeKind
import dev.wattz.plexui.ui.kit.QualityOptions
import dev.wattz.plexui.ui.kit.RatingBadgeKind
import dev.wattz.plexui.ui.kit.RatingDisplay
import dev.wattz.plexui.ui.kit.ShowActionState
import dev.wattz.plexui.ui.kit.TrackLabelDisplay
import dev.wattz.plexui.ui.kit.TrackLabelInput
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.audioToast
import dev.wattz.plexui.ui.kit.availabilityLabel
import dev.wattz.plexui.ui.kit.formatCount
import dev.wattz.plexui.ui.kit.formatDate
import dev.wattz.plexui.ui.kit.formatEndsAt
import dev.wattz.plexui.ui.kit.formatEpisodeCode
import dev.wattz.plexui.ui.kit.formatEpisodeJoined
import dev.wattz.plexui.ui.kit.formatMediaBadges
import dev.wattz.plexui.ui.kit.formatPosition
import dev.wattz.plexui.ui.kit.formatRating
import dev.wattz.plexui.ui.kit.formatRemainingPosition
import dev.wattz.plexui.ui.kit.formatRuntime
import dev.wattz.plexui.ui.kit.formatSeasonName
import dev.wattz.plexui.ui.kit.formatSeasonWatched
import dev.wattz.plexui.ui.kit.formatTimeLeft
import dev.wattz.plexui.ui.kit.formatTrackLabel
import dev.wattz.plexui.ui.kit.isSdhSubtitleStream
import dev.wattz.plexui.ui.kit.lastPositionLine
import dev.wattz.plexui.ui.kit.membershipLabel
import dev.wattz.plexui.ui.kit.saveActionLabel
import dev.wattz.plexui.ui.kit.moviePrimaryAction
import dev.wattz.plexui.ui.kit.playbackModeLabel
import dev.wattz.plexui.ui.kit.playingInSeconds
import dev.wattz.plexui.ui.kit.reconnectingAt
import dev.wattz.plexui.ui.kit.resumedAtToast
import dev.wattz.plexui.ui.kit.showHeadingLine
import dev.wattz.plexui.ui.kit.showPrimaryAction
import dev.wattz.plexui.ui.kit.showProgressLabel
import dev.wattz.plexui.ui.kit.subtitlesToast
import dev.wattz.plexui.ui.kit.switchFailedMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shared parity case table matching web/src/__tests__/vocabulary.test.ts (CONCEPT section 2). */
class VocabularyTest {
    @Test
    fun stateLabelsAndPrimaryActions() {
        assertEquals("On your server", availabilityLabel(AvailabilityDisplayState.Available))
        assertEquals("Not on your server", availabilityLabel(AvailabilityDisplayState.Missing))
        assertEquals("Checking your server", availabilityLabel(AvailabilityDisplayState.UnknownPending))
        assertEquals("Couldn't check your server", availabilityLabel(AvailabilityDisplayState.UnknownFailed))

        assertEquals("Saved", membershipLabel(MembershipDisplayState.Member))
        assertEquals("Watchlist", membershipLabel(MembershipDisplayState.NotMember))
        assertNull(membershipLabel(MembershipDisplayState.Unknown))
        assertEquals("Watchlist", saveActionLabel(saved = false, onServer = true))
        assertEquals("Download", saveActionLabel(saved = false, onServer = false))
        assertEquals("Saved", saveActionLabel(saved = true, onServer = false))
        assertEquals(
            "Added to your watchlist. It plays here once it's on your server.",
            Vocabulary.TOAST_DOWNLOAD_SAVED,
        )

        assertEquals("3 of 192 watched", showProgressLabel(3, 192, 6))
        assertEquals("Watched", showProgressLabel(10, 10, 1))
        assertEquals("3 seasons", showProgressLabel(0, 30, 3))
        assertEquals("1 season", showProgressLabel(0, 10, 1))
        assertNull(showProgressLabel(0, 0, null))

        assertEquals("Play", moviePrimaryAction(false))
        assertEquals("Resume", moviePrimaryAction(true))
        assertEquals("Start over", Vocabulary.START_OVER)

        assertEquals("Resume S1 E4", showPrimaryAction(ShowActionState.InProgress, "S1 E4"))
        assertEquals("Play S1 E5", showPrimaryAction(ShowActionState.NextUnwatched, "S1 E5"))
        assertEquals("Play S1 E1", showPrimaryAction(ShowActionState.NeverStarted, "S1 E1"))
        assertEquals("Play S1 E1", showPrimaryAction(ShowActionState.AllWatched, "S1 E1"))

        assertEquals(
            "Continue S1 E4 · Lovesick Danny",
            showHeadingLine(ShowActionState.InProgress, "S1 E4", "Lovesick Danny"),
        )
        assertEquals(
            "Next up S1 E5 · Title",
            showHeadingLine(ShowActionState.NextUnwatched, "S1 E5", "Title"),
        )
        assertEquals(
            "Start watching S1 E1 · Pilot",
            showHeadingLine(ShowActionState.NeverStarted, "S1 E1", "Pilot"),
        )
        assertEquals(
            "Watched · Play from S1 E1",
            showHeadingLine(ShowActionState.AllWatched, "S1 E1", "Pilot"),
        )
    }

    @Test
    fun formatsMatchSpec() {
        assertEquals("2h 46m", formatRuntime(166 * 60_000L))
        assertEquals("2h", formatRuntime(120 * 60_000L))
        assertEquals("43 min", formatRuntime(43 * 60_000L))
        assertNull(formatRuntime(0L))
        assertNull(formatRuntime(30_000L))

        assertEquals("2h 43m left", formatTimeLeft(163 * 60_000L))
        assertEquals("49 min left", formatTimeLeft(49 * 60_000L))
        assertEquals("Less than 1 min left", formatTimeLeft(35_000L))
        assertNull(formatTimeLeft(0L))

        assertEquals("56:20", formatPosition((56 * 60 + 20) * 1000L))
        assertEquals("1:50:36", formatPosition((3600 + 50 * 60 + 36) * 1000L))
        assertEquals("-1:50:36", formatRemainingPosition((3600 + 50 * 60 + 36) * 1000L))

        assertEquals("Ends at 10:07 pm", formatEndsAt(22, 7, is24Hour = false))
        assertEquals("Ends at 22:07", formatEndsAt(22, 7, is24Hour = true))
        assertEquals("Ends at 12:05 am", formatEndsAt(0, 5, is24Hour = false))

        assertEquals("S1 E4", formatEpisodeCode(1, 4))
        assertEquals("Special 2", formatEpisodeCode(0, 2))
        assertEquals("S1 E4 · Lovesick Danny", formatEpisodeJoined("S1 E4", "Lovesick Danny"))
        assertEquals("Season 1", formatSeasonName(1))
        assertEquals("Specials", formatSeasonName(0))
        assertEquals("3 of 13 watched", formatSeasonWatched(3, 13))
        assertNull(formatSeasonWatched(0, 0))

        assertEquals("24 May 2016", formatDate("2016-05-24"))
        assertEquals("5 Jan 2024", formatDate("2024-01-05T12:00:00Z"))
        assertNull(formatDate("not-a-date"))

        assertEquals("1 movie", formatCount(1, "movie", "movies"))
        assertEquals("487 movies", formatCount(487, "movie", "movies"))
        assertEquals("178 unwatched shows", formatCount(178, "unwatched show", "unwatched shows"))
    }

    @Test
    fun playbackAndBadgesMatchSpec() {
        assertEquals(4, QualityOptions.size)
        assertEquals("Original", QualityOptions[0].label)
        assertEquals("Limit to 1080p", QualityOptions[1].label)
        assertEquals("Direct play", playbackModeLabel(PlaybackModeKind.DirectPlay))
        assertEquals("Direct stream", playbackModeLabel(PlaybackModeKind.DirectStream))
        assertEquals("Converting audio", playbackModeLabel(PlaybackModeKind.ConvertingAudio))
        assertEquals("Converting video", playbackModeLabel(PlaybackModeKind.ConvertingVideo))
        assertEquals("Unknown", playbackModeLabel(PlaybackModeKind.Unknown))
        assertEquals("Couldn't switch. Back on English.", switchFailedMessage("English"))

        assertEquals(
            TrackLabelDisplay("English (US)", listOf("Forced", "SDH")),
            formatTrackLabel(TrackLabelInput(language = "English", region = "US", forced = true, sdh = true)),
        )
        assertTrue(isSdhSubtitleStream(true, null, null))
        assertTrue(isSdhSubtitleStream(false, "English SDH", null))
        assertTrue(isSdhSubtitleStream(false, null, "English (CC)"))
        assertFalse(isSdhSubtitleStream(false, "English", "English (SRT)"))

        assertEquals(
            listOf("4K", "Dolby Vision", "Dolby Atmos", "7.1", "CC"),
            formatMediaBadges(
                MediaBadgeInput(
                    videoResolution = "4k",
                    doviPresent = true,
                    colorTrc = "smpte2084",
                    audioProfile = "truehd atmos",
                    audioChannels = 8,
                    hasSdhSubtitle = true,
                ),
            ),
        )
        assertEquals(
            listOf("1080p", "HDR10", "5.1"),
            formatMediaBadges(
                MediaBadgeInput(
                    videoResolution = "1080",
                    doviPresent = false,
                    colorTrc = "smpte2084",
                    audioChannels = 6,
                    hasSdhSubtitle = false,
                ),
            ),
        )
        assertEquals(
            listOf("720p", "HDR"),
            formatMediaBadges(MediaBadgeInput(videoResolution = "720", colorTrc = "arib-std-b67")),
        )

        assertEquals("Playing in 8 s", playingInSeconds(8))
        assertEquals("At 56:20.", reconnectingAt((56 * 60 + 20) * 1000L))
        assertEquals("Last position 56:20.", lastPositionLine((56 * 60 + 20) * 1000L))
        assertEquals("Subtitles: English (SDH)", subtitlesToast("English (SDH)"))
        assertEquals("Audio: English", audioToast("English"))
        assertEquals("Resumed at 43:10", resumedAtToast((43 * 60 + 10) * 1000L))
    }

    @Test
    fun ratingsIncludeSourcedZeroAndOmitUnknown() {
        assertEquals(
            RatingDisplay(RatingBadgeKind.CriticRipe, "92%", "Critics"),
            formatRating("rottentomatoes://image.rating.ripe", 9.2),
        )
        assertEquals(
            RatingDisplay(RatingBadgeKind.AudienceUpright, "95%", "Audience"),
            formatRating("rottentomatoes://image.rating.upright", 9.5),
        )
        assertEquals(
            RatingDisplay(RatingBadgeKind.CriticRotten, "0%", "Critics"),
            formatRating("rottentomatoes://image.rating.rotten", 0.0),
        )
        assertEquals(
            RatingDisplay(RatingBadgeKind.Imdb, "IMDb 7.8", null),
            formatRating("imdb://image.rating", 7.8),
        )
        assertEquals(
            RatingDisplay(RatingBadgeKind.Tmdb, "TMDB 7.8", "Audience"),
            formatRating("themoviedb://image.rating", 7.8),
        )
        assertNull(formatRating("rottentomatoes://image.rating.ripe", null))
        assertNull(formatRating("unknown://rating", 8.5))
    }
}
