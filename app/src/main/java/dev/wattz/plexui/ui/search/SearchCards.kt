package dev.wattz.plexui.ui.search

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.ui.components.ProgressStrip
import dev.wattz.plexui.ui.home.cardImageUrl
import dev.wattz.plexui.ui.kit.KitBadge
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.focusRing
import dev.wattz.plexui.ui.kit.formatRuntime
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.plexFocus
import dev.wattz.plexui.ui.theme.rememberReducedMotion

internal val SearchPosterWidth = 84.dp
private val BestArtWidth = 236.dp
private val BestArtHeight = 133.dp
private val BestShape = RoundedCornerShape(14.dp)
private val BestArtShape = RoundedCornerShape(10.dp)
private val GroupLabelHeight = 22.dp

internal fun bestActionLabel(kind: BestActionKind): String = when (kind) {
    BestActionKind.Resume -> Vocabulary.RESUME
    BestActionKind.Play -> Vocabulary.PLAY
    BestActionKind.Episodes -> SearchCopy.EPISODES
    BestActionKind.Details -> SearchCopy.DETAILS
}

/**
 * S2 best match: one wide card, one focus stop. OK runs [action] (Resume, Play, or open the
 * title); Menu or a long press opens options. Cream ring + 1.02 (FocusKind.WideCard). Fades in
 * cleanly over 75 ms on Standard TVs (instant cut on LowSpec / reduced motion).
 */
@Composable
internal fun SearchBestMatchCard(
    item: MediaItem,
    onServer: Boolean,
    action: BestAction,
    server: SelectedServer,
    onFocus: () -> Unit,
    onClick: () -> Unit,
    onOptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused = interactionSource.collectIsFocusedAsState()
    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    val fadeDurationMs = if (reducedMotion || lowSpec) 0 else PlexMotion.SwapIn
    val fade = remember(item.ratingKey) { Animatable(if (fadeDurationMs == 0) 1f else 0f) }
    LaunchedEffect(item.ratingKey, fadeDurationMs) {
        if (fadeDurationMs == 0) {
            fade.snapTo(1f)
        } else {
            fade.animateTo(1f, tween(fadeDurationMs, easing = PlexMotion.EnterEasing))
        }
    }
    val density = LocalDensity.current
    val artWidthPx = with(density) { BestArtWidth.roundToPx() }
    val artHeightPx = with(density) { BestArtHeight.roundToPx() }
    val imageUrl = cardImageUrl(server, item.landscapePath ?: item.artPath ?: item.posterPath, BestArtWidth, BestArtHeight)
    val title = remember(item) { searchCardTitle(item) }
    val meta = remember(item) {
        listOfNotNull(searchCardSubtitle(item), formatRuntime(item.durationMs).takeIf { !item.isEpisode })
            .joinToString(" · ")
    }
    val reason = if (onServer) SearchCopy.BEST_ON_SERVER else SearchCopy.BEST_NOT_ON_SERVER
    val actionLabel = bestActionLabel(action.kind)
    val accessibleLabel = remember(reason, title, meta, actionLabel, action.sublabel) {
        listOf(reason, title, meta, actionLabel, action.sublabel.orEmpty())
            .filter { it.isNotBlank() }
            .joinToString(", ")
    }

    Surface(
        onClick = onClick,
        onLongClick = onOptions,
        interactionSource = interactionSource,
        modifier = modifier
            .then(
                if (fadeDurationMs > 0) {
                    Modifier.graphicsLayer {
                        alpha = fade.value
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                } else {
                    Modifier
                },
            )
            .fillMaxWidth()
            .onFocusChanged { if (it.isFocused) onFocus() }
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Menu && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                    onOptions()
                    true
                } else {
                    false
                }
            }
            .plexFocus(FocusKind.WideCard, interactionSource, reducedMotion)
            .focusRing(focused, BestShape)
            .semantics { contentDescription = accessibleLabel },
        shape = ClickableSurfaceDefaults.shape(BestShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = PlexColors.Surface,
            contentColor = PlexColors.TextPrimary,
            focusedContainerColor = PlexColors.Surface,
            focusedContentColor = PlexColors.TextPrimary,
            pressedContainerColor = PlexColors.Surface,
            pressedContentColor = PlexColors.TextPrimary,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(BestArtWidth, BestArtHeight)
                    .clip(BestArtShape)
                    .background(PlexColors.RaisedSurface),
            ) {
                SearchArt(imageUrl, artWidthPx, artHeightPx, reducedMotion, lowSpec)
                if (item.progressFraction > 0f) {
                    ProgressStrip(item.progressFraction, Modifier.align(Alignment.BottomStart).fillMaxWidth())
                }
            }
            Column(
                modifier = Modifier.weight(1f).padding(top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(reason, fontSize = 15.sp, color = PlexColors.TextMutedAA, maxLines = 1)
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (meta.isNotBlank()) {
                        Text(meta, style = MaterialTheme.typography.bodyLarge, color = PlexColors.TextSoft, maxLines = 1)
                    }
                    item.contentRating?.takeIf { it.isNotBlank() }?.let { KitBadge(label = it, outlined = true) }
                }
                Spacer(Modifier.height(2.dp))
                BestActionPill(actionLabel, action)
            }
        }
    }
}

/** The action drawn inside the card. Not a focus stop: OK on the card runs it. */
@Composable
private fun BestActionPill(label: String, action: BestAction) {
    val primary = action.playKey != null
    Row(
        modifier = Modifier
            .height(40.dp)
            .clip(KitGlass.Shape)
            .background(if (primary) PlexColors.Accent else PlexColors.RaisedSurface)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (primary) {
            Icon(KitIcons.Play, contentDescription = null, tint = PlexColors.AccentInk, modifier = Modifier.size(18.dp))
        }
        Text(
            text = label,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) PlexColors.AccentInk else PlexColors.TextPrimary,
        )
        action.sublabel?.let {
            Text(it, fontSize = 15.sp, color = if (primary) PlexColors.AccentInk.copy(alpha = 0.85f) else PlexColors.TextMutedAA)
        }
    }
}

@Composable
private fun SearchArt(
    imageUrl: String?,
    widthPx: Int,
    heightPx: Int,
    reducedMotion: Boolean,
    lowSpec: Boolean,
) {
    var failed by remember(imageUrl) { mutableStateOf(false) }
    if (imageUrl.isNullOrBlank() || failed) return
    val context = LocalPlatformContext.current
    val crossfadeMs = if (reducedMotion || lowSpec) 0 else PlexMotion.SwapIn
    val request = remember(context, imageUrl, widthPx, heightPx, crossfadeMs) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .size(widthPx, heightPx)
            .precision(Precision.INEXACT)
            .scale(Scale.FILL)
            .allowRgb565(true)
            .crossfade(crossfadeMs)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
        onError = { failed = true },
    )
}

/**
 * A group label drawn over the first poster of a group in a results row. It may run wider than
 * the poster; the next group's label starts after the divider, so they never overlap.
 */
@Composable
internal fun SearchGroupSlot(
    label: String?,
    width: Dp,
    labelIcon: Boolean = false,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.width(width)) {
        Box(Modifier.height(GroupLabelHeight).fillMaxWidth()) {
            if (label != null) {
                Row(
                    modifier = Modifier.wrapContentWidth(Alignment.Start, unbounded = true),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (labelIcon) {
                        Icon(KitIcons.Cloud, contentDescription = null, tint = PlexColors.TextMutedAA, modifier = Modifier.size(16.dp))
                    }
                    Text(
                        text = label,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (labelIcon) PlexColors.TextMutedAA else PlexColors.TextPrimary,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        content()
    }
}

/** The thin divider between On your server and Not on your server in the one results row. */
@Composable
internal fun SearchGroupDivider(height: Dp) {
    Box(
        Modifier
            .padding(top = GroupLabelHeight + 8.dp)
            .width(1.dp)
            .height(height)
            .background(PlexColors.Line),
    )
}

@Composable
internal fun SearchRowHeading(title: String, aside: String?, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.TextPrimary)
        Spacer(Modifier.weight(1f))
        if (aside != null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(KitIcons.Cloud, contentDescription = null, tint = PlexColors.TextMutedAA, modifier = Modifier.size(16.dp))
                Text(aside, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.TextMutedAA)
            }
        }
    }
}
