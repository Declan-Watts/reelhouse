package dev.wattz.plexui.ui.browse

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.wattz.plexui.data.FirstCharacter
import dev.wattz.plexui.ui.kit.KitBadge
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.SelectedMark
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

internal val BrowseStripHeight = 60.dp
internal val BrowseRailWidth = 36.dp
private val RailItemHeight = 22.dp
private val RailContentPadding = PaddingValues(vertical = 6.dp)

private val RailPanelShape = RoundedCornerShape(PlexDimensions.RadiusPanel)
private val RailBadgeShape = RoundedCornerShape(PlexDimensions.RadiusBadge)
private val RailBubbleShape = RoundedCornerShape(PlexDimensions.RadiusControl)
private val BigLetterShape = RoundedCornerShape(PlexDimensions.RadiusDialog)

private val RailItemKey: (Int, FirstCharacter) -> Any = { _, b -> "${b.label}:${b.offset}" }
private val RailItemContentType: (Int, FirstCharacter) -> Any = { _, _ -> "letter" }

private const val DetailFadeInMs = 80
private val DetailFadeInTween: TweenSpec<Float> = tween(DetailFadeInMs, easing = PlexMotion.EnterEasing)
private val BigLetterInTween: TweenSpec<Float> = tween(PlexMotion.Focus, easing = LinearEasing)
private val BigLetterOutTween: TweenSpec<Float> = tween(PlexMotion.Leave, easing = PlexMotion.ExitEasing)

private class RailIntRef(var value: Int)

/**
 * B2 detail line: a fixed strip above every grid. The left names the focused title once focus has
 * rested [PlexMotion.Rest] (single-slot crisp alpha-in on Standard, instant cut on LowSpec /
 * Reduced Motion; a held key never changes it). The right holds the count and the grid's own
 * controls (Sort, Unwatched). Reads [focused] inside [BrowseDetailSlot], so a focus move never
 * recomposes the screen or the trailing controls.
 */
@Composable
internal fun BrowseDetailStrip(
    focused: State<BrowseDetailLine?>,
    modifier: Modifier = Modifier,
    countText: String? = null,
    placeholder: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(BrowseStripHeight)
            .padding(horizontal = PlexDimensions.SafeHorizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BrowseDetailSlot(
            focused = focused,
            placeholder = placeholder,
            modifier = Modifier.weight(1f),
        )
        if (!countText.isNullOrBlank()) {
            Text(
                text = countText,
                style = MaterialTheme.typography.bodyMedium,
                color = PlexColors.TextMutedAA,
                maxLines = 1,
            )
        }
        trailing()
    }
}

@Composable
private fun BrowseDetailSlot(
    focused: State<BrowseDetailLine?>,
    placeholder: String?,
    modifier: Modifier = Modifier,
) {
    val instantSwap by rememberUpdatedState(rememberReducedMotion() || isLowSpecTv())
    var shown by remember { mutableStateOf(focused.value) }
    val contentAlpha = remember { Animatable(1f) }

    LaunchedEffect(focused) {
        snapshotFlow { focused.value }.collectLatest { next ->
            if (shown != null && next != null) delay(PlexMotion.Rest.toLong())
            if (shown == next) return@collectLatest
            val keyChanged = shown?.key != next?.key
            shown = next
            if (keyChanged && !instantSwap) {
                contentAlpha.snapTo(0f)
                contentAlpha.animateTo(1f, DetailFadeInTween)
            } else if (contentAlpha.value != 1f) {
                contentAlpha.snapTo(1f)
            }
        }
    }

    val line = shown
    Column(
        modifier = modifier.graphicsLayer {
            alpha = contentAlpha.value
            compositingStrategy = CompositingStrategy.ModulateAlpha
        },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = line?.title ?: placeholder.orEmpty(),
            style = MaterialTheme.typography.titleLarge,
            color = PlexColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (line != null && (line.meta.isNotEmpty() || line.status != null)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (line.meta.isNotEmpty()) {
                    Text(
                        text = line.metaText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = PlexColors.TextSoft,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                line.status?.let { KitBadge(label = it) }
            }
        }
    }
}

/**
 * B2 visible A to Z rail beside a title-sorted grid. The current letter (from [focusedPosition])
 * carries the coral mark. [enterRequests] receives focus from the grid's last column: focus lands
 * on the current letter. Up and Down walk letters; focus resting [PlexMotion.Rest] on a new letter
 * calls [onRestJump] (the grid cuts there and the big letter shows). Left or OK calls [onLeave]
 * (focus to the first title of that letter). Back returns to the grid via [onBack].
 */
@Composable
internal fun BrowseLetterRail(
    buckets: List<FirstCharacter>,
    focusedPosition: State<Int>,
    enterRequests: State<Int>,
    sectionType: String?,
    onRestJump: (FirstCharacter) -> Unit,
    onLeave: (FirstCharacter) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val requesters = remember(buckets) { List(buckets.size) { FocusRequester() } }
    val currentIndexState = remember(buckets, focusedPosition) {
        derivedStateOf {
            buckets.indexOfLast { it.offset <= focusedPosition.value }.coerceAtLeast(0)
        }
    }
    val focusedIndexState = remember(buckets) { mutableIntStateOf(-1) }
    val jumpedIndex = remember(buckets) { RailIntRef(-1) }
    val currentOnRestJump by rememberUpdatedState(onRestJump)
    val (singular, plural) = sectionNoun(sectionType)

    LetterRailBackHandler(focusedIndex = focusedIndexState, onBack = onBack)

    // Enter from the grid: bring the current letter into view, then focus it.
    LaunchedEffect(buckets, enterRequests) {
        snapshotFlow { enterRequests.value }.collect { request ->
            if (request == 0 || buckets.isEmpty()) return@collect
            val target = currentIndexState.value
            jumpedIndex.value = target
            if (listState.layoutInfo.visibleItemsInfo.none { it.index == target }) {
                listState.scrollToItem((target - 3).coerceAtLeast(0))
            }
            withFrameNanos { }
            if (runCatching { requesters[target].requestFocus() }.isFailure) {
                withFrameNanos { }
                runCatching { requesters[target].requestFocus() }
            }
        }
    }

    // Focus resting on a new letter jumps the grid there (a cut).
    LaunchedEffect(buckets, focusedIndexState) {
        snapshotFlow { focusedIndexState.intValue }.collectLatest { index ->
            if (index < 0 || index == jumpedIndex.value) return@collectLatest
            delay(PlexMotion.Rest.toLong())
            buckets.getOrNull(index)?.let {
                jumpedIndex.value = index
                currentOnRestJump(it)
            }
        }
    }

    Box(modifier = modifier.width(BrowseRailWidth).fillMaxHeight()) {
        LazyColumn(
            state = listState,
            contentPadding = RailContentPadding,
            modifier = Modifier
                .fillMaxSize()
                .background(PlexColors.Surface, RailPanelShape)
                .focusGroup(),
        ) {
            itemsIndexed(
                items = buckets,
                key = RailItemKey,
                contentType = RailItemContentType,
            ) { index, bucket ->
                LetterRailItem(
                    bucket = bucket,
                    index = index,
                    isFirst = index == 0,
                    isLast = index == buckets.lastIndex,
                    requester = requesters[index],
                    currentIndexState = currentIndexState,
                    focusedIndexState = focusedIndexState,
                    onLeave = onLeave,
                )
            }
        }
        // The letter and its count beside the rail while it has focus (isolated sibling scope).
        LetterRailCountPill(
            buckets = buckets,
            focusedIndex = focusedIndexState,
            singular = singular,
            plural = plural,
            modifier = Modifier.align(Alignment.TopEnd),
        )
    }
}

@Composable
private fun LetterRailBackHandler(
    focusedIndex: State<Int>,
    onBack: () -> Unit,
) {
    val enabled by remember(focusedIndex) { derivedStateOf { focusedIndex.value >= 0 } }
    BackHandler(enabled = enabled, onBack = onBack)
}

@Composable
private fun LetterRailCountPill(
    buckets: List<FirstCharacter>,
    focusedIndex: State<Int>,
    singular: String,
    plural: String,
    modifier: Modifier = Modifier,
) {
    val bucket = buckets.getOrNull(focusedIndex.value) ?: return
    Box(
        modifier = modifier
            .offset(x = (-44).dp, y = 6.dp)
            .background(PlexColors.FocusFill, RailBubbleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = BrowseCopy.letterCount(bucket.label, bucket.count, singular, plural),
            style = PlexTextStyles.LabelMediumSemiBold,
            color = PlexColors.FocusInk,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun LetterRailItem(
    bucket: FirstCharacter,
    index: Int,
    isFirst: Boolean,
    isLast: Boolean,
    requester: FocusRequester,
    currentIndexState: State<Int>,
    focusedIndexState: MutableIntState,
    onLeave: (FirstCharacter) -> Unit,
) {
    val isCurrent by remember(currentIndexState, index) {
        derivedStateOf { currentIndexState.value == index }
    }
    val interactionSource = remember { MutableInteractionSource() }
    val onClick = remember(bucket, onLeave) { { onLeave(bucket) } }
    val itemModifier = remember(requester, isFirst, isLast, index, focusedIndexState, bucket, onLeave) {
        Modifier
            .fillMaxWidth()
            .height(RailItemHeight)
            .padding(horizontal = 4.dp)
            .focusRequester(requester)
            // Right stays; Up at A and Down at Z stay. Left is handled below (to the grid).
            .focusProperties {
                right = FocusRequester.Cancel
                if (isFirst) up = FocusRequester.Cancel
                if (isLast) down = FocusRequester.Cancel
            }
            .onFocusChanged {
                if (it.isFocused) focusedIndexState.intValue = index
                else if (focusedIndexState.intValue == index) focusedIndexState.intValue = -1
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown && event.key == Key.DirectionLeft) {
                    onLeave(bucket)
                    true
                } else {
                    false
                }
            }
    }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = itemModifier,
        shape = ClickableSurfaceDefaults.shape(RailBadgeShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (isCurrent) PlexColors.TextPrimary else PlexColors.TextSoft,
            focusedContainerColor = PlexColors.FocusFill,
            focusedContentColor = PlexColors.FocusInk,
            pressedContainerColor = PlexColors.FocusFill,
            pressedContentColor = PlexColors.FocusInk,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = bucket.label,
                fontSize = 14.sp,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                color = LocalContentColor.current,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
            if (isCurrent) SelectedMark(Modifier.align(Alignment.BottomCenter), width = 12.dp)
        }
    }
}

/**
 * The large letter shown at the centre after a letter jump: in, holds 600 ms, fades out, and
 * unmounts so no invisible 120 sp overlay stays in layout/semantics. Collects [jumpFlow] directly
 * so letter jumps never recompose the surrounding Browse screen or poster grid.
 */
@Composable
internal fun BrowseBigLetter(
    jumpFlow: StateFlow<Pair<String, Int>?>,
    modifier: Modifier = Modifier,
) {
    val current by jumpFlow.collectAsStateWithLifecycle()
    val active = current ?: return
    var visible by remember(active) { mutableStateOf(true) }
    if (!visible) return
    val instant = rememberReducedMotion() || isLowSpecTv()
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(active) {
        if (instant) {
            alpha.snapTo(1f)
            delay(600)
            alpha.snapTo(0f)
        } else {
            alpha.snapTo(0f)
            alpha.animateTo(1f, BigLetterInTween)
            delay(600)
            alpha.animateTo(0f, BigLetterOutTween)
        }
        visible = false
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = active.first,
            fontSize = 120.sp,
            fontWeight = FontWeight.Bold,
            color = PlexColors.TextPrimary,
            modifier = Modifier
                .graphicsLayer { this.alpha = alpha.value }
                .background(PlexColors.PanelFill, BigLetterShape)
                .padding(horizontal = 40.dp, vertical = 8.dp),
        )
    }
}
