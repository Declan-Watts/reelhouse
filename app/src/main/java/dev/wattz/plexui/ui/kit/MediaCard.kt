package dev.wattz.plexui.ui.kit

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.decode.DataSource
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.data.plexArtworkCacheKey
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.components.ProgressStrip
import dev.wattz.plexui.ui.home.LandscapeCardHeight
import dev.wattz.plexui.ui.home.LandscapeCardWidth
import dev.wattz.plexui.ui.home.PosterCardHeight
import dev.wattz.plexui.ui.home.PosterCardWidth
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.plexFocusMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val KitCardShape = RoundedCornerShape(PlexDimensions.RadiusCard)
private val KitPillShape = RoundedCornerShape(PlexDimensions.RadiusChip)
private val CardSurfacePainter = ColorPainter(PlexColors.Surface)
private const val CardCrossfadeMs = 80

/**
 * Pure 2:3 kit poster card with reserved caption space, watched check, progress strip,
 * not-on-server cloud glyph, branded fallback tile, and Menu / long-press options.
 */
@Composable
fun PosterCard(
    title: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onFocus: (() -> Unit)? = null,
    onOptions: (() -> Unit)? = null,
    watched: Boolean = false,
    progressFraction: Float = 0f,
    notOnServer: Boolean = false,
    badgeLabel: String? = null,
    width: Dp = PosterCardWidth,
    showCaption: Boolean = true,
    reserveSubtitleLine: Boolean = false,
    titleMaxLines: Int = 2,
    onArtworkLoaded: ((DataSource) -> Unit)? = null,
) {
    val height = if (width == PosterCardWidth) PosterCardHeight else width * 1.5f
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = with(density) { height.roundToPx() }
    val accessible = remember(title, subtitle, watched, notOnServer, badgeLabel) {
        buildCardDescription(title, subtitle, watched, null, notOnServer, badgeLabel)
    }

    Column(modifier = Modifier.width(width)) {
        KitCardFrame(
            title = title,
            subtitle = subtitle,
            imageUrl = imageUrl,
            accessibleLabel = accessible,
            onClick = onClick,
            onFocus = onFocus,
            onOptions = onOptions,
            showFallbackText = !showCaption,
            imageWidthPx = widthPx,
            imageHeightPx = heightPx,
            onArtworkLoaded = onArtworkLoaded,
            modifier = modifier.width(width).height(height),
        ) {
            CardOverlays(
                watched = watched,
                progressFraction = progressFraction,
                timeLeftLabel = null,
                episodeCodeLabel = null,
                notOnServer = notOnServer,
                badgeLabel = badgeLabel,
            )
        }
        if (showCaption) {
            KitCardCaption(
                title = title,
                subtitle = subtitle,
                reserveSubtitleLine = reserveSubtitleLine,
                titleLines = titleMaxLines,
                reserveTitleLines = true,
            )
        }
    }
}

/**
 * Pure 16:9 kit landscape card for Continue Watching, episodes and spotlight-adjacent rails.
 */
@Composable
fun LandscapeCard(
    title: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onFocus: (() -> Unit)? = null,
    onOptions: (() -> Unit)? = null,
    watched: Boolean = false,
    progressFraction: Float = 0f,
    timeLeftLabel: String? = null,
    episodeCodeLabel: String? = null,
    notOnServer: Boolean = false,
    badgeLabel: String? = null,
    width: Dp = LandscapeCardWidth,
    height: Dp = LandscapeCardHeight,
    showCaption: Boolean = true,
    reserveSubtitleLine: Boolean = true,
    titleMaxLines: Int = 2,
    onArtworkLoaded: ((DataSource) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = with(density) { height.roundToPx() }
    val accessible = remember(title, subtitle, watched, timeLeftLabel, notOnServer, badgeLabel) {
        buildCardDescription(title, subtitle, watched, timeLeftLabel, notOnServer, badgeLabel)
    }

    Column(modifier = Modifier.width(width)) {
        KitCardFrame(
            title = title,
            subtitle = subtitle,
            imageUrl = imageUrl,
            accessibleLabel = accessible,
            onClick = onClick,
            onFocus = onFocus,
            onOptions = onOptions,
            showFallbackText = !showCaption,
            imageWidthPx = widthPx,
            imageHeightPx = heightPx,
            onArtworkLoaded = onArtworkLoaded,
            modifier = modifier.width(width).height(height),
        ) {
            CardOverlays(
                watched = watched,
                progressFraction = progressFraction,
                timeLeftLabel = timeLeftLabel,
                episodeCodeLabel = episodeCodeLabel,
                notOnServer = notOnServer,
                badgeLabel = badgeLabel,
            )
        }
        if (showCaption) {
            KitCardCaption(
                title = title,
                subtitle = subtitle,
                reserveSubtitleLine = reserveSubtitleLine,
                titleLines = titleMaxLines,
                reserveTitleLines = false,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun KitCardFrame(
    title: String,
    subtitle: String?,
    imageUrl: String?,
    accessibleLabel: String,
    onClick: () -> Unit,
    onFocus: (() -> Unit)?,
    onOptions: (() -> Unit)?,
    modifier: Modifier = Modifier,
    showFallbackText: Boolean = false,
    imageWidthPx: Int = 0,
    imageHeightPx: Int = 0,
    onArtworkLoaded: ((DataSource) -> Unit)? = null,
    overlay: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    val context = LocalPlatformContext.current
    var failed by remember(imageUrl) { mutableStateOf(false) }
    // Cards entering while a D-pad key is held show their artwork without the reveal (R4-F-9).
    val enteredWhileHeld = remember(imageUrl) { DpadHold.isHeld() }
    val instantReveal = reducedMotion || lowSpec || enteredWhileHeld
    val cachedOnMount = remember(context, imageUrl, showFallbackText) {
        if (!showFallbackText || imageUrl.isNullOrBlank()) {
            false
        } else {
            val cache = SingletonImageLoader.get(context).memoryCache
            val key = plexArtworkCacheKey(imageUrl) ?: imageUrl
            cache?.get(MemoryCache.Key(key)) != null
        }
    }
    var coverOpaque by remember(imageUrl, showFallbackText) { mutableStateOf(cachedOnMount) }

    val menuModifier = if (onOptions != null) {
        Modifier.onPreviewKeyEvent { event ->
            if (event.key == Key.Menu &&
                event.type == KeyEventType.KeyDown &&
                event.nativeKeyEvent.repeatCount == 0
            ) {
                onOptions()
                true
            } else {
                false
            }
        }
    } else {
        Modifier
    }

    val clickModifier = if (onOptions != null) {
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
            onLongClick = onOptions,
        )
    } else {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
        )
    }

    val focusState = remember { CardFocusVisualState() }

    Box(
        modifier = modifier
            .then(menuModifier)
            .cardFocus(
                visualState = focusState,
                interactionSource = interactionSource,
                reducedMotion = reducedMotion,
                lowSpec = lowSpec,
                cornerRadius = PlexDimensions.RadiusCard,
                borderWidth = PlexDimensions.FocusBorderWidth,
                borderColor = PlexColors.TextPrimary,
                onFocused = onFocus,
            )
            .then(clickModifier)
            .semantics { contentDescription = accessibleLabel },
    ) {
        val hasArtwork = !imageUrl.isNullOrBlank() && !failed
        if (!hasArtwork || (showFallbackText && !coverOpaque)) {
            FallbackTile(title = title, subtitle = subtitle, showText = showFallbackText)
        }
        if (hasArtwork) {
            val crossfadeMs = if (instantReveal) 0 else CardCrossfadeMs
            val request = remember(context, imageUrl, crossfadeMs, imageWidthPx, imageHeightPx) {
                ImageRequest.Builder(context)
                    .data(imageUrl)
                    .apply {
                        if (imageWidthPx > 0 && imageHeightPx > 0) {
                            size(imageWidthPx, imageHeightPx)
                            precision(Precision.INEXACT)
                        }
                    }
                    .scale(Scale.FILL)
                    .allowRgb565(true)
                    .crossfade(crossfadeMs)
                    .build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                placeholder = if (showFallbackText) null else CardSurfacePainter,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { result ->
                    if (showFallbackText && !coverOpaque) coverOpaque = true
                    onArtworkLoaded?.invoke(result.result.dataSource)
                },
                onError = { failed = true },
            )
        }
        overlay()
    }
}

private class CardFocusVisualState {
    var focused: Boolean = false
    var onBorderChanged: (() -> Unit)? = null
}

private fun Modifier.cardFocus(
    visualState: CardFocusVisualState,
    interactionSource: InteractionSource,
    reducedMotion: Boolean,
    lowSpec: Boolean,
    cornerRadius: Dp,
    borderWidth: Dp,
    borderColor: Color,
    onFocused: (() -> Unit)?,
): Modifier = this
    .then(
        CardFocusScaleElement(
            visualState = visualState,
            interactionSource = interactionSource,
            reducedMotion = reducedMotion,
            lowSpec = lowSpec,
            onFocused = onFocused,
        ),
    )
    .then(
        CardFocusBorderElement(
            visualState = visualState,
            cornerRadius = cornerRadius,
            borderWidth = borderWidth,
            borderColor = borderColor,
        ),
    )

private data class CardFocusScaleElement(
    val visualState: CardFocusVisualState,
    val interactionSource: InteractionSource,
    val reducedMotion: Boolean,
    val lowSpec: Boolean,
    val onFocused: (() -> Unit)?,
) : ModifierNodeElement<CardFocusScaleNode>() {
    override fun create(): CardFocusScaleNode = CardFocusScaleNode(
        visualState = visualState,
        interactionSource = interactionSource,
        reducedMotion = reducedMotion,
        lowSpec = lowSpec,
        onFocused = onFocused,
    )

    override fun update(node: CardFocusScaleNode) {
        node.updateParams(
            visualState = visualState,
            interactionSource = interactionSource,
            reducedMotion = reducedMotion,
            lowSpec = lowSpec,
            onFocused = onFocused,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "cardFocusScale"
    }
}

/**
 * Zero-recomposition card focus/press motion + rounded-corner clip node (1 RenderNode per card):
 * - Scales and clips the card to [KitCardShape] on a single GPU graphics layer
 *   (1.04 in and 1.0 out in 75 ms, -0.04 press dip in 50 ms, snaps when D-pad is held or LowSpec unfocus).
 * - Elevates zIndex while focused without recomposing card artwork or overlays.
 */
private class CardFocusScaleNode(
    private var visualState: CardFocusVisualState,
    private var interactionSource: InteractionSource,
    private var reducedMotion: Boolean,
    private var lowSpec: Boolean,
    private var onFocused: (() -> Unit)?,
) : Modifier.Node(), FocusEventModifierNode, LayoutModifierNode {
    private val scaleAnim = Animatable(1f)
    private var focused = false
    private var pressCount = 0
    private var interactionsJob: Job? = null
    private var scaleJob: Job? = null

    override fun onAttach() {
        if (!focused && scaleAnim.value != 1f) {
            coroutineScope.launch { scaleAnim.snapTo(1f) }
        }
        collectPressInteractions()
    }

    override fun onDetach() {
        interactionsJob?.cancel()
        interactionsJob = null
        scaleJob?.cancel()
        scaleJob = null
        focused = false
        visualState.focused = false
        pressCount = 0
    }

    fun updateParams(
        visualState: CardFocusVisualState,
        interactionSource: InteractionSource,
        reducedMotion: Boolean,
        lowSpec: Boolean,
        onFocused: (() -> Unit)?,
    ) {
        val sourceChanged = this.interactionSource !== interactionSource
        val motionChanged = this.reducedMotion != reducedMotion || this.lowSpec != lowSpec
        this.visualState = visualState
        this.visualState.focused = focused
        this.interactionSource = interactionSource
        this.reducedMotion = reducedMotion
        this.lowSpec = lowSpec
        this.onFocused = onFocused
        if (sourceChanged && isAttached) {
            pressCount = 0
            collectPressInteractions()
        }
        if (motionChanged && isAttached) {
            animateToTarget()
        }
    }

    private fun collectPressInteractions() {
        interactionsJob?.cancel()
        interactionsJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                val wasPressed = pressCount > 0
                when (interaction) {
                    is PressInteraction.Press -> pressCount++
                    is PressInteraction.Release,
                    is PressInteraction.Cancel,
                    -> pressCount = (pressCount - 1).coerceAtLeast(0)
                }
                if ((pressCount > 0) != wasPressed) {
                    animateToTarget()
                }
            }
        }
    }

    override fun onFocusEvent(focusState: FocusState) {
        val nowFocused = focusState.isFocused
        if (nowFocused == focused) return
        focused = nowFocused
        visualState.focused = nowFocused
        visualState.onBorderChanged?.invoke()
        if (nowFocused) {
            onFocused?.invoke()
        }
        invalidatePlacement()
        if (isAttached) {
            animateToTarget()
        }
    }

    private fun animateToTarget() {
        val (target, durationMs) = plexFocusMotion(
            kind = FocusKind.Card,
            focused = focused,
            pressed = pressCount > 0,
            reducedMotion = reducedMotion,
            lowSpec = lowSpec,
            held = DpadHold.isHeld(),
        )
        if (target == scaleAnim.value && !scaleAnim.isRunning) return
        if (target == scaleAnim.targetValue && scaleAnim.isRunning) return
        scaleJob?.cancel()
        scaleJob = coroutineScope.launch {
            if (durationMs == 0) {
                scaleAnim.snapTo(target)
            } else {
                scaleAnim.animateTo(
                    targetValue = target,
                    animationSpec = PlexMotion.focusScaleTween(durationMs),
                )
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        val z = if (focused) 1f else 0f
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0, zIndex = z) {
                val s = scaleAnim.value
                scaleX = s
                scaleY = s
                shape = KitCardShape
                clip = true
            }
        }
    }
}

private data class CardFocusBorderElement(
    val visualState: CardFocusVisualState,
    val cornerRadius: Dp,
    val borderWidth: Dp,
    val borderColor: Color,
) : ModifierNodeElement<CardFocusBorderNode>() {
    override fun create(): CardFocusBorderNode = CardFocusBorderNode(
        visualState = visualState,
        cornerRadius = cornerRadius,
        borderWidth = borderWidth,
        borderColor = borderColor,
    )

    override fun update(node: CardFocusBorderNode) {
        node.updateParams(
            visualState = visualState,
            cornerRadius = cornerRadius,
            borderWidth = borderWidth,
            borderColor = borderColor,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "cardFocusBorder"
    }
}

/** Draws the crisp 1-frame inset focus border inside [CardFocusScaleNode]'s graphicsLayer. */
private class CardFocusBorderNode(
    private var visualState: CardFocusVisualState,
    private var cornerRadius: Dp,
    private var borderWidth: Dp,
    private var borderColor: Color,
) : Modifier.Node(), DrawModifierNode {
    private var cachedStrokePx = -1f
    private var cachedStroke = Stroke(width = 0f)

    override fun onAttach() {
        visualState.onBorderChanged = { invalidateDraw() }
    }

    override fun onDetach() {
        visualState.onBorderChanged = null
    }

    fun updateParams(
        visualState: CardFocusVisualState,
        cornerRadius: Dp,
        borderWidth: Dp,
        borderColor: Color,
    ) {
        val drawChanged = this.cornerRadius != cornerRadius ||
            this.borderWidth != borderWidth ||
            this.borderColor != borderColor ||
            this.visualState !== visualState
        if (this.visualState !== visualState) {
            this.visualState.onBorderChanged = null
            this.visualState = visualState
            if (isAttached) this.visualState.onBorderChanged = { invalidateDraw() }
        }
        this.cornerRadius = cornerRadius
        this.borderWidth = borderWidth
        this.borderColor = borderColor
        if (drawChanged && visualState.focused) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (visualState.focused) {
            val strokePx = borderWidth.toPx()
            if (strokePx != cachedStrokePx) {
                cachedStrokePx = strokePx
                cachedStroke = Stroke(width = strokePx)
            }
            val half = strokePx / 2f
            val radiusPx = (cornerRadius.toPx() - half).coerceAtLeast(0f)
            drawRoundRect(
                color = borderColor,
                topLeft = Offset(half, half),
                size = Size(size.width - strokePx, size.height - strokePx),
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                style = cachedStroke,
            )
        }
    }
}

@Composable
internal fun BoxScope.CardOverlays(
    watched: Boolean,
    progressFraction: Float,
    timeLeftLabel: String?,
    episodeCodeLabel: String?,
    notOnServer: Boolean,
    badgeLabel: String?,
) {
    if (!badgeLabel.isNullOrBlank()) {
        val isNew = badgeLabel == Vocabulary.NEW
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .background(if (isNew) PlexColors.TextPrimary else PlexColors.Background.copy(alpha = 0.85f), KitPillShape)
                .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
            Text(
                text = badgeLabel,
                style = PlexTextStyles.MicroBadge,
                color = if (isNew) PlexColors.Background else PlexColors.TextPrimary,
            )
        }
    } else if (notOnServer) {
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(8.dp)
                .size(22.dp)
                .background(PlexColors.Background.copy(alpha = 0.82f), KitPillShape)
                .semantics { contentDescription = Vocabulary.NOT_ON_YOUR_SERVER },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = KitIcons.Cloud,
                contentDescription = null,
                tint = PlexColors.TextPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }

    if (watched) {
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp)
                .size(20.dp)
                .background(PlexColors.TextPrimary, CircleShape)
                .semantics { contentDescription = Vocabulary.WATCHED },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = KitIcons.Check,
                contentDescription = null,
                tint = PlexColors.Background,
                modifier = Modifier.size(13.dp),
            )
        }
    }

    if (!episodeCodeLabel.isNullOrBlank()) {
        Text(
            text = episodeCodeLabel,
            style = PlexTextStyles.MicroBadge,
            color = PlexColors.TextPrimary,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp, bottom = if (progressFraction > 0f) 10.dp else 8.dp)
                .background(PlexColors.Scrim, KitPillShape)
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }

    if (!timeLeftLabel.isNullOrBlank()) {
        Text(
            text = timeLeftLabel,
            style = PlexTextStyles.MicroBadge,
            color = PlexColors.TextPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 8.dp, bottom = if (progressFraction > 0f) 10.dp else 8.dp)
                .background(PlexColors.Scrim, KitPillShape)
                .padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }

    if (progressFraction > 0f) {
        ProgressStrip(
            fraction = progressFraction,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth(),
        )
    }
}

@Composable
internal fun KitCardCaption(
    title: String,
    subtitle: String?,
    reserveSubtitleLine: Boolean,
    titleLines: Int = 2,
    reserveTitleLines: Boolean = true,
) {
    val showSubtitle = !subtitle.isNullOrBlank() || reserveSubtitleLine
    // Reserve the full caption height on the Column, not on the title, so a one-line title keeps
    // its year snug underneath and cards in a row still line up (web N6).
    val minHeight = if (reserveTitleLines) {
        with(LocalDensity.current) {
            (CaptionTitleLineHeight * titleLines).toDp() +
                if (showSubtitle) CaptionSubtitleGap + CaptionSubtitleLineHeight.toDp() else 0.dp
        }
    } else {
        0.dp
    }
    Spacer(modifier = Modifier.height(9.dp))
    Column(modifier = Modifier.heightIn(min = minHeight)) {
        Text(
            text = title,
            style = PlexTextStyles.CardTitle,
            color = PlexColors.TextPrimary,
            minLines = 1,
            maxLines = titleLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (showSubtitle) {
            Spacer(modifier = Modifier.height(CaptionSubtitleGap))
            Text(
                text = subtitle.orEmpty(),
                style = PlexTextStyles.CardSubtitle,
                color = PlexColors.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val CaptionTitleLineHeight = 20.sp
private val CaptionSubtitleLineHeight = 18.sp
private val CaptionSubtitleGap = 2.dp

private fun buildCardDescription(
    title: String,
    subtitle: String?,
    watched: Boolean,
    timeLeftLabel: String?,
    notOnServer: Boolean,
    badgeLabel: String?,
): String = buildList {
    add(title)
    if (!subtitle.isNullOrBlank()) add(subtitle)
    if (!timeLeftLabel.isNullOrBlank()) add(timeLeftLabel)
    if (watched) add(Vocabulary.WATCHED)
    if (!badgeLabel.isNullOrBlank()) add(badgeLabel)
    else if (notOnServer) add(Vocabulary.NOT_ON_YOUR_SERVER)
}.joinToString(", ")
