package dev.wattz.plexui.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val ARTWORK_KEY_CACHE_SIZE = 512

private val artworkKeyCache = object : LinkedHashMap<String, String>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
        size > ARTWORK_KEY_CACHE_SIZE
}

/** Keeps account partitions and rendition parameters while removing credentials from Coil keys. */
internal fun plexArtworkCacheKey(url: String): String? {
    // Fast-path skip for unsigned public URLs (TMDB, images.plex.tv, metadata-static.plex.tv).
    if (!url.contains("x-plex-token", ignoreCase = true) && '@' !in url) return null
    synchronized(artworkKeyCache) { artworkKeyCache[url]?.let { return it } }
    val parsed = url.toHttpUrlOrNull() ?: return null
    val signed = parsed.queryParameterNames.any { it.equals("X-Plex-Token", ignoreCase = true) } ||
        parsed.query.orEmpty().contains("X-Plex-Token=", ignoreCase = true)
    if (!signed && parsed.username.isEmpty() && parsed.password.isEmpty()) return null
    // Hash the original key so even an embedded, signed source URL cannot escape into cache metadata.
    val key = "plex-art:${parsed.host}:${sha256Hex(url)}"
    synchronized(artworkKeyCache) { artworkKeyCache[url] = key }
    return key
}
