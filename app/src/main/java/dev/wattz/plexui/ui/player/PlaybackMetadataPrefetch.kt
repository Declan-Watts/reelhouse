package dev.wattz.plexui.ui.player

import android.os.SystemClock
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.SelectedServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/** One short-lived metadata result from the focused Play or Resume action. Main thread only. */
internal object PlaybackMetadataPrefetch {
    data class Entry(
        val server: SelectedServer,
        val clientId: String,
        val item: PlexMetadataDto,
        val codecs: DeviceCodecs?,
        val expiresAt: Long,
    )
    private var ready: Entry? = null

    suspend fun warm(app: PlexUiApp, server: SelectedServer, ratingKey: String) {
        if (ready?.matches(server, ratingKey) == true) return
        try {
            playbackCleanup.awaitMetadata(server.id, ratingKey)
            val clientId = app.sessionStore.getOrCreateClientId()
            ready = coroutineScope {
                val codecs = async(Dispatchers.Default) { runCatching { DeviceCodecs.snapshot(app) }.getOrNull() }
                val item = app.plexServerApi.fetchMetadata(server, clientId, ratingKey, includePlaybackDetails = true)
                Entry(server, clientId, item, codecs.await(), SystemClock.elapsedRealtime() + 15_000)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The player retries through the normal metadata request if this prefetch fails.
        }
    }

    fun take(server: SelectedServer, ratingKey: String): Entry? {
        val entry = ready
        ready = null
        return entry?.takeIf { it.matches(server, ratingKey) }
    }

    fun discard(server: SelectedServer, ratingKey: String) {
        if (ready?.matches(server, ratingKey) == true) ready = null
    }

    private fun Entry.matches(server: SelectedServer, ratingKey: String) =
        this.server == server && item.ratingKey == ratingKey && SystemClock.elapsedRealtime() < expiresAt
}
