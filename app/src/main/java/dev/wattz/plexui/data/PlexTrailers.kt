package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import okhttp3.HttpUrl
import java.io.InputStream

internal enum class TrailerFormat { HLS, MP4 }

@Immutable
internal data class TrailerClip(val url: HttpUrl, val format: TrailerFormat)

@Immutable
internal data class TrailerTarget(val discoverId: String?, val showRatingKey: String? = null)

internal fun MediaItem.trailerTarget(): TrailerTarget =
    if (isEpisode || isSeason) {
        TrailerTarget(
            discoverId = extractDiscoverRatingKey(grandparentGuid?.takeIf { it.startsWith("plex://show/") }),
            showRatingKey = detailRatingKey.takeIf { isInLibrary && !grandparentRatingKey.isNullOrBlank() },
        )
    } else {
        TrailerTarget(discoverRatingKey)
    }

// Provider clips use opaque part and stream IDs. The library DTOs expect numeric IDs.
@Serializable
private class TrailerEnvelope(@SerialName("MediaContainer") val container: TrailerContainer? = null)

@Serializable
private class TrailerContainer(@SerialName("Metadata") val extras: List<TrailerExtra> = emptyList())

@Serializable
private class TrailerExtra(
    val type: String? = null,
    val subtype: String? = null,
    @SerialName("Media") val media: List<TrailerMedia> = emptyList(),
)

@Serializable
private class TrailerMedia(
    val protocol: String? = null,
    val container: String? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    @SerialName("Part") val parts: List<TrailerPart> = emptyList(),
)

@Serializable
private class TrailerPart(val key: String = "", val container: String? = null)

internal fun selectTrailerPart(
    json: String,
    format: TrailerFormat,
    isUsable: (String) -> Boolean = { it.startsWith('/') && !it.startsWith("//") },
): String? = selectTrailerPart(PlexJson.decodeFromString<TrailerEnvelope>(json), format, isUsable)

@OptIn(ExperimentalSerializationApi::class)
internal fun selectTrailerPart(
    stream: InputStream,
    format: TrailerFormat,
    isUsable: (String) -> Boolean = { it.startsWith('/') && !it.startsWith("//") },
): String? = selectTrailerPart(PlexJson.decodeFromStream<TrailerEnvelope>(stream), format, isUsable)

private fun selectTrailerPart(
    envelope: TrailerEnvelope,
    format: TrailerFormat,
    isUsable: (String) -> Boolean,
): String? {
    val items = envelope.container?.extras.orEmpty()
    val trailers = items.filter { it.type == "clip" && it.subtype == "trailer" }.flatMap { it.media }
    return when (format) {
        TrailerFormat.HLS -> trailers
            .filter { it.protocol.equals("hls", ignoreCase = true) }
            .sortedByDescending { media ->
                val video = media.videoCodec.orEmpty().lowercase()
                val audio = media.audioCodec.orEmpty().lowercase()
                (video == "h264" || video.startsWith("avc")) && (audio == "aac" || audio.startsWith("mp4a"))
            }
            .firstNotNullOfOrNull { media ->
                val keys = media.parts.map { it.key }.filter(isUsable)
                keys.firstOrNull { it.substringBefore('?').endsWith("/hls.m3u8") } ?: keys.firstOrNull()
            }

        TrailerFormat.MP4 -> trailers.firstNotNullOfOrNull { media ->
            media.parts.firstOrNull { part ->
                isUsable(part.key) && (
                    (part.container ?: media.container).equals("mp4", ignoreCase = true) ||
                    part.key.substringBefore('?').substringAfterLast('/').startsWith("mp4")
                )
            }?.key
        }
    }
}
