package dev.wattz.plexui.ui.search

import androidx.compose.runtime.Immutable

/**
 * S1 in-app letter grid: 6 columns, a to z, 1 to 0, then Space, Delete, Clear (two columns each),
 * then a full-width Voice key (shown only when the TV has a speech recognizer).
 */
internal const val SEARCH_KEY_COLUMNS = 6
internal const val SEARCH_QUERY_MAX = 60

internal enum class SearchKeyKind { Char, Space, Delete, Clear, Voice }

@Immutable
internal data class SearchKey(
    val id: String,
    val kind: SearchKeyKind,
    val span: Int = 1,
)

internal val SEARCH_KEY_ROWS: List<List<SearchKey>> = run {
    val chars = "abcdefghijklmnopqrstuvwxyz1234567890".map { SearchKey(it.toString(), SearchKeyKind.Char) }
    chars.chunked(SEARCH_KEY_COLUMNS) + listOf(
        listOf(
            SearchKey("space", SearchKeyKind.Space, span = 2),
            SearchKey("delete", SearchKeyKind.Delete, span = 2),
            SearchKey("clear", SearchKeyKind.Clear, span = 2),
        ),
    )
}

/** Full-width row under the grid; Right from it goes to the results like the other last keys. */
internal val SEARCH_VOICE_KEY = SearchKey("voice", SearchKeyKind.Voice, span = SEARCH_KEY_COLUMNS)

/** Precomputed row list with the Voice row appended so composition allocates zero outer lists. */
internal val SEARCH_KEY_ROWS_WITH_VOICE: List<List<SearchKey>> =
    SEARCH_KEY_ROWS + listOf(listOf(SEARCH_VOICE_KEY))

/** Precomputed flat key list for initializing focus requesters once. */
internal val ALL_SEARCH_KEYS: List<SearchKey> =
    SEARCH_KEY_ROWS.flatten() + SEARCH_VOICE_KEY

/** Precomputed O(1) lookup set for keys on the right edge of the grid. */
internal val LAST_COLUMN_KEY_IDS: Set<String> = buildSet {
    SEARCH_KEY_ROWS.forEach { row -> row.lastOrNull()?.let { add(it.id) } }
    add(SEARCH_VOICE_KEY.id)
}

/** The rows to draw: the Voice row only when speech input is available. */
internal fun visibleSearchKeyRows(voiceAvailable: Boolean): List<List<SearchKey>> =
    if (voiceAvailable) SEARCH_KEY_ROWS_WITH_VOICE else SEARCH_KEY_ROWS

/** The query from a speech result: the first non-blank match, trimmed and capped. */
internal fun voiceSearchQuery(results: List<String>?): String? =
    results.orEmpty().firstNotNullOfOrNull { result ->
        result.filterNot { it.isISOControl() }.trim().take(SEARCH_QUERY_MAX).trim().takeIf { it.isNotEmpty() }
    }

internal const val SEARCH_FIRST_KEY = "a"

/** The key whose right edge is the grid's right edge: Right from it goes to the results. */
internal fun isLastSearchKeyColumn(key: SearchKey): Boolean =
    key.id in LAST_COLUMN_KEY_IDS

/** The query after pressing [key]. Space never leads or doubles; the query is capped. */
internal fun applySearchKey(query: String, key: SearchKey): String = when (key.kind) {
    SearchKeyKind.Char -> if (query.length >= SEARCH_QUERY_MAX) query else query + key.id
    SearchKeyKind.Space -> if (query.isBlank() || query.endsWith(" ") || query.length >= SEARCH_QUERY_MAX) query else "$query "
    SearchKeyKind.Delete -> query.dropLast(1)
    SearchKeyKind.Clear -> ""
    SearchKeyKind.Voice -> query
}
