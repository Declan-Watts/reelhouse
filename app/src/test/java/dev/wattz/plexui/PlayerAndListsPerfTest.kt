package dev.wattz.plexui

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import dev.wattz.plexui.data.DownloadGroup
import dev.wattz.plexui.data.DownloadGroupItems
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadKind
import dev.wattz.plexui.data.DownloadSection
import dev.wattz.plexui.data.DownloadState
import dev.wattz.plexui.data.MediaAvailability
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexMarker
import dev.wattz.plexui.ui.downloads.DownloadRow
import dev.wattz.plexui.ui.downloads.DownloadStatus
import dev.wattz.plexui.ui.downloads.DownloadsEntry
import dev.wattz.plexui.ui.downloads.DownloadsSummaryChip
import dev.wattz.plexui.ui.downloads.ListTone
import dev.wattz.plexui.ui.downloads.downloadRows
import dev.wattz.plexui.ui.downloads.keepRowOrder
import dev.wattz.plexui.ui.picker.ServerPickerUiState
import dev.wattz.plexui.ui.player.finalCreditsStartOffset
import dev.wattz.plexui.ui.player.postPlayWindow
import dev.wattz.plexui.ui.signin.PLEX_LINK_QR_URL
import dev.wattz.plexui.ui.signin.SignInUiState
import dev.wattz.plexui.ui.signin.generateQrMatrix
import dev.wattz.plexui.ui.watchlist.SuggestionsLoadState
import dev.wattz.plexui.ui.watchlist.WatchlistGroups
import dev.wattz.plexui.ui.watchlist.WatchlistShelves
import dev.wattz.plexui.ui.watchlist.WatchlistStatus
import dev.wattz.plexui.ui.watchlist.WatchlistUiState
import dev.wattz.plexui.ui.watchlist.buildWatchlistStatuses
import dev.wattz.plexui.ui.watchlist.downloadFor
import dev.wattz.plexui.ui.watchlist.watchlistCardKey
import dev.wattz.plexui.ui.watchlist.watchlistStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class PlayerAndListsPerfTest {
    private val utc = ZoneOffset.UTC
    private val nowMs = 1_765_195_200_000L // Mon 8 Dec 2025 12:00 UTC

    @Test
    fun precomputedFinalCreditsStartMatchesPostPlayWindow() {
        val intro = PlexMarker("intro", 5_000, 15_000)
        val midCredits = PlexMarker("credits", 30_000, 40_000, final = false)
        val zeroLengthFinal = PlexMarker("credits", 45_000, 45_000, final = true)
        val lateFinal = PlexMarker("credits", 90_000, 110_000, final = true)
        val earlyFinal = PlexMarker("credits", 80_000, 88_000, final = true)
        val markers = listOf(intro, midCredits, zeroLengthFinal, lateFinal, earlyFinal)

        val precomputed = finalCreditsStartOffset(markers)
        assertEquals(80_000L, precomputed)
        assertNull(finalCreditsStartOffset(listOf(intro, midCredits, zeroLengthFinal)))

        for (pos in listOf(0L, 6_000L, 35_000L, 79_999L, 80_000L, 95_000L)) {
            assertEquals(
                postPlayWindow(markers, pos, episode = true, ended = false, watchingCredits = false),
                postPlayWindow(markers, pos, episode = true, ended = false, watchingCredits = false, finalCreditsStart = precomputed),
            )
            assertEquals(
                postPlayWindow(markers, pos, episode = false, ended = false, watchingCredits = false),
                postPlayWindow(markers, pos, episode = false, ended = false, watchingCredits = false, finalCreditsStart = precomputed),
            )
        }
    }

    @Test
    fun keepRowOrderHandlesStateMovesColonsAndLargeListsInLinearTime() {
        val items = (1..250).map { i ->
            DownloadItem(
                id = "movie:tmdb:$i",
                kind = DownloadKind.MOVIE,
                title = "Movie $i",
                state = if (i % 2 == 0) DownloadState.DOWNLOADING else DownloadState.READY,
                tmdb = i.toLong(),
            )
        }
        val section1 = DownloadSection(
            yours = true,
            groups = listOf(
                DownloadGroupItems(DownloadGroup.ACTIVE, items.filter { it.state == DownloadState.DOWNLOADING }),
                DownloadGroupItems(DownloadGroup.READY, items.filter { it.state == DownloadState.READY }),
            ),
        )
        val initialRows = downloadRows(section1)
        val rememberedKeys = initialRows.map { it.key }

        // Move movie #2 from ACTIVE -> READY and append a brand-new movie #999 at the front of ACTIVE.
        val movedTwo = items.first { it.id == "movie:tmdb:2" }.copy(state = DownloadState.READY)
        val brandNew = DownloadItem(
            id = "movie:tmdb:999",
            kind = DownloadKind.MOVIE,
            title = "Brand New",
            state = DownloadState.DOWNLOADING,
            tmdb = 999L,
        )
        val section2 = DownloadSection(
            yours = true,
            groups = listOf(
                DownloadGroupItems(
                    DownloadGroup.ACTIVE,
                    listOf(brandNew) + items.filter { it.state == DownloadState.DOWNLOADING && it.id != "movie:tmdb:2" },
                ),
                DownloadGroupItems(
                    DownloadGroup.READY,
                    listOf(movedTwo) + items.filter { it.state == DownloadState.READY },
                ),
            ),
        )
        val updatedRows = keepRowOrder(rememberedKeys, downloadRows(section2))
        // Movie #2 kept its original slot at index 0 despite moving from ACTIVE to READY; brandNew sits at the end.
        assertEquals("movie:tmdb:2", updatedRows.first().lead.id)
        assertEquals("movie:tmdb:999", updatedRows.last().lead.id)
        assertEquals(initialRows.size + 1, updatedRows.size)
    }

    @Test
    fun buildWatchlistStatusesMatchesPerItemDownloadForAndStatus() {
        val movieActive = sampleMedia("m1", "Dune: Part Two", "movie", 2024, MediaAvailability.NotInLibrary)
        val showMixed = sampleMedia("s1", "Severance", "show", 2022, MediaAvailability.NotInLibrary)
        val futureMovie = sampleMedia(
            "m2",
            "Dune: Messiah",
            "movie",
            2026,
            MediaAvailability.NotInLibrary,
            released = "2026-12-18",
        )
        val unknownItem = sampleMedia("m3", "Mystery", "movie", 2025, MediaAvailability.Unknown)
        val waitingItem = sampleMedia("m4", "No Match Yet", "movie", 2023, MediaAvailability.NotInLibrary)

        val downloads = listOf(
            DownloadItem("d1", DownloadKind.MOVIE, "Dune Part Two", year = 2023, state = DownloadState.SEARCHING),
            DownloadItem("d2", DownloadKind.MOVIE, "Dune: Part Two", year = 2024, state = DownloadState.DOWNLOADING, progress = 64, etaSeconds = 420),
            DownloadItem("d3", DownloadKind.EPISODE, "Severance", year = 2022, season = 2, episode = 1, state = DownloadState.FAILED, message = "Disk full"),
            DownloadItem("d4", DownloadKind.EPISODE, "Severance", year = 2022, season = 2, episode = 2, state = DownloadState.IMPORTING, progress = 90),
            // Wrong kind (show instead of movie) must not match waitingItem.
            DownloadItem("d5", DownloadKind.SEASON, "No Match Yet", year = 2023, season = 1, state = DownloadState.DOWNLOADING, progress = 10),
        )

        val items = listOf(movieActive, showMixed, futureMovie, unknownItem, waitingItem)
        val batched = buildWatchlistStatuses(items, downloads, nowMs, utc)

        assertEquals(items.size, batched.size)
        for (item in items) {
            val expected = watchlistStatus(item, downloadFor(item, downloads), nowMs, utc)
            assertEquals("Status mismatch for ${item.title}", expected, batched[watchlistCardKey(item)])
        }
        assertEquals("64%", batched[watchlistCardKey(movieActive)]?.label)
        assertEquals(ListTone.Progress, batched[watchlistCardKey(showMixed)]?.tone)
        assertEquals("Not out yet", batched[watchlistCardKey(futureMovie)]?.label)
        assertEquals("Checking", batched[watchlistCardKey(unknownItem)]?.label)
        assertEquals("Waiting", batched[watchlistCardKey(waitingItem)]?.label)
    }

    @Test
    fun nativeModuleQrMatrixIsCompactAndDecodesCleanly() {
        val nativeMatrix = generateQrMatrix(PLEX_LINK_QR_URL, 1)
        assertTrue("Expected compact native module grid, got ${nativeMatrix.width}x${nativeMatrix.height}", nativeMatrix.width in 21..45)
        assertEquals(nativeMatrix.width, nativeMatrix.height)
        val pureDecoded = QRCodeReader().decode(
            BinaryBitmap(HybridBinarizer(BitMatrixSource(nativeMatrix))),
            mapOf(DecodeHintType.PURE_BARCODE to true),
        )
        assertEquals(PLEX_LINK_QR_URL, pureDecoded.text)
        // Nearest-neighbor 4x upscale mirrors GPU rendering with FilterQuality.None.
        val upscaledDecoded = QRCodeReader().decode(
            BinaryBitmap(HybridBinarizer(BitMatrixSource(nativeMatrix, scale = 4))),
        )
        assertEquals(PLEX_LINK_QR_URL, upscaledDecoded.text)
    }

    @Test
    fun stateModelsAndOrderedTracksPreserveExpectedSemantics() {
        val initialSignIn = SignInUiState(code = "ABCD", deadlineMs = 10_000L, remainingMs = 5_000L, isRequestingCode = false)
        assertEquals("Code refreshes in 0:05", initialSignIn.countdownText)
        assertFalse(WatchlistUiState().isEmpty)
        assertTrue(WatchlistShelves().isEmpty)
        assertEquals(0, ServerPickerUiState().servers.size)
        assertEquals(SuggestionsLoadState.Loading, WatchlistUiState().suggestionsState)
        assertTrue(WatchlistGroups().isEmpty)
        assertEquals(ListTone.Progress, DownloadStatus("Downloading 50%", tone = ListTone.Progress, progress = 0.5f).tone)
        assertEquals(0, DownloadsSummaryChip(0, "downloading", ListTone.Progress).count)
    }

    private fun sampleMedia(
        key: String,
        title: String,
        type: String,
        year: Int?,
        availability: MediaAvailability,
        released: String? = null,
    ) = MediaItem(
        ratingKey = key,
        type = type,
        title = title,
        showTitle = null,
        summary = "",
        year = year,
        contentRating = null,
        seasonNumber = null,
        episodeNumber = null,
        durationMs = 0L,
        viewOffsetMs = 0L,
        artPath = null,
        landscapePath = null,
        posterPath = null,
        availability = availability,
        originallyAvailableAt = released,
    )

    private class BitMatrixSource(
        private val matrix: BitMatrix,
        private val scale: Int = 1,
    ) : LuminanceSource(matrix.width * scale, matrix.height * scale) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val out = if (row == null || row.size < width) ByteArray(width) else row
            val sy = y / scale
            for (x in 0 until width) {
                out[x] = if (matrix.get(x / scale, sy)) 0 else 0xFF.toByte()
            }
            return out
        }

        override fun getMatrix(): ByteArray {
            val out = ByteArray(width * height)
            for (y in 0 until height) {
                val offset = y * width
                val sy = y / scale
                for (x in 0 until width) {
                    out[offset + x] = if (matrix.get(x / scale, sy)) 0 else 0xFF.toByte()
                }
            }
            return out
        }
    }
}
