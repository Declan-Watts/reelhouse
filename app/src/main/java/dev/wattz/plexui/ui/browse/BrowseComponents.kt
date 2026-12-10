package dev.wattz.plexui.ui.browse

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.Image as CoilImage
import coil3.compose.LocalPlatformContext
import coil3.compose.asPainter
import dev.wattz.plexui.data.GenreGroup
import dev.wattz.plexui.data.LibrarySection
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.discoverGenreSlug
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.components.GenreTileArt
import dev.wattz.plexui.ui.components.GenreTileHeight
import dev.wattz.plexui.ui.components.GenreTileWidth
import dev.wattz.plexui.ui.kit.BackButton
import dev.wattz.plexui.ui.kit.Chip
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitCardFrame
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.PosterCard
import dev.wattz.plexui.ui.kit.SegmentOption
import dev.wattz.plexui.ui.kit.SegmentedControl
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.plexFocusMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val BrowseTileShape = RoundedCornerShape(PlexDimensions.RadiusCard)
private val LargeGenreTileHeight = 128.dp
private val LargeGenreTileWidth = 280.dp

private val WarmFallbackBrushes = listOf(
    Brush.linearGradient(listOf(Color(0xFF3E2D2C), Color(0xFF1A1D26))),
    Brush.linearGradient(listOf(Color(0xFF2B3142), Color(0xFF1A1D26))),
    Brush.linearGradient(listOf(Color(0xFF263A3A), Color(0xFF1A1D26))),
    Brush.linearGradient(listOf(Color(0xFF3A3326), Color(0xFF1A1D26))),
    Brush.linearGradient(listOf(Color(0xFF2E2A3F), Color(0xFF1A1D26))),
)

private val GenreScrim62 = PlexColors.Background.copy(alpha = 0.62f)
private val GenreScrim95 = PlexColors.Background.copy(alpha = 0.95f)
private val GenreScrim98 = PlexColors.Background.copy(alpha = 0.98f)

private val GenreTileLargeStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 24.sp,
    lineHeight = 28.sp,
    color = PlexColors.TextPrimary,
)

private val GenreTileSmallStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 19.sp,
    lineHeight = 23.sp,
    color = PlexColors.TextPrimary,
)

private val NoOpSelectType: (String) -> Unit = {}

internal fun browseGenreArtKey(group: GenreGroup): String? =
    if (discoverGenreSlug(group.label) != null) {
        "discover:${group.slug}"
    } else {
        group.tagIds.firstOrNull()?.takeIf { it.isNotBlank() }
    }

/**
 * Browse genre tile for a merged [GenreGroup].
 * Uses a single-RenderNode zero-recomposition focus/clip/border node (matching [KitCardFrame]),
 * skips fallback gradient overdraw once artwork is loaded, and omits blurred glyph shadows since
 * the bottom scrim is already 95–98% opaque.
 * Eliminates the 1 px unscrimmed bottom artifact observed at gate by ending the scrim gradient
 * 2 px above the bottom edge, overshooting the draw rect, and painting a 4 px bottom guard strip.
 */
@Composable
internal fun BrowseGenreTile(
    group: GenreGroup,
    index: Int,
    sectionId: String,
    art: GenreTileArt,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocus: (() -> Unit)? = null,
    countLabel: String? = null,
    large: Boolean = false,
) {
    val density = LocalDensity.current
    val context = LocalPlatformContext.current
    val artKey = remember(group) { browseGenreArtKey(group) }
    val tileHeight = if (large) LargeGenreTileHeight else GenreTileHeight
    val artWidth = if (large) LargeGenreTileWidth else GenreTileWidth

    val image by produceState<CoilImage?>(null, art, sectionId, artKey, group.label, density, context, large) {
        value = null
        if (!artKey.isNullOrBlank()) {
            value = with(density) {
                catalogResult {
                    art.image(
                        context = context,
                        sectionId = sectionId,
                        genreId = artKey,
                        name = group.label,
                        width = artWidth.roundToPx(),
                        height = tileHeight.roundToPx(),
                    )
                }.getOrNull()
            }
        }
    }

    val interactionSource = remember { MutableInteractionSource() }
    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    val focusState = remember { GenreTileFocusVisualState() }
    val focusKind = if (large) FocusKind.WideCard else FocusKind.Card
    val accessible = remember(group.label, countLabel) {
        if (countLabel.isNullOrBlank()) group.label else "${group.label}, $countLabel"
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(tileHeight)
            .genreTileFocus(
                visualState = focusState,
                kind = focusKind,
                interactionSource = interactionSource,
                reducedMotion = reducedMotion,
                lowSpec = lowSpec,
                cornerRadius = PlexDimensions.RadiusCard,
                borderWidth = PlexDimensions.FocusBorderWidth,
                borderColor = PlexColors.FocusRing,
                onFocused = onFocus,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .then(
                if (image == null) {
                    Modifier.background(WarmFallbackBrushes[index % WarmFallbackBrushes.size])
                } else {
                    Modifier
                },
            )
            .semantics { contentDescription = accessible },
        contentAlignment = Alignment.BottomStart,
    ) {
        image?.let { img ->
            val painter = remember(img, context) { img.asPainter(context) }
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val h = size.height
                        val startY = h * 0.28f
                        val scrimEnd = (h - 2f).coerceAtLeast(startY + 1f)
                        val scrimTopLeft = Offset(-2f, startY)
                        val scrimSize = Size(size.width + 4f, (h + 2f - startY).coerceAtLeast(0f))
                        val scrimBrush = Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            ((0.62f - 0.28f) / 0.72f) to GenreScrim62,
                            ((0.90f - 0.28f) / 0.72f) to GenreScrim95,
                            1.0f to GenreScrim98,
                            startY = startY,
                            endY = scrimEnd,
                        )
                        val guardTopLeft = Offset(-2f, h - 2f)
                        val guardSize = Size(size.width + 4f, 4f)
                        onDrawWithContent {
                            clipRect { this@onDrawWithContent.drawContent() }
                            drawRect(
                                brush = scrimBrush,
                                topLeft = scrimTopLeft,
                                size = scrimSize,
                            )
                            drawRect(
                                color = GenreScrim98,
                                topLeft = guardTopLeft,
                                size = guardSize,
                            )
                        }
                    },
            )
        }
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                text = group.label,
                style = if (large) GenreTileLargeStyle else GenreTileSmallStyle,
                color = PlexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!countLabel.isNullOrBlank()) {
                Text(
                    text = countLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = PlexColors.TextSoft,
                    maxLines = 1,
                )
            }
        }
    }
}

private class GenreTileFocusVisualState {
    var focused: Boolean = false
    var onBorderChanged: (() -> Unit)? = null
}

private fun Modifier.genreTileFocus(
    visualState: GenreTileFocusVisualState,
    kind: FocusKind,
    interactionSource: InteractionSource,
    reducedMotion: Boolean,
    lowSpec: Boolean,
    cornerRadius: Dp,
    borderWidth: Dp,
    borderColor: Color,
    onFocused: (() -> Unit)?,
): Modifier = this
    .then(
        GenreTileFocusScaleElement(
            visualState = visualState,
            kind = kind,
            interactionSource = interactionSource,
            reducedMotion = reducedMotion,
            lowSpec = lowSpec,
            onFocused = onFocused,
        ),
    )
    .then(
        GenreTileFocusBorderElement(
            visualState = visualState,
            cornerRadius = cornerRadius,
            borderWidth = borderWidth,
            borderColor = borderColor,
        ),
    )

private data class GenreTileFocusScaleElement(
    val visualState: GenreTileFocusVisualState,
    val kind: FocusKind,
    val interactionSource: InteractionSource,
    val reducedMotion: Boolean,
    val lowSpec: Boolean,
    val onFocused: (() -> Unit)?,
) : ModifierNodeElement<GenreTileFocusScaleNode>() {
    override fun create(): GenreTileFocusScaleNode = GenreTileFocusScaleNode(
        visualState = visualState,
        kind = kind,
        interactionSource = interactionSource,
        reducedMotion = reducedMotion,
        lowSpec = lowSpec,
        onFocused = onFocused,
    )

    override fun update(node: GenreTileFocusScaleNode) {
        node.updateParams(
            visualState = visualState,
            kind = kind,
            interactionSource = interactionSource,
            reducedMotion = reducedMotion,
            lowSpec = lowSpec,
            onFocused = onFocused,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "genreTileFocusScale"
    }
}

private class GenreTileFocusScaleNode(
    private var visualState: GenreTileFocusVisualState,
    private var kind: FocusKind,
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
        visualState: GenreTileFocusVisualState,
        kind: FocusKind,
        interactionSource: InteractionSource,
        reducedMotion: Boolean,
        lowSpec: Boolean,
        onFocused: (() -> Unit)?,
    ) {
        val sourceChanged = this.interactionSource !== interactionSource
        val motionChanged = this.kind != kind || this.reducedMotion != reducedMotion || this.lowSpec != lowSpec
        this.visualState = visualState
        this.visualState.focused = focused
        this.kind = kind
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
            kind = kind,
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
                shape = BrowseTileShape
                clip = true
            }
        }
    }
}

private data class GenreTileFocusBorderElement(
    val visualState: GenreTileFocusVisualState,
    val cornerRadius: Dp,
    val borderWidth: Dp,
    val borderColor: Color,
) : ModifierNodeElement<GenreTileFocusBorderNode>() {
    override fun create(): GenreTileFocusBorderNode = GenreTileFocusBorderNode(
        visualState = visualState,
        cornerRadius = cornerRadius,
        borderWidth = borderWidth,
        borderColor = borderColor,
    )

    override fun update(node: GenreTileFocusBorderNode) {
        node.updateParams(
            visualState = visualState,
            cornerRadius = cornerRadius,
            borderWidth = borderWidth,
            borderColor = borderColor,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "genreTileFocusBorder"
    }
}

private class GenreTileFocusBorderNode(
    private var visualState: GenreTileFocusVisualState,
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
        visualState: GenreTileFocusVisualState,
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

/**
 * Browse grid poster: kit [PosterCard] without a caption. The B2 detail strip above the grid names
 * the focused title, so seven posters fit per row with nothing to overlap.
 */
@Composable
internal fun BrowsePosterCard(
    title: String,
    subtitle: String?,
    imageUrl: String?,
    onClick: () -> Unit,
    width: Dp,
    modifier: Modifier = Modifier,
    onFocus: (() -> Unit)? = null,
    onOptions: (() -> Unit)? = null,
    watched: Boolean = false,
    progressFraction: Float = 0f,
) {
    PosterCard(
        title = title,
        subtitle = subtitle,
        imageUrl = imageUrl,
        onClick = onClick,
        onFocus = onFocus,
        onOptions = onOptions,
        watched = watched,
        progressFraction = progressFraction,
        width = width,
        showCaption = false,
        modifier = modifier,
    )
}

/**
 * Browse collection card built on [KitCardFrame] (single RenderNode, RGB_565 sized decode,
 * DpadHold-aware reveal, zero-recomposition focus node, and zero permanent FallbackTile overdraw)
 * paired with a reserved two-line caption underneath.
 */
@Composable
internal fun BrowseCollectionCard(
    title: String,
    subtitle: String?,
    imageUrl: String?,
    onClick: () -> Unit,
    width: Dp,
    modifier: Modifier = Modifier,
    onFocus: (() -> Unit)? = null,
) {
    val height = width * 1.5f
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = with(density) { height.roundToPx() }
    val accessible = remember(title, subtitle) {
        if (subtitle.isNullOrBlank()) title else "$title, $subtitle"
    }

    Column(modifier = Modifier.width(width)) {
        KitCardFrame(
            title = title,
            subtitle = subtitle,
            imageUrl = imageUrl,
            accessibleLabel = accessible,
            onClick = onClick,
            onFocus = onFocus,
            onOptions = null,
            showFallbackText = false,
            imageWidthPx = widthPx,
            imageHeightPx = heightPx,
            modifier = modifier.width(width).height(height),
        ) {}
        BrowseTwoLineCaption(title = title, subtitle = subtitle)
    }
}

@Composable
private fun BrowseTwoLineCaption(
    title: String,
    subtitle: String?,
) {
    Spacer(modifier = Modifier.height(9.dp))
    Text(
        text = title,
        style = PlexTextStyles.CardTitle,
        color = PlexColors.TextPrimary,
        minLines = 2,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
    Spacer(modifier = Modifier.height(2.dp))
    Text(
        text = subtitle.orEmpty(),
        style = PlexTextStyles.CardSubtitle,
        color = PlexColors.TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun BrowseBar(
    sections: List<LibrarySection>,
    activeSection: LibrarySection,
    sectionsOfType: List<LibrarySection>,
    bar: BrowseBarState,
    note: String?,
    selectedViewFocus: FocusRequester,
    onSelectType: (String) -> Unit,
    onOpenLibraryPicker: () -> Unit,
    onSelectView: (BrowseView) -> Unit,
    modifier: Modifier = Modifier,
) {
    val typeOptions = remember(sections) {
        buildList {
            if (sections.any { it.type.equals("movie", ignoreCase = true) }) {
                add(SegmentOption("movie", "Movies"))
            }
            if (sections.any { it.type.equals("show", ignoreCase = true) }) {
                add(SegmentOption("show", "TV Shows"))
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (typeOptions.size > 1) {
            SegmentedControl(
                options = typeOptions,
                selectedId = activeSection.type.lowercase(),
                onSelect = onSelectType,
            )
        } else if (typeOptions.size == 1) {
            SegmentedControl(
                options = typeOptions,
                selectedId = typeOptions.first().id,
                onSelect = NoOpSelectType,
            )
        }

        if (sectionsOfType.size > 1) {
            Chip(
                label = activeSection.title,
                selected = false,
                trailingIcon = KitIcons.ChevronDown,
                onClick = onOpenLibraryPicker,
            )
        }

        BrowseView.entries.forEach { view ->
            val selected = bar.view == view
            val onClickView = remember(view, onSelectView) { { onSelectView(view) } }
            val chipModifier = remember(selected, selectedViewFocus) {
                if (selected) Modifier.focusRequester(selectedViewFocus) else Modifier
            }
            Chip(
                label = view.label,
                selected = selected,
                onClick = onClickView,
                modifier = chipModifier,
            )
        }

        Spacer(Modifier.weight(1f))

        if (!note.isNullOrBlank()) {
            Text(
                text = note,
                style = MaterialTheme.typography.bodyMedium,
                color = PlexColors.TextMutedAA,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Genre results on the server: the genre name as the title (no Back pill on TV; Back does it). */
@Composable
internal fun BrowseGenreHeader(
    genreTitle: String,
    sectionTitle: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = PlexDimensions.SafeHorizontal, end = PlexDimensions.SafeHorizontal, top = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onBack != null) BackButton(label = "Back to $genreTitle", onClick = onBack)
        Text(
            text = genreTitle,
            style = MaterialTheme.typography.headlineMedium,
            color = PlexColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Text(
            text = sectionTitle,
            style = MaterialTheme.typography.bodyLarge,
            color = PlexColors.TextMutedAA,
            maxLines = 1,
        )
    }
}

@Composable
internal fun BrowseCollectionHeader(
    collectionTitle: String,
    sectionTitle: String,
    modifier: Modifier = Modifier,
) {
    BrowseGenreHeader(genreTitle = collectionTitle, sectionTitle = sectionTitle, modifier = modifier)
}

@Composable
internal fun BrowseEmptyOrError(
    heading: String,
    body: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = KitIcons.Info,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    isError: Boolean = false,
    autoFocusAction: Boolean = false,
) {
    val actionFocus = remember { FocusRequester() }
    LaunchedEffect(autoFocusAction, actionLabel) {
        if (autoFocusAction && actionLabel != null) {
            runCatching { actionFocus.requestFocus() }
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 48.dp)
            .semantics {
                liveRegion = if (isError) LiveRegionMode.Assertive else LiveRegionMode.Polite
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(PlexColors.Surface),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = PlexColors.TextPrimary,
                modifier = Modifier.size(24.dp),
            )
        }
        Text(
            text = heading,
            style = MaterialTheme.typography.titleLarge,
            color = PlexColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = body,
            style = MaterialTheme.typography.bodyMedium,
            color = PlexColors.TextMutedAA,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(6.dp))
            KitButton(
                label = actionLabel,
                onClick = onAction,
                variant = KitButtonVariant.Primary,
                modifier = Modifier.focusRequester(actionFocus),
            )
        }
    }
}
