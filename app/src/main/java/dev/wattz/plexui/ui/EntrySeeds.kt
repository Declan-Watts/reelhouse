package dev.wattz.plexui.ui

import dev.wattz.plexui.data.MediaItem

data class TitleSeed(
    val key: String,
    val type: String,
    val title: String,
    val year: Int?,
    val summary: String,
    val artPath: String?,
    val logoPath: String?,
    val posterPath: String?,
)

object EntrySeeds {
    private const val Capacity = 20
    private val seeds = LinkedHashMap<String, TitleSeed>(Capacity, 0.75f, true)

    @Synchronized
    fun put(seed: TitleSeed) {
        seeds[seed.key] = seed.copy(
            artPath = seed.artPath.serverRelativePath(),
            logoPath = seed.logoPath.serverRelativePath(),
            posterPath = seed.posterPath.serverRelativePath(),
        )
        if (seeds.size > Capacity) seeds.remove(seeds.keys.first())
    }

    @Synchronized
    fun peek(key: String): TitleSeed? = seeds[key]

    @Synchronized
    fun clear() = seeds.clear()
}

fun MediaItem.toSeed(logoPath: String? = null): TitleSeed = TitleSeed(
    key = if (isInLibrary) titleEntry().key else discoverRatingKey ?: titleEntry().key,
    type = type,
    title = title,
    year = year,
    summary = summary,
    artPath = artPath.serverRelativePath(),
    logoPath = logoPath.serverRelativePath(),
    posterPath = posterPath.serverRelativePath(),
)

private fun String?.serverRelativePath(): String? = this?.takeIf {
    it.startsWith('/') && !it.startsWith("//") && it.none { ch ->
        ch == '?' || ch == '#' || ch == '\\' || ch.isISOControl() || ch.isWhitespace()
    }
}
