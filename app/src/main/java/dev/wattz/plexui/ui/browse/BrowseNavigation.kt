package dev.wattz.plexui.ui.browse

import androidx.compose.runtime.staticCompositionLocalOf

internal data class BrowseGenre(val sectionId: String, val genreId: String)

internal class BrowseNavigation(
    val open: (BrowseGenre?) -> Unit,
    val takeGenre: () -> BrowseGenre? = { null },
)

internal val LocalBrowseNavigation = staticCompositionLocalOf { BrowseNavigation(open = {}) }
