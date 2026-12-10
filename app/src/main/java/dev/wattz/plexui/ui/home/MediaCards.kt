package dev.wattz.plexui.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.ui.components.AvailabilityBadge
import dev.wattz.plexui.ui.components.CardBadge
import dev.wattz.plexui.ui.components.ProgressStrip
import dev.wattz.plexui.ui.components.TimeLeftChip
import dev.wattz.plexui.ui.kit.CardOverlays
import dev.wattz.plexui.ui.kit.KitCardCaption
import dev.wattz.plexui.ui.kit.KitCardFrame
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions

val LandscapeCardWidth = 280.dp
val LandscapeCardHeight = 158.dp
val PosterCardWidth = 150.dp
val PosterCardHeight = 225.dp

private val CardCornerShape = RoundedCornerShape(PlexDimensions.RadiusCard)
private val SkeletonLineShape = RoundedCornerShape(4.dp)

/** 16:9 card for Continue Watching and episode rows: progress strip, time left, episode line. */
@Composable
fun LandscapeMediaCard(
    item: MediaItem,
    server: SelectedServer,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: CardBadge? = null,
    onLongClick: (() -> Unit)? = null,
    watched: Boolean = false,
    notOnServer: Boolean = false,
) {
    val imageUrl = cardImageUrl(server, item.landscapePath, LandscapeCardWidth, LandscapeCardHeight)
    val density = LocalDensity.current
    val widthPx = with(density) { LandscapeCardWidth.roundToPx() }
    val heightPx = with(density) { LandscapeCardHeight.roundToPx() }
    val episodeSubtitle = remember(item) { item.episodeSubtitle }
    val remainingMinutes = remember(item) { item.remainingMinutes }
    Column(modifier = Modifier.width(LandscapeCardWidth)) {
        KitCardFrame(
            title = item.primaryTitle,
            subtitle = episodeSubtitle,
            imageUrl = imageUrl,
            accessibleLabel = item.primaryTitle,
            onClick = onClick,
            onFocus = onFocus,
            onOptions = onLongClick,
            showFallbackText = false,
            imageWidthPx = widthPx,
            imageHeightPx = heightPx,
            modifier = modifier.width(LandscapeCardWidth).height(LandscapeCardHeight),
        ) {
            if (badge != null) {
                AvailabilityBadge(badge, Modifier.align(Alignment.TopStart).padding(8.dp))
            }
            val showNotOnServer = badge == null && notOnServer
            if (showNotOnServer || watched) {
                CardOverlays(
                    watched = watched,
                    progressFraction = 0f,
                    timeLeftLabel = null,
                    episodeCodeLabel = null,
                    notOnServer = showNotOnServer,
                    badgeLabel = null,
                )
            }
            remainingMinutes?.let {
                TimeLeftChip(it, Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = 12.dp))
            }
            if (item.progressFraction > 0f) {
                ProgressStrip(item.progressFraction, Modifier.align(Alignment.BottomStart).fillMaxWidth())
            }
        }
        KitCardCaption(
            title = item.primaryTitle,
            subtitle = episodeSubtitle,
            reserveSubtitleLine = episodeSubtitle != null,
            titleLines = 2,
            reserveTitleLines = false,
        )
    }
}

/** 2:3 poster for browsing rows and grids, with the availability badge or cloud glyph in the corner. */
@Composable
fun PosterMediaCard(
    item: MediaItem,
    server: SelectedServer,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: CardBadge? = null,
    width: Dp = PosterCardWidth,
    showTitle: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    watched: Boolean = false,
    notOnServer: Boolean = false,
    subtitle: String? = null,
    titleMaxLines: Int = 2,
) {
    val height = if (width == PosterCardWidth) PosterCardHeight else width * 1.5f
    val imageUrl = cardImageUrl(server, item.posterPath, width, height)
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = with(density) { height.roundToPx() }
    Column(modifier = Modifier.width(width)) {
        KitCardFrame(
            title = item.primaryTitle,
            subtitle = subtitle,
            imageUrl = imageUrl,
            accessibleLabel = item.primaryTitle,
            onClick = onClick,
            onFocus = onFocus,
            onOptions = onLongClick,
            showFallbackText = !showTitle,
            imageWidthPx = widthPx,
            imageHeightPx = heightPx,
            modifier = modifier.width(width).height(height),
        ) {
            if (badge != null) {
                AvailabilityBadge(badge, Modifier.align(Alignment.TopStart).padding(8.dp))
            }
            val showNotOnServer = badge == null && notOnServer
            if (showNotOnServer || watched) {
                CardOverlays(
                    watched = watched,
                    progressFraction = 0f,
                    timeLeftLabel = null,
                    episodeCodeLabel = null,
                    notOnServer = showNotOnServer,
                    badgeLabel = null,
                )
            }
            if (item.progressFraction > 0f) {
                ProgressStrip(item.progressFraction, Modifier.align(Alignment.BottomStart).fillMaxWidth())
            }
        }
        if (showTitle) {
            KitCardCaption(
                title = item.primaryTitle,
                subtitle = subtitle,
                titleLines = titleMaxLines,
                reserveSubtitleLine = subtitle != null,
                reserveTitleLines = true,
            )
        }
    }
}

@Composable
internal fun cardImageUrl(server: SelectedServer, imagePath: String?, width: Dp, height: Dp): String? {
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = with(density) { height.roundToPx() }
    return remember(server, imagePath, widthPx, heightPx) {
        buildTranscodePhotoUrl(server.baseUrl, imagePath, server.accessToken, widthPx, heightPx)
    }
}

@Composable
fun SkeletonLandscapeCard() {
    Column(modifier = Modifier.width(LandscapeCardWidth)) {
        Box(
            modifier = Modifier
                .width(LandscapeCardWidth)
                .height(LandscapeCardHeight)
                .background(PlexColors.Surface, CardCornerShape),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .width(170.dp)
                .height(16.dp)
                .background(PlexColors.Surface, SkeletonLineShape),
        )
        Spacer(modifier = Modifier.height(6.dp))
        Box(
            modifier = Modifier
                .width(110.dp)
                .height(14.dp)
                .background(PlexColors.Surface, SkeletonLineShape),
        )
    }
}

@Composable
fun SkeletonPosterCard(width: Dp = PosterCardWidth) {
    val height = if (width == PosterCardWidth) PosterCardHeight else width * 1.5f
    Column(modifier = Modifier.width(width)) {
        Box(
            modifier = Modifier
                .width(width)
                .height(height)
                .background(PlexColors.Surface, CardCornerShape),
        )
        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .width((width * 0.7f).coerceAtMost(104.dp))
                .height(16.dp)
                .background(PlexColors.Surface, SkeletonLineShape),
        )
    }
}
