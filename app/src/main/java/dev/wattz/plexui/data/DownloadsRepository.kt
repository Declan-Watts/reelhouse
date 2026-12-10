package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.CacheControl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

/** What the Downloads row and screen show. */
@Immutable
sealed interface DownloadsResult {
    @Immutable
    data class Loaded(val snapshot: DownloadsSnapshot) : DownloadsResult

    /** The relay could not be reached: the TV is away from home, or the relay is down. */
    @Immutable
    data object Away : DownloadsResult

    /** The relay refused this Plex account. */
    @Immutable
    data object Unauthorized : DownloadsResult

    /** Rate limited, plex.tv down, or an unreadable answer. */
    @Immutable
    data object Unavailable : DownloadsResult
}

/** Maps an HTTP status from the relay to a result. Any 2xx is parsed by the caller. */
internal fun downloadsResultForStatus(status: Int): DownloadsResult = when (status) {
    401, 403 -> DownloadsResult.Unauthorized
    502, 504 -> DownloadsResult.Away
    else -> DownloadsResult.Unavailable
}

/** Started: the relay accepted it (202). Busy: someone already tried in the last 10 minutes (429). */
enum class RetryOutcome { Started, Busy, Failed }

internal fun retryOutcomeForStatus(status: Int): RetryOutcome = when (status) {
    in 200..299 -> RetryOutcome.Started
    429 -> RetryOutcome.Busy
    else -> RetryOutcome.Failed
}

/** A Try again call for many ids (a whole show). [count] is how many the relay started, when it says. */
@Immutable
data class RetryResult(val outcome: RetryOutcome, val count: Int? = null)

/** Most ids the relay takes in one Try again call. */
internal const val RETRY_MAX_IDS = 100

/** Reads `{ "count": n }` from a 202 reply; null when it is missing or unreadable. */
internal fun retryCountFrom(body: String): Int? =
    runCatching { PlexJson.parseToJsonElement(body).jsonObject["count"]?.jsonPrimitive?.intOrNull }.getOrNull()

/**
 * Reads the read-only downloads relay on the Plex box. The Plex account token goes only in the
 * X-Plex-Token header; it is never logged. One shared instance keeps the last answer, so the
 * Downloads screen opens on what the Home row already shows.
 */
class DownloadsRepository internal constructor(
    private val client: OkHttpClient,
    baseUrl: String,
    private val callTimeoutMs: Long = 8_000L,
) {
    private val relayBase = baseUrl.trim().trimEnd('/').takeIf { it.isNotEmpty() }
    private val downloadsUrl = relayBase?.let { "$it/v1/downloads".toHttpUrlOrNull() }
    private val retryUrl = relayBase?.let { "$it/v1/downloads/retry".toHttpUrlOrNull() }
    private val _state = MutableStateFlow<DownloadsResult?>(null)
    val state: StateFlow<DownloadsResult?> = _state.asStateFlow()

    private val lock = Mutex()
    private var tokenHash: String? = null
    private var failures = 0
    private var viewerFor: Triple<String, DownloadViewer, Long>? = null

    /** Fetches now. A single failure keeps the last good list on screen; a second one shows it. */
    suspend fun refresh(token: String): DownloadsResult = lock.withLock {
        val hash = sha256Hex(token)
        if (hash != tokenHash) {
            tokenHash = hash
            failures = 0
            viewerFor = null
            _state.value = null
        }
        val result = fetch(token)
        val previous = _state.value
        val shown = if (result !is DownloadsResult.Loaded && previous is DownloadsResult.Loaded &&
            result != DownloadsResult.Unauthorized && ++failures < 2
        ) {
            previous
        } else {
            if (result is DownloadsResult.Loaded) failures = 0
            result
        }
        _state.value = shown
        shown
    }

    private suspend fun fetch(token: String): DownloadsResult {
        val url = downloadsUrl ?: return DownloadsResult.Away
        val request = Request.Builder()
            .url(url)
            .header("X-Plex-Token", token)
            .header("Accept", "application/json")
            .cacheControl(CacheControl.FORCE_NETWORK)
            .get()
            .build()
        return try {
            client.executeCancellable(request, callTimeoutMs) { response ->
                if (!response.isSuccessful) {
                    downloadsResultForStatus(response.code)
                } else {
                    val body = response.body ?: return@executeCancellable DownloadsResult.Unavailable
                    runCatching { DownloadsResult.Loaded(parseDownloads(body.byteStream())) }
                        .getOrDefault(DownloadsResult.Unavailable)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            DownloadsResult.Away
        } catch (_: Exception) {
            DownloadsResult.Unavailable
        }
    }

    /**
     * Asks the relay to try a failed download again (POST /v1/downloads/retry). The token goes only
     * in the X-Plex-Token header. The caller refreshes the list after [RetryOutcome.Started].
     */
    suspend fun retry(token: String, id: String): RetryOutcome =
        postRetry(token, buildJsonObject { put("id", JsonPrimitive(id)) }).outcome

    /** Tries several failed downloads again in one call (a whole show); counts once against the limit. */
    suspend fun retryAll(token: String, ids: List<String>): RetryResult =
        postRetry(token, buildJsonObject { put("ids", JsonArray(ids.take(RETRY_MAX_IDS).map(::JsonPrimitive))) })

    private suspend fun postRetry(token: String, json: JsonObject): RetryResult {
        val url = retryUrl ?: return RetryResult(RetryOutcome.Failed)
        val request = Request.Builder()
            .url(url)
            .header("X-Plex-Token", token)
            .header("Accept", "application/json")
            .post(json.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            client.executeCancellable(request, RETRY_TIMEOUT_MS) { response ->
                val outcome = retryOutcomeForStatus(response.code)
                val count = if (outcome == RetryOutcome.Started) retryCountFrom(response.body?.string().orEmpty()) else null
                RetryResult(outcome, count)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            RetryResult(RetryOutcome.Failed)
        }
    }

    /** The viewer for "Yours", cached per account for two minutes so watchlist changes show up. */
    suspend fun viewer(
        token: String,
        nowMs: Long = System.currentTimeMillis(),
        load: suspend () -> DownloadViewer,
    ): DownloadViewer {
        val hash = sha256Hex(token)
        lock.withLock {
            viewerFor?.takeIf { it.first == hash && nowMs - it.third < VIEWER_TTL_MS }?.let { return it.second }
        }
        val loaded = load()
        lock.withLock { if (tokenHash == null || tokenHash == hash) viewerFor = Triple(hash, loaded, nowMs) }
        return loaded
    }

    companion object {
        /** False when the build has no relay (reelhouse.relayUrl is empty): Downloads stays hidden. */
        val enabled: Boolean = BuildConfig.RELAY_URL.isNotBlank()

        private const val VIEWER_TTL_MS = 2 * 60_000L
        private const val RETRY_TIMEOUT_MS = 15_000L

        @Volatile
        private var shared: DownloadsRepository? = null

        fun shared(client: OkHttpClient): DownloadsRepository =
            shared ?: synchronized(this) {
                shared ?: DownloadsRepository(client, BuildConfig.RELAY_URL).also { shared = it }
            }
    }
}

/**
 * Finds the Plex title for a download (for its poster and where a card opens), like Search does:
 * the viewer's watchlist first, then a Plex search by title. Results are cached per server.
 */
class DownloadArtwork(private val catalog: CatalogRepository) {
    private val cache = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>): Boolean =
            size > MAX_CACHE_ENTRIES
    }
    private val keyLocks = HashMap<String, Mutex>()
    private val searches = Semaphore(2)

    private data class Entry(val match: MediaItem?, val atMs: Long)

    fun peek(serverId: String, item: DownloadItem): MediaItem? =
        synchronized(cache) { cache["$serverId|${item.titleKey}"]?.match }

    /** Clears cached download-to-Plex matches under memory pressure. */
    fun trimMemory() {
        synchronized(cache) {
            cache.clear()
            keyLocks.values.removeAll { !it.isLocked }
        }
    }

    /** A miss is retried after 10 minutes; a ready title without its library match after a minute. */
    private fun cached(key: String, item: DownloadItem, nowMs: Long): Entry? = synchronized(cache) {
        val hit = cache[key] ?: return null
        val age = nowMs - hit.atMs
        when {
            hit.match == null -> hit.takeIf { age < MISS_RETRY_MS }
            item.state == DownloadState.READY && !hit.match.isInLibrary -> hit.takeIf { age < READY_RETRY_MS }
            else -> hit
        }
    }

    suspend fun resolve(
        serverId: String,
        item: DownloadItem,
        watchlist: List<MediaItem>,
        nowMs: Long = System.currentTimeMillis(),
    ): MediaItem? {
        val key = "$serverId|${item.titleKey}"
        cached(key, item, nowMs)?.let { return it.match }
        val keyLock = synchronized(cache) { keyLocks.getOrPut(key) { Mutex() } }
        return keyLock.withLock {
            cached(key, item, nowMs)?.let { return@withLock it.match }
            val fromWatchlist = watchlist.firstOrNull { item.matches(it) }
            val match = if (fromWatchlist != null && (fromWatchlist.isInLibrary || item.state != DownloadState.READY)) {
                fromWatchlist
            } else {
                searches.withPermit {
                    catalogResult { catalog.search(item.title) }.getOrNull()?.let { bestDownloadMatch(item, it) }
                } ?: fromWatchlist
            }
            synchronized(cache) { cache[key] = Entry(match, nowMs) }
            match
        }
    }

    companion object {
        private const val READY_RETRY_MS = 60_000L
        private const val MISS_RETRY_MS = 10 * 60_000L
        internal const val MAX_CACHE_ENTRIES = 100

        @Volatile
        private var shared: Pair<CatalogRepository, DownloadArtwork>? = null

        fun shared(catalog: CatalogRepository): DownloadArtwork =
            shared?.takeIf { it.first === catalog }?.second ?: synchronized(this) {
                shared?.takeIf { it.first === catalog }?.second
                    ?: DownloadArtwork(catalog).also { shared = catalog to it }
            }
    }
}
