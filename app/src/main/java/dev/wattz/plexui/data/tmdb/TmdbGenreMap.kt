package dev.wattz.plexui.data.tmdb

import androidx.compose.runtime.Immutable

/** A TMDB discover filter. A `|` in either value means "any of". */
@Immutable
data class TmdbFilter(val genres: String? = null, val keywords: String? = null)

private fun g(ids: String) = TmdbFilter(genres = ids)
private fun k(ids: String) = TmdbFilter(keywords = ids)

/**
 * Plex genre slug (as Browse normalises it) to the TMDB filter for movies and for TV.
 * Same table as web/src/data/tmdbGenres.ts (reports/progress/R10-genre-map.md). TMDB genre ids
 * come from /3/genre/movie/list and /3/genre/tv/list. Genres TMDB lacks use keyword ids looked up
 * once with /3/search/keyword on 2026-12-08: biography 5565, sports 6075, sport 333328,
 * musical 4344, martial arts 779, superhero 9715, anime 210024, film noir 9807, stand-up comedy 9716,
 * true crime 33722, disaster 10617, spy 470, christmas 207317, game show 4325, teen 390054,
 * food 10637, cooking 1918, travel 9935, romance 9840, and for TV (no such TV genre):
 * history 282633, historical drama 192772, period drama 15060, horror 315058,
 * supernatural horror 256183, music 283297, music documentary 246377, thriller 316362,
 * psychological thriller 12565.
 */
object TmdbGenreMap {
    val table: Map<String, Pair<TmdbFilter?, TmdbFilter?>> = mapOf(
        "action" to (g("28") to g("10759")),
        "adventure" to (g("12") to g("10759")),
        "action-adventure" to (g("28|12") to g("10759")),
        "animation" to (g("16") to g("16")),
        "anime" to (k("210024") to k("210024")),
        "biography" to (k("5565") to k("5565")),
        "children" to (g("10751") to g("10762")),
        "christmas" to (k("207317") to k("207317")),
        "comedy" to (g("35") to g("35")),
        "crime" to (g("80") to g("80")),
        "disaster" to (k("10617") to k("10617")),
        "documentary" to (g("99") to g("99")),
        "drama" to (g("18") to g("18")),
        "family" to (g("10751") to g("10751")),
        "fantasy" to (g("14") to g("10765")),
        "film-noir" to (k("9807") to k("9807")),
        "food" to (k("10637|1918") to k("10637|1918")),
        "game-show" to (null to k("4325")),
        "history" to (g("36") to k("282633|192772|15060")),
        "horror" to (g("27") to k("315058|256183")),
        "martial-arts" to (k("779") to k("779")),
        "music" to (g("10402") to k("283297|246377")),
        "musical" to (k("4344") to k("4344")),
        "mystery" to (g("9648") to g("9648")),
        "news" to (null to g("10763")),
        "reality" to (null to g("10764")),
        "romance" to (g("10749") to k("9840")),
        "sci-fi-fantasy" to (g("878|14") to g("10765")),
        "science-fiction" to (g("878") to g("10765")),
        "soap" to (null to g("10766")),
        "sport" to (k("6075|333328") to k("6075|333328")),
        "sports" to (k("6075|333328") to k("6075|333328")),
        "spy" to (k("470") to k("470")),
        "stand-up-comedy" to (k("9716") to k("9716")),
        "superhero" to (k("9715") to k("9715")),
        "suspense" to (g("53") to k("316362|12565")),
        "talk" to (null to g("10767")),
        "talk-show" to (null to g("10767")),
        "teen" to (k("390054") to k("390054")),
        "thriller" to (g("53") to k("316362|12565")),
        "travel" to (k("9935") to k("9935")),
        "true-crime" to (k("33722") to k("33722")),
        "tv-movie" to (g("10770") to null),
        "war" to (g("10752") to g("10768")),
        "war-and-politics" to (g("10752") to g("10768")),
        "western" to (g("37") to g("37")),
    )

    fun filter(slug: String, kind: TmdbKind): TmdbFilter? = table[slug.lowercase()]?.let {
        if (kind == TmdbKind.Movie) it.first else it.second
    }
}
