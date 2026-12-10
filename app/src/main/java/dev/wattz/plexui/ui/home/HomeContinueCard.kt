package dev.wattz.plexui.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import coil3.decode.DataSource
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.ui.components.ProgressStrip
import dev.wattz.plexui.ui.kit.KitBadge
import dev.wattz.plexui.ui.kit.KitCardFrame
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexTextStyles

private val ContinueShadeModifier = Modifier.fillMaxSize().bandShade(0.65f)

/** Badge on a Continue Watching card: "Resume S1 E4", or "Resume" for a film. */
internal fun continueBadgeLabel(item: MediaItem): String =
    item.homeEpisodeCode()?.let { "${HomeCopy.RESUME} $it" } ?: HomeCopy.RESUME

/**
 * H1 Continue Watching card: the title as a logo on the art (no caption line, so Home shows the
 * band plus about 1.5 rows), the Resume badge, time left and the progress strip. OK resumes; Menu
 * or a long press opens the card options.
 */
@Composable
internal fun HomeContinueCard(
    item: MediaItem,
    server: SelectedServer,
    imageUrl: String?,
    onClick: () -> Unit,
    onOptions: (() -> Unit)?,
    modifier: Modifier = Modifier,
    onArtworkLoaded: ((DataSource) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val widthPx = with(density) { HomeContinueWidth.roundToPx() }
    val heightPx = with(density) { HomeContinueHeight.roundToPx() }
    val resolvedImageUrl = remember(server, item.landscapePath, imageUrl) {
        imageUrl ?: homeImageUrl(server, item.landscapePath, HomeContinueImageWidth, HomeContinueImageHeight)
    }
    val badge = remember(item) { continueBadgeLabel(item) }
    val left = remember(item) { item.homeTimeLeft() }
    val accessibleLabel = remember(item.primaryTitle, badge, left) {
        listOfNotNull(item.primaryTitle, badge, left).joinToString(", ")
    }
    KitCardFrame(
        title = item.primaryTitle,
        subtitle = null,
        imageUrl = resolvedImageUrl,
        accessibleLabel = accessibleLabel,
        onClick = onClick,
        onFocus = null,
        onOptions = onOptions,
        modifier = modifier.size(HomeContinueWidth, HomeContinueHeight),
        imageWidthPx = widthPx,
        imageHeightPx = heightPx,
        onArtworkLoaded = onArtworkLoaded,
    ) {
        Box(ContinueShadeModifier)
        KitBadge(badge, Modifier.align(Alignment.TopStart).padding(6.dp))
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(Modifier.weight(1f)) {
                BandTitle(item, server, maxWidth = HomeContinueWidth * 0.55f, maxHeight = 28.dp)
            }
            if (left != null) {
                Text(left, style = PlexTextStyles.LabelMediumSemiBold, color = PlexColors.TextPrimary, maxLines = 1)
            }
        }
        if (item.progressFraction > 0f) {
            ProgressStrip(item.progressFraction, Modifier.align(Alignment.BottomStart).fillMaxWidth())
        }
    }
}
