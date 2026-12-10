package dev.wattz.plexui.data

import dev.wattz.plexui.data.PlexClientHeaders.addPlexHeaders
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.io.IOException

private val DirectPlayContainers = setOf("mp4", "mkv", "webm", "ts", "mpegts", "mov")

internal fun directPlayPart(
    item: PlexMetadataDto,
    isCodecSupported: (codec: String, streamType: Int) -> Boolean,
): PlexPartDto? {
    val media = item.media.firstOrNull() ?: return null
    val part = media.parts.firstOrNull() ?: return null
    val container = (part.container ?: media.container)?.lowercase()
    if (container !in DirectPlayContainers || !part.key.startsWith('/') || part.key.startsWith("//")) {
        return null
    }

    val video = part.codecFor(streamType = 1, mediaCodec = media.videoCodec) ?: return null
    val audio = part.codecFor(streamType = 2, mediaCodec = media.audioCodec) ?: return null
    return part.takeIf { isCodecSupported(video, 1) && isCodecSupported(audio, 2) }
}

private fun PlexPartDto.codecFor(streamType: Int, mediaCodec: String?): String? {
    val matching = streams.filter { it.streamType == streamType }
    val stream = matching.firstOrNull { it.selected }
        ?: matching.firstOrNull { it.default }
        ?: matching.firstOrNull()
    return (stream?.codec ?: mediaCodec)?.lowercase()
}

internal fun directPlayUrl(server: SelectedServer, part: PlexPartDto): HttpUrl =
    "${server.baseUrl.trimEnd('/')}${part.key}".toHttpUrl().newBuilder()
        .setQueryParameter("X-Plex-Token", server.accessToken)
        .build()

internal enum class PlaybackQuality(
    val label: String,
    val width: Int = 0,
    val height: Int = 0,
    val bitrateKbps: Int = 0,
    val videoQuality: Int = 0,
) {
    ORIGINAL("Original"),
    P1080("1080p (8 Mbps)", 1920, 1080, 8000, 60),
    P720("720p (4 Mbps)", 1280, 720, 4000, 100),
    P480("480p (1.5 Mbps)", 720, 480, 1500, 60),
}

internal fun availableQualities(source: PlexMediaDto?): List<PlaybackQuality> {
    val resolution = source?.videoResolution?.trim()?.lowercase()?.removeSuffix("p")
    val sourceTier = when (resolution) {
        "8k" -> 4320
        "4k" -> 2160
        "2k" -> 1440
        else -> resolution?.toIntOrNull()
    }
    return PlaybackQuality.entries.filter { quality ->
        when {
            quality == PlaybackQuality.ORIGINAL -> true
            sourceTier != null && sourceTier > 0 -> quality.height < sourceTier
            (source?.width ?: 0) > 0 || (source?.height ?: 0) > 0 ->
                (source?.width ?: 0) > quality.width || (source?.height ?: 0) > quality.height
            else -> true
        }
    }
}

internal fun PlexStreamDto.streamLabel(): String {
    val extended = extendedDisplayTitle?.trim()?.removeSurrounding("(", ")")
    val label = listOf(extended, displayTitle, title, language, languageCode)
        .firstNotNullOfOrNull { it?.trim()?.takeIf(String::isNotEmpty) }
        ?: if (streamType == 2) "Audio track" else "Subtitle track"
    return if (streamType == 3 && forced && !label.contains("(Forced)", ignoreCase = true)) {
        "$label (Forced)"
    } else {
        label
    }
}

internal fun transcodeUrl(
    server: SelectedServer,
    clientId: String,
    ratingKey: String,
    positionMs: Long,
    sessionId: String,
    quality: PlaybackQuality = PlaybackQuality.ORIGINAL,
    burnSubtitles: Boolean = false,
    decision: Boolean = false,
    deviceName: String? = null,
): HttpUrl {
    val route = if (decision) "decision" else "start.m3u8"
    return server.endpoint("video/:/transcode/universal/$route")
        .addQueryParameter("path", metadataPath(ratingKey))
        .addQueryParameter("protocol", "hls")
        .addQueryParameter("directPlay", "0")
        .addQueryParameter("directStream", if (quality == PlaybackQuality.ORIGINAL) "1" else "0")
        .addQueryParameter("mediaIndex", "0")
        .addQueryParameter("partIndex", "0")
        .addQueryParameter("offset", (positionMs.coerceAtLeast(0L) / 1_000).toString())
        .addQueryParameter("fastSeek", "1")
        .addQueryParameter("hasMDE", "1")
        .addQueryParameter("session", sessionId)
        .addQueryParameter("X-Plex-Session-Identifier", sessionId)
        .addQueryParameter("X-Plex-Client-Identifier", clientId)
        .addQueryParameter("X-Plex-Product", PlexClientHeaders.PRODUCT)
        .addQueryParameter("X-Plex-Platform", PlexClientHeaders.PLATFORM)
        .apply {
            if (deviceName != null) addQueryParameter("X-Plex-Device-Name", deviceName)
            if (!decision) addQueryParameter("X-Plex-Token", server.accessToken)
            if (quality != PlaybackQuality.ORIGINAL) {
                addQueryParameter("maxVideoBitrate", quality.bitrateKbps.toString())
                addQueryParameter("videoResolution", "${quality.width}x${quality.height}")
                addQueryParameter("videoQuality", quality.videoQuality.toString())
            }
            if (burnSubtitles) addQueryParameter("subtitles", "burn")
        }
        .build()
}

internal class PlaybackRequestException(val status: Int) :
    PlexHttpException(status, ApiTarget.SERVER, "Plex returned HTTP $status")
internal class TranscodeDecisionException : IOException("Plex did not approve the requested stream")

@Serializable
private data class DecisionEnvelope(val MediaContainer: DecisionContainer)

@Serializable
private data class DecisionContainer(
    val generalDecisionCode: Int? = null,
    val transcodeDecisionCode: Int? = null,
)

internal fun validateTranscodeDecision(generalDecisionCode: Int?, transcodeDecisionCode: Int?) {
    val general = generalDecisionCode ?: 0
    val transcode = transcodeDecisionCode ?: 0
    // Plex can reject direct play independently of approving the requested HLS stream.
    if (general >= 2000 || transcode >= 2000 || (general != 1001 && transcode != 1001)) {
        throw TranscodeDecisionException()
    }
}

internal fun requireTranscodeDecision(body: String) {
    val decision = try {
        PlexJson.decodeFromString<DecisionEnvelope>(body).MediaContainer
    } catch (_: IllegalArgumentException) {
        throw TranscodeDecisionException()
    }
    validateTranscodeDecision(decision.generalDecisionCode, decision.transcodeDecisionCode)
}

internal val StartRetryDelaysMs = listOf(500L, 1_500L, 3_500L)
internal val RecoveryDelaysMs = listOf(1_000L, 2_000L, 4_000L)

internal fun isRetryableStartStatus(status: Int): Boolean =
    status in setOf(0, 400, 404, 408, 410, 429) || status >= 500

internal enum class TimelineState(val parameter: String) {
    PLAYING("playing"),
    PAUSED("paused"),
    STOPPED("stopped"),
}

internal fun timelineRequest(
    server: SelectedServer,
    clientId: String,
    deviceName: String,
    sessionId: String,
    ratingKey: String,
    state: TimelineState,
    positionMs: Long,
    durationMs: Long,
): Request = Request.Builder()
    .url(
        server.endpoint(":/timeline")
            .addQueryParameter("ratingKey", ratingKey)
            .addQueryParameter("key", metadataPath(ratingKey))
            .addQueryParameter("state", state.parameter)
            .addQueryParameter("time", positionMs.coerceAtLeast(0L).toString())
            .addQueryParameter("duration", durationMs.coerceAtLeast(0L).toString())
            .build(),
    )
    .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = server.accessToken)
    .header("X-Plex-Session-Identifier", sessionId)
    .build()

internal fun SelectedServer.endpoint(path: String): HttpUrl.Builder =
    baseUrl.toHttpUrl().newBuilder().addPathSegments(path)

private fun metadataPath(ratingKey: String): String = "/library/metadata/$ratingKey"
