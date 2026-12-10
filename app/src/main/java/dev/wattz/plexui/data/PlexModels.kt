package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.InputStream
import java.net.URLEncoder
import java.time.Instant

val PlexJson: Json = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}

@Serializable
data class PlexPinResponse(
    val id: Long,
    val code: String,
    val expiresIn: Long? = null,
    val expiresAt: String? = null,
    val authToken: String? = null,
) {
    val isLinked: Boolean
        get() = !authToken.isNullOrBlank()

    fun isExpired(now: Instant = Instant.now()): Boolean {
        if (expiresIn != null && expiresIn <= 0L) return true
        val expInstant = expiresAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        return expInstant != null && !now.isBefore(expInstant)
    }
}

@Immutable
@Serializable
data class PlexConnectionDto(
    val protocol: String = "http",
    val address: String = "",
    val port: Int = 32400,
    val uri: String = "",
    val local: Boolean = false,
    val relay: Boolean = false,
    @SerialName("IPv6") val ipv6: Boolean = false,
)

@Immutable
@Serializable
data class PlexResourceDto(
    val name: String = "",
    val product: String = "",
    val provides: String = "",
    val clientIdentifier: String = "",
    val accessToken: String? = null,
    val owned: Boolean = false,
    val connections: List<PlexConnectionDto> = emptyList(),
    val sourceTitle: String? = null,
) {
    fun providesServer(): Boolean =
        provides.split(',').any { it.trim().equals("server", ignoreCase = true) }
}

@Immutable
data class PlexServer(
    val id: String,
    val name: String,
    val accessToken: String,
    val owned: Boolean,
    val connections: List<PlexConnectionDto>,
    val sourceTitle: String? = null,
)

@Serializable
enum class ConnectionKind {
    LOCAL,
    REMOTE,
    RELAY,
}

@Immutable
data class SelectedServer(
    val id: String,
    val name: String,
    val baseUrl: String,
    val accessToken: String,
    val connectionKind: ConnectionKind? = null,
    val resolvedAtMs: Long? = null,
)

@Serializable
data class PlexMediaContainerEnvelope(
    @SerialName("MediaContainer")
    val mediaContainer: PlexMediaContainerDto? = null,
)

@Serializable
data class PlexMediaContainerDto(
    val size: Int? = null,
    val totalSize: Int? = null,
    val offset: Int? = null,
    val title: String? = null,
    @SerialName("Metadata")
    val metadata: List<PlexMetadataDto> = emptyList(),
    @SerialName("Hub")
    val hubs: List<PlexHubDto> = emptyList(),
    @SerialName("Directory")
    val directories: List<PlexDirectoryDto> = emptyList(),
    @SerialName("SearchResults")
    val searchResults: List<PlexSearchResultGroupDto> = emptyList(),
    @SerialName("UserState")
    val userStates: List<PlexUserStateDto> = emptyList(),
)

@Serializable
data class PlexHubDto(
    val title: String? = null,
    val hubIdentifier: String? = null,
    val type: String? = null,
    val key: String? = null,
    val style: String? = null,
    val placeholder: Boolean = false,
    @SerialName("Metadata")
    val metadata: List<PlexMetadataDto> = emptyList(),
)

@Serializable
data class PlexDirectoryDto(
    val key: String = "",
    val title: String = "",
    val type: String? = null,
    val fastKey: String? = null,
    val hidden: Int = 0,
    val contentChangedAt: Long? = null,
    val updatedAt: Long? = null,
    val scannedAt: Long? = null,
    val size: Int? = null,
)

@Serializable
data class PlexSearchResultGroupDto(
    val id: String? = null,
    val title: String? = null,
    @SerialName("SearchResult")
    val results: List<PlexSearchResultDto> = emptyList(),
)

@Serializable
data class PlexSearchResultDto(
    @SerialName("Metadata")
    val metadata: PlexMetadataDto? = null,
    val score: Double? = null,
)

@Immutable
@Serializable
data class PlexUserStateDto(
    val ratingKey: String = "",
    val type: String? = null,
    val viewCount: Int = 0,
    val viewOffset: Long = 0L,
    val watchlistedAt: Long? = null,
)

@Immutable
@Serializable
data class PlexMetadataDto(
    val ratingKey: String = "",
    val key: String = "",
    val guid: String? = null,
    val grandparentGuid: String? = null,
    val parentGuid: String? = null,
    val type: String = "",
    val title: String = "",
    val grandparentTitle: String? = null,
    val parentRatingKey: String? = null,
    val grandparentRatingKey: String? = null,
    val parentTitle: String? = null,
    val summary: String? = null,
    val year: Int? = null,
    val contentRating: String? = null,
    val thumb: String? = null,
    val art: String? = null,
    val parentThumb: String? = null,
    val grandparentThumb: String? = null,
    val grandparentArt: String? = null,
    val duration: Long? = null,
    val viewOffset: Long? = null,
    val addedAt: Long? = null,
    val lastViewedAt: Long? = null,
    val originallyAvailableAt: String? = null,
    val index: Int? = null,
    val parentIndex: Int? = null,
    val viewCount: Int? = null,
    val leafCount: Int? = null,
    val viewedLeafCount: Int? = null,
    @SerialName("Genre") val genres: List<PlexGenreDto> = emptyList(),
    @SerialName("Media") val media: List<PlexMediaDto> = emptyList(),
    @SerialName("OnDeck") val onDeckRaw: JsonElement? = null,
    val childCount: Int? = null,
    val rating: Double? = null,
    val audienceRating: Double? = null,
    val ratingImage: String? = null,
    val audienceRatingImage: String? = null,
    val tagline: String? = null,
    val studio: String? = null,
    @SerialName("Role") val roles: List<PlexCredit> = emptyList(),
    @SerialName("Director") val directors: List<PlexCredit> = emptyList(),
    @SerialName("Writer") val writers: List<PlexCredit> = emptyList(),
    @SerialName("Image") val images: List<PlexImage> = emptyList(),
    @SerialName("Marker") val markers: List<PlexMarker> = emptyList(),
    @SerialName("Chapter") val chapters: List<PlexChapter> = emptyList(),
    val watchlistedAt: Long? = null,
    @SerialName("UserState") val userState: PlexUserStateDto? = null,
) {
    val clearLogoPath: String?
        get() = images.firstOrNull { it.type == "clearLogo" && !it.url.isNullOrBlank() }?.url
    val showProgress: ShowProgress? get() = deriveShowProgress(type, viewedLeafCount, leafCount)
    val watchState: WatchState get() = deriveWatchState(viewOffset, duration, viewCount, showProgress)

    val isShow: Boolean get() = type == "show"
    val isEpisode: Boolean get() = type == "episode"
    val onDeckEpisode: PlexMetadataDto? by lazy(LazyThreadSafetyMode.NONE) {
        parseOnDeckEpisode(onDeckRaw)
    }
    val isWatched: Boolean
        get() = if (isShow) {
            val total = leafCount ?: 0
            total > 0 && (viewedLeafCount ?: 0) >= total
        } else {
            (viewCount ?: 0) > 0
        }
}

internal fun parseOnDeckEpisode(raw: JsonElement?): PlexMetadataDto? {
    val obj = raw as? JsonObject ?: return null
    val metaElement = obj["Metadata"] ?: return null
    val candidate = when (metaElement) {
        is JsonObject -> metaElement
        is JsonArray -> metaElement.firstOrNull() as? JsonObject
        else -> null
    } ?: return null
    return runCatching {
        PlexJson.decodeFromJsonElement(PlexMetadataDto.serializer(), candidate)
    }.getOrNull()?.takeIf { it.ratingKey.isNotBlank() }
}

@Immutable
@Serializable
data class PlexGenreDto(val tag: String = "")

@Immutable
@Serializable
data class PlexMediaDto(
    val container: String? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    @SerialName("Part") val parts: List<PlexPartDto> = emptyList(),
    val videoResolution: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val bitrate: Int? = null,
    val audioChannels: Int? = null,
    val audioProfile: String? = null,
)

@Immutable
@Serializable
data class PlexPartDto(
    val key: String = "",
    val container: String? = null,
    @SerialName("Stream") val streams: List<PlexStreamDto> = emptyList(),
    @Serializable(with = PlexNumericIdSerializer::class)
    val id: Long? = null,
    val indexes: String? = null,
)

// Discover assigns opaque IDs to promotional parts. Only numeric Plex server IDs can select streams.
internal object PlexNumericIdSerializer : JsonTransformingSerializer<Long?>(Long.serializer().nullable) {
    override fun transformDeserialize(element: JsonElement): JsonElement =
        (element as? JsonPrimitive)?.longOrNull?.let(::JsonPrimitive) ?: JsonNull
}

@Immutable
@Serializable
data class PlexStreamDto(
    @Serializable(with = PlexNumericIdSerializer::class)
    val id: Long? = null,
    val streamType: Int = 0,
    val codec: String? = null,
    val selected: Boolean = false,
    val default: Boolean = false,
    val language: String? = null,
    val title: String? = null,
    val index: Int? = null,
    val languageCode: String? = null,
    val displayTitle: String? = null,
    val extendedDisplayTitle: String? = null,
    val forced: Boolean = false,
    val key: String? = null,
    val languageTag: String? = null,
    val hearingImpaired: Boolean = false,
    val channels: Int? = null,
    val profile: String? = null,
    val bitrate: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val colorTrc: String? = null,
    @SerialName("DOVIPresent") val doviPresent: Boolean = false,
)

@Immutable
@Serializable
sealed interface MediaAvailability {
    @Immutable
    @Serializable
    @SerialName("inLibrary")
    data class InLibrary(val ratingKey: String) : MediaAvailability

    @Immutable
    @Serializable
    @SerialName("notInLibrary")
    data object NotInLibrary : MediaAvailability

    @Immutable
    @Serializable
    @SerialName("unknown")
    data object Unknown : MediaAvailability
}

@Immutable
data class LibrarySection(
    val id: String,
    val title: String,
    val type: String,
    val changeStamp: String? = null,
) {
    val isVideoLibrary: Boolean
        get() = type.equals("movie", ignoreCase = true) || type.equals("show", ignoreCase = true)
}

@Immutable
data class LibraryGenre(
    val id: String,
    val title: String,
)

@Immutable
@Serializable
data class LibraryIndexEntry(
    val ratingKey: String,
    val addedAt: Long? = null,
)

fun extractDiscoverRatingKey(guid: String?): String? {
    val value = guid?.trim() ?: return null
    if (!value.startsWith("plex://", ignoreCase = true)) return null
    return value.substringAfterLast('/').takeIf { it.isNotBlank() }
}

@Immutable
@Serializable
data class MediaItem(
    val ratingKey: String,
    val type: String,
    val title: String,
    val showTitle: String?,
    val summary: String,
    val year: Int?,
    val contentRating: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val durationMs: Long,
    val viewOffsetMs: Long,
    val artPath: String?,
    val landscapePath: String?,
    val posterPath: String?,
    val grandparentRatingKey: String? = null,
    val guid: String? = null,
    val availability: MediaAvailability = MediaAvailability.InLibrary(ratingKey),
    val onWatchlist: Boolean = false,
    val grandparentGuid: String? = null,
    val genres: List<String> = emptyList(),
    val libraryAddedAt: Long? = null,
    val originallyAvailableAt: String? = null,
    val parentRatingKey: String? = null,
    val viewCount: Int? = null,
    val leafCount: Int? = null,
    val viewedLeafCount: Int? = null,
    val childCount: Int? = null,
    val clearLogoPath: String? = null,
    val rating: Double? = null,
    val audienceRating: Double? = null,
    val ratingImage: String? = null,
    val audienceRatingImage: String? = null,
    val tagline: String? = null,
    val studio: String? = null,
    val watchlistedAt: Long? = null,
) {
    val showProgress: ShowProgress? get() = deriveShowProgress(type, viewedLeafCount, leafCount)
    val watchState: WatchState get() = deriveWatchState(viewOffsetMs, durationMs, viewCount, showProgress)

    val isInLibrary: Boolean
        get() = availability is MediaAvailability.InLibrary

    val libraryRatingKey: String?
        get() = (availability as? MediaAvailability.InLibrary)?.ratingKey

    val discoverRatingKey: String?
        get() = extractDiscoverRatingKey(guid)
            ?: ratingKey.takeIf { availability !is MediaAvailability.InLibrary && it.isNotBlank() }

    val detailRatingKey: String
        get() = grandparentRatingKey?.takeIf { (isEpisode || isSeason) && it.isNotBlank() }
            ?: libraryRatingKey
            ?: ratingKey

    val isEpisode: Boolean
        get() = type.equals("episode", ignoreCase = true)

    val isSeason: Boolean
        get() = type.equals("season", ignoreCase = true)

    /** Episodes and seasons are labelled by their show ("Below Deck"), not "Season 4". */
    val primaryTitle: String
        get() = if ((isEpisode || isSeason) && !showTitle.isNullOrBlank()) showTitle else title

    val episodeCode: String?
        get() = when {
            !isEpisode -> null
            seasonNumber != null && episodeNumber != null -> "S$seasonNumber · E$episodeNumber"
            episodeNumber != null -> "E$episodeNumber"
            else -> null
        }

    val episodeSubtitle: String?
        get() {
            if (!isEpisode) return null
            val parts = listOfNotNull(
                episodeCode,
                title.takeIf { it.isNotBlank() && it != showTitle },
            )
            return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
        }

    val isPartiallyWatched: Boolean
        get() = durationMs > 0L && viewOffsetMs > 0L && viewOffsetMs < durationMs

    val progressFraction: Float
        get() = if (durationMs > 0L && viewOffsetMs > 0L) {
            (viewOffsetMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val remainingMinutes: Int?
        get() {
            if (!isPartiallyWatched) return null
            val remainingMs = (durationMs - viewOffsetMs).coerceAtLeast(0L)
            return ((remainingMs + 30_000L) / 60_000L).toInt().coerceAtLeast(1)
        }

    val remainingLabel: String?
        get() = remainingMinutes?.let { "${formatMinutes(it)} left" }

    val heroMetaLine: String
        get() = listOfNotNull(
            year?.takeIf { it > 0 }?.toString(),
            contentRating?.takeIf { it.isNotBlank() },
            title.takeIf { isSeason && it.isNotBlank() },
            episodeCode,
            remainingLabel,
        ).joinToString(" · ")
}

@Immutable
@Serializable
enum class CardStyle {
    LANDSCAPE_16_9,
    POSTER_2_3,
}

@Immutable
@Serializable
data class MediaRow(
    val id: String,
    val title: String,
    val cardStyle: CardStyle,
    val items: List<MediaItem>,
)

fun parsePinResponse(json: String): PlexPinResponse =
    PlexJson.decodeFromString(PlexPinResponse.serializer(), json)

fun parseServerResources(json: String, fallbackToken: String = ""): List<PlexServer> {
    val resources = PlexJson.decodeFromString<List<PlexResourceDto>>(json)
    return resources
        .filter { it.providesServer() }
        .mapNotNull { resource ->
            val token = resource.accessToken?.takeIf { it.isNotBlank() }
                ?: fallbackToken.takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val validConnections = resource.connections.filter { it.uri.isNotBlank() }
            if (validConnections.isEmpty()) return@mapNotNull null
            PlexServer(
                id = resource.clientIdentifier.ifBlank { resource.name },
                name = resource.name.ifBlank { "Plex Server" },
                accessToken = token,
                owned = resource.owned,
                connections = validConnections,
                sourceTitle = resource.sourceTitle?.takeIf { it.isNotBlank() },
            )
        }
}

private fun extractMetadata(container: PlexMediaContainerDto?): List<PlexMetadataDto> {
    if (container == null) return emptyList()
    val rawItems = if (container.metadata.isNotEmpty()) {
        container.metadata
    } else {
        container.hubs.flatMap { it.metadata }
    }
    return rawItems.filter { it.ratingKey.isNotBlank() }
}

fun parseMetadataContainer(json: String): List<PlexMetadataDto> =
    extractMetadata(PlexJson.decodeFromString(PlexMediaContainerEnvelope.serializer(), json).mediaContainer)

@OptIn(ExperimentalSerializationApi::class)
fun parseMetadataContainer(stream: InputStream): List<PlexMetadataDto> =
    extractMetadata(PlexJson.decodeFromStream(PlexMediaContainerEnvelope.serializer(), stream).mediaContainer)

fun parseMediaContainer(json: String): List<MediaItem> =
    parseMetadataContainer(json)
        .filter { it.title.isNotBlank() || !it.grandparentTitle.isNullOrBlank() }
        .map { it.toMediaItem() }

fun parseMediaContainer(stream: InputStream): List<MediaItem> =
    parseMetadataContainer(stream)
        .filter { it.title.isNotBlank() || !it.grandparentTitle.isNullOrBlank() }
        .map { it.toMediaItem() }

private fun extractLibrarySections(container: PlexMediaContainerDto?): List<LibrarySection> {
    if (container == null) throw java.io.IOException("Plex did not return library sections")
    return container.directories
        .filter { it.key.isNotBlank() && it.title.isNotBlank() && it.hidden == 0 }
        .map {
            val stamp = if (it.contentChangedAt != null || it.updatedAt != null || it.scannedAt != null) {
                "${it.contentChangedAt ?: ""}:${it.updatedAt ?: ""}:${it.scannedAt ?: ""}"
            } else {
                null
            }
            LibrarySection(id = it.key, title = it.title, type = it.type.orEmpty(), changeStamp = stamp)
        }
}

fun parseLibrarySections(json: String): List<LibrarySection> =
    extractLibrarySections(PlexJson.decodeFromString(PlexMediaContainerEnvelope.serializer(), json).mediaContainer)

@OptIn(ExperimentalSerializationApi::class)
fun parseLibrarySections(stream: InputStream): List<LibrarySection> =
    extractLibrarySections(PlexJson.decodeFromStream(PlexMediaContainerEnvelope.serializer(), stream).mediaContainer)

private fun extractLibraryGenres(container: PlexMediaContainerDto?): List<LibraryGenre> {
    if (container == null) return emptyList()
    return container.directories
        .filter { it.key.isNotBlank() && it.title.isNotBlank() }
        .map { LibraryGenre(id = it.key, title = it.title) }
}

fun parseLibraryGenres(json: String): List<LibraryGenre> =
    extractLibraryGenres(PlexJson.decodeFromString(PlexMediaContainerEnvelope.serializer(), json).mediaContainer)

@OptIn(ExperimentalSerializationApi::class)
fun parseLibraryGenres(stream: InputStream): List<LibraryGenre> =
    extractLibraryGenres(PlexJson.decodeFromStream(PlexMediaContainerEnvelope.serializer(), stream).mediaContainer)

private val LIBRARY_VIDEO_TYPES = setOf("movie", "show", "episode")

private fun extractLibrarySearchHubs(container: PlexMediaContainerDto?): List<MediaItem> {
    if (container == null) return emptyList()
    return container.hubs
        .filter { hub ->
            val hubType = hub.type?.lowercase()
            hubType == null || hubType in LIBRARY_VIDEO_TYPES
        }
        .flatMap { it.metadata }
        .filter { dto ->
            dto.ratingKey.isNotBlank() &&
                dto.type.lowercase() in LIBRARY_VIDEO_TYPES &&
                (dto.title.isNotBlank() || !dto.grandparentTitle.isNullOrBlank())
        }
        .map { it.toMediaItem() }
}

fun parseLibrarySearchHubs(json: String): List<MediaItem> =
    extractLibrarySearchHubs(PlexJson.decodeFromString(PlexMediaContainerEnvelope.serializer(), json).mediaContainer)

@OptIn(ExperimentalSerializationApi::class)
fun parseLibrarySearchHubs(stream: InputStream): List<MediaItem> =
    extractLibrarySearchHubs(PlexJson.decodeFromStream(PlexMediaContainerEnvelope.serializer(), stream).mediaContainer)

@Serializable
private data class PlexIndexContainerEnvelope(
    @SerialName("MediaContainer")
    val mediaContainer: PlexIndexContainerDto? = null,
)

@Serializable
private data class PlexIndexContainerDto(
    val size: Int? = null,
    val totalSize: Int? = null,
    val offset: Int? = null,
    @SerialName("Metadata")
    val metadata: List<PlexIndexMetadataDto> = emptyList(),
)

@Serializable
private data class PlexIndexMetadataDto(
    val ratingKey: String = "",
    val guid: String? = null,
    val addedAt: Long? = null,
)

fun parseLibraryGuidIndex(json: String): Map<String, LibraryIndexEntry> {
    val container = PlexJson.decodeFromString(PlexIndexContainerEnvelope.serializer(), json).mediaContainer
        ?: return emptyMap()
    return toLibraryGuidIndex(container)
}

fun parseLibraryGuidIndex(stream: InputStream): Map<String, LibraryIndexEntry> =
    parseSectionIndex(stream).entries

internal data class SectionIndex(val entries: Map<String, LibraryIndexEntry>, val complete: Boolean)

@OptIn(ExperimentalSerializationApi::class)
internal fun parseSectionIndex(stream: InputStream): SectionIndex {
    val container = PlexJson.decodeFromStream<PlexIndexContainerEnvelope>(stream).mediaContainer
        ?: return SectionIndex(emptyMap(), false)
    val count = container.metadata.size
    val coversSection = (container.offset ?: 0) == 0 &&
        (container.size == null || container.size == count) &&
        (container.totalSize?.let { it == count } ?: (container.size == count))
    val keysPresent = container.metadata.all { !it.guid.isNullOrBlank() && it.ratingKey.isNotBlank() }
    return SectionIndex(toLibraryGuidIndex(container), coversSection && keysPresent)
}

private fun toLibraryGuidIndex(container: PlexIndexContainerDto): Map<String, LibraryIndexEntry> {
    val result = LinkedHashMap<String, LibraryIndexEntry>(container.metadata.size)
    for (item in container.metadata) {
        val guid = item.guid?.trim()?.takeIf { it.isNotEmpty() } ?: continue
        val key = item.ratingKey.trim().takeIf { it.isNotEmpty() } ?: continue
        result[guid] = LibraryIndexEntry(ratingKey = key, addedAt = item.addedAt)
    }
    return result
}

fun PlexMetadataDto.toMediaItem(
    availability: MediaAvailability = MediaAvailability.InLibrary(ratingKey),
    onWatchlist: Boolean = false,
): MediaItem {
    val isEp = type.equals("episode", ignoreCase = true)
    val isSeason = type.equals("season", ignoreCase = true)
    val artCandidate = art?.takeIf { it.isNotBlank() }
        ?: grandparentArt?.takeIf { it.isNotBlank() }
        ?: thumb?.takeIf { it.isNotBlank() }
    val landscapeCandidate = if (isEp) {
        thumb?.takeIf { it.isNotBlank() }
            ?: art?.takeIf { it.isNotBlank() }
            ?: grandparentArt?.takeIf { it.isNotBlank() }
    } else {
        art?.takeIf { it.isNotBlank() }
            ?: grandparentArt?.takeIf { it.isNotBlank() }
            ?: thumb?.takeIf { it.isNotBlank() }
    }
    val posterCandidate = if (isEp) {
        grandparentThumb?.takeIf { it.isNotBlank() }
            ?: parentThumb?.takeIf { it.isNotBlank() }
            ?: thumb?.takeIf { it.isNotBlank() }
    } else {
        thumb?.takeIf { it.isNotBlank() }
            ?: parentThumb?.takeIf { it.isNotBlank() }
            ?: grandparentThumb?.takeIf { it.isNotBlank() }
    }
    return MediaItem(
        ratingKey = ratingKey,
        type = type,
        title = title,
        showTitle = (if (isSeason) parentTitle else grandparentTitle)?.takeIf { it.isNotBlank() },
        summary = summary.orEmpty().trim(),
        year = year,
        contentRating = contentRating?.takeIf { it.isNotBlank() },
        seasonNumber = parentIndex,
        episodeNumber = index,
        durationMs = (duration ?: 0L).coerceAtLeast(0L),
        viewOffsetMs = (viewOffset ?: 0L).coerceAtLeast(0L),
        artPath = artCandidate,
        landscapePath = landscapeCandidate,
        posterPath = posterCandidate,
        grandparentRatingKey = if (isSeason) parentRatingKey else grandparentRatingKey,
        guid = guid?.trim()?.takeIf { it.isNotEmpty() },
        availability = availability,
        onWatchlist = onWatchlist,
        grandparentGuid = (if (isSeason) parentGuid ?: grandparentGuid else grandparentGuid)
            ?.trim()?.takeIf { it.isNotEmpty() },
        genres = genres.mapNotNull { it.tag.trim().takeIf(String::isNotEmpty) },
        libraryAddedAt = if (availability is MediaAvailability.InLibrary) addedAt else null,
        originallyAvailableAt = originallyAvailableAt?.trim()?.takeIf { it.isNotEmpty() },
        parentRatingKey = parentRatingKey,
        viewCount = viewCount,
        leafCount = leafCount,
        viewedLeafCount = viewedLeafCount,
        childCount = childCount,
        clearLogoPath = clearLogoPath,
        rating = rating,
        audienceRating = audienceRating,
        ratingImage = ratingImage,
        audienceRatingImage = audienceRatingImage,
        tagline = tagline,
        studio = studio,
        watchlistedAt = watchlistedAt ?: userState?.watchlistedAt,
    )
}

fun buildTranscodePhotoUrl(
    serverBaseUrl: String,
    imagePath: String?,
    accessToken: String,
    width: Int,
    height: Int,
): String? {
    if (imagePath.isNullOrBlank()) return null
    val trimmedPath = imagePath.trim()
    if (trimmedPath.startsWith("http://", ignoreCase = true) ||
        trimmedPath.startsWith("https://", ignoreCase = true)
    ) {
        return resizeAbsolutePhotoUrl(trimmedPath, width)
    }
    if (serverBaseUrl.isBlank()) return null
    val base = serverBaseUrl.trimEnd('/')
    val normalizedPath = if (trimmedPath.startsWith("/")) trimmedPath else "/$trimmedPath"
    val encodedPath = URLEncoder.encode(normalizedPath, Charsets.UTF_8.name())
    val encodedToken = URLEncoder.encode(accessToken, Charsets.UTF_8.name())
    return "$base/photo/:/transcode?width=$width&height=$height&minSize=1&upscale=0&url=$encodedPath&X-Plex-Token=$encodedToken"
}

private const val TMDB_ORIGINAL_PREFIX = "/t/p/original/"

private fun resizeAbsolutePhotoUrl(rawUrl: String, width: Int): String {
    if (width <= 0) return rawUrl
    val parsed = rawUrl.toHttpUrlOrNull() ?: return rawUrl
    if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return rawUrl
    if (parsed.queryParameterNames.any { it.equals("X-Plex-Token", ignoreCase = true) }) return rawUrl

    return when (parsed.host.lowercase()) {
        "image.tmdb.org" -> {
            val token = tmdbSizeToken(width) ?: return rawUrl
            if (!parsed.encodedPath.startsWith(TMDB_ORIGINAL_PREFIX)) return rawUrl
            val resizedPath = "/t/p/$token/${parsed.encodedPath.removePrefix(TMDB_ORIGINAL_PREFIX)}"
            parsed.newBuilder().encodedPath(resizedPath).build().toString()
        }
        "metadata-static.plex.tv" -> {
            val token = plexImageSizeToken(width) ?: return rawUrl
            val encodedOriginal = URLEncoder.encode(rawUrl, Charsets.UTF_8.name()).replace("+", "%20")
            "https://images.plex.tv/photo?size=$token&scale=1&url=$encodedOriginal"
        }
        else -> rawUrl
    }
}

private fun tmdbSizeToken(width: Int): String? = when {
    width <= 185 -> "w185"
    width <= 342 -> "w342"
    width <= 500 -> "w500"
    width <= 780 -> "w780"
    width <= 1280 -> "w1280"
    else -> null
}

private fun plexImageSizeToken(width: Int): String? = when {
    width <= 360 -> "medium-360"
    width <= 480 -> "large-480"
    width <= 720 -> "large-720"
    width <= 1280 -> "large-1280"
    else -> null
}

/** 52 -> "52 min", 143 -> "2h 23m". */
fun formatMinutes(minutes: Int): String =
    if (minutes < 60) "$minutes min" else "${minutes / 60}h ${minutes % 60}m"

internal fun deriveShowProgress(type: String, viewed: Int?, total: Int?): ShowProgress? =
    if ((type == "show" || type == "season") && total != null && total > 0) {
        ShowProgress((viewed ?: 0).coerceIn(0, total), total)
    } else null

internal fun deriveWatchState(offset: Long?, duration: Long?, viewCount: Int?, progress: ShowProgress?): WatchState =
    when {
        offset != null && offset > 0 -> WatchState.InProgress(offset, duration?.takeIf { it > 0 })
        progress != null -> if (progress.viewed == progress.total) WatchState.Watched else WatchState.Unwatched
        (viewCount ?: 0) > 0 -> WatchState.Watched
        else -> WatchState.Unwatched
    }
