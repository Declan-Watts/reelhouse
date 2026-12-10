package dev.wattz.plexui.ui.kit

import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.components.KeepScrollPositionSpec
import dev.wattz.plexui.ui.components.RowPivotBringIntoViewSpec
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

private val RowContentPadding = PaddingValues(horizontal = PlexDimensions.SafeHorizontal, vertical = 12.dp)
private val RowScrollTweenStandard: TweenSpec<Float> = tween(PlexMotion.Slide, easing = PlexMotion.EnterEasing)
private val RowScrollTweenLowSpec: TweenSpec<Float> = tween(110, easing = PlexMotion.EnterEasing)

private class PosterRowScrollTracker {
    var rowCoords: LayoutCoordinates? = null
    var lastFocusedCoords: LayoutCoordinates? = null
    var scrollJob: Job? = null
}

/** Reusable horizontal row with consistent safe-margin padding, fast focus scroll, and optional artwork prefetch. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun <T> PosterRow(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    itemSpacing: Dp = PlexDimensions.GapPoster,
    listState: LazyListState = rememberLazyListState(),
    contentType: (T) -> Any? = { null },
    bringIntoViewSpec: BringIntoViewSpec? = null,
    prefetchImageUrl: ((T) -> String?)? = null,
    prefetchWidthPx: Int = 0,
    prefetchHeightPx: Int = 0,
    itemContent: @Composable (index: Int, item: T) -> Unit,
) {
    if (items.isEmpty()) return
    val lowSpec = isLowSpecTv()
    val reducedMotion = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val safeHorizontalPx = with(LocalDensity.current) { PlexDimensions.SafeHorizontal.toPx() }

    val customNonPivotSpec = bringIntoViewSpec?.takeIf { it !is RowPivotBringIntoViewSpec }
    val pivotSpec = (bringIntoViewSpec as? RowPivotBringIntoViewSpec)
        ?: remember { RowPivotBringIntoViewSpec() }
    val resolvedBringIntoView = customNonPivotSpec ?: KeepScrollPositionSpec
    val tracker = remember(listState) { PosterRowScrollTracker() }

    val itemKey = remember(key) { { _: Int, item: T -> key(item) } }
    val itemContentType = remember(contentType) { { _: Int, item: T -> contentType(item) } }

    if (prefetchImageUrl != null) {
        val context = LocalPlatformContext.current
        val prefetched = remember(items, prefetchWidthPx, prefetchHeightPx) { HashSet<String>() }
        LaunchedEffect(listState, items, prefetchImageUrl, prefetchWidthPx, prefetchHeightPx, lowSpec) {
            val loader = SingletonImageLoader.get(context)
            val lookahead = if (lowSpec) 2 else 3
            snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
                .distinctUntilChanged()
                .collect { lastVisible ->
                    if (lastVisible == null) return@collect
                    if (DpadHold.isHeld()) DpadHold.held.first { !it }
                    val start = lastVisible + 1
                    val end = (lastVisible + lookahead).coerceAtMost(items.lastIndex)
                    for (i in start..end) {
                        val url = prefetchImageUrl(items[i])?.takeIf { it.isNotBlank() } ?: continue
                        if (!prefetched.add(url)) continue
                        val request = ImageRequest.Builder(context)
                            .data(url)
                            .apply {
                                if (prefetchWidthPx > 0 && prefetchHeightPx > 0) {
                                    size(prefetchWidthPx, prefetchHeightPx)
                                    precision(Precision.INEXACT)
                                }
                            }
                            .scale(Scale.FILL)
                            .allowRgb565(true)
                            .build()
                        loader.enqueue(request)
                    }
                }
        }
    }

    val fastScrollModifier = if (customNonPivotSpec == null) {
        Modifier
            .onGloballyPositioned { tracker.rowCoords = it }
            .onFocusedBoundsChanged { childCoords ->
                if (childCoords == null) {
                    tracker.lastFocusedCoords = null
                    return@onFocusedBoundsChanged
                }
                // Only scroll when a different item gains focus, never re-trigger during scroll frames.
                if (childCoords === tracker.lastFocusedCoords) return@onFocusedBoundsChanged
                tracker.lastFocusedCoords = childCoords
                if (pivotSpec.suppressed) return@onFocusedBoundsChanged
                val parent = tracker.rowCoords ?: return@onFocusedBoundsChanged
                if (!parent.isAttached || !childCoords.isAttached) return@onFocusedBoundsChanged
                val bounds = runCatching { parent.localBoundingBoxOf(childCoords, clipBounds = false) }.getOrNull()
                    ?: return@onFocusedBoundsChanged
                val containerWidth = (parent.size.width.toFloat() - safeHorizontalPx * 2f).coerceAtLeast(0f)
                val offset = bounds.left - safeHorizontalPx
                val delta = pivotSpec.calculateScrollDistance(
                    offset = offset,
                    size = bounds.width,
                    containerSize = containerWidth,
                    useComfortZone = lowSpec,
                )
                if (abs(delta) <= 1f) return@onFocusedBoundsChanged
                if (delta < 0f && !listState.canScrollBackward) return@onFocusedBoundsChanged
                if (delta > 0f && !listState.canScrollForward) return@onFocusedBoundsChanged
                tracker.scrollJob?.cancel()
                val instant = reducedMotion || DpadHold.isHeld()
                tracker.scrollJob = scope.launch {
                    if (instant) {
                        listState.scrollBy(delta)
                    } else {
                        listState.animateScrollBy(
                            value = delta,
                            animationSpec = if (lowSpec) RowScrollTweenLowSpec else RowScrollTweenStandard,
                        )
                    }
                }
            }
    } else {
        Modifier
    }

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = PlexColors.TextPrimary,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = PlexColors.TextMutedAA,
                )
            }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides resolvedBringIntoView) {
            LazyRow(
                state = listState,
                modifier = Modifier
                    .trackDpadHold()
                    .then(fastScrollModifier),
                contentPadding = RowContentPadding,
                horizontalArrangement = Arrangement.spacedBy(itemSpacing),
            ) {
                itemsIndexed(
                    items = items,
                    key = itemKey,
                    contentType = itemContentType,
                ) { index, item ->
                    itemContent(index, item)
                }
            }
        }
    }
}
