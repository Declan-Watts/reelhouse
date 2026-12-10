package dev.wattz.plexui

import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.toMediaItem
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.titleEntry
import dev.wattz.plexui.ui.toSeed
import org.junit.Assert.assertEquals
import org.junit.Test

class Round1TitleEntryTest {
    @Test
    fun seasonUsesItsParentAsTheEntryAndSeedKey() {
        val season = seasonItem().copy(parentRatingKey = "show")

        assertEquals(TitleEntry("show", seasonKey = "season"), season.titleEntry())
        assertEquals("show", season.toSeed().key)
    }

    @Test
    fun seasonWithoutAParentFallsBackToItsOwnKey() {
        assertEquals(TitleEntry("season"), seasonItem().titleEntry())
    }

    private fun seasonItem() = PlexMetadataDto(
        ratingKey = "season",
        type = "season",
        title = "Season 1",
    ).toMediaItem()
}
