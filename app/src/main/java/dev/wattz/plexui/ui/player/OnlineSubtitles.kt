package dev.wattz.plexui.ui.player

import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.BuildConfig
import dev.wattz.plexui.data.PlexJson
import dev.wattz.plexui.data.SelectedServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class OnlineSubtitle(
    val key: String,
    val title: String? = null,
    val displayTitle: String? = null,
    val providerTitle: String? = null,
    val format: String? = null,
) {
    val label: String get() = title?.takeIf { it.isNotBlank() } ?: displayTitle ?: "Subtitle"
    val detail: String get() = listOfNotNull(providerTitle, format?.uppercase()).joinToString(" · ")
}

@Serializable
private data class SubtitleResults(@SerialName("MediaContainer") val container: SubtitleContainer)

@Serializable
private data class SubtitleContainer(@SerialName("Stream") val streams: List<OnlineSubtitle> = emptyList())

internal class OnlineSubtitles(
    private val app: PlexUiApp,
    private val server: SelectedServer,
    private val clientId: String,
    private val ratingKey: String,
) {
    suspend fun search(language: String): List<OnlineSubtitle> {
        val body = app.plexServerApi.requestOnlineSubtitles(server, clientId, ratingKey, language = language)
        return PlexJson.decodeFromString<SubtitleResults>(body).container.streams
            .filter { it.key.isNotBlank() }.distinctBy { it.key }
    }

    suspend fun download(result: OnlineSubtitle): Boolean {
        if (BuildConfig.DEBUG && app.dryRunWrites) {
            android.util.Log.i("ReelhouseWrite", "PUT /library/metadata/$ratingKey/subtitles")
            return false
        }
        app.plexServerApi.requestOnlineSubtitles(server, clientId, ratingKey, subtitleKey = result.key)
        return true
    }
}


internal enum class SubtitleRefresh { ADDED, PENDING, FAILED }

internal suspend fun pollSubtitleTracks(
    previousTrackIds: Set<Long>,
    refresh: suspend () -> Set<Long>,
): SubtitleRefresh {
    var refreshed = false
    for (wait in listOf(300L, 600L, 1_200L, 2_000L)) {
        delay(wait)
        try {
            val trackIds = refresh()
            if (trackIds.any { it !in previousTrackIds }) return SubtitleRefresh.ADDED
            refreshed = true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The import was accepted. Keep polling independently of individual refresh failures.
        }
    }
    return if (refreshed) SubtitleRefresh.PENDING else SubtitleRefresh.FAILED
}
