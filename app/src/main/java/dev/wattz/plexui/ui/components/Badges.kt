package dev.wattz.plexui.ui.components

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.Image as CoilImage
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowRgb565
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.R
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.ui.kit.KitBadge
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.KitTone
import dev.wattz.plexui.ui.kit.formatTimeLeftMinutes
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.plexFocus
import java.time.LocalDate

private const val TodayCacheMs = 60_000L
@Volatile private var cachedTodayDate: LocalDate? = null
@Volatile private var cachedTodayAtMs: Long = Long.MIN_VALUE

/** Cached current LocalDate refreshed at most once per minute so card badges avoid per-item clock calls. */
internal fun currentLocalDate(): LocalDate {
    val now = System.currentTimeMillis()
    val cached = cachedTodayDate
    if (cached != null && now - cachedTodayAtMs in 0 until TodayCacheMs) return cached
    return LocalDate.now().also {
        cachedTodayDate = it
        cachedTodayAtMs = now
    }
}

@Composable
internal fun rememberToday(): LocalDate = remember { currentLocalDate() }

/** Card status shown as a small pill on the artwork. In-library titles have no badge. */
enum class CardBadge(val label: String, @DrawableRes val icon: Int?) {
    NotDownloaded("Not downloaded", R.drawable.ic_cloud_download),
    Requested("Requested", R.drawable.ic_clock),
    ComingSoon("Coming soon", R.drawable.ic_calendar),
    New("New", R.drawable.ic_check),
}

/** Badge for a card: nothing for library titles, otherwise requested, not released yet, or not downloaded. */
fun MediaItem.cardBadge(today: LocalDate = currentLocalDate()): CardBadge? = when {
    isInLibrary -> null
    onWatchlist -> CardBadge.Requested
    isUnreleased(today) -> CardBadge.ComingSoon
    else -> CardBadge.NotDownloaded
}

/** Plex release dates look like "2026-03-18"; anything unparseable counts as released. */
fun MediaItem.isUnreleased(today: LocalDate = currentLocalDate()): Boolean {
    val date = originallyAvailableAt?.take(10) ?: return false
    return runCatching { LocalDate.parse(date) }.getOrNull()?.isAfter(today) == true
}

/** Availability on art, in the one badge style ([KitBadge]). "Requested" reads as waiting. */
@Composable
fun AvailabilityBadge(badge: CardBadge, modifier: Modifier = Modifier) {
    KitBadge(
        label = badge.label,
        modifier = modifier,
        tone = when (badge) {
            CardBadge.Requested -> KitTone.Waiting
            CardBadge.New -> KitTone.Ready
            else -> KitTone.Neutral
        },
        painter = badge.icon?.let { painterResource(it) },
    )
}

/** "49 min left" badge for the bottom-right of a Continue Watching card. */
@Composable
fun TimeLeftChip(minutesLeft: Int, modifier: Modifier = Modifier) {
    KitBadge(label = formatTimeLeftMinutes(minutesLeft), modifier = modifier)
}

private val ProgressTrackColor = PlexColors.RaisedSurface.copy(alpha = 0.85f)

/** Thin coral progress bar pinned to the bottom of a card image. */
@Composable
fun ProgressStrip(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier
            .height(4.dp)
            .background(ProgressTrackColor),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .fillMaxHeight()
                .background(PlexColors.Accent),
        )
    }
}

val GenreTileWidth = 200.dp
val GenreTileHeight = 96.dp
private val TileShape = RoundedCornerShape(PlexDimensions.RadiusCard)
private val TileFocusedBorder = Border(
    BorderStroke(PlexDimensions.FocusBorderWidth, PlexColors.TextPrimary),
    shape = TileShape,
)

// Pre-built muted gradient brushes so genre walls allocate zero Brush instances per composition.
private val TileGradientBrushes = listOf(
    Brush.linearGradient(listOf(Color(0xFF2B3142), Color(0xFF1A1D26))),
    Brush.linearGradient(listOf(Color(0xFF3A2A33), Color(0xFF1A1D26))),
    Brush.linearGradient(listOf(Color(0xFF263A3A), Color(0xFF1A1D26))),
    Brush.linearGradient(listOf(Color(0xFF3A3326), Color(0xFF1A1D26))),
    Brush.linearGradient(listOf(Color(0xFF2C2A3F), Color(0xFF1A1D26))),
)

internal class GenreTileArt(
    private val catalog: CatalogRepository,
    private val server: SelectedServer,
) {
    private val assigned = mutableMapOf<Pair<String, String>, String?>()

    private suspend fun path(sectionId: String, genreId: String, name: String): String? {
        val tile = sectionId to genreId
        if (tile in assigned) return assigned[tile]
        val options = catalog.genreArt(server, sectionId, genreId, name)
        if (tile in assigned) return assigned[tile]
        return options.firstOrNull { it !in assigned.values }.also { assigned[tile] = it }
    }

    suspend fun image(
        context: Context,
        sectionId: String,
        genreId: String,
        name: String,
        width: Int,
        height: Int,
    ): CoilImage? {
        val url = buildTranscodePhotoUrl(server.baseUrl, path(sectionId, genreId, name), server.accessToken, width, height)
            ?: return null
        val request = ImageRequest.Builder(context)
            .data(url)
            .size(width, height)
            .scale(Scale.FILL)
            .precision(Precision.INEXACT)
            .allowRgb565(true)
            .build()
        return catalog.loadGenreArt { (context.imageLoader.execute(request) as? SuccessResult)?.image }
    }
}

@Composable
internal fun GenreTile(
    name: String,
    index: Int,
    onClick: () -> Unit,
    art: GenreTileArt,
    sectionId: String,
    genreId: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
) {
    val density = LocalDensity.current
    val context = LocalPlatformContext.current
    val image by produceState<CoilImage?>(null, art, sectionId, genreId, name, density, context) {
        value = null
        value = with(density) {
            catalogResult {
                art.image(context, sectionId, genreId, name, GenreTileWidth.roundToPx(), GenreTileHeight.roundToPx())
            }.getOrNull()
        }
    }
    GenreTileCard(
        name = name,
        index = index,
        onClick = onClick,
        artwork = image,
        count = count,
        modifier = modifier,
    )
}

/**
 * Pure presentation genre tile (also usable from KitGallery without a server).
 * Draws the vertical scrim inside the image's own drawWithContent pass (starting at 28% height
 * to skip transparent top fill) so fractional-pixel rounding never leaves a bright 1 px bottom line.
 */
@Composable
fun GenreTileCard(
    name: String,
    index: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: CoilImage? = null,
    count: Int? = null,
) {
    val context = LocalPlatformContext.current
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .width(GenreTileWidth)
            .height(GenreTileHeight)
            .plexFocus(FocusKind.Card, interactionSource),
        shape = ClickableSurfaceDefaults.shape(TileShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            focusedContainerColor = Color.Transparent,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = TileFocusedBorder),
        scale = KitGlass.ScaleNone,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .then(
                    if (artwork == null) {
                        Modifier.background(TileGradientBrushes[index % TileGradientBrushes.size])
                    } else {
                        Modifier
                    },
                ),
            contentAlignment = Alignment.BottomStart,
        ) {
            artwork?.let { img ->
                val painter = remember(img, context) { img.asPainter(context) }
                Image(
                    painter = painter,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val startY = size.height * 0.28f
                            val endY = (size.height - 2f).coerceAtLeast(startY + 1f)
                            val scrimTopLeft = Offset(-2f, startY)
                            val scrimSize = Size(size.width + 4f, (size.height + 2f - startY).coerceAtLeast(0f))
                            val scrim = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                ((0.65f - 0.28f) / 0.72f) to PlexColors.Background.copy(alpha = 0.58f),
                                ((0.96f - 0.28f) / 0.72f) to PlexColors.Background.copy(alpha = 0.94f),
                                1.0f to PlexColors.Background.copy(alpha = 0.96f),
                                startY = startY,
                                endY = endY,
                            )
                            val bottomGuard = PlexColors.Background.copy(alpha = 0.98f)
                            val guardTopLeft = Offset(-2f, size.height - 2f)
                            val guardSize = Size(size.width + 4f, 4f)
                            onDrawWithContent {
                                drawContent()
                                drawRect(
                                    brush = scrim,
                                    topLeft = scrimTopLeft,
                                    size = scrimSize,
                                )
                                drawRect(
                                    color = bottomGuard,
                                    topLeft = guardTopLeft,
                                    size = guardSize,
                                )
                            }
                        },
                )
            }
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(
                    text = name,
                    style = PlexTextStyles.GenreTitle,
                    color = PlexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (count != null && count > 0) {
                    Text(
                        text = "$count",
                        style = MaterialTheme.typography.labelSmall,
                        color = PlexColors.TextMutedAA,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
