package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/** A positive playback offset takes precedence over a play count. Times are milliseconds. */
@Immutable
sealed interface WatchState {
    @Immutable
    data class InProgress(val offset: Long, val duration: Long?) : WatchState

    @Immutable
    data object Watched : WatchState

    @Immutable
    data object Unwatched : WatchState
}

/** Available when the server reports a positive leaf count. Counts describe the entire title. */
@Immutable
data class ShowProgress(val viewed: Int, val total: Int)

@Immutable
@Serializable
data class PlexCredit(val id: String? = null, val tag: String = "", val role: String? = null, val thumb: String? = null)

@Immutable
@Serializable
data class PlexImage(val type: String = "", val url: String? = null)

@Immutable
@Serializable
data class PlexMarker(
    val type: String,
    val startTimeOffset: Long,
    val endTimeOffset: Long,
    val final: Boolean = false,
)

@Immutable
@Serializable
data class PlexChapter(
    val id: Int? = null,
    val tag: String? = null,
    val startTimeOffset: Long,
    val endTimeOffset: Long,
    val thumb: String? = null,
)

@Immutable
@Serializable
data class PlexIdentity(val username: String? = null, val title: String? = null, val thumb: String? = null)

/** Evidence from the approved priming response for the current playback attempt. */
@Immutable
data class TranscodeDecision(
    val generalDecisionCode: Int?,
    val generalDecisionText: String?,
    val directPlayDecisionCode: Int?,
    val directPlayDecisionText: String?,
    val transcodeDecisionCode: Int?,
    val transcodeDecisionText: String?,
    val containerDecision: String?,
    val streams: List<TranscodeStreamDecision>,
    val width: Int?,
    val height: Int?,
)

@Immutable
data class TranscodeStreamDecision(val streamType: Int, val decision: String, val codec: String?)

/** Absent matches are [Unknown] until the current relevant library indexes are checked. */
@Immutable
sealed interface Availability {
    @Immutable
    data class Available(val key: String) : Availability

    @Immutable
    data object Missing : Availability

    @Immutable
    data object Unknown : Availability
}

enum class Membership { Member, NotMember, Unknown }

enum class ReduceMotion { System, On, Off }

enum class LibrarySort(val wireValue: String) {
    Title("titleSort"),
    Added("addedAt:desc"),
    Released("originallyAvailableAt:desc"),
    CriticRating("rating:desc"),
}

@Immutable
data class LibraryQuery(
    val sort: LibrarySort = LibrarySort.Title,
    val unwatched: Boolean = false,
    val genreIds: List<String> = emptyList(),
    val actorId: String? = null,
)

/** A null total means Plex did not supply a reliable count. A null cursor stops pagination. */
@Immutable
data class LibraryPage(val items: List<MediaItem>, val totalSize: Int?, val nextOffset: Int?)

@Immutable
data class FirstCharacter(val label: String, val count: Int, val offset: Int)

@Immutable
data class GenreGroup(val label: String, val slug: String, val tagIds: List<String>)

/** Header request includes On Deck. Seasons and their episodes load independently. */
@Immutable
data class ShowHeader(val metadata: PlexMetadataDto, val onDeckEpisode: PlexMetadataDto?)

@Immutable
sealed interface SearchSource {
    @Immutable
    data object Pending : SearchSource

    @Immutable
    data class Loaded(val items: List<MediaItem>) : SearchSource

    @Immutable
    data class Failed(val error: Throwable) : SearchSource
}

@Immutable
data class StagedSearch(val generation: Long, val server: SearchSource, val catalog: SearchSource)

@Immutable
sealed interface LibraryMutation {
    val key: String

    @Immutable
    data class Watched(override val key: String, val watched: Boolean) : LibraryMutation

    @Immutable
    data class RemoveContinueWatching(override val key: String) : LibraryMutation

    @Immutable
    data class RemoveWatchlist(val item: MediaItem) : LibraryMutation {
        override val key: String get() = item.discoverRatingKey ?: item.ratingKey
    }
}

@Immutable
data class MutationFailure(val action: LibraryMutation, val error: Throwable)

@Immutable
data class MutationCommit(
    val action: LibraryMutation,
    val sequence: Long,
    val serverId: String,
    val scopeGeneration: Long,
)

/** Pending is undoable for five seconds. In-flight writes remain overlaid until they settle. */
@Immutable
data class MutationState(
    val pending: LibraryMutation? = null,
    val inFlight: List<LibraryMutation> = emptyList(),
    val failure: MutationFailure? = null,
    val committed: MutationCommit? = null,
)

@Immutable
data class WatchlistSnapshot(
    val version: Long = 0,
    val items: List<MediaItem> = emptyList(),
    val loaded: Boolean = false,
    val absentKeys: Set<String> = emptySet(),
) {
    fun membership(key: String): Membership = when {
        items.any { it.discoverRatingKey == key } -> Membership.Member
        loaded || key in absentKeys -> Membership.NotMember
        else -> Membership.Unknown
    }
}

@Immutable
@Serializable
data class SavedBrowseState(
    val sectionId: String,
    val view: String,
    val sort: String,
    val unwatched: Boolean = false,
    val genreSlug: String? = null,
    val collectionKey: String? = null,
    val offset: Int = 0,
    val focusedKey: String? = null,
)
