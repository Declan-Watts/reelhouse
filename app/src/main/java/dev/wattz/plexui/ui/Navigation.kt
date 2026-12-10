package dev.wattz.plexui.ui

import android.content.Intent
import android.net.Uri
import dev.wattz.plexui.data.MediaItem
import java.net.URLEncoder

internal const val ROUTE_DETAIL = "detail/{ratingKey}?season={season}&episode={episode}&details={details}"
internal const val ROUTE_TITLE = "title/{discoverKey}"

data class TitleEntry(
    val key: String,
    val seasonKey: String? = null,
    val episodeKey: String? = null,
    val openDetails: Boolean = false,
)

data class PlayRequest(val ratingKey: String, val fromStart: Boolean = false)

internal fun MediaItem.titleEntry(): TitleEntry {
    val itemKey = libraryRatingKey ?: ratingKey
    if (isEpisode) return TitleEntry(detailRatingKey, episodeKey = itemKey)
    if (isSeason) {
        val showKey = parentRatingKey?.takeIf { it.isNotBlank() } ?: detailRatingKey
        return TitleEntry(showKey, seasonKey = itemKey.takeIf { it != showKey })
    }
    return TitleEntry(itemKey)
}

internal fun MediaItem.openRoute(): String {
    val discoverKey = discoverRatingKey
    return if (!isInLibrary && discoverKey != null) {
        "title/${Uri.encode(discoverKey)}"
    } else {
        detailRoute(titleEntry())
    }
}

internal fun detailRoute(entry: TitleEntry): String = buildString {
    append("detail/${Uri.encode(entry.key)}")
    val params = listOfNotNull(
        entry.seasonKey?.let { "season=${Uri.encode(it)}" },
        entry.episodeKey?.let { "episode=${Uri.encode(it)}" },
        "details=true".takeIf { entry.openDetails },
    )
    if (params.isNotEmpty()) append(params.joinToString("&", prefix = "?"))
}

internal fun detailRoute(libraryRatingKey: String): String = detailRoute(TitleEntry(libraryRatingKey))

/** Assistant "search for X on Reelhouse" (Google Play services) uses this action; the query is in "query". */
internal const val GMS_SEARCH_ACTION = "com.google.android.gms.actions.SEARCH_ACTION"
internal const val LINK_QUERY_MAX = 100
private const val TITLE_LINK_PREFIX = "reelhouse://detail/"
private val LINK_KEY = Regex("[A-Za-z0-9]{1,40}")

/** reelhouse://detail/<key>[?episode=<key>]: opens a library title (Watch Next uses it). Null for odd keys. */
internal fun titleLink(entry: TitleEntry): String? {
    if (!LINK_KEY.matches(entry.key) || entry.seasonKey != null) return null
    val episode = entry.episodeKey ?: return TITLE_LINK_PREFIX + entry.key
    return if (LINK_KEY.matches(episode)) "$TITLE_LINK_PREFIX${entry.key}?episode=$episode" else null
}

/**
 * The in-app route for an outside intent, or null (open Home as usual). Strict: only a title link
 * with alphanumeric keys, or a search. Search queries lose control characters and stop at 100 chars.
 */
internal fun appLinkRoute(action: String?, data: String?, query: String?): String? = when (action) {
    Intent.ACTION_VIEW -> titleLinkRoute(data)
    Intent.ACTION_SEARCH, GMS_SEARCH_ACTION -> searchLinkRoute(query)
    else -> null
}

internal fun searchLinkRoute(raw: String?): String {
    val query = raw.orEmpty().filterNot { it.isISOControl() }.trim().take(LINK_QUERY_MAX).trim()
    return if (query.isEmpty()) "search" else "search?q=" + URLEncoder.encode(query, Charsets.UTF_8.name())
}

private fun titleLinkRoute(data: String?): String? {
    if (data == null || !data.startsWith(TITLE_LINK_PREFIX, ignoreCase = true)) return null
    val rest = data.substring(TITLE_LINK_PREFIX.length)
    val key = rest.substringBefore('?')
    if (!LINK_KEY.matches(key)) return null
    val params = rest.substringAfter('?', missingDelimiterValue = "")
    if (params.isEmpty()) return "detail/$key"
    val episode = params.takeIf { it.startsWith("episode=") }?.removePrefix("episode=") ?: return null
    return if (LINK_KEY.matches(episode)) "detail/$key?episode=$episode" else null
}
