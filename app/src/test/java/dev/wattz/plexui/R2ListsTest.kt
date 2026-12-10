package dev.wattz.plexui

import dev.wattz.plexui.data.DownloadGroup
import dev.wattz.plexui.data.DownloadGroupItems
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadSection
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.ui.downloads.DownloadsEntry
import dev.wattz.plexui.ui.downloads.ListTone
import dev.wattz.plexui.ui.downloads.dayLabel
import dev.wattz.plexui.ui.downloads.downloadRowDetail
import dev.wattz.plexui.ui.downloads.downloadRowMeta
import dev.wattz.plexui.ui.downloads.downloadRows
import dev.wattz.plexui.ui.downloads.downloadStatus
import dev.wattz.plexui.ui.downloads.downloadsEntries
import dev.wattz.plexui.ui.downloads.downloadsRowOrder
import dev.wattz.plexui.ui.downloads.downloadsSummary
import dev.wattz.plexui.ui.downloads.episodeList
import dev.wattz.plexui.ui.downloads.focusAfterCollapse
import dev.wattz.plexui.ui.downloads.keepRowOrder
import dev.wattz.plexui.ui.watchlist.WatchlistGroups
import dev.wattz.plexui.ui.watchlist.arrivedFromWatchlist
import dev.wattz.plexui.ui.watchlist.downloadFor
import dev.wattz.plexui.ui.watchlist.watchlistShelves
import dev.wattz.plexui.ui.watchlist.watchlistStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Round 2 LISTS (W12): Watchlist shelves and live status, Downloads rows. */
class R2ListsTest {
    private val utc = ZoneOffset.UTC
    private val nowMs = 1_765_195_200_000L // Mon 8 Dec 2025 12:00 UTC
    private val nowSec = nowMs / 1_000L
    private val day = 86_400L
    private val dayMs = day * 1_000L

    private fun dl(
        id: String,
        title: String,
        state: DownloadState,
        kind: DownloadKind = DownloadKind.MOVIE,
        season: Int? = null,
        episode: Int? = null,
        progress: Int? = null,
        eta: Long? = null,
        message: String? = null,
        requestedAtMs: Long? = null,
        tmdb: Long? = null,
    ) = DownloadItem(
        id = id, kind = kind, title = title, state = state, season = season, episode = episode,
        progress = progress, etaSeconds = eta, message = message, requestedAtMs = requestedAtMs, tmdb = tmdb,
    )

    private fun media(
        title: String,
        availability: MediaAvailability,
        addedAt: Long? = null,
        savedAt: Long? = null,
        released: String? = null,
    ) = MediaItem(
        ratingKey = "k-$title", type = "movie", title = title, showTitle = null, summary = "", year = null,
        contentRating = null, seasonNumber = null, episodeNumber = null, durationMs = 0, viewOffsetMs = 0,
        artPath = null, landscapePath = null, posterPath = null, availability = availability,
        libraryAddedAt = addedAt, watchlistedAt = savedAt, originallyAvailableAt = released,
    )

    @Test
    fun readyShelfHoldsTitlesThatArrivedAfterSavingNewestFirst() {
        val lib = MediaAvailability.InLibrary("1")
        val arrivedOld = media("Severance", lib, addedAt = nowSec - 5 * day, savedAt = nowSec - 30 * day)
        val arrivedNew = media("Sinners", lib, addedAt = nowSec - day, savedAt = nowSec - 20 * day)
        val alreadyThere = media("Goodfellas", lib, addedAt = nowSec - 2 * day, savedAt = nowSec - day)
        val longAgo = media("Top Gun", lib, addedAt = nowSec - 40 * day, savedAt = nowSec - 60 * day)
        val waiting = media("Marty Supreme", MediaAvailability.NotInLibrary)
        val unknown = media("Weapons", MediaAvailability.Unknown)
        assertTrue(arrivedFromWatchlist(arrivedNew, nowSec))
        assertFalse(arrivedFromWatchlist(alreadyThere, nowSec))
        assertFalse(arrivedFromWatchlist(longAgo, nowSec))
        assertFalse(arrivedFromWatchlist(waiting, nowSec))

        val shelves = watchlistShelves(
            WatchlistGroups(
                ready = listOf(arrivedOld, alreadyThere, arrivedNew, longAgo),
                waiting = listOf(waiting),
                unknown = listOf(unknown),
            ),
            nowSec,
        )
        assertEquals(listOf("Sinners", "Severance"), shelves.ready.map { it.title })
        assertEquals(listOf("Marty Supreme", "Weapons"), shelves.onItsWay.map { it.title })
        assertEquals(listOf("Goodfellas", "Top Gun"), shelves.onServer.map { it.title })
        assertEquals(6, shelves.total)
    }

    @Test
    fun onItsWayStatusSpeaksInWords() {
        val missing = media("Marty Supreme", MediaAvailability.NotInLibrary)
        val downloads = listOf(
            dl("a", "Marty Supreme", DownloadState.SEARCHING),
            dl("b", "Marty Supreme", DownloadState.DOWNLOADING, progress = 42, eta = 750),
            dl("c", "Other", DownloadState.DOWNLOADING, progress = 10),
        )
        val best = downloadFor(missing, downloads)
        assertEquals("b", best?.id)
        val status = watchlistStatus(missing, best, nowMs, utc)
        assertEquals("42%", status.label)
        assertEquals("12 min left", status.detail)
        assertEquals(ListTone.Progress, status.tone)
        assertEquals(0.42f, status.progress!!, 0.001f)

        val asked = watchlistStatus(missing, dl("d", "Marty Supreme", DownloadState.REQUESTED, requestedAtMs = nowMs - dayMs), nowMs, utc)
        assertEquals("Approval", asked.label)
        assertEquals("asked yesterday", asked.detail)

        assertEquals("Waiting", watchlistStatus(missing, null, nowMs, utc).label)
        val notOut = watchlistStatus(media("Dune 3", MediaAvailability.NotInLibrary, released = "2025-12-18"), null, nowMs, utc)
        assertEquals("Not out yet", notOut.label)
        assertEquals("out 18 Dec", notOut.detail)
        assertEquals("Checking", watchlistStatus(media("X", MediaAvailability.Unknown), null, nowMs, utc).label)
        assertEquals(ListTone.Failed, watchlistStatus(missing, dl("e", "Marty Supreme", DownloadState.FAILED), nowMs, utc).tone)
    }

    @Test
    fun dayLabelsReadNaturally() {
        assertEquals("today", dayLabel(nowMs, nowMs, utc))
        assertEquals("yesterday", dayLabel(nowMs - dayMs, nowMs, utc))
        assertEquals("Saturday", dayLabel(nowMs - 2 * dayMs, nowMs, utc))
        assertEquals("1 Dec", dayLabel(nowMs - 7 * dayMs, nowMs, utc))
    }

    private fun episode(n: Int, season: Int = 1, state: DownloadState = DownloadState.READY) =
        dl("ep$season-$n", "Sakamoto Days", state, DownloadKind.EPISODE, season = season, episode = n, tmdb = 77)

    @Test
    fun showEpisodesInOneGroupBecomeOneRow() {
        val eps = listOf(3, 4, 9, 10, 11, 12).map { episode(it) }
        val movie = dl("m", "Marty Supreme", DownloadState.READY, tmdb = 5)
        val section = DownloadSection(false, listOf(DownloadGroupItems(DownloadGroup.READY, eps + movie)))
        val rows = downloadRows(section)
        assertEquals(2, rows.size)
        assertTrue(rows[0].grouped)
        assertEquals("6 episodes", downloadRowMeta(rows[0]))
        assertEquals("S1 E3, E4, E9, E10, E11, E12", downloadRowDetail(rows[0], nowMs, utc))
        assertFalse(rows[1].grouped)
        assertEquals("Movie", downloadRowMeta(rows[1]))

        val many = listOf(episode(1, 5), episode(8, 3), episode(10, 3)) + (1..6).map { episode(it, 2) }
        assertEquals("S5 E1, S3 E8, E10 and 6 more", episodeList(many))
    }

    @Test
    fun rowsKeepTheirPlaceWhileTheScreenIsOpen() {
        val a = dl("a", "Alpha", DownloadState.DOWNLOADING, tmdb = 1)
        val b = dl("b", "Bravo", DownloadState.DOWNLOADING, tmdb = 2)
        val c = dl("c", "Charlie", DownloadState.READY, tmdb = 3)
        fun section(vararg groups: Pair<DownloadGroup, List<DownloadItem>>) =
            DownloadSection(false, groups.map { DownloadGroupItems(it.first, it.second) })
        val first = downloadRows(section(DownloadGroup.ACTIVE to listOf(a, b), DownloadGroup.READY to listOf(c)))
        val order = first.map { it.key }
        // Alpha finishes: its row would sort after Bravo, but it stays first until the next visit.
        val later = downloadRows(
            section(DownloadGroup.ACTIVE to listOf(b), DownloadGroup.READY to listOf(a.copy(state = DownloadState.READY), c)),
        )
        assertEquals(listOf("Alpha", "Bravo", "Charlie"), keepRowOrder(order, later).map { it.lead.title })
        // First load keeps the given order.
        assertEquals(later.map { it.key }, keepRowOrder(emptyList(), later).map { it.key })
    }

    @Test
    fun entriesGroupFailuresAndCollapseStillLooking() {
        val failed = (1..3).map {
            dl("f$it", "Breaking Bad", DownloadState.FAILED, DownloadKind.EPISODE, 5, it, message = "Could not move to Plex", tmdb = 9)
        }
        val looking = dl("l", "Weapons", DownloadState.SEARCHING, tmdb = 4)
        val mine = dl("y", "Marty Supreme", DownloadState.REQUESTED, tmdb = 6)
        val sections = listOf(
            DownloadSection(true, listOf(DownloadGroupItems(DownloadGroup.LOOKING, listOf(mine)))),
            DownloadSection(
                false,
                listOf(DownloadGroupItems(DownloadGroup.FAILED, failed), DownloadGroupItems(DownloadGroup.LOOKING, listOf(looking))),
            ),
        )
        val closed = downloadsEntries(sections, emptyList(), emptySet(), lookingExpanded = false)
        assertEquals(
            listOf(
                "section:yours", "yours:movie:tmdb:6:looking", "section:others", "failed:others",
                "others:show:tmdb:9:failed", "others:looking",
            ),
            closed.map { it.key },
        )
        val header = closed.filterIsInstance<DownloadsEntry.FailedHeader>().single()
        assertEquals(3, header.count)
        assertEquals(1, header.titles)

        val groupKey = "others:show:tmdb:9:failed"
        val open = downloadsEntries(sections, downloadsRowOrder(closed), setOf(groupKey), lookingExpanded = true)
        val children = open.filterIsInstance<DownloadsEntry.Child>()
        assertEquals(3, children.size)
        assertTrue(open.any { it is DownloadsEntry.Row && it.row.lead.id == "l" })
        assertEquals(groupKey, focusAfterCollapse(children[1].key, open))
        assertEquals(groupKey, focusAfterCollapse(groupKey, open))

        val status = downloadStatus(failed.first())
        assertEquals("Could not move to Plex", status.label)
        assertEquals(ListTone.Failed, status.tone)
        assertNull(status.progress)
    }

    @Test
    fun summaryCountsDownloadsAndSkipsZeros() {
        val sections = listOf(
            DownloadSection(true, listOf(DownloadGroupItems(DownloadGroup.ACTIVE, listOf(dl("a", "A", DownloadState.DOWNLOADING))))),
            DownloadSection(
                false,
                listOf(
                    DownloadGroupItems(DownloadGroup.ACTIVE, listOf(dl("b", "B", DownloadState.PAUSED))),
                    DownloadGroupItems(DownloadGroup.FAILED, listOf(dl("c", "C", DownloadState.FAILED), dl("d", "D", DownloadState.FAILED))),
                ),
            ),
        )
        assertEquals(listOf(2 to "downloading", 2 to "failed"), downloadsSummary(sections).map { it.count to it.label })
        val downloading = downloadStatus(dl("x", "X", DownloadState.DOWNLOADING, progress = 42, eta = 750))
        assertEquals("Downloading 42%", downloading.label)
        assertEquals("about 12 min left", downloading.extra)
    }
}
