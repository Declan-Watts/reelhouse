package dev.wattz.plexui

import dev.wattz.plexui.data.PlexCredit
import dev.wattz.plexui.data.PlexGenreDto
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.ui.detail.DetailRow
import dev.wattz.plexui.ui.detail.EpisodeRowStatus
import dev.wattz.plexui.ui.detail.TitleCopy
import dev.wattz.plexui.ui.detail.TitleTab
import dev.wattz.plexui.ui.detail.crewLine
import dev.wattz.plexui.ui.detail.episodeRowInfo
import dev.wattz.plexui.ui.detail.seasonChipLabel
import dev.wattz.plexui.ui.detail.splitDetailColumns
import dev.wattz.plexui.ui.detail.titleDetailRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Round 2 Title (T2 switching pane, T3 episode list): pure formatting and grouping rules. */
class R2TitlePaneTest {
    private fun episode(key: String, number: Int, viewCount: Int = 0, viewOffset: Long = 0L, duration: Long = 43 * 60_000L) =
        PlexMetadataDto(
            ratingKey = key,
            type = "episode",
            title = "Episode $number",
            parentIndex = 1,
            index = number,
            viewCount = viewCount,
            viewOffset = viewOffset,
            duration = duration,
        )

    @Test
    fun seasonChipsShowShortNameAndWatchedCount() {
        assertEquals("S1 · 3/13", seasonChipLabel(1, "Season 1", 3, 13))
        assertEquals("Specials · 0/3", seasonChipLabel(0, "Specials", 0, 3))
        assertEquals("S2", seasonChipLabel(2, "Season 2", 0, 0))
        assertEquals("S4 · 5/5", seasonChipLabel(4, "Season 4", 9, 5))
        val season = PlexSeason(
            metadata = PlexMetadataDto(ratingKey = "s1", type = "season", index = 1, leafCount = 13, viewedLeafCount = 3),
            episodes = emptyList(),
        )
        assertEquals("S1 · 3/13", seasonChipLabel(season))
    }

    @Test
    fun episodeRowsSayTimeLeftWatchedAndUpNext() {
        val watched = episodeRowInfo(episode("e3", 3, viewCount = 1), upNextKey = "e4")
        assertEquals("3. Episode 3", watched.title)
        assertEquals("43 min", watched.meta)
        assertEquals(EpisodeRowStatus.Watched, watched.status)
        assertEquals(0f, watched.progress)

        val upNext = episodeRowInfo(episode("e4", 4, viewOffset = 6 * 60_000L, duration = 54 * 60_000L), upNextKey = "e4")
        assertEquals("48 min left", upNext.meta)
        assertEquals(EpisodeRowStatus.UpNext, upNext.status)
        assertTrue(upNext.progress > 0.1f && upNext.progress < 0.12f)

        val fresh = episodeRowInfo(episode("e5", 5), upNextKey = "e4")
        assertEquals(EpisodeRowStatus.None, fresh.status)
    }

    @Test
    fun detailRowsSplitIntoTwoColumnsLeftTakesTheOddRow() {
        val movie = PlexMetadataDto(
            ratingKey = "m",
            type = "movie",
            originallyAvailableAt = "2026-03-20",
            duration = 157 * 60_000L,
            contentRating = "PG-13",
            genres = listOf(PlexGenreDto("Science fiction"), PlexGenreDto("Adventure")),
            directors = listOf(PlexCredit(tag = "Phil Lord"), PlexCredit(tag = "Christopher Miller")),
        )
        val rows = titleDetailRows(movie, where = TitleCopy.NOT_ON_SERVER_WHERE)
        assertEquals(
            listOf(TitleCopy.RELEASED, TitleCopy.RUNTIME, TitleCopy.RATING, TitleCopy.GENRES, TitleCopy.DIRECTORS, TitleCopy.WHERE),
            rows.map { it.label },
        )
        assertEquals("20 Mar 2026", rows.first().value)
        val (left, right) = splitDetailColumns(rows + DetailRow("x", "y"))
        assertEquals(4, left.size)
        assertEquals(3, right.size)
    }

    @Test
    fun showsHaveNoRuntimeRowAndCrewLineIsShort() {
        val show = PlexMetadataDto(
            ratingKey = "s",
            type = "show",
            duration = 40 * 60_000L,
            studio = "Bravo",
            writers = listOf(PlexCredit(tag = "A"), PlexCredit(tag = "B"), PlexCredit(tag = "C")),
        )
        assertTrue(titleDetailRows(show).none { it.label == TitleCopy.RUNTIME })
        assertEquals(listOf(DetailRow(TitleCopy.WRITERS, "A, B"), DetailRow(TitleCopy.STUDIO, "Bravo")), crewLine(show))
    }

    @Test
    fun castTabUsesPlainWords() {
        assertEquals("Cast and crew", TitleTab.CastAndCrew.label)
    }
}
