package dev.wattz.plexui.ui.detail

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MutationState
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.PlexStreamDto
import dev.wattz.plexui.data.selectContinueEpisode
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.kit.MediaBadgeInput
import dev.wattz.plexui.ui.kit.RatingDisplay
import dev.wattz.plexui.ui.kit.ShowActionState
import dev.wattz.plexui.ui.kit.TrackLabelInput
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatCount
import dev.wattz.plexui.ui.kit.formatDate
import dev.wattz.plexui.ui.kit.formatEpisodeCode
import dev.wattz.plexui.ui.kit.formatEpisodeJoined
import dev.wattz.plexui.ui.kit.formatMediaBadges
import dev.wattz.plexui.ui.kit.formatRating
import dev.wattz.plexui.ui.kit.formatRuntime
import dev.wattz.plexui.ui.kit.formatSeasonName
import dev.wattz.plexui.ui.kit.formatTimeLeft
import dev.wattz.plexui.ui.kit.formatTrackLabel
import dev.wattz.plexui.ui.kit.isSdhSubtitleStream
import dev.wattz.plexui.ui.kit.showHeadingLine
import dev.wattz.plexui.ui.kit.showPrimaryAction
import java.util.Locale

internal const val SEASON_CHIP_MAX = 6
internal const val MAX_CAST_DISPLAY = 20
private val WhitespaceRegex = Regex("\\s+")

internal enum class TitleTab(val label: String) {
    Episodes("Episodes"),
    MoreLikeThis("More like this"),
    CastAndCrew("Cast and crew"),
    Details("Details"),
}

internal enum class TitleFocusZone {
    Actions,
    Tabs,
    ContentRow0,
    ContentRow1,
}

internal enum class TitleNavKey {
    Up,
    Down,
    Left,
    Right,
    Back,
}

internal data class TitleFocusState(
    val zone: TitleFocusZone = TitleFocusZone.Actions,
    val activeTab: TitleTab = TitleTab.MoreLikeThis,
    val availableTabs: List<TitleTab> = listOf(TitleTab.Details),
    val hasSecondContentRow: Boolean = false,
)

internal sealed interface TitleFocusEffect {
    data object Stay : TitleFocusEffect
    data object FocusPrimaryAction : TitleFocusEffect
    data object ScrollTopAndFocusPrimary : TitleFocusEffect
    data object PopScreen : TitleFocusEffect
    data class FocusTab(val tab: TitleTab) : TitleFocusEffect
    data class FocusTabAnchor(val tab: TitleTab) : TitleFocusEffect
    data object FocusSecondContentRow : TitleFocusEffect
    data object MoveWithinRow : TitleFocusEffect
}

internal data class TitleFocusTransition(
    val state: TitleFocusState,
    val effect: TitleFocusEffect,
)

/**
 * Pure focus map reducer implementing CONCEPT 4.8 Title focus map (movie and show).
 */
internal fun reduceTitleFocus(
    current: TitleFocusState,
    key: TitleNavKey,
): TitleFocusTransition {
    val tabs = current.availableTabs
    val activeTab = if (current.activeTab in tabs) current.activeTab else tabs.firstOrNull() ?: TitleTab.Details
    val normalized = current.copy(activeTab = activeTab)

    return when (key) {
        TitleNavKey.Back -> when (normalized.zone) {
            TitleFocusZone.Actions -> TitleFocusTransition(normalized, TitleFocusEffect.PopScreen)
            TitleFocusZone.Tabs,
            TitleFocusZone.ContentRow0,
            TitleFocusZone.ContentRow1,
            -> TitleFocusTransition(
                normalized.copy(zone = TitleFocusZone.Actions),
                TitleFocusEffect.ScrollTopAndFocusPrimary,
            )
        }

        TitleNavKey.Down -> when (normalized.zone) {
            TitleFocusZone.Actions -> {
                if (tabs.isEmpty()) {
                    TitleFocusTransition(normalized, TitleFocusEffect.Stay)
                } else if (activeTab == TitleTab.Details) {
                    TitleFocusTransition(
                        normalized.copy(zone = TitleFocusZone.Tabs),
                        TitleFocusEffect.FocusTab(activeTab),
                    )
                } else {
                    TitleFocusTransition(
                        normalized.copy(zone = TitleFocusZone.ContentRow0),
                        TitleFocusEffect.FocusTabAnchor(activeTab),
                    )
                }
            }
            TitleFocusZone.Tabs -> {
                if (activeTab == TitleTab.Details) {
                    // Details tab: Down from tab row has nothing focusable; content is shown.
                    TitleFocusTransition(normalized, TitleFocusEffect.Stay)
                } else {
                    TitleFocusTransition(
                        normalized.copy(zone = TitleFocusZone.ContentRow0),
                        TitleFocusEffect.FocusTabAnchor(activeTab),
                    )
                }
            }
            TitleFocusZone.ContentRow0 -> {
                if (normalized.hasSecondContentRow) {
                    TitleFocusTransition(
                        normalized.copy(zone = TitleFocusZone.ContentRow1),
                        TitleFocusEffect.FocusSecondContentRow,
                    )
                } else {
                    TitleFocusTransition(normalized, TitleFocusEffect.Stay)
                }
            }
            TitleFocusZone.ContentRow1 -> TitleFocusTransition(normalized, TitleFocusEffect.Stay)
        }

        TitleNavKey.Up -> when (normalized.zone) {
            TitleFocusZone.Actions -> TitleFocusTransition(normalized, TitleFocusEffect.Stay)
            TitleFocusZone.Tabs -> TitleFocusTransition(
                normalized.copy(zone = TitleFocusZone.Actions),
                TitleFocusEffect.FocusPrimaryAction,
            )
            TitleFocusZone.ContentRow0 -> TitleFocusTransition(
                normalized.copy(zone = TitleFocusZone.Tabs),
                TitleFocusEffect.FocusTab(activeTab),
            )
            TitleFocusZone.ContentRow1 -> TitleFocusTransition(
                normalized.copy(zone = TitleFocusZone.ContentRow0),
                TitleFocusEffect.FocusTabAnchor(activeTab),
            )
        }

        TitleNavKey.Left -> when (normalized.zone) {
            TitleFocusZone.Tabs -> {
                val idx = tabs.indexOf(activeTab)
                if (idx > 0) {
                    val prev = tabs[idx - 1]
                    TitleFocusTransition(
                        normalized.copy(activeTab = prev),
                        TitleFocusEffect.FocusTab(prev),
                    )
                } else {
                    TitleFocusTransition(normalized, TitleFocusEffect.Stay)
                }
            }
            else -> TitleFocusTransition(normalized, TitleFocusEffect.MoveWithinRow)
        }

        TitleNavKey.Right -> when (normalized.zone) {
            TitleFocusZone.Tabs -> {
                val idx = tabs.indexOf(activeTab)
                if (idx >= 0 && idx + 1 < tabs.size) {
                    val next = tabs[idx + 1]
                    TitleFocusTransition(
                        normalized.copy(activeTab = next),
                        TitleFocusEffect.FocusTab(next),
                    )
                } else {
                    TitleFocusTransition(normalized, TitleFocusEffect.Stay)
                }
            }
            else -> TitleFocusTransition(normalized, TitleFocusEffect.MoveWithinRow)
        }
    }
}

internal fun availableTitleTabs(
    isShow: Boolean,
    episodesLoading: Boolean,
    hasSeasons: Boolean,
    hasRelated: Boolean,
    hasCastOrCrew: Boolean,
    hasDetails: Boolean,
    episodesError: String? = null,
): List<TitleTab> = buildList {
    if (isShow && (episodesLoading || hasSeasons || episodesError != null)) add(TitleTab.Episodes)
    if (hasRelated) add(TitleTab.MoreLikeThis)
    if (hasCastOrCrew) add(TitleTab.CastAndCrew)
    if (hasDetails) add(TitleTab.Details)
}

/**
 * Synchronously resolves a valid active tab so composition never renders an unselected tab bar
 * or empty content while waiting for a LaunchedEffect to sync state.
 */
internal fun resolveEffectiveActiveTab(
    activeTab: TitleTab,
    tabs: List<TitleTab>,
    userPickedTab: Boolean = true,
): TitleTab = if (userPickedTab && activeTab in tabs) activeTab else tabs.firstOrNull() ?: activeTab

/**
 * Resolves backdrop art with poster fallback so titles without fanart never sit on flat black.
 */
internal fun resolveBackdropPath(
    artPath: String?,
    seedArtPath: String?,
    posterPath: String?,
    seedPosterPath: String?,
): String? = listOf(artPath, seedArtPath, posterPath, seedPosterPath)
    .firstNotNullOfOrNull { it?.trim()?.takeIf { s -> s.isNotEmpty() } }

/**
 * Formats an episode heading using the shared "S1 E4 · Title" / "Special 1 · Title" vocabulary.
 */
internal fun formatEpisodeHeading(episode: PlexMetadataDto): String =
    formatEpisodeJoined(formatEpisodeCode(episode.parentIndex, episode.index), episode.title)

internal fun hasDetailsMetadata(metadata: PlexMetadataDto?): Boolean {
    if (metadata == null) return false
    return !metadata.summary.isNullOrBlank() ||
        !metadata.tagline.isNullOrBlank() ||
        !metadata.studio.isNullOrBlank() ||
        !metadata.originallyAvailableAt.isNullOrBlank() ||
        metadata.genres.isNotEmpty() ||
        metadata.media.isNotEmpty() ||
        !metadata.contentRating.isNullOrBlank() ||
        (metadata.duration ?: 0L) > 0L
}

/** Orders numbered seasons ascending and always puts Specials (index 0) last (CONCEPT 4.8). */
internal fun orderSeasonsSpecialsLast(seasons: List<PlexSeason>): List<PlexSeason> {
    val regular = seasons.filter { it.metadata.index != 0 }
        .sortedBy { it.metadata.index ?: Int.MAX_VALUE }
    val specials = seasons.filter { it.metadata.index == 0 }
    return regular + specials
}

/** <= 6 seasons render as two-line chips; > 6 render as a single dropdown selector (CONCEPT 4.8). */
internal fun usesSeasonDropdown(seasons: List<PlexSeason>): Boolean = seasons.size > SEASON_CHIP_MAX

internal fun seasonDisplayName(season: PlexSeason): String {
    val idx = season.metadata.index
    if (idx != null) return formatSeasonName(idx)
    return season.metadata.title.trim().ifEmpty { "Season" }
}

/** Picks the remembered episode if valid, else first in-progress, else first unwatched, else first. */
internal fun pickSeasonAnchorEpisode(
    season: PlexSeason,
    rememberedEpisodeKey: String? = null,
): PlexMetadataDto? {
    val eps = season.episodes
    if (eps.isEmpty()) return null
    if (!rememberedEpisodeKey.isNullOrBlank()) {
        eps.firstOrNull { it.ratingKey == rememberedEpisodeKey }?.let { return it }
    }
    eps.firstOrNull { (it.viewOffset ?: 0L) > 0L }?.let { return it }
    eps.firstOrNull { !it.isWatched }?.let { return it }
    return eps.first()
}

internal data class ShowLandingTarget(
    val seasonKey: String?,
    val episodeKey: String?,
    val openDetails: Boolean,
)

/**
 * Resolves the initial season, anchored episode, and Episode Details panel state for a show entry
 * (season entry, episode entry, or plain Continue entry per CONCEPT 4.8 & 4.9).
 */
internal fun resolveShowLanding(
    entry: TitleEntry,
    orderedSeasons: List<PlexSeason>,
    onDeckEpisode: PlexMetadataDto?,
): ShowLandingTarget {
    val wantsEpisodeDetails = entry.openDetails || !entry.episodeKey.isNullOrBlank()
    if (orderedSeasons.isEmpty()) {
        val fallbackEp = entry.episodeKey ?: onDeckEpisode?.ratingKey
        return ShowLandingTarget(
            seasonKey = entry.seasonKey,
            episodeKey = fallbackEp,
            openDetails = wantsEpisodeDetails && fallbackEp != null,
        )
    }

    // 1. Direct episode entry
    if (!entry.episodeKey.isNullOrBlank()) {
        val owningSeason = orderedSeasons.firstOrNull { s ->
            s.episodes.any { it.ratingKey == entry.episodeKey }
        }
        if (owningSeason != null) {
            return ShowLandingTarget(
                seasonKey = owningSeason.metadata.ratingKey,
                episodeKey = entry.episodeKey,
                openDetails = wantsEpisodeDetails,
            )
        }
    }

    // 2. Direct season entry
    if (!entry.seasonKey.isNullOrBlank()) {
        val matchedSeason = orderedSeasons.firstOrNull { it.metadata.ratingKey == entry.seasonKey }
        if (matchedSeason != null) {
            val anchor = pickSeasonAnchorEpisode(matchedSeason)
            return ShowLandingTarget(
                seasonKey = matchedSeason.metadata.ratingKey,
                episodeKey = anchor?.ratingKey,
                openDetails = false,
            )
        }
    }

    // 3. Plain show entry: land on the Continue target episode and its season
    val allEpisodes = orderedSeasons.flatMap { it.episodes }
    val continueEp = selectContinueEpisode(allEpisodes, onDeckEpisode)?.episode
    if (continueEp != null) {
        val owningSeason = orderedSeasons.firstOrNull { s ->
            s.episodes.any { it.ratingKey == continueEp.ratingKey }
        } ?: orderedSeasons.first()
        return ShowLandingTarget(
            seasonKey = owningSeason.metadata.ratingKey,
            episodeKey = continueEp.ratingKey,
            openDetails = false,
        )
    }

    val firstSeason = orderedSeasons.first()
    return ShowLandingTarget(
        seasonKey = firstSeason.metadata.ratingKey,
        episodeKey = pickSeasonAnchorEpisode(firstSeason)?.ratingKey,
        openDetails = false,
    )
}

internal fun applyWatchedOverlayToMetadata(
    dto: PlexMetadataDto,
    mutations: MutationState,
): PlexMetadataDto {
    if (mutations.pending == null && mutations.inFlight.isEmpty()) return dto
    var watchedChange: Boolean? = null
    for (action in mutations.inFlight) {
        if (action is LibraryMutation.Watched && action.key == dto.ratingKey) {
            watchedChange = action.watched
        }
    }
    val pending = mutations.pending
    if (pending is LibraryMutation.Watched && pending.key == dto.ratingKey) {
        watchedChange = pending.watched
    }
    if (watchedChange == null) return dto
    return dto.copy(
        viewOffset = 0L,
        viewCount = if (watchedChange) 1 else 0,
    )
}

internal fun applyWatchedOverlayToSeasons(
    seasons: List<PlexSeason>,
    mutations: MutationState,
): List<PlexSeason> {
    if (seasons.isEmpty() || (mutations.pending == null && mutations.inFlight.isEmpty())) return seasons
    var watchedMap: HashMap<String, Boolean>? = null
    for (action in mutations.inFlight) {
        if (action is LibraryMutation.Watched) {
            val map = watchedMap ?: HashMap<String, Boolean>().also { watchedMap = it }
            map[action.key] = action.watched
        }
    }
    val pending = mutations.pending
    if (pending is LibraryMutation.Watched) {
        val map = watchedMap ?: HashMap<String, Boolean>().also { watchedMap = it }
        map[pending.key] = pending.watched
    }
    val resolvedMap = watchedMap ?: return seasons
    return seasons.map { season ->
        var changed = false
        val updatedEpisodes = season.episodes.map { ep ->
            val override = resolvedMap[ep.ratingKey]
            if (override != null) {
                changed = true
                ep.copy(viewOffset = 0L, viewCount = if (override) 1 else 0)
            } else {
                ep
            }
        }
        if (!changed) {
            season
        } else {
            val viewedCount = updatedEpisodes.count { it.isWatched }
            season.copy(
                metadata = season.metadata.copy(
                    viewedLeafCount = viewedCount,
                    leafCount = updatedEpisodes.size,
                ),
                episodes = updatedEpisodes,
            )
        }
    }
}

@Immutable
internal data class ShowActionContext(
    val targetEpisode: PlexMetadataDto?,
    val state: ShowActionState,
    val episodeCode: String?,
    val buttonLabel: String,
    val buttonSublabel: String?,
    val progressFraction: Float?,
    val headingLine: String?,
    val restartingShow: Boolean,
    val watchedCount: Int,
    val totalCount: Int,
)

internal fun deriveShowActionContext(
    metadata: PlexMetadataDto,
    seasons: List<PlexSeason>,
    onDeckEpisode: PlexMetadataDto?,
    mutations: MutationState = MutationState(),
    seasonsAlreadyOverlaid: Boolean = false,
): ShowActionContext {
    val overlaidSeasons = if (seasonsAlreadyOverlaid) seasons else applyWatchedOverlayToSeasons(seasons, mutations)
    val allEpisodes = overlaidSeasons.flatMap { it.episodes }
    val overlaidOnDeck = onDeckEpisode?.let { applyWatchedOverlayToMetadata(it, mutations) }

    val total = if (overlaidSeasons.isNotEmpty()) {
        overlaidSeasons.sumOf { it.episodes.size }
    } else {
        metadata.leafCount ?: 0
    }
    val watched = if (overlaidSeasons.isNotEmpty()) {
        overlaidSeasons.sumOf { s -> s.episodes.count { it.isWatched } }
    } else {
        metadata.viewedLeafCount ?: 0
    }

    // If an onDeckEpisode was just marked watched via overlay and episodes are loaded,
    // let selectContinueEpisode advance to the next unwatched episode.
    val effectiveOnDeck = overlaidOnDeck?.takeIf { ep ->
        allEpisodes.isEmpty() || !ep.isWatched || (ep.viewOffset ?: 0L) > 0L
    }
    val chosen = selectContinueEpisode(allEpisodes, effectiveOnDeck)
    val target = chosen?.episode
    val epCode = target?.let { formatEpisodeCode(it.parentIndex, it.index) }
    val offset = (target?.viewOffset ?: 0L).coerceAtLeast(0L)
    val duration = (target?.duration ?: 0L).coerceAtLeast(0L)
    val isInProgress = offset > 0L && (duration <= 0L || offset < duration)

    val actionState = when {
        isInProgress -> ShowActionState.InProgress
        chosen?.restartingShow == true || (total > 0 && watched >= total) -> ShowActionState.AllWatched
        watched > 0 -> ShowActionState.NextUnwatched
        else -> ShowActionState.NeverStarted
    }

    val remainingMs = if (isInProgress && duration > offset) duration - offset else 0L
    val sublabel = when {
        isInProgress && remainingMs > 0L -> formatTimeLeft(remainingMs)
        duration > 0L -> formatRuntime(duration)
        else -> null
    }
    val progress = if (isInProgress && duration > 0L) {
        (offset.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    } else {
        null
    }

    return ShowActionContext(
        targetEpisode = target,
        state = actionState,
        episodeCode = epCode,
        buttonLabel = showPrimaryAction(actionState, epCode),
        buttonSublabel = sublabel,
        progressFraction = progress,
        headingLine = target?.let { showHeadingLine(actionState, epCode, it.title) },
        restartingShow = chosen?.restartingShow == true || actionState == ShowActionState.AllWatched,
        watchedCount = watched,
        totalCount = total,
    )
}

internal enum class ScopedMarkKind {
    Season,
    Show,
}

@Immutable
internal data class ScopedMarkPlan(
    val kind: ScopedMarkKind,
    val scopeLabel: String,
    val targetWatched: Boolean,
    val episodesToWrite: List<PlexMetadataDto>,
    val inProgressAffected: List<PlexMetadataDto>,
    val confirmTitle: String,
    val confirmBody: String,
    val confirmActionLabel: String,
)

/**
 * Builds the exact scoped watched/unwatched plan over loaded episodes (CONCEPT 4.8, 5.3).
 * Confirm counts ALWAYS match [episodesToWrite].size 1:1.
 */
internal fun buildScopedMarkPlan(
    kind: ScopedMarkKind,
    scopeLabel: String,
    showTitle: String,
    scopeEpisodes: List<PlexMetadataDto>,
    targetWatched: Boolean,
): ScopedMarkPlan? {
    val unique = scopeEpisodes.filter { it.isEpisode && it.ratingKey.isNotBlank() }.distinctBy { it.ratingKey }
    val toWrite = if (targetWatched) {
        unique.filter { !it.isWatched || (it.viewOffset ?: 0L) > 0L }
    } else {
        unique.filter { it.isWatched || (it.viewOffset ?: 0L) > 0L }
    }
    if (toWrite.isEmpty()) return null

    val inProgress = toWrite.filter { (it.viewOffset ?: 0L) > 0L }
    val verb = if (targetWatched) "watched" else "unwatched"
    val confirmTitle = if (kind == ScopedMarkKind.Season) {
        "Mark $scopeLabel $verb?"
    } else {
        "Mark show $verb?"
    }
    val countText = formatCount(toWrite.size, "episode", "episodes")
    val scopePhrase = if (kind == ScopedMarkKind.Season) {
        "$scopeLabel of $showTitle"
    } else {
        showTitle
    }
    val baseBody = "$countText in $scopePhrase will be marked $verb."
    val resumeNote = when (inProgress.size) {
        0 -> null
        1 -> {
            val ep = inProgress.first()
            val code = formatEpisodeCode(ep.parentIndex, ep.index) ?: ep.title
            "$code loses its resume point."
        }
        else -> "${inProgress.size} episodes lose their resume point."
    }
    val body = listOfNotNull(baseBody, resumeNote).joinToString(" ")
    val confirmLabel = "Mark ${toWrite.size} $verb"

    return ScopedMarkPlan(
        kind = kind,
        scopeLabel = scopeLabel,
        targetWatched = targetWatched,
        episodesToWrite = toWrite,
        inProgressAffected = inProgress,
        confirmTitle = confirmTitle,
        confirmBody = body,
        confirmActionLabel = confirmLabel,
    )
}

internal fun extractTitleRatings(metadata: PlexMetadataDto?): List<RatingDisplay> {
    if (metadata == null) return emptyList()
    return listOfNotNull(
        formatRating(metadata.ratingImage, metadata.rating),
        formatRating(metadata.audienceRatingImage, metadata.audienceRating),
    )
}

internal fun extractTitleMediaBadges(
    metadata: PlexMetadataDto?,
    fallbackEpisode: PlexMetadataDto? = null,
): List<String> {
    val source = metadata?.media?.firstOrNull() ?: fallbackEpisode?.media?.firstOrNull() ?: return emptyList()
    val streams = source.parts.firstOrNull()?.streams.orEmpty()
    val videoStream = streams.firstOrNull { it.streamType == 1 && it.selected }
        ?: streams.firstOrNull { it.streamType == 1 }
    val audioStream = streams.firstOrNull { it.streamType == 2 && it.selected }
        ?: streams.firstOrNull { it.streamType == 2 && it.default }
        ?: streams.firstOrNull { it.streamType == 2 }
    val hasSdh = streams.any {
        it.streamType == 3 && isSdhSubtitleStream(it.hearingImpaired, it.title, it.displayTitle)
    }

    return formatMediaBadges(
        MediaBadgeInput(
            videoResolution = source.videoResolution,
            doviPresent = videoStream?.doviPresent == true,
            colorTrc = videoStream?.colorTrc,
            audioProfile = audioStream?.profile ?: source.audioProfile,
            audioTitle = audioStream?.displayTitle ?: audioStream?.title,
            audioChannels = audioStream?.channels ?: source.audioChannels,
            hasSdhSubtitle = hasSdh,
        ),
    )
}

/** Informational audio and subtitle summary line below movie actions (CONCEPT 4.7). */
internal fun formatAudioSubtitleSummary(metadata: PlexMetadataDto?): String? {
    val media = metadata?.media?.firstOrNull() ?: return null
    val streams = media.parts.firstOrNull()?.streams.orEmpty()
    if (streams.isEmpty()) return null

    val audioStreams = streams.filter { it.streamType == 2 }
    val subtitleStreams = streams.filter { it.streamType == 3 }
    val selectedAudio = audioStreams.firstOrNull { it.selected }
        ?: audioStreams.firstOrNull { it.default }
        ?: audioStreams.firstOrNull()
    val selectedSub = subtitleStreams.firstOrNull { it.selected }

    val parts = mutableListOf<String>()
    if (selectedAudio != null) {
        val lang = selectedAudio.language?.trim()?.takeIf { it.isNotEmpty() }
            ?: selectedAudio.displayTitle?.trim()?.takeIf { it.isNotEmpty() }
        val spec = buildAudioSpec(selectedAudio, media.audioProfile, media.audioChannels)
        if (lang != null) parts.add(lang)
        if (spec != null) parts.add(spec)
    }

    if (subtitleStreams.isNotEmpty()) {
        val subText = if (selectedSub != null) {
            val formatted = formatStreamSummaryName(selectedSub)
            val others = subtitleStreams.size - 1
            if (others > 0) "Subtitles $formatted, $others more" else "Subtitles $formatted"
        } else {
            val first = formatStreamSummaryName(subtitleStreams.first())
            val others = subtitleStreams.size - 1
            if (others > 0) "Subtitles $first, $others more" else "Subtitles $first"
        }
        parts.add(subText)
    }

    return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

private fun buildAudioSpec(
    stream: PlexStreamDto,
    mediaProfile: String?,
    mediaChannels: Int?,
): String? {
    val profile = stream.profile ?: mediaProfile
    val hasAtmos = profile?.contains("atmos", ignoreCase = true) == true ||
        stream.displayTitle?.contains("atmos", ignoreCase = true) == true ||
        stream.title?.contains("atmos", ignoreCase = true) == true
    val ch = stream.channels ?: mediaChannels ?: 0
    val chText = when {
        ch >= 8 -> "7.1"
        ch >= 6 -> "5.1"
        ch == 2 -> "Stereo"
        else -> null
    }
    return listOfNotNull("Dolby Atmos".takeIf { hasAtmos }, chText).joinToString(" ").takeIf { it.isNotEmpty() }
}

private fun formatStreamSummaryName(stream: PlexStreamDto): String {
    val isSdh = isSdhSubtitleStream(stream.hearingImpaired, stream.title, stream.displayTitle)
    val parsed = formatTrackLabel(
        TrackLabelInput(
            language = stream.language ?: stream.displayTitle,
            forced = stream.forced,
            sdh = isSdh,
        ),
    )
    return if (parsed.chips.isNotEmpty()) {
        "${parsed.label} (${parsed.chips.joinToString(", ")})"
    } else {
        parsed.label
    }
}

internal fun formatDirectorStudioLine(metadata: PlexMetadataDto?): String? {
    if (metadata == null) return null
    val directors = metadata.directors.map { it.tag.trim() }.filter { it.isNotEmpty() }.take(2)
    val dirPart = when (directors.size) {
        0 -> null
        1 -> "Directed by ${directors[0]}"
        else -> "Directed by ${directors[0]} and ${directors[1]}"
    }
    val studio = metadata.studio?.trim()?.takeIf { it.isNotEmpty() }
    return listOfNotNull(dirPart, studio).joinToString(" · ").takeIf { it.isNotEmpty() }
}

internal fun castInitials(name: String): String {
    val words = name.trim().split(WhitespaceRegex).filter { it.isNotEmpty() }
    return when {
        words.isEmpty() -> "?"
        words.size == 1 -> words[0].take(1).uppercase(Locale.US)
        else -> "${words.first().take(1)}${words.last().take(1)}".uppercase(Locale.US)
    }
}

internal fun episodeStateSummary(episode: PlexMetadataDto): String {
    val offset = (episode.viewOffset ?: 0L).coerceAtLeast(0L)
    val duration = (episode.duration ?: 0L).coerceAtLeast(0L)
    return when {
        offset > 0L && (duration <= 0L || offset < duration) -> {
            val remaining = (duration - offset).coerceAtLeast(0L)
            formatTimeLeft(remaining) ?: "In progress"
        }
        episode.isWatched -> Vocabulary.WATCHED
        else -> "Not watched"
    }
}

// ---- Round 2: T2 switching pane and T3 episode list ----

/** Season chip label: "S1 · 3/13", "Specials · 0/3"; no count when the total is unknown. */
internal fun seasonChipLabel(seasonIndex: Int?, title: String, watched: Int, total: Int): String {
    val name = when {
        seasonIndex == 0 -> "Specials"
        seasonIndex != null -> "S$seasonIndex"
        else -> title.trim().ifEmpty { "Season" }
    }
    return if (total > 0) "$name · ${watched.coerceIn(0, total)}/$total" else name
}

internal fun seasonChipLabel(season: PlexSeason): String =
    seasonChipLabel(season.metadata.index, season.metadata.title, season.watched, season.total)

internal enum class EpisodeRowStatus { Watched, UpNext, None }

@Immutable
internal data class EpisodeRowInfo(
    val title: String,
    val meta: String?,
    val status: EpisodeRowStatus,
    val progress: Float,
)

/** One T3 episode row: "4. Lovesick Danny", "48 min left" or "43 min", Watched / Up next, bar fill. */
internal fun episodeRowInfo(episode: PlexMetadataDto, upNextKey: String?): EpisodeRowInfo {
    val offset = (episode.viewOffset ?: 0L).coerceAtLeast(0L)
    val duration = (episode.duration ?: 0L).coerceAtLeast(0L)
    val inProgress = offset > 0L && (duration <= 0L || offset < duration)
    val remaining = if (inProgress && duration > offset) duration - offset else 0L
    val title = episode.index?.let { "$it. ${episode.title}" } ?: episode.title
    val meta = if (remaining > 0L) formatTimeLeft(remaining) else formatRuntime(duration)
    val status = when {
        episode.ratingKey == upNextKey -> EpisodeRowStatus.UpNext
        episode.isWatched && !inProgress -> EpisodeRowStatus.Watched
        else -> EpisodeRowStatus.None
    }
    val progress = if (inProgress && duration > 0L) (offset.toFloat() / duration).coerceIn(0f, 1f) else 0f
    return EpisodeRowInfo(title, meta, status, progress)
}

@Immutable
internal data class DetailRow(val label: String, val value: String)

/** Details pane facts, in reading order. [where] is the availability line for titles off the server. */
internal fun titleDetailRows(metadata: PlexMetadataDto?, where: String? = null): List<DetailRow> = buildList {
    if (metadata != null) {
        formatDate(metadata.originallyAvailableAt)?.let { add(DetailRow(TitleCopy.RELEASED, it)) }
        if (!metadata.isShow) formatRuntime(metadata.duration ?: 0L)?.let { add(DetailRow(TitleCopy.RUNTIME, it)) }
        metadata.contentRating?.trim()?.takeIf { it.isNotEmpty() }?.let { add(DetailRow(TitleCopy.RATING, it)) }
        metadata.genres.map { it.tag.trim() }.filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }
            ?.let { add(DetailRow(TitleCopy.GENRES, it.joinToString(", "))) }
        metadata.studio?.trim()?.takeIf { it.isNotEmpty() }?.let { add(DetailRow(TitleCopy.STUDIO, it)) }
        val directors = metadata.directors.map { it.tag.trim() }.filter { it.isNotEmpty() }.take(3)
        if (directors.isNotEmpty()) {
            add(DetailRow(if (directors.size > 1) TitleCopy.DIRECTORS else TitleCopy.DIRECTOR, directors.joinToString(", ")))
        }
        metadata.media.firstOrNull()?.let { media ->
            listOfNotNull(media.videoResolution?.uppercase(), media.videoCodec?.uppercase(), media.container?.uppercase())
                .joinToString(" · ").takeIf { it.isNotEmpty() }
                ?.let { add(DetailRow(TitleCopy.VIDEO, it)) }
        }
        formatAudioSubtitleSummary(metadata)?.let { add(DetailRow(TitleCopy.AUDIO_SUBS, it)) }
    }
    where?.trim()?.takeIf { it.isNotEmpty() }?.let { add(DetailRow(TitleCopy.WHERE, it)) }
}

/** Two columns, the left one taking the odd row. */
internal fun splitDetailColumns(rows: List<DetailRow>): Pair<List<DetailRow>, List<DetailRow>> {
    val leftCount = (rows.size + 1) / 2
    return rows.take(leftCount) to rows.drop(leftCount)
}

/** Crew line under the cast row: Director, Writers, Studio. */
internal fun crewLine(metadata: PlexMetadataDto?): List<DetailRow> {
    if (metadata == null) return emptyList()
    return buildList {
        val directors = metadata.directors.map { it.tag.trim() }.filter { it.isNotEmpty() }.take(2)
        if (directors.isNotEmpty()) add(DetailRow(TitleCopy.DIRECTOR, directors.joinToString(", ")))
        val writers = metadata.writers.map { it.tag.trim() }.filter { it.isNotEmpty() }.take(2)
        if (writers.isNotEmpty()) add(DetailRow(TitleCopy.WRITERS, writers.joinToString(", ")))
        metadata.studio?.trim()?.takeIf { it.isNotEmpty() }?.let { add(DetailRow(TitleCopy.STUDIO, it)) }
    }
}
