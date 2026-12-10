package dev.wattz.plexui.data.tmdb

import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.executeCancellable
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException
import java.time.LocalDate

/**
 * TMDB discover client. A blank token means the feature is off and callers show nothing.
 * The token goes only into the Authorization header, never into URLs or logs.
 */
class TmdbApi(
    private val httpClient: OkHttpClient,
    private val token: String,
    private val baseUrl: String = "https://api.themoviedb.org/3/",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    val enabled: Boolean get() = token.isNotBlank()

    private val cache = object : LinkedHashMap<String, Pair<Long, TmdbPage>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, TmdbPage>>) = size > CACHE_SIZE
    }

    suspend fun discover(
        kind: TmdbKind,
        filter: TmdbFilter,
        sort: TmdbSort,
        page: Int,
        today: LocalDate = LocalDate.now(),
    ): TmdbPage {
        if (!enabled) throw IOException("TMDB is off")
        val url = baseUrl.toHttpUrl().newBuilder().addPathSegments("discover/${kind.path}").apply {
            tmdbDiscoverQuery(kind, filter, sort, page, today).forEach { (name, value) -> addQueryParameter(name, value) }
        }.build()
        val cacheKey = url.toString()
        synchronized(cache) {
            cache[cacheKey]?.takeIf { clock() - it.first < CACHE_TTL_MS }?.let { return it.second }
        }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()
        val result = httpClient.executeCancellable(request, callTimeoutMs = TIMEOUT_MS) { response ->
            if (!response.isSuccessful) throw IOException("TMDB returned HTTP ${response.code}")
            val stream = response.body?.byteStream() ?: ByteArrayInputStream("{}".toByteArray())
            parseTmdbPage(stream, kind)
        }
        synchronized(cache) { cache[cacheKey] = clock() to result }
        return result
    }

    /** Clears cached TMDB discover pages under OS memory pressure. */
    fun trimMemory() {
        synchronized(cache) { cache.clear() }
    }

    private companion object {
        const val CACHE_SIZE = 60
        const val CACHE_TTL_MS = 10 * 60_000L
        const val TIMEOUT_MS = 6_000L
    }
}

/** Plex title to open for a card: the server copy, else the best Plex search match, else null. */
suspend fun resolveTmdbCard(catalog: CatalogRepository, card: TmdbCard): MediaItem? =
    card.libraryItem() ?: catalogResult { catalog.search(card.title.title) }.getOrNull()
        ?.let { bestTmdbMatch(card.title, it) }
