package dev.wattz.plexui.ui.kit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceBorder
import androidx.tv.material3.ClickableSurfaceColors
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ClickableSurfaceScale
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.plexFocus

private val SelectedMarkShape = RoundedCornerShape(2.dp)
private val DestructiveEdgeColor = PlexColors.Accent.copy(alpha = 0.45f)

/**
 * The glass control recipe (R4). Any clickable tv-material Surface that is not a primary action
 * takes [colors] and [border] so it rests near-transparent and fills cream on focus:
 *
 * ```
 * Surface(shape = ClickableSurfaceDefaults.shape(KitGlass.Shape),
 *     colors = KitGlass.colors(), border = KitGlass.border(), ...)
 * ```
 */
object KitGlass {
    /** Capsule, the shape of every free-standing control (same as the header tabs and account pill). */
    val Shape: Shape = RoundedCornerShape(50)

    /** Kept for signature compatibility; KitButton omits blurred shadows on TV GPUs. */
    val LabelShadow = Shadow(color = Color(0x66000000), offset = Offset(0f, 1f), blurRadius = 4f)

    /** Shared zero-scale config so tv-material never runs its built-in 300/500 ms scale. */
    val ScaleNone: ClickableSurfaceScale = ClickableSurfaceDefaults.scale(focusedScale = 1f)

    private val DefaultGlassBorder = Border(
        BorderStroke(PlexDimensions.Hairline, PlexColors.GlassEdge),
        shape = Shape,
    )
    private val CircleGlassBorder = Border(
        BorderStroke(PlexDimensions.Hairline, PlexColors.GlassEdge),
        shape = CircleShape,
    )
    private val DestructiveGlassBorder = Border(
        BorderStroke(PlexDimensions.Hairline, DestructiveEdgeColor),
        shape = Shape,
    )

    @Composable
    fun colors(
        container: Color = PlexColors.GlassFill,
        content: Color = PlexColors.TextPrimary,
        disabledContent: Color = PlexColors.TextMutedAA,
    ): ClickableSurfaceColors = ClickableSurfaceDefaults.colors(
        containerColor = container,
        contentColor = content,
        focusedContainerColor = PlexColors.FocusFill,
        focusedContentColor = PlexColors.FocusInk,
        pressedContainerColor = PlexColors.FocusFill,
        pressedContentColor = PlexColors.FocusInk,
        disabledContainerColor = container.copy(alpha = container.alpha * 0.5f),
        disabledContentColor = disabledContent,
    )

    /**
     * The primary action stays coral under focus; [focusRing] adds the cream ring around it.
     * Coral means "the main action" and progress, nothing else.
     */
    @Composable
    fun primaryColors(): ClickableSurfaceColors = ClickableSurfaceDefaults.colors(
        containerColor = PlexColors.Accent,
        contentColor = PlexColors.AccentInk,
        focusedContainerColor = PlexColors.Accent,
        focusedContentColor = PlexColors.AccentInk,
        pressedContainerColor = PlexColors.Accent,
        pressedContentColor = PlexColors.AccentInk,
        disabledContainerColor = PlexColors.Accent.copy(alpha = 0.5f),
        disabledContentColor = PlexColors.AccentInk.copy(alpha = 0.7f),
    )

    /** One hairline at rest, none on focus (the cream fill is the focus cue). */
    @Composable
    fun border(
        shape: Shape = Shape,
        edge: Color = PlexColors.GlassEdge,
    ): ClickableSurfaceBorder {
        val restingBorder = when {
            edge == Color.Transparent -> Border.None
            shape === Shape && edge == PlexColors.GlassEdge -> DefaultGlassBorder
            shape === CircleShape && edge == PlexColors.GlassEdge -> CircleGlassBorder
            shape === Shape && edge == DestructiveEdgeColor -> DestructiveGlassBorder
            else -> remember(shape, edge) {
                Border(BorderStroke(PlexDimensions.Hairline, edge), shape = shape)
            }
        }
        return ClickableSurfaceDefaults.border(
            border = restingBorder,
            focusedBorder = Border.None,
        )
    }
}

/**
 * Cream focus ring drawn outside the bounds, [gap] away from the edge (DS-A: the coral primary and
 * anything that must keep its own fill under focus). [focused] is read in the draw phase only, and
 * outline + stroke are cached in drawWithCache so focus changes never recompose or allocate.
 */
fun Modifier.focusRing(
    focused: State<Boolean>,
    shape: Shape = KitGlass.Shape,
    width: Dp = PlexDimensions.FocusBorderWidth,
    gap: Dp = PlexDimensions.FocusRingGap,
    color: Color = PlexColors.FocusRing,
): Modifier = drawWithCache {
    val strokePx = width.toPx()
    val strokeStyle = Stroke(width = strokePx)
    val grow = gap.toPx() + strokePx / 2f
    val ringSize = Size(size.width + grow * 2f, size.height + grow * 2f)
    val outline = shape.createOutline(ringSize, layoutDirection, this)
    onDrawBehind {
        if (!focused.value) return@onDrawBehind
        translate(left = -grow, top = -grow) {
            drawOutline(outline, color = color, style = strokeStyle)
        }
    }
}

/**
 * The one selected mark: a coral underline [PlexDimensions.SelectedMarkHeight] tall. Place it in a
 * Box at BottomCenter of a tab, chip or segment. It stays visible under the cream focus fill.
 */
@Composable
fun SelectedMark(modifier: Modifier = Modifier, width: Dp = Dp.Unspecified) {
    Box(
        modifier = modifier
            .then(if (width == Dp.Unspecified) Modifier.fillMaxWidth() else Modifier.size(width, PlexDimensions.SelectedMarkHeight))
            .height(PlexDimensions.SelectedMarkHeight)
            .background(PlexColors.SelectedMark, SelectedMarkShape),
    )
}

enum class KitButtonVariant {
    /** The one main action: coral at rest. */
    Primary,
    /** Glass. The default for every other action. */
    Secondary,
    /** Text only, like a header tab. For Back and inline retries. */
    Ghost,
    /** Glass with warm ink and a coral hairline. */
    Destructive,
}

@Composable
fun KitButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    sublabel: String? = null,
    icon: ImageVector? = null,
    variant: KitButtonVariant = KitButtonVariant.Secondary,
    progressFraction: Float? = null,
    enabled: Boolean = true,
    minWidth: Dp = Dp.Unspecified,
    horizontalPadding: Dp = 18.dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hasProgress = progressFraction != null && progressFraction > 0f
    val isPrimary = variant == KitButtonVariant.Primary
    // Collected only when draw-phase focus rings or progress tracks need it; never read in composition.
    val focusState = if (isPrimary || hasProgress) interactionSource.collectIsFocusedAsState() else null
    val colors = when (variant) {
        KitButtonVariant.Primary -> KitGlass.primaryColors()
        KitButtonVariant.Secondary -> KitGlass.colors()
        KitButtonVariant.Ghost -> KitGlass.colors(container = Color.Transparent)
        KitButtonVariant.Destructive -> KitGlass.colors(content = PlexColors.Danger)
    }
    val edge = when (variant) {
        KitButtonVariant.Primary, KitButtonVariant.Ghost -> Color.Transparent
        KitButtonVariant.Secondary -> PlexColors.GlassEdge
        KitButtonVariant.Destructive -> DestructiveEdgeColor
    }
    // An icon with no label (More) is a round button, not a short capsule.
    val iconOnly = label.isBlank() && icon != null

    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .then(if (minWidth != Dp.Unspecified) Modifier.widthIn(min = minWidth) else Modifier)
            .heightIn(min = PlexDimensions.ControlHeight)
            .then(if (iconOnly) Modifier.widthIn(min = PlexDimensions.ControlHeight) else Modifier)
            .plexFocus(FocusKind.Button, interactionSource)
            .then(if (isPrimary && focusState != null) Modifier.focusRing(focusState) else Modifier),
        shape = ClickableSurfaceDefaults.shape(KitGlass.Shape),
        colors = colors,
        border = KitGlass.border(edge = edge),
        scale = KitGlass.ScaleNone,
    ) {
        if (iconOnly) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = LocalContentColor.current,
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(20.dp),
            )
        } else Row(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(
                    start = horizontalPadding,
                    end = horizontalPadding,
                    top = if (hasProgress) 8.dp else 10.dp,
                    bottom = if (hasProgress) 12.dp else 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = LocalContentColor.current,
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = LocalContentColor.current,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!sublabel.isNullOrBlank()) {
                Text(
                    text = "· $sublabel",
                    style = PlexTextStyles.LabelSmall13,
                    color = LocalContentColor.current.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (hasProgress) {
            val clampedProgress = progressFraction.coerceIn(0f, 1f)
            val restingContentColor = LocalContentColor.current
            val fillColor = if (isPrimary) PlexColors.AccentInk else PlexColors.Accent
            // Inset to the label padding so the meter stays on the flat part of the capsule.
            Spacer(
                modifier = Modifier
                    .matchParentSize()
                    .padding(start = horizontalPadding, end = horizontalPadding, bottom = 6.dp)
                    .drawBehind {
                        val trackHeight = 3.dp.toPx()
                        val top = size.height - trackHeight
                        val radius = trackHeight / 2f
                        val corner = CornerRadius(radius, radius)
                        val trackColor = when {
                            isPrimary -> PlexColors.AccentInk.copy(alpha = 0.32f)
                            focusState?.value == true -> PlexColors.Background.copy(alpha = 0.24f)
                            else -> restingContentColor.copy(alpha = 0.22f)
                        }
                        drawRoundRect(
                            color = trackColor,
                            topLeft = Offset(0f, top),
                            size = Size(size.width, trackHeight),
                            cornerRadius = corner,
                        )
                        if (clampedProgress > 0f) {
                            drawRoundRect(
                                color = fillColor,
                                topLeft = Offset(0f, top),
                                size = Size(size.width * clampedProgress, trackHeight),
                                cornerRadius = corner,
                            )
                        }
                    },
            )
        }
    }
}

/** Round glass button for a single icon: pager chevrons, More, Close. */
@Composable
fun KitIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = PlexDimensions.ControlHeight,
    iconSize: Dp = 20.dp,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .size(size)
            .plexFocus(FocusKind.Button, interactionSource)
            .semantics { this.contentDescription = contentDescription },
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = KitGlass.colors(),
        border = KitGlass.border(shape = CircleShape),
        scale = KitGlass.ScaleNone,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = LocalContentColor.current,
            modifier = Modifier
                .align(Alignment.Center)
                .size(iconSize),
        )
    }
}

/**
 * Where Back goes, as a quiet breadcrumb. On TV it is never a focus stop: the remote has Back,
 * so screens handle it with BackHandler and this only names the destination ("Back to Action").
 * [onClick] is kept for signature parity with the web BackButton, which stays clickable for mice.
 */
@Composable
fun BackButton(
    @Suppress("UNUSED_PARAMETER") onClick: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Back",
) {
    Row(
        modifier = modifier
            .focusProperties { canFocus = false }
            .heightIn(min = PlexDimensions.ControlHeight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = KitIcons.ChevronLeft,
            contentDescription = null,
            tint = PlexColors.TextMutedAA,
            modifier = Modifier.size(18.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = PlexColors.TextMutedAA,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

data class SegmentOption(
    val id: String,
    val label: String,
)

@Composable
fun SegmentedControl(
    options: List<SegmentOption>,
    selectedId: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(PlexColors.GlassFill, KitGlass.Shape)
            .border(PlexDimensions.Hairline, PlexColors.GlassEdge, KitGlass.Shape)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val isSelected = option.id == selectedId
            val interactionSource = remember { MutableInteractionSource() }
            Surface(
                onClick = { onSelect(option.id) },
                interactionSource = interactionSource,
                modifier = Modifier
                    .plexFocus(FocusKind.Chip, interactionSource)
                    .semantics {
                        role = Role.Tab
                        selected = isSelected
                    },
                shape = ClickableSurfaceDefaults.shape(KitGlass.Shape),
                colors = KitGlass.colors(
                    container = Color.Transparent,
                    content = if (isSelected) PlexColors.TextPrimary else PlexColors.TextMutedAA,
                ),
                scale = KitGlass.ScaleNone,
            ) {
                if (isSelected) {
                    SelectedMark(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 3.dp),
                        width = PlexDimensions.SelectedMarkWidth,
                    )
                }
                Text(
                    text = option.label,
                    style = PlexTextStyles.LabelSemiBold15,
                    color = LocalContentColor.current,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun Chip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .heightIn(min = PlexDimensions.ChipHeight)
            .plexFocus(FocusKind.Chip, interactionSource)
            .semantics { this.selected = selected },
        shape = ClickableSurfaceDefaults.shape(KitGlass.Shape),
        colors = KitGlass.colors(
            content = if (selected) PlexColors.TextPrimary else PlexColors.TextMutedAA,
        ),
        border = KitGlass.border(),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            icon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = LocalContentColor.current,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = LocalContentColor.current,
                maxLines = 1,
            )
            trailingIcon?.let {
                Icon(
                    imageVector = it,
                    contentDescription = null,
                    tint = LocalContentColor.current,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        if (selected) {
            SelectedMark(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 14.dp, end = 14.dp, bottom = 4.dp),
            )
        }
    }
}
