package dev.wattz.plexui

import dev.wattz.plexui.data.ConnectionKind
import dev.wattz.plexui.data.PlaybackQuality
import dev.wattz.plexui.data.PlexIdentity
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.data.ReduceMotion
import dev.wattz.plexui.ui.settings.ABOUT_LIBRARY_SCOPE
import dev.wattz.plexui.ui.settings.ABOUT_NON_AFFILIATION
import dev.wattz.plexui.ui.settings.accountInitial
import dev.wattz.plexui.ui.settings.formatAccountDisplayName
import dev.wattz.plexui.ui.settings.formatConnectionKindLabel
import dev.wattz.plexui.ui.settings.formatLibraryOwnerLine
import dev.wattz.plexui.ui.settings.playbackQualityFromId
import dev.wattz.plexui.ui.settings.qualityShortLabel
import dev.wattz.plexui.ui.settings.reduceMotionFromId
import dev.wattz.plexui.ui.settings.reduceMotionToId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class S5SettingsTest {

    @Test
    fun formatsIdentityAndFallbackSafely() {
        assertEquals("Alex", formatAccountDisplayName(PlexIdentity(username = "alex99", title = "Alex"), "Fallback"))
        assertEquals("alex99", formatAccountDisplayName(PlexIdentity(username = "alex99", title = " "), "Fallback"))
        assertEquals("Fallback", formatAccountDisplayName(null, "Fallback"))
        assertEquals("A", accountInitial("alex"))
        assertEquals("R", accountInitial("  "))
    }

    @Test
    fun formatsServerOwnershipAndConnectionKind() {
        val owned = PlexServer("1", "Home", "t", owned = true, connections = emptyList())
        val sharedWithOwner = PlexServer("2", "Friends", "t", owned = false, connections = emptyList(), sourceTitle = "Jordan")
        val sharedWithoutOwner = PlexServer("3", "SharedBox", "t", owned = false, connections = emptyList(), sourceTitle = " ")

        assertEquals("Your library", formatLibraryOwnerLine(owned))
        assertEquals("Library of Jordan", formatLibraryOwnerLine(sharedWithOwner))
        assertEquals("Shared library", formatLibraryOwnerLine(sharedWithoutOwner))
        assertNull(formatLibraryOwnerLine(null))

        assertEquals("Local", formatConnectionKindLabel(ConnectionKind.LOCAL))
        assertEquals("Remote", formatConnectionKindLabel(ConnectionKind.REMOTE))
        assertEquals("Relay", formatConnectionKindLabel(ConnectionKind.RELAY))
        assertNull(formatConnectionKindLabel(null))
    }

    @Test
    fun qualityAndReduceMotionFallBackToSafeDefaultsOnInvalidValues() {
        assertEquals(PlaybackQuality.ORIGINAL, playbackQualityFromId("invalid"))
        assertEquals(PlaybackQuality.ORIGINAL, playbackQualityFromId(null))
        assertEquals(PlaybackQuality.P1080, playbackQualityFromId("1080p"))
        assertEquals(PlaybackQuality.P720, playbackQualityFromId("720p"))
        assertEquals(PlaybackQuality.P480, playbackQualityFromId("480p"))
        assertEquals("Original", qualityShortLabel(PlaybackQuality.ORIGINAL))
        assertEquals("Limit to 720p · 4 Mbps", qualityShortLabel(PlaybackQuality.P720))

        assertEquals(ReduceMotion.System, reduceMotionFromId("unknown"))
        assertEquals(ReduceMotion.On, reduceMotionFromId("on"))
        assertEquals(ReduceMotion.Off, reduceMotionFromId("off"))
        assertEquals("system", reduceMotionToId(ReduceMotion.System))
        assertEquals("on", reduceMotionToId(ReduceMotion.On))
        assertEquals("off", reduceMotionToId(ReduceMotion.Off))
    }

    @Test
    fun aboutCopyContainsRequiredDisclosuresWithoutEmDashes() {
        assertTrue(ABOUT_NON_AFFILIATION.contains("not affiliated with Plex"))
        assertTrue(ABOUT_LIBRARY_SCOPE.contains("movie and TV libraries"))
        assertTrue(!ABOUT_NON_AFFILIATION.contains('—'))
        assertTrue(!ABOUT_LIBRARY_SCOPE.contains('—'))
    }
}
