package dev.wattz.plexui.ui.kit

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.wattz.plexui.ui.components.GenreTileHeight
import dev.wattz.plexui.ui.components.GenreTileWidth
import dev.wattz.plexui.ui.home.LandscapeCardHeight
import dev.wattz.plexui.ui.home.LandscapeCardWidth
import dev.wattz.plexui.ui.home.PosterCardHeight
import dev.wattz.plexui.ui.home.PosterCardWidth
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDensity
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.skeletonPulse
import kotlinx.coroutines.delay

private val ChipRadiusShape = RoundedCornerShape(PlexDimensions.RadiusChip)
private val CardRadiusShape = RoundedCornerShape(PlexDimensions.RadiusCard)

private val SpinnerSpec = infiniteRepeatable<Float>(
    animation = tween(durationMillis = 800, easing = LinearEasing),
    repeatMode = RepeatMode.Restart,
)

/**
 * Delays skeleton appearance by [delayMs] (150 ms default) so fast loads never flash,
 * and pulses the entire group on one compositor layer (static on LowSpec TVs).
 */
@Composable
fun SkeletonGroup(
    modifier: Modifier = Modifier,
    delayMs: Long = 150L,
    content: @Composable () -> Unit,
) {
    var visible by remember(delayMs) { mutableStateOf(delayMs <= 0L) }
    LaunchedEffect(delayMs) {
        if (delayMs > 0L) {
            delay(delayMs)
            visible = true
        }
    }
    if (!visible) return
    Box(modifier = modifier.skeletonPulse(enabled = true)) {
        content()
    }
}

@Composable
fun SkeletonBlock(
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    radius: Dp = PlexDimensions.RadiusChip,
) {
    val shape = when (radius) {
        PlexDimensions.RadiusChip -> ChipRadiusShape
        PlexDimensions.RadiusCard -> CardRadiusShape
        else -> remember(radius) { RoundedCornerShape(radius) }
    }
    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .background(PlexColors.Surface, shape),
    )
}

@Composable
fun SkeletonPosterRow(
    count: Int = 6,
    modifier: Modifier = Modifier,
    showHeading: Boolean = true,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showHeading) {
            SkeletonBlock(width = 160.dp, height = 22.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapPoster)) {
            repeat(count) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SkeletonBlock(PosterCardWidth, PosterCardHeight, radius = PlexDimensions.RadiusCard)
                    SkeletonBlock(104.dp, 16.dp)
                }
            }
        }
    }
}

@Composable
fun SkeletonLandscapeRow(
    count: Int = 3,
    modifier: Modifier = Modifier,
    showHeading: Boolean = true,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showHeading) {
            SkeletonBlock(width = 180.dp, height = 22.dp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapLandscape)) {
            repeat(count) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkeletonBlock(LandscapeCardWidth, LandscapeCardHeight, radius = PlexDimensions.RadiusCard)
                    Spacer(Modifier.height(2.dp))
                    SkeletonBlock(170.dp, 16.dp)
                    SkeletonBlock(110.dp, 14.dp)
                }
            }
        }
    }
}

@Composable
fun SkeletonGenreGrid(
    columns: Int = 4,
    rows: Int = 2,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                repeat(columns) {
                    SkeletonBlock(
                        width = GenreTileWidth,
                        height = GenreTileHeight,
                        radius = PlexDimensions.RadiusCard,
                    )
                }
            }
        }
    }
}

/**
 * Poster grid skeleton at the shared density ([PlexDensity.PosterGridColumns]), so the loaded grid
 * lands in the same columns. Cells share the width like the real grid (2:3 art plus a caption line).
 */
@Composable
fun SkeletonPosterGrid(
    columns: Int = PlexDensity.PosterGridColumns,
    rows: Int = 2,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapPoster),
            ) {
                repeat(columns) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f)
                                .background(PlexColors.Surface, CardRadiusShape),
                        )
                        SkeletonBlock(80.dp, 14.dp)
                    }
                }
            }
        }
    }
}

/** 800 ms linear rotating spinner arc driven purely by GPU rotationZ with cached Stroke. */
@Composable
fun PlexSpinner(
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    strokeWidth: Dp = 3.dp,
    color: Color = PlexColors.TextPrimary,
    trackColor: Color = PlexColors.TextPrimary.copy(alpha = 0.2f),
    contentDescription: String = "Loading",
) {
    val transition = rememberInfiniteTransition(label = "plexSpinner")
    val angle = transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = SpinnerSpec,
        label = "spinnerAngle",
    )
    Box(
        modifier = modifier
            .size(size)
            .semantics { this.contentDescription = contentDescription }
            .graphicsLayer { rotationZ = angle.value }
            .drawWithCache {
                val stroke = Stroke(width = strokeWidth.toPx(), cap = StrokeCap.Round)
                onDrawBehind {
                    drawArc(
                        color = trackColor,
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = stroke,
                    )
                    drawArc(
                        color = color,
                        startAngle = 0f,
                        sweepAngle = 270f,
                        useCenter = false,
                        style = stroke,
                    )
                }
            },
    )
}
