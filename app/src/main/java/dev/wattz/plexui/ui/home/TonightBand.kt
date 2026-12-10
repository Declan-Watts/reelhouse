package dev.wattz.plexui.ui.home

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.ui.downloads.downloadsRowKeys
import dev.wattz.plexui.ui.kit.formatEpisodeCode
import dev.wattz.plexui.ui.kit.formatRating
import dev.wattz.plexui.ui.kit.formatRuntime
import dev.wattz.plexui.ui.kit.formatTimeLeft
import dev.wattz.plexui.ui.titleEntry

/** One card in the H1 Tonight band: the resume card (first, large) or a pick with a reason line. */
@Immutable
internal data class BandCard(
    val item: MediaItem,
    val playKey: String?,
    val detailEntry: TitleEntry,
    val reason: String,
    val resume: Boolean,
) {
    val id: String get() = detailEntry.key
}

/** The band: at most [BAND_SIZE] small landscape cards, the resume card (if any) first and a bit wider. */
@Immutable
internal data class TonightBand(val cards: List<BandCard> = emptyList()) {
    val resume: BandCard? get() = cards.firstOrNull()?.takeIf { it.resume }
    val isEmpty: Boolean get() = cards.isEmpty()
}

internal const val BAND_SIZE = 5
internal const val BandResumeFocusKey = "resume"

internal fun MediaItem.playableKey(): String? =
    libraryRatingKey?.takeIf { isEpisode || type.equals("movie", ignoreCase = true) }

internal fun MediaItem.homeEpisodeCode(): String? =
    if (isEpisode) formatEpisodeCode(seasonNumber, episodeNumber) else null

internal fun MediaItem.homeTimeLeft(): String? =
    if (viewOffsetMs > 0) formatTimeLeft(durationMs - viewOffsetMs) else null

private fun MediaItem.bandCard(reason: String, resume: Boolean) =
    BandCard(this, playableKey(), titleEntry(), reason, resume)

/**
 * Builds the Tonight band from the assembled Home rows.
 * The resume card is the first Continue Watching title (else the first On Deck one); the Continue
 * Watching row then leaves it out ([withoutBandResume]) so the two never show the same card.
 * Picks, each with a reason: a watchlist title that arrived this week, new on your server, then
 * trending and on your server. Only titles on your server with artwork; never the resume title.
 */
internal fun tonightBand(rows: List<HomeRow>, nowEpochSec: Long): TonightBand {
    fun items(id: String) = (rows.firstOrNull { it.id == id } as? HomeRow.Media)?.row?.items.orEmpty()
    val resumeItem = (items(PlexServerApi.ROW_CONTINUE_WATCHING) + items(PlexServerApi.ROW_ON_DECK))
        .firstOrNull { it.isInLibrary }
    fun pickable(item: MediaItem) = item.isInLibrary && !item.artPath.isNullOrBlank()
    val arrived = items(ROW_WATCHLIST)
        .filter { pickable(it) && isAddedWithinLast7Days(it.libraryAddedAt, nowEpochSec) &&
            (it.libraryAddedAt ?: 0L) <= nowEpochSec }
        .sortedByDescending { it.libraryAddedAt ?: 0L }
        .take(1)
    val recent = items(PlexServerApi.ROW_RECENTLY_ADDED).filter(::pickable).take(3)
    val trending = items(ROW_TRENDING).filter { it.guid?.startsWith("plex://") == true && pickable(it) }.take(2)
    val resume = resumeItem?.bandCard(HomeCopy.BAND_CONTINUE, resume = true)
    val picks = buildList {
        arrived.forEach { add(it.bandCard(HomeCopy.REASON_ARRIVED, resume = false)) }
        recent.forEach { add(it.bandCard(HomeCopy.REASON_NEW, resume = false)) }
        trending.forEach { add(it.bandCard(HomeCopy.REASON_TRENDING, resume = false)) }
    }
    val cards = (listOfNotNull(resume) + picks).distinctBy { it.id }.take(BAND_SIZE)
    return TonightBand(cards)
}

/**
 * Drops the band's resume title from the row it came from (Continue Watching or On Deck), and the
 * row itself when that leaves it empty.
 */
internal fun withoutBandResume(rows: List<HomeRow>, band: TonightBand): List<HomeRow> {
    val resume = band.resume?.item ?: return rows
    val sourceId = listOf(PlexServerApi.ROW_CONTINUE_WATCHING, PlexServerApi.ROW_ON_DECK).firstOrNull { id ->
        (rows.firstOrNull { it.id == id } as? HomeRow.Media)?.row?.items?.firstOrNull()?.ratingKey == resume.ratingKey
    } ?: return rows
    return rows.mapNotNull { row ->
        if (row.id != sourceId || row !is HomeRow.Media) return@mapNotNull row
        val rest = row.row.items.drop(1)
        if (rest.isEmpty()) null else row.copy(row = row.row.copy(items = rest))
    }
}

/** Band focus keys: every band card is one focus stop (OK plays, Menu or a held OK opens more). */
internal fun bandFocusKey(card: BandCard): String =
    if (card.resume) BandResumeFocusKey else "pick:${card.id}"

/*
 * Google TV style header (owner feedback on 1.0.12): the focused title's art fills the top ~70% of
 * the screen, right-aligned, with the hero text on the left and the band as a row of small
 * landscape cards low in that area. In the rows, the focused row sits just under the hero text.
 */
internal const val HERO_ART_HEIGHT_FRACTION = 0.70f
internal const val HERO_ART_WIDTH_FRACTION = 0.82f
private const val HERO_BAND_BOTTOM_FRACTION = 0.80f
private const val HERO_ROW_LINE_FRACTION = 0.47f
internal const val BAND_GAP_DP = 16f
private const val BAND_SAFE_H_DP = 48f
private const val BAND_LABEL_DP = 28f
private const val HERO_TEXT_GAP_DP = 22f
private const val HERO_ROWS_GAP_DP = 16f
private const val HERO_FIRST_ROW_GAP_DP = 20f
/** Picks per safe width (the resume card counts 1.25), so 5.25 cards fill it: 5 to 6 per screen. */
private const val BAND_RESUME_SHARE = 1.25f
private const val BAND_SLOTS = BAND_RESUME_SHARE + 4f

/** Home header layout in dp. */
@Immutable
internal data class HeroGeometry(
    val artWidth: Float,
    val artHeight: Float,
    /** Top of the band's "Tonight" label; the cards sit [BAND_LABEL_DP] below it. */
    val bandLabelTop: Float,
    val cardTop: Float,
    val cardHeight: Float,
    val pickWidth: Float,
    val resumeWidth: Float,
    /** The hero text is bottom-anchored here while focus is in the band. */
    val textBottom: Float,
    /** How far the hero text rises once focus is in the rows (the tabs have slid away). */
    val textLift: Float,
    /** Where the rows start at rest (the first row peeks below the band). */
    val headerHeight: Float,
    /** Top of the focused row while focus is in the rows: just under the hero text. */
    val rowLine: Float,
) {
    /** Scroll distance from rest until the first row sits on [rowLine]. */
    val rowScroll: Float get() = (headerHeight - rowLine).coerceAtLeast(1f)
}

/**
 * 960x540 dp (a 1080p TV): art 787x378 dp, band cards 152x86 dp (resume 190 dp wide) from y 346,
 * hero text ending at y 296, rows starting at 452 and the focused row on y 254.
 */
internal fun heroGeometry(viewportWidthDp: Float, viewportHeightDp: Float): HeroGeometry {
    val pick = ((viewportWidthDp - BAND_SAFE_H_DP * 2f - BAND_GAP_DP * 4f) / BAND_SLOTS).coerceAtLeast(96f)
    val cardHeight = pick * 9f / 16f
    val cardTop = viewportHeightDp * HERO_BAND_BOTTOM_FRACTION - cardHeight
    val labelTop = cardTop - BAND_LABEL_DP
    val textBottom = labelTop - HERO_TEXT_GAP_DP
    val rowLine = viewportHeightDp * HERO_ROW_LINE_FRACTION
    return HeroGeometry(
        artWidth = viewportWidthDp * HERO_ART_WIDTH_FRACTION,
        artHeight = viewportHeightDp * HERO_ART_HEIGHT_FRACTION,
        bandLabelTop = labelTop,
        cardTop = cardTop,
        cardHeight = cardHeight,
        pickWidth = pick,
        resumeWidth = pick * BAND_RESUME_SHARE,
        textBottom = textBottom,
        textLift = (textBottom - (rowLine - HERO_ROWS_GAP_DP)).coerceAtLeast(0f),
        headerHeight = cardTop + cardHeight + HERO_FIRST_ROW_GAP_DP,
        rowLine = rowLine,
    )
}

/** What the hero shows for the focused card: art, title (logo), a reason/meta line and a synopsis. */
@Immutable
internal data class HomeHero(
    val item: MediaItem,
    /** Why it is here (band reason or the row's title), drawn in coral before [line]. */
    val reason: String?,
    val line: String,
    val synopsis: String?,
    /** Non-focusable OK / hold hints, only for band cards. */
    val hint: HeroHint?,
) {
    val artPath: String? get() = item.artPath?.takeIf { it.isNotBlank() } ?: item.landscapePath?.takeIf { it.isNotBlank() }
}

internal enum class HeroHint { PICK, RESUME }

/** Hero line: the resume line for a started title, else episode code, year, runtime and rating. */
internal fun heroLine(item: MediaItem, rating: String?): String =
    if (item.viewOffsetMs > 0) bandResumeLine(item)
    else listOfNotNull(
        item.homeEpisodeCode(),
        item.year?.takeIf { it > 0 }?.toString(),
        formatRuntime(item.durationMs).takeIf { item.type == "movie" },
        rating,
    ).joinToString(" · ")

internal fun homeHero(item: MediaItem, reason: String?, hint: HeroHint? = null): HomeHero {
    val rating = (formatRating(item.audienceRatingImage, item.audienceRating)
        ?: formatRating(item.ratingImage, item.rating))?.valueText
    return HomeHero(
        item = item,
        reason = reason,
        line = heroLine(item, rating),
        synopsis = item.summary.trim().ifEmpty { item.tagline?.trim().orEmpty() }.ifEmpty { null },
        hint = hint,
    )
}

internal fun bandHero(card: BandCard): HomeHero =
    homeHero(card.item, card.reason.takeIf { !card.resume }, if (card.resume) HeroHint.RESUME else HeroHint.PICK)

/**
 * The hero for a focused Home card: band cards, every media row card and the Downloading row (when
 * its title matched one on the server). Genre tiles and unmatched downloads return null: the hero
 * keeps what it showed.
 */
internal fun homeHeroFor(
    rowId: String,
    key: String,
    band: TonightBand,
    rows: List<HomeRow>,
    bandRowId: String,
    downloadMatch: (DownloadItem) -> MediaItem?,
): HomeHero? {
    if (rowId == bandRowId) return band.cards.firstOrNull { bandFocusKey(it) == key }?.let(::bandHero)
    return when (val row = rows.firstOrNull { it.id == rowId }) {
        is HomeRow.Media -> homeRowItemKeys(row.id, row.row.items).indexOf(key)
            .takeIf { it >= 0 }?.let { homeHero(row.row.items[it], row.title) }
        is HomeRow.Downloads -> downloadsRowKeys(row.id, row.items).indexOf(key)
            .takeIf { it in row.items.indices }?.let { downloadMatch(row.items[it]) }
            ?.let { homeHero(it, row.title) }
        is HomeRow.Genres, null -> null
    }
}

/** O(1) lookup path using [HomeFocusAnchor.itemIndex] when valid, falling back to [homeHeroFor]. */
internal fun homeHeroForAnchor(
    anchor: HomeFocusAnchor,
    band: TonightBand,
    rows: List<HomeRow>,
    bandRowId: String,
    downloadMatch: (DownloadItem) -> MediaItem?,
): HomeHero? {
    if (anchor.rowId == bandRowId) {
        return band.cards.firstOrNull { bandFocusKey(it) == anchor.key }?.let(::bandHero)
    }
    val row = rows.firstOrNull { it.id == anchor.rowId } ?: return null
    return when (row) {
        is HomeRow.Media -> {
            val items = row.row.items
            val idx = resolveHomeRowItemIndex(row.id, items, anchor)
            if (idx in items.indices) homeHero(items[idx], row.title) else null
        }
        is HomeRow.Downloads -> downloadsRowKeys(row.id, row.items).indexOf(anchor.key)
            .takeIf { it in row.items.indices }?.let { downloadMatch(row.items[it]) }
            ?.let { homeHero(it, row.title) }
        is HomeRow.Genres -> null
    }
}

/**
 * Resolves [anchor]'s item index in [items] in O(1) when [HomeFocusAnchor.itemIndex] still matches
 * the disambiguated row key, falling back to [homeRowItemKeys] if items shifted or index was unset.
 */
internal fun resolveHomeRowItemIndex(rowId: String, items: List<MediaItem>, anchor: HomeFocusAnchor): Int {
    val idx = anchor.itemIndex
    if (idx in items.indices) {
        val candidate = items[idx]
        val prefix = "${rowId}_${candidate.ratingKey}"
        val key = anchor.key
        if (key == prefix || (key.length > prefix.length && key.startsWith(prefix) && key[prefix.length] == '#')) {
            return idx
        }
    }
    return homeRowItemKeys(rowId, items).indexOf(anchor.key)
}

/** Meta line on a pick: year, runtime for films, and the first rating ("2025 · 2h 7m · 88%"). */
internal fun bandMetaLine(year: Int?, runtime: String?, rating: String?): String =
    listOfNotNull(year?.takeIf { it > 0 }?.toString(), runtime, rating).joinToString(" · ")

/** Resume line on the resume card: "Resume · 2h 43m left", "Resume S1 E4 · 20 min left". */
internal fun bandResumeLine(item: MediaItem): String {
    val verb = if (item.viewOffsetMs > 0) HomeCopy.RESUME else HomeCopy.PLAY
    val action = item.homeEpisodeCode()?.let { "$verb $it" } ?: verb
    return item.homeTimeLeft()?.let { "$action · $it" } ?: action
}
