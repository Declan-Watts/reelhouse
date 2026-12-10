package dev.wattz.plexui.ui.player

import android.content.Context
import androidx.core.content.edit
import dev.wattz.plexui.data.SelectedServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class PlaybackCleanup(private val scope: CoroutineScope) {
    private var pending: Job? = null

    private val pendingByItem = mutableMapOf<Pair<String, String>, Job>()

    fun enqueue(item: Pair<String, String>? = null, cleanup: suspend () -> Unit) {
        val previous = pending
        val job = scope.launch {
            previous?.join()
            try {
                cleanup()
            } finally {
                if (item != null && pendingByItem[item] === coroutineContext[Job]) pendingByItem.remove(item)
            }
        }
        pending = job
        if (item != null && !job.isCompleted) pendingByItem[item] = job
    }

    // Snapshot these on Main before the startup jobs dispatch off the UI thread.
    fun pendingMetadata(serverId: String, ratingKey: String): Job? = pendingByItem[serverId to ratingKey]
    fun pendingStop(): Job? = pending

    suspend fun awaitMetadata(serverId: String, ratingKey: String) {
        pendingMetadata(serverId, ratingKey)?.join()
    }

    suspend fun awaitPrevious() {
        pending?.join()
    }
}

internal val playbackCleanup = PlaybackCleanup(CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))

private const val MaxRememberedTranscodes = 10

internal class RememberedTranscodes(context: Context) {
    private val appContext = context.applicationContext
    // Lazy so constructing PlaybackLaunch on Main during Play click never blocks on SharedPreferences disk I/O.
    private val preferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext.getSharedPreferences("playback-transcodes", Context.MODE_PRIVATE)
    }

    suspend fun forServer(server: SelectedServer): List<String> = withContext(Dispatchers.IO) {
        preferences.all.filterValues { (it as? String)?.substringAfter(':') == server.id }.keys.toList()
    }

    suspend fun remember(server: SelectedServer, sessionId: String) = withContext(Dispatchers.IO) {
        val existing = preferences.all
        // The record must reach disk before Plex can allocate the transcode.
        preferences.edit(commit = true) {
            existing.entries.sortedBy { (it.value as? String)?.substringBefore(':')?.toLongOrNull() }
                .take((existing.size + 1 - MaxRememberedTranscodes).coerceAtLeast(0))
                .forEach { remove(it.key) }
            putString(sessionId, "${System.currentTimeMillis()}:${server.id}")
        }
    }

    fun forget(sessionId: String) {
        preferences.edit { remove(sessionId) }
    }
}
