package dev.wattz.plexui.data.watchnext

import android.annotation.SuppressLint
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.TvContractCompat.WatchNextPrograms
import androidx.tvprovider.media.tv.WatchNextProgram
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.io.File

internal const val WATCH_NEXT_ART_DIR = "watchnext"

/**
 * Mirrors Plex Continue Watching into the Google TV "Continue watching" row (Watch Next).
 * Home publishes the row it loaded; playback stop refetches it. Everything runs off the main
 * thread, one sync at a time, and quietly does nothing on devices without a TV provider.
 */
internal object WatchNext {
    @Volatile private var publisher: WatchNextPublisher? = null

    fun install(app: PlexUiApp) {
        if (publisher == null) {
            synchronized(this) {
                if (publisher == null) publisher = WatchNextPublisher(app)
            }
        }
    }

    fun publish(server: SelectedServer, items: List<MediaItem>) {
        publisher?.publish(server, items)
    }

    /** After playback: wait for the stop report, then publish Plex's fresh Continue Watching. */
    fun refreshAfter(server: SelectedServer, awaitStopped: suspend () -> Unit) {
        publisher?.refreshAfter(server, awaitStopped)
    }

    /** Sign out: remove every program we published. */
    fun clear() {
        publisher?.clear()
    }
}

internal class WatchNextPublisher(private val app: PlexUiApp) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val prefs by lazy { app.getSharedPreferences("watch_next", Context.MODE_PRIVATE) }
    private val artDir by lazy { File(app.filesDir, WATCH_NEXT_ART_DIR) }

    fun publish(server: SelectedServer, items: List<MediaItem>) {
        val wanted = watchNextEntries(items, server.id)
        scope.launch {
            mutex.withLock { if (isCurrent(server)) sync(server, wanted) }
        }
    }

    fun refreshAfter(server: SelectedServer, awaitStopped: suspend () -> Unit) {
        scope.launch {
            withTimeoutOrNull(STOP_WAIT_MS) { awaitStopped() }
            if (!isCurrent(server)) return@launch
            val result = runCatching {
                app.plexServerApi.fetchContinueWatching(server, app.sessionStore.getOrCreateClientId())
            }
            if (result.isFailure) return@launch
            publish(server, result.getOrNull()?.items.orEmpty())
        }
    }

    fun clear() {
        scope.launch { mutex.withLock { sync(server = null, wanted = emptyList()) } }
    }

    private suspend fun isCurrent(server: SelectedServer): Boolean {
        val session = app.sessionStore.sessionFlow.first()
        return !session.authToken.isNullOrBlank() && session.selectedServer?.id == server.id
    }

    private fun sync(server: SelectedServer?, wanted: List<WatchNextEntry>) {
        val stored = prefs.all.mapNotNull { (key, value) ->
            decodeStoredProgram(value as? String)?.let { key to it }
        }.toMap()
        val plan = planWatchNext(stored, wanted)
        if (plan.inserts.isEmpty() && plan.updates.isEmpty() && plan.deletes.isEmpty()) return
        val kept = stored.toMutableMap()
        val ids = stored.entries.associate { it.value.id to it.key }
        val order = wanted.withIndex().associate { it.value.key to it.index }
        val now = System.currentTimeMillis()
        try {
            val resolver = app.contentResolver
            for (id in plan.deletes) {
                resolver.delete(TvContractCompat.buildWatchNextProgramUri(id), null, null)
                ids[id]?.let(kept::remove)
            }
            val writes: List<Pair<Long?, WatchNextEntry>> = plan.updates + plan.inserts.map { null to it }
            for ((id, entry) in writes) {
                // Plex lists the most recent first; keep that order in the launcher.
                val engagedAt = now - (order[entry.key] ?: 0) * 1_000L
                val art = server?.let { saveArt(it, entry) }
                val values = program(entry, engagedAt, art).toContentValues()
                val updated = id != null &&
                    resolver.update(TvContractCompat.buildWatchNextProgramUri(id), values, null, null) > 0
                // A row the user removed from the launcher is gone: insert it again.
                val newId = if (updated) id else resolver.insert(WatchNextPrograms.CONTENT_URI, values)?.let(ContentUris::parseId)
                // Missing artwork leaves the fingerprint blank, so the next publish tries it again.
                val fingerprint = if (entry.artName != null && art == null) "" else entry.fingerprint
                if (newId != null && newId >= 0) kept[entry.key] = StoredProgram(newId, fingerprint)
                else kept.remove(entry.key)
            }
        } catch (_: Exception) {
            // No TV provider (or it refused us): Watch Next is a bonus, never an error.
        } finally {
            prefs.edit {
                clear()
                kept.forEach { (key, program) -> putString(key, encodeStoredProgram(program)) }
            }
            pruneArt(wanted.mapNotNullTo(HashSet()) { it.artName })
        }
    }

    // The public setters live on tvprovider's library-internal base Builder, which lint misreads as
    // restricted; Google's own Watch Next samples suppress it the same way.
    @SuppressLint("RestrictedApi")
    private fun program(entry: WatchNextEntry, engagedAt: Long, art: Uri?): WatchNextProgram =
        WatchNextProgram.Builder().apply {
            setType(if (entry.episode) WatchNextPrograms.TYPE_TV_EPISODE else WatchNextPrograms.TYPE_MOVIE)
            setWatchNextType(
                if (entry.next) WatchNextPrograms.WATCH_NEXT_TYPE_NEXT else WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
            )
            setTitle(entry.title)
            setDescription(entry.description)
            entry.episodeTitle?.let(::setEpisodeTitle)
            entry.seasonNumber?.let(::setSeasonNumber)
            entry.episodeNumber?.let(::setEpisodeNumber)
            if (entry.durationMs > 0) setDurationMillis(entry.durationMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            setLastPlaybackPositionMillis(entry.positionMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            setLastEngagementTimeUtcMillis(engagedAt)
            setInternalProviderId(entry.key)
            setIntentUri(entry.link.toUri())
            if (art != null) {
                setPosterArtUri(art)
                setPosterArtAspectRatio(
                    if (entry.artWide) WatchNextPrograms.ASPECT_RATIO_16_9 else WatchNextPrograms.ASPECT_RATIO_2_3,
                )
            }
        }.build()

    /**
     * Saves the artwork in app storage and returns a content:// URI from [WatchNextArtProvider], so
     * the launcher never sees a Plex URL or token. The download URL carries the server token: it is
     * never logged, and failures are dropped without their message.
     */
    private fun saveArt(server: SelectedServer, entry: WatchNextEntry): Uri? {
        val name = entry.artName ?: return null
        val file = File(artDir, "$name.jpg")
        if (!file.isFile) {
            val (width, height) = if (entry.artWide) 640 to 360 else 400 to 600
            val url = buildTranscodePhotoUrl(server.baseUrl, entry.artPath, server.accessToken, width, height) ?: return null
            val saved = runCatching {
                app.imageHttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    val body = response.body
                    if (!response.isSuccessful || body == null) return@use false
                    artDir.mkdirs()
                    val partial = File(artDir, "$name.part")
                    partial.outputStream().use { body.byteStream().copyTo(it) }
                    partial.renameTo(file)
                }
            }.getOrDefault(false)
            if (!saved) return null
        }
        return "content://${app.packageName}$WATCH_NEXT_ART_AUTHORITY_SUFFIX/$name".toUri()
    }

    private fun pruneArt(keep: Set<String>) {
        artDir.listFiles()?.forEach { file ->
            if (file.name.removeSuffix(".jpg") !in keep || !file.name.endsWith(".jpg")) file.delete()
        }
    }

    private companion object {
        const val STOP_WAIT_MS = 10_000L
    }
}
