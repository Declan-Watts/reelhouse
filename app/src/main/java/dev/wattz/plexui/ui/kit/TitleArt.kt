package dev.wattz.plexui.ui.kit

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.data.plexArtworkCacheKey
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

/** How long a title slot may stay empty waiting for logo art before it settles on the text. */
const val TitleLogoTimeoutMs = 700L

/** Title and Detail pages: the whole page is arriving and their bigger logo is rarely cached yet. */
const val TitlePageLogoTimeoutMs = 1_500L

private const val TitleArtRevealMs = 80

/** What a title slot shows. [Nothing] until the first answer; then it never changes. */
enum class TitleArtShown { Nothing, Logo, Text }

enum class TitleArtEvent { NoLogo, LogoDecoded, LogoFailed, TimedOut }

/** The slot's first frame: text right away only when we already know the item has no logo. */
fun initialTitleArt(logoUrl: String?, logoKnown: Boolean): TitleArtShown =
    if (logoKnown && logoUrl.isNullOrBlank()) TitleArtShown.Text else TitleArtShown.Nothing

/**
 * First answer wins: once the slot shows the logo or the text it stays that way for this mount, so
 * a title never switches between the two (owner, R4: no flicker).
 */
fun nextTitleArt(current: TitleArtShown, event: TitleArtEvent): TitleArtShown = when {
    current != TitleArtShown.Nothing -> current
    event == TitleArtEvent.LogoDecoded -> TitleArtShown.Logo
    else -> TitleArtShown.Text
}

/**
 * A title as its studio logo (clearLogo) when it has one, otherwise in the app font, in a slot of
 * [maxHeight] that keeps its size. With a logo the slot stays empty until the logo has decoded, then
 * shows it (instant on frame 0 when already in Coil's memory cache); a failed or slow logo
 * ([timeoutMs]) shows the text instead. [logoKnown] false means the item's metadata is still
 * loading: wait the same way. Logos fit inside the slot, aligned bottom start, never cropped.
 */
@Composable
fun TitleArt(
    title: String,
    logoUrl: String?,
    modifier: Modifier = Modifier,
    logoKnown: Boolean = true,
    maxWidth: Dp = 320.dp,
    maxHeight: Dp = 96.dp,
    textStyle: TextStyle = MaterialTheme.typography.displayMedium,
    maxLines: Int = 2,
    imageWidthPx: Int? = null,
    imageHeightPx: Int? = null,
    timeoutMs: Long = TitleLogoTimeoutMs,
) {
    val context = LocalPlatformContext.current
    val initialUrl = logoUrl?.takeIf { it.isNotBlank() }
    val cachedOnMount = remember(title, initialUrl, context) {
        if (initialUrl == null) {
            false
        } else {
            val cache = SingletonImageLoader.get(context).memoryCache
            val key = plexArtworkCacheKey(initialUrl) ?: initialUrl
            cache?.get(MemoryCache.Key(key)) != null
        }
    }
    // State belongs to one title: a slot reused for another title starts over.
    var shown by remember(title) {
        mutableStateOf(
            if (cachedOnMount) TitleArtShown.Logo else initialTitleArt(logoUrl, logoKnown),
        )
    }
    // The URL that decoded, kept so a later metadata refresh can never reload the shown logo to blank.
    var shownUrl by remember(title) { mutableStateOf(if (cachedOnMount) initialUrl else null) }
    var fromMemory by remember(title) { mutableStateOf(cachedOnMount) }

    LaunchedEffect(title) {
        if (shown != TitleArtShown.Nothing) return@LaunchedEffect
        delay(timeoutMs)
        shown = nextTitleArt(shown, TitleArtEvent.TimedOut)
    }
    LaunchedEffect(title, logoKnown, logoUrl) {
        if (shown == TitleArtShown.Nothing && logoKnown && logoUrl.isNullOrBlank()) {
            shown = nextTitleArt(shown, TitleArtEvent.NoLogo)
        }
    }
    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    val logoAlpha = animateFloatAsState(
        targetValue = if (shown == TitleArtShown.Logo) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion || lowSpec || fromMemory) 0 else TitleArtRevealMs,
            easing = LinearEasing,
        ),
        label = "titleArtReveal",
    )

    Box(
        modifier = modifier
            .widthIn(max = maxWidth)
            .height(maxHeight)
            .clearAndSetSemantics { contentDescription = title },
        contentAlignment = Alignment.BottomStart,
    ) {
        if (shown == TitleArtShown.Text) {
            Text(
                text = title,
                style = textStyle,
                color = PlexColors.TextPrimary,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            return@Box
        }
        val url = shownUrl ?: initialUrl ?: return@Box
        val request = remember(context, url, imageWidthPx, imageHeightPx) {
            ImageRequest.Builder(context)
                .data(url)
                .apply {
                    if (imageWidthPx != null && imageHeightPx != null && imageWidthPx > 0 && imageHeightPx > 0) {
                        size(imageWidthPx, imageHeightPx)
                    }
                }
                .scale(Scale.FIT)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            alignment = Alignment.BottomStart,
            modifier = Modifier
                .widthIn(max = maxWidth)
                .height(maxHeight)
                .graphicsLayer {
                    alpha = logoAlpha.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            onSuccess = { state ->
                if (shown == TitleArtShown.Nothing) {
                    fromMemory = state.result.dataSource == DataSource.MEMORY_CACHE
                    shownUrl = url
                }
                shown = nextTitleArt(shown, TitleArtEvent.LogoDecoded)
            },
            onError = { shown = nextTitleArt(shown, TitleArtEvent.LogoFailed) },
        )
    }
}
