package dev.wattz.plexui.ui.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import kotlin.math.ceil

/** Target backdrop decode dimensions per hardware tier: 960x540 on LowSpec, 1280x720 on Standard. */
internal fun backdropDimensions(lowSpec: Boolean): Pair<Int, Int> =
    if (lowSpec) 960 to 540 else 1280 to 720

/**
 * Draws a backdrop (art, scrims, ambient gradient) through one cached GPU layer on Standard TVs
 * once settled, so scrolling over it redraws one texture instead of several full-screen passes.
 * Always disabled on LowSpec TVs (avoids 8-33 MB VRAM FBOs), while a trailer player exists,
 * or while crossfading ([settled] = false).
 */
internal fun Modifier.backdropLayer(
    trailer: TrailerPreview?,
    settled: Boolean = true,
): Modifier = this then BackdropLayerElement(trailer = trailer, settled = settled)

private data class BackdropLayerElement(
    val trailer: TrailerPreview?,
    val settled: Boolean,
) : ModifierNodeElement<BackdropLayerNode>() {
    override fun create() = BackdropLayerNode(trailer, settled)

    override fun update(node: BackdropLayerNode) = node.update(trailer, settled)

    override fun InspectorInfo.inspectableProperties() {
        name = "backdropLayer"
        properties["settled"] = settled
    }
}

private class BackdropLayerNode(
    private var trailer: TrailerPreview?,
    private var settled: Boolean,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    fun update(trailer: TrailerPreview?, settled: Boolean) {
        val changed = this.trailer !== trailer || this.settled != settled
        this.trailer = trailer
        this.settled = settled
        if (changed && isAttached) invalidatePlacement()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val lowSpec = currentValueOf(LocalPerformanceTier) == PerformanceTier.LowSpec
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val useOffscreen = settled && !lowSpec && trailer?.player == null
                compositingStrategy = if (useOffscreen) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
        }
    }
}

/**
 * How the art fades into the page. [Page]: the full-screen scrims Title and Detail use. [Hero]: the
 * Home header (Google TV style), only a left and a bottom fade so the art stays clearly visible,
 * plus a light top shade behind the tabs.
 */
internal enum class BackdropScrim { Page, Hero }

internal fun backdropFadeBottomPx(heightPx: Float, fadeEnd: Float): Float =
    ceil(heightPx * fadeEnd).coerceIn(0f, heightPx)

@Composable
internal fun PlexBackdrop(
    imagePath: String?,
    server: SelectedServer,
    modifier: Modifier = Modifier,
    /** Fraction of the height at which the art has fully faded into the background. */
    fadeEnd: Float = 1f,
    trailer: TrailerPreview? = null,
    artworkIdentity: String? = null,
    onImageSuccess: ((DataSource) -> Unit)? = null,
    scrim: BackdropScrim = BackdropScrim.Page,
    width: Int? = null,
    height: Int? = null,
) {
    val lowSpec = isLowSpecTv()
    val (defaultWidth, defaultHeight) = backdropDimensions(lowSpec)
    val targetWidth = width ?: defaultWidth
    val targetHeight = height ?: defaultHeight
    val backdropUrl = remember(server, imagePath, targetWidth, targetHeight) {
        buildTranscodePhotoUrl(
            serverBaseUrl = server.baseUrl,
            imagePath = imagePath,
            accessToken = server.accessToken,
            width = targetWidth,
            height = targetHeight,
        )
    }
    val reducedMotion = rememberReducedMotion()
    val crossfadeMs = if (reducedMotion || lowSpec) 0 else PlexMotion.Backdrop

    if (backdropUrl != null || trailer?.player != null) {
        val context = LocalPlatformContext.current
        val lastImage = remember(server, artworkIdentity) { mutableStateOf<MemoryCache.Key?>(null) }
        val request = remember(context, server, backdropUrl, crossfadeMs, artworkIdentity, targetWidth, targetHeight) {
            ImageRequest.Builder(context)
                .data(backdropUrl)
                .apply {
                    if (artworkIdentity == null) placeholderMemoryCacheKey(lastImage.value)
                }
                .size(targetWidth, targetHeight)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .allowRgb565(true)
                .crossfade(crossfadeMs)
                .build()
        }
        Box(
            modifier = modifier.drawWithCache {
                val artBottom = backdropFadeBottomPx(size.height, fadeEnd)
                // Extend scrim slightly below the art clip and reach opaque bg at 0.96 so fractional
                // pixel sampling never leaks a 1px seam line at 720p (213 dpi) or 1080p (320 dpi).
                val scrimHeight = if (fadeEnd < 1f) (artBottom + 2f).coerceAtMost(size.height) else artBottom
                val clipArt = fadeEnd < 1f

                if (scrim == BackdropScrim.Hero) {
                    // Bound Hero scrim rects to non-transparent bands only (~48% less fragment fill).
                    val heroHorizWidth = size.width * 0.45f
                    val heroHorizSize = Size(heroHorizWidth, scrimHeight)
                    val horizontalScrim = Brush.horizontalGradient(
                        0.0f to PlexColors.Background,
                        (0.14f / 0.45f) to PlexColors.Background.copy(alpha = 0.8f),
                        1.0f to Color.Transparent,
                        startX = 0f,
                        endX = heroHorizWidth,
                    )
                    val topHeight = scrimHeight * 0.20f
                    val topSize = Size(size.width, topHeight)
                    val topVerticalScrim = Brush.verticalGradient(
                        0.0f to PlexColors.Background.copy(alpha = 0.45f),
                        1.0f to Color.Transparent,
                        startY = 0f,
                        endY = topHeight,
                    )
                    val bottomStartY = scrimHeight * 0.60f
                    val bottomTopLeft = Offset(0f, bottomStartY)
                    val bottomSize = Size(size.width, (scrimHeight - bottomStartY).coerceAtLeast(0f))
                    val bottomVerticalScrim = Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        ((0.96f - 0.60f) / 0.40f) to PlexColors.Background,
                        1.0f to PlexColors.Background,
                        startY = bottomStartY,
                        endY = scrimHeight,
                    )
                    onDrawWithContent {
                        if (clipArt) {
                            clipRect(bottom = artBottom) { this@onDrawWithContent.drawContent() }
                        } else {
                            drawContent()
                        }
                        drawRect(horizontalScrim, size = heroHorizSize)
                        drawRect(topVerticalScrim, size = topSize)
                        drawRect(bottomVerticalScrim, topLeft = bottomTopLeft, size = bottomSize)
                    }
                } else {
                    val scrimSize = Size(size.width, scrimHeight)
                    val horizontalScrim = Brush.horizontalGradient(
                        0.0f to PlexColors.Background,
                        0.38f to PlexColors.Background.copy(alpha = 0.88f),
                        0.68f to PlexColors.Background.copy(alpha = 0.35f),
                        1.0f to Color.Transparent,
                    )
                    val verticalScrim = Brush.verticalGradient(
                        0.0f to PlexColors.Background.copy(alpha = 0.7f),
                        0.22f to PlexColors.Background.copy(alpha = 0.15f),
                        0.55f to PlexColors.Background.copy(alpha = 0.55f),
                        0.96f to PlexColors.Background,
                        1.0f to PlexColors.Background,
                        endY = scrimHeight,
                    )
                    onDrawWithContent {
                        if (clipArt) {
                            clipRect(bottom = artBottom) { this@onDrawWithContent.drawContent() }
                        } else {
                            drawContent()
                        }
                        drawRect(horizontalScrim, size = scrimSize)
                        drawRect(verticalScrim, size = scrimSize)
                    }
                }
            },
        ) {
            if (backdropUrl != null) key(artworkIdentity, backdropUrl.takeIf { artworkIdentity != null }) {
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onSuccess = {
                        lastImage.value = it.result.memoryCacheKey
                        onImageSuccess?.invoke(it.result.dataSource)
                    },
                )
            }
            if (trailer != null) TrailerSurfaceForArtwork(trailer, Modifier.fillMaxSize(), artworkIdentity)
        }
    }
}
