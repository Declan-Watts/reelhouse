package dev.wattz.plexui.ui.kit

import dev.wattz.plexui.data.tmdb.TmdbRow
import dev.wattz.plexui.data.tmdb.TmdbSort
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure vocabulary module for labels and formats (CONCEPT section 2).
 * State truth is computed in the data layer; sentences combining multiple facts live in screens.
 * Kept at 100% parity with web/src/ui/kit/vocabulary.ts and verified by the shared case table.
 */
object Vocabulary {
    // 2.1 State labels
    const val WATCHED = "Watched"
    const val UNWATCHED = "Unwatched"
    const val NEW = "New"
    const val ON_YOUR_SERVER = "On your server"
    const val NOT_ON_YOUR_SERVER = "Not on your server"
    const val CHECKING_YOUR_SERVER = "Checking your server"
    const val COULDNT_CHECK_YOUR_SERVER = "Couldn't check your server"

    // 2.2 Primary actions
    const val PLAY = "Play"
    const val RESUME = "Resume"
    const val START_OVER = "Start over"

    // 2.4 Saving and availability
    const val WATCHLIST = "Watchlist"
    const val DOWNLOAD = "Download"
    const val SAVED = "Saved"
    const val TOAST_WATCHLIST_SAVED = "Saved to your watchlist"
    const val TOAST_DOWNLOAD_SAVED = "Added to your watchlist. It plays here once it's on your server."
    const val TOAST_WATCHLIST_REMOVED = "Removed from your watchlist"
    const val UNDO = "Undo"
    const val NOT_ON_SERVER_LINE = "Not on your server. Saved titles play here once they're on the server."
    const val GROUP_ON_YOUR_SERVER = "On your server"
    const val GROUP_NOT_ON_YOUR_SERVER = "Not on your server"
    const val GROUP_READY_TO_WATCH = "Ready to watch"
    const val GROUP_WAITING = "Waiting"
    const val GROUP_AVAILABILITY_UNKNOWN = "Availability unknown"
    const val HOME_READY_FROM_WATCHLIST = "Ready from your watchlist"
    const val HOME_YOUR_WATCHLIST = "Your watchlist"
    const val HOME_TOP_PICKS = "Top picks for you"
    const val HOME_TRENDING_NOW = "Trending now"
    fun homeGenreForYou(genre: String): String = "$genre for you"

    // Downloads (relay on the Plex box)
    const val DOWNLOADS = "Downloads"
    const val DOWNLOADS_ROW = "Downloading"
    const val DOWNLOADS_SEE_ALL = "See all"
    const val DOWNLOADS_YOURS = "Yours"
    const val DOWNLOADS_EVERYONE_ELSE = "Everyone else"
    const val DOWNLOADS_GROUP_ACTIVE = "Downloading"
    const val DOWNLOADS_GROUP_MOVING = "Moving to Plex"
    const val DOWNLOADS_GROUP_READY = "Ready to watch"
    const val DOWNLOADS_GROUP_FAILED = "Failed"
    const val DOWNLOADS_HOME_NETWORK = "Downloads cannot be reached right now. Try again in a moment."
    const val DOWNLOADS_NOT_ALLOWED = "Downloads aren't available for this account."
    const val DOWNLOADS_UNAVAILABLE = "Couldn't load downloads. Trying again shortly."
    const val DOWNLOADS_EMPTY = "Nothing is downloading right now."
    const val DOWNLOADS_NOT_FOUND = "Couldn't find this title on Plex yet."
    const val DOWNLOAD_QUEUED = "In the queue"
    const val DOWNLOAD_MOVING = "Moving to Plex"
    const val DOWNLOAD_WAITING_APPROVAL = "Waiting for approval"
    const val DOWNLOAD_SEARCHING = "Searching"
    const val DOWNLOAD_READY = "Ready to watch"
    const val DOWNLOAD_FAILED = "Failed"
    fun downloadsStillLooking(count: Int): String = "Still looking ($count)"

    // TMDB rows on genre pages
    const val SEE_ALL = "See all"
    const val TMDB_NOT_FOUND = "Couldn't find this title on Plex."
    const val TMDB_ATTRIBUTION = "This product uses the TMDB API but is not endorsed or certified by TMDB."
    fun tmdbRowTitle(row: TmdbRow, genre: String): String = when (row) {
        TmdbRow.Popular -> "Popular in $genre"
        TmdbRow.TopRated -> "Top rated $genre"
        TmdbRow.New -> "New $genre"
    }
    fun tmdbSortLabel(sort: TmdbSort): String = when (sort) {
        TmdbSort.Popular -> "Popular"
        TmdbSort.TopRated -> "Top rated"
        TmdbSort.Newest -> "Newest"
        TmdbSort.AToZ -> "A to Z"
    }

    // 2.5 Playback words
    const val QUALITY_ORIGINAL = "Original"
    const val QUALITY_ORIGINAL_DESC = "No limit. The server may still convert if this device can't play the file."
    const val QUALITY_1080P = "Limit to 1080p"
    const val QUALITY_1080P_BITRATE = "8 Mbps"
    const val QUALITY_720P = "Limit to 720p"
    const val QUALITY_720P_BITRATE = "4 Mbps"
    const val QUALITY_480P = "Limit to 480p"
    const val QUALITY_480P_BITRATE = "1.5 Mbps"

    const val MODE_DIRECT_PLAY = "Direct play"
    const val MODE_DIRECT_STREAM = "Direct stream"
    const val MODE_CONVERTING_AUDIO = "Converting audio"
    const val MODE_CONVERTING_VIDEO = "Converting video"
    const val MODE_UNKNOWN = "Unknown"

    const val ROW_PLAYING = "Playing"
    const val ROW_APPLYING = "Applying"
    const val RETRY = "Retry"

    const val TRACK_OFF = "Off"
    const val NO_SUBTITLES_AVAILABLE = "No subtitles available"
    const val TRACK_FLAG_FORCED = "Forced"
    const val TRACK_FLAG_SDH = "SDH"
    const val TRACK_FLAG_COMMENTARY = "Commentary"
    const val TRACK_FLAG_DESCRIPTIVE = "Descriptive"

    const val HUD_CHAPTERS = "Chapters"
    const val HUD_EPISODES = "Episodes"
    const val HUD_AUDIO_SUBTITLES = "Audio & Subtitles"
    const val HUD_QUALITY = "Quality"
    const val HUD_INFO = "Info"
    const val HUD_NEXT_EPISODE = "Next episode"
    const val HUD_VOLUME = "Volume"
    const val HUD_FULL_SCREEN = "Full screen"

    const val UP_NEXT = "Up next"
    const val PLAY_NEXT = "Play next"
    const val WATCH_CREDITS = "Watch credits"
    const val BACK_TO_SHOW = "Back to show"
    const val AUTOPLAY_OFF_MESSAGE = "Autoplay is off. Choose what happens next."
    const val STILL_WATCHING = "Still watching?"
    const val CONTINUE = "Continue"

    const val SKIP_INTRO = "Skip intro"
    const val SKIP_CREDITS = "Skip credits"

    const val STARTING = "Starting…"
    const val STILL_GETTING_READY = "Still getting this ready…"
    const val RECONNECTING = "Reconnecting"
    const val PLAYBACK_STOPPED = "Playback stopped"
    const val BACK_TO_TITLE = "Back to title"
}

enum class AvailabilityDisplayState {
    Available,
    Missing,
    UnknownPending,
    UnknownFailed,
}

enum class MembershipDisplayState {
    Member,
    NotMember,
    Unknown,
}

enum class ShowActionState {
    InProgress,
    NextUnwatched,
    NeverStarted,
    AllWatched,
}

enum class PlaybackModeKind {
    DirectPlay,
    DirectStream,
    ConvertingAudio,
    ConvertingVideo,
    Unknown,
}

enum class RatingBadgeKind {
    CriticRipe,
    CriticRotten,
    AudienceUpright,
    AudienceSpilled,
    Imdb,
    Tmdb,
}

data class RatingDisplay(
    val kind: RatingBadgeKind,
    val valueText: String,
    val sourceLabel: String?,
)

data class MediaBadgeInput(
    val videoResolution: String? = null,
    val doviPresent: Boolean = false,
    val colorTrc: String? = null,
    val audioProfile: String? = null,
    val audioTitle: String? = null,
    val audioChannels: Int? = null,
    val hasSdhSubtitle: Boolean = false,
)

data class TrackLabelInput(
    val language: String?,
    val region: String? = null,
    val forced: Boolean = false,
    val sdh: Boolean = false,
    val commentary: Boolean = false,
    val descriptive: Boolean = false,
)

data class TrackLabelDisplay(
    val label: String,
    val chips: List<String>,
)

data class QualityOptionDisplay(
    val id: String,
    val label: String,
    val detail: String,
)

val QualityOptions: List<QualityOptionDisplay> = listOf(
    QualityOptionDisplay("original", Vocabulary.QUALITY_ORIGINAL, Vocabulary.QUALITY_ORIGINAL_DESC),
    QualityOptionDisplay("1080p", Vocabulary.QUALITY_1080P, Vocabulary.QUALITY_1080P_BITRATE),
    QualityOptionDisplay("720p", Vocabulary.QUALITY_720P, Vocabulary.QUALITY_720P_BITRATE),
    QualityOptionDisplay("480p", Vocabulary.QUALITY_480P, Vocabulary.QUALITY_480P_BITRATE),
)

private val ShortMonths = arrayOf(
    "Jan", "Feb", "Mar", "Apr", "May", "Jun",
    "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
)

private val SdhPattern = Regex("""(?i)\b(sdh|cc)\b""")

fun availabilityLabel(state: AvailabilityDisplayState): String = when (state) {
    AvailabilityDisplayState.Available -> Vocabulary.ON_YOUR_SERVER
    AvailabilityDisplayState.Missing -> Vocabulary.NOT_ON_YOUR_SERVER
    AvailabilityDisplayState.UnknownPending -> Vocabulary.CHECKING_YOUR_SERVER
    AvailabilityDisplayState.UnknownFailed -> Vocabulary.COULDNT_CHECK_YOUR_SERVER
}

fun membershipLabel(state: MembershipDisplayState): String? = when (state) {
    MembershipDisplayState.Member -> Vocabulary.SAVED
    MembershipDisplayState.NotMember -> Vocabulary.WATCHLIST
    MembershipDisplayState.Unknown -> null
}

/** Save button label: titles missing from the server offer Download (saving to the watchlist requests them). */
fun saveActionLabel(saved: Boolean, onServer: Boolean): String = when {
    saved -> Vocabulary.SAVED
    onServer -> Vocabulary.WATCHLIST
    else -> Vocabulary.DOWNLOAD
}

fun showProgressLabel(viewed: Int, total: Int, seasonCount: Int? = null): String? = when {
    total > 0 && viewed >= total -> Vocabulary.WATCHED
    total > 0 && viewed > 0 -> "$viewed of $total watched"
    seasonCount != null && seasonCount > 0 -> formatCount(seasonCount, "season", "seasons")
    else -> null
}

fun moviePrimaryAction(inProgress: Boolean): String =
    if (inProgress) Vocabulary.RESUME else Vocabulary.PLAY

fun showPrimaryAction(state: ShowActionState, episodeCode: String?): String {
    val code = episodeCode?.takeIf { it.isNotBlank() } ?: "S1 E1"
    return when (state) {
        ShowActionState.InProgress -> "${Vocabulary.RESUME} $code"
        ShowActionState.NextUnwatched,
        ShowActionState.NeverStarted,
        ShowActionState.AllWatched,
        -> "${Vocabulary.PLAY} $code"
    }
}

fun showHeadingLine(state: ShowActionState, episodeCode: String?, episodeTitle: String?): String {
    val code = episodeCode?.takeIf { it.isNotBlank() } ?: "S1 E1"
    val joined = formatEpisodeJoined(code, episodeTitle)
    return when (state) {
        ShowActionState.InProgress -> "Continue $joined"
        ShowActionState.NextUnwatched -> "Next up $joined"
        ShowActionState.NeverStarted -> "Start watching $joined"
        ShowActionState.AllWatched -> "Watched · Play from $code"
    }
}

fun formatRuntime(durationMs: Long): String? {
    if (durationMs <= 0L) return null
    val minutes = (durationMs / 60_000L).toInt()
    if (minutes <= 0) return null
    val hours = minutes / 60
    val rem = minutes % 60
    return when {
        hours > 0 && rem > 0 -> "${hours}h ${rem}m"
        hours > 0 -> "${hours}h"
        else -> "$minutes min"
    }
}

fun formatTimeLeft(remainingMs: Long): String? {
    if (remainingMs <= 0L) return null
    val minutes = (remainingMs / 60_000L).toInt()
    if (minutes < 1) return "Less than 1 min left"
    val hours = minutes / 60
    val rem = minutes % 60
    return when {
        hours > 0 && rem > 0 -> "${hours}h ${rem}m left"
        hours > 0 -> "${hours}h left"
        else -> "$minutes min left"
    }
}

fun formatTimeLeftMinutes(minutesLeft: Int): String = when {
    minutesLeft < 1 -> "Less than 1 min left"
    minutesLeft >= 60 && minutesLeft % 60 == 0 -> "${minutesLeft / 60}h left"
    minutesLeft >= 60 -> "${minutesLeft / 60}h ${minutesLeft % 60}m left"
    else -> "$minutesLeft min left"
}

/** "Downloading 42%, about 12 min left". The time is left out when the relay has no estimate. */
fun formatDownloadingLine(progress: Int?, etaSeconds: Long?): String {
    val line = "Downloading ${(progress ?: 0).coerceIn(0, 100)}%"
    return when {
        etaSeconds == null || etaSeconds <= 0L -> line
        etaSeconds < 60L -> "$line, less than 1 min left"
        else -> "$line, about ${formatTimeLeft(etaSeconds * 1_000L)}"
    }
}

fun formatPausedLine(progress: Int?): String = "Paused at ${(progress ?: 0).coerceIn(0, 100)}%"

fun formatStalledLine(progress: Int?): String = "Stalled at ${(progress ?: 0).coerceIn(0, 100)}%"

fun formatFailedLine(message: String?): String =
    message?.trim()?.takeIf { it.isNotEmpty() }?.let { "${Vocabulary.DOWNLOAD_FAILED}: $it" } ?: Vocabulary.DOWNLOAD_FAILED

fun formatPosition(positionMs: Long): String {
    val totalSeconds = (positionMs.coerceAtLeast(0L) / 1000L).toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

fun formatRemainingPosition(remainingMs: Long): String = "-${formatPosition(remainingMs)}"

fun formatEndsAt(hour24: Int, minute: Int, is24Hour: Boolean): String {
    val h = ((hour24 % 24) + 24) % 24
    val m = minute.coerceIn(0, 59)
    return if (is24Hour) {
        String.format(Locale.US, "Ends at %02d:%02d", h, m)
    } else {
        val period = if (h >= 12) "pm" else "am"
        val h12 = when {
            h == 0 -> 12
            h > 12 -> h - 12
            else -> h
        }
        String.format(Locale.US, "Ends at %d:%02d %s", h12, m, period)
    }
}

fun formatEpisodeCode(seasonNumber: Int?, episodeNumber: Int?): String? = when {
    seasonNumber == 0 && episodeNumber != null && episodeNumber > 0 -> "Special $episodeNumber"
    seasonNumber != null && seasonNumber > 0 && episodeNumber != null && episodeNumber > 0 ->
        "S$seasonNumber E$episodeNumber"
    episodeNumber != null && episodeNumber > 0 -> "E$episodeNumber"
    else -> null
}

fun formatEpisodeJoined(episodeCode: String?, title: String?): String {
    val code = episodeCode?.trim()?.takeIf { it.isNotEmpty() }
    val cleanTitle = title?.trim()?.takeIf { it.isNotEmpty() }
    return when {
        code != null && cleanTitle != null -> "$code · $cleanTitle"
        code != null -> code
        cleanTitle != null -> cleanTitle
        else -> ""
    }
}

fun formatSeasonName(seasonNumber: Int): String =
    if (seasonNumber == 0) "Specials" else "Season $seasonNumber"

fun formatSeasonWatched(viewed: Int, total: Int): String? =
    if (total <= 0) null else "$viewed of $total watched"

fun formatDate(isoDate: String?): String? {
    val raw = isoDate?.trim()?.take(10) ?: return null
    val parts = raw.split('-')
    if (parts.size != 3) return null
    val year = parts[0].toIntOrNull() ?: return null
    val month = parts[1].toIntOrNull() ?: return null
    val day = parts[2].toIntOrNull() ?: return null
    if (month !in 1..12 || day !in 1..31) return null
    return "$day ${ShortMonths[month - 1]} $year"
}

fun formatCount(count: Int, singular: String, plural: String): String =
    if (count == 1) "1 $singular" else "$count $plural"

fun playbackModeLabel(mode: PlaybackModeKind): String = when (mode) {
    PlaybackModeKind.DirectPlay -> Vocabulary.MODE_DIRECT_PLAY
    PlaybackModeKind.DirectStream -> Vocabulary.MODE_DIRECT_STREAM
    PlaybackModeKind.ConvertingAudio -> Vocabulary.MODE_CONVERTING_AUDIO
    PlaybackModeKind.ConvertingVideo -> Vocabulary.MODE_CONVERTING_VIDEO
    PlaybackModeKind.Unknown -> Vocabulary.MODE_UNKNOWN
}

fun switchFailedMessage(previousLabel: String): String =
    "Couldn't switch. Back on $previousLabel."

fun formatTrackLabel(input: TrackLabelInput): TrackLabelDisplay {
    val lang = input.language?.trim()?.takeIf { it.isNotEmpty() } ?: Vocabulary.MODE_UNKNOWN
    val reg = input.region?.trim()?.takeIf { it.isNotEmpty() }
    val label = if (reg != null) "$lang ($reg)" else lang
    val chips = buildList {
        if (input.forced) add(Vocabulary.TRACK_FLAG_FORCED)
        if (input.sdh) add(Vocabulary.TRACK_FLAG_SDH)
        if (input.commentary) add(Vocabulary.TRACK_FLAG_COMMENTARY)
        if (input.descriptive) add(Vocabulary.TRACK_FLAG_DESCRIPTIVE)
    }
    return TrackLabelDisplay(label, chips)
}

fun isSdhSubtitleStream(hearingImpaired: Boolean, title: String?, displayTitle: String?): Boolean {
    if (hearingImpaired) return true
    if (title != null && SdhPattern.containsMatchIn(title)) return true
    if (displayTitle != null && SdhPattern.containsMatchIn(displayTitle)) return true
    return false
}

fun formatMediaBadges(input: MediaBadgeInput): List<String> = buildList {
    when (input.videoResolution?.trim()?.lowercase(Locale.US)) {
        "4k", "2160", "2160p" -> add("4K")
        "1080", "1080p" -> add("1080p")
        "720", "720p" -> add("720p")
        "sd", "480", "480p", "576", "576p" -> add("SD")
    }
    val trc = input.colorTrc?.trim()?.lowercase(Locale.US)
    when {
        input.doviPresent -> add("Dolby Vision")
        trc == "smpte2084" -> add("HDR10")
        trc == "arib-std-b67" -> add("HDR")
    }
    val hasAtmos = input.audioProfile?.contains("atmos", ignoreCase = true) == true ||
        input.audioTitle?.contains("atmos", ignoreCase = true) == true
    if (hasAtmos) add("Dolby Atmos")
    val channels = input.audioChannels ?: 0
    when {
        channels >= 8 -> add("7.1")
        channels >= 6 -> add("5.1")
    }
    if (input.hasSdhSubtitle) add("CC")
}

fun playingInSeconds(seconds: Int): String = "Playing in ${seconds.coerceAtLeast(0)} s"

fun reconnectingAt(positionMs: Long): String = "At ${formatPosition(positionMs)}."

fun lastPositionLine(positionMs: Long): String = "Last position ${formatPosition(positionMs)}."

fun subtitlesToast(trackLabel: String): String = "Subtitles: $trackLabel"

fun audioToast(trackLabel: String): String = "Audio: $trackLabel"

fun resumedAtToast(positionMs: Long): String = "Resumed at ${formatPosition(positionMs)}"

fun formatRating(imageUri: String?, value: Double?): RatingDisplay? {
    if (imageUri.isNullOrBlank() || value == null || value.isNaN() || value.isInfinite()) return null
    val uri = imageUri.trim().lowercase(Locale.US)
    return when (uri) {
        "rottentomatoes://image.rating.ripe" -> RatingDisplay(
            kind = RatingBadgeKind.CriticRipe,
            valueText = "${(value * 10.0).roundToInt()}%",
            sourceLabel = "Critics",
        )
        "rottentomatoes://image.rating.rotten" -> RatingDisplay(
            kind = RatingBadgeKind.CriticRotten,
            valueText = "${(value * 10.0).roundToInt()}%",
            sourceLabel = "Critics",
        )
        "rottentomatoes://image.rating.upright" -> RatingDisplay(
            kind = RatingBadgeKind.AudienceUpright,
            valueText = "${(value * 10.0).roundToInt()}%",
            sourceLabel = "Audience",
        )
        "rottentomatoes://image.rating.spilled" -> RatingDisplay(
            kind = RatingBadgeKind.AudienceSpilled,
            valueText = "${(value * 10.0).roundToInt()}%",
            sourceLabel = "Audience",
        )
        "imdb://image.rating" -> RatingDisplay(
            kind = RatingBadgeKind.Imdb,
            valueText = "IMDb ${String.format(Locale.US, "%.1f", value)}",
            sourceLabel = null,
        )
        "themoviedb://image.rating" -> RatingDisplay(
            kind = RatingBadgeKind.Tmdb,
            valueText = "TMDB ${String.format(Locale.US, "%.1f", value)}",
            sourceLabel = "Audience",
        )
        else -> null
    }
}
