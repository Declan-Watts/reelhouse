package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Immutable
internal data class WatchlistContents(val items: List<MediaItem>, val complete: Boolean)

internal fun orderSavedTitles(items: List<MediaItem>): List<MediaItem> =
    if (items.all { it.watchlistedAt == null }) items
    else items.sortedByDescending { it.watchlistedAt ?: Long.MIN_VALUE }

/** One app-scoped Discover cache. An older fetch is merged under writes made while it was in flight. */
class WatchlistStore internal constructor(
    private val scope: CoroutineScope,
    private val currentSession: suspend () -> CatalogSession,
    private val api: PlexDiscoverApi,
    private val clock: () -> Long,
    private val ttlMs: Long,
) {
    private data class Change(val version: Long, val item: MediaItem?)
    private val lock = Any()
    private val writes = Mutex()
    private val mutableState = MutableStateFlow(WatchlistSnapshot())
    val state = mutableState.asStateFlow()

    private var session: CatalogSession? = null
    private var epoch = 0L
    private var version = 0L
    private var raw = emptyList<MediaItem>()
    private var complete = false
    private var fetchedAt: Long? = null
    private var fetching: Deferred<WatchlistSnapshot>? = null
    private val changes = LinkedHashMap<String, Change>()
    private val knownAbsent = mutableSetOf<String>()
    private var hidden = emptySet<String>()

    internal fun peek(active: CatalogSession): WatchlistSnapshot = synchronized(lock) {
        if (session?.let { sameScope(it, active) } == true) state.value else WatchlistSnapshot()
    }

    suspend fun refresh(): WatchlistSnapshot = read(currentSession(), force = true)

    suspend fun membership(key: String): Membership {
        val normalized = key.trim()
        if (normalized.isEmpty()) return Membership.Unknown
        val active = catalogResult { currentSession() }.getOrNull() ?: return Membership.Unknown
        return try {
            read(active).membership(normalized)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            synchronized(lock) { if (session?.let { sameScope(it, active) } == true) state.value.membership(normalized) else Membership.Unknown }
        }
    }

    suspend fun add(item: MediaItem) = write(currentSession(), item, add = true)

    internal suspend fun remove(active: CatalogSession, item: MediaItem) = write(active, item, add = false)

    internal suspend fun read(active: CatalogSession, force: Boolean = false): WatchlistSnapshot {
        val task = synchronized(lock) {
            selectScope(active)
            val last = fetchedAt
            if (!force && last != null && clock() - last < ttlMs) return state.value
            fetching ?: run {
                val generation = epoch
                val begunAt = version
                scope.async(start = CoroutineStart.LAZY) { fetch(active, generation, begunAt) }.also { fetching = it }
            }
        }
        return task.await()
    }

    private suspend fun fetch(active: CatalogSession, generation: Long, begunAt: Long): WatchlistSnapshot {
        try {
            val result = api.fetchWatchlistContents(active.authToken, active.clientId)
            return synchronized(lock) {
                if (generation != epoch) throw CancellationException("Watchlist session changed")
                var merged = result.items
                for ((key, change) in changes.entries.sortedBy { it.value.version }) {
                    if (change.version > begunAt) merged = applyChange(merged, key, change.item)
                }
                changes.clear()
                if (result.complete) knownAbsent.clear()
                raw = merged
                complete = result.complete
                fetchedAt = clock()
                publish()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return synchronized(lock) {
                if (generation != epoch) throw CancellationException("Watchlist session changed")
                complete = false
                if (fetchedAt == null && raw.isEmpty()) throw error
                fetchedAt = null
                publish()
            }
        } finally {
            synchronized(lock) {
                if (generation == epoch) fetching = null
            }
        }
    }

    private suspend fun write(active: CatalogSession, item: MediaItem, add: Boolean) = writes.withLock {
        val key = requireNotNull(item.discoverRatingKey) { "Item does not have a Plex Discover ratingKey" }
        val latest = currentSession()
        if (!sameScope(latest, active)) throw CancellationException("Watchlist session changed")
        val generation = synchronized(lock) {
            selectScope(latest)
            epoch
        }
        if (add) api.addToWatchlist(latest.authToken, latest.clientId, key)
        else api.removeFromWatchlist(latest.authToken, latest.clientId, key)
        synchronized(lock) {
            if (generation != epoch) return@synchronized
            val saved = if (add) item.copy(onWatchlist = true, watchlistedAt = clock() / 1000) else null
            if (saved == null) knownAbsent.add(key) else knownAbsent.remove(key)
            raw = applyChange(raw, key, saved)
            if (fetching != null) changes[key] = Change(version + 1, saved)
            publish()
        }
        Unit
    }

    internal fun setHidden(keys: Set<String>) = synchronized(lock) {
        if (hidden != keys) {
            hidden = keys
            publish()
        }
    }

    internal fun reset() = synchronized(lock) {
        resetCache()
        session = null
        hidden = emptySet()
        publish()
    }

    private fun selectScope(active: CatalogSession) {
        if (session?.let { sameScope(it, active) } != true) {
            resetCache()
            session = active
            publish()
        }
    }

    private fun resetCache() {
        epoch += 1
        fetching?.cancel()
        fetching = null
        fetchedAt = null
        raw = emptyList()
        complete = false
        changes.clear()
        knownAbsent.clear()
    }

    private fun publish(): WatchlistSnapshot {
        val visible = raw.filterNot { it.discoverRatingKey in hidden }
        return WatchlistSnapshot(++version, visible, complete, knownAbsent + hidden).also {
            mutableState.value = it
        }
    }

    private fun applyChange(items: List<MediaItem>, key: String, item: MediaItem?): List<MediaItem> {
        val remaining = items.filterNot { it.discoverRatingKey == key }
        return if (item == null) remaining else listOf(item) + remaining
    }
}
