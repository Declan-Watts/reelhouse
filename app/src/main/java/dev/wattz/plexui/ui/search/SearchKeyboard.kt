package dev.wattz.plexui.ui.search

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.plexFocusMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal val SearchLeftWidth = 282.dp
private val KeyHeight = 40.dp
private val KeyGap = 6.dp
private val KeyCornerRadius = 10.dp
private val SearchFieldShape = RoundedCornerShape(PlexDimensions.RadiusControl)

private val SearchKeyCharStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 19.sp,
)
private val SearchKeyActionStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 16.sp,
)
private val SearchFieldFocusedStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 20.sp,
    lineHeight = 26.sp,
    color = PlexColors.FocusInk,
)
private val SearchFieldRestStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 20.sp,
    lineHeight = 26.sp,
    color = PlexColors.TextPrimary,
)
private val ActiveCursorBrush = SolidColor(PlexColors.Accent)
private val TransparentCursorBrush = SolidColor(Color.Transparent)

/** Paces held-OK repeats on the Delete key at [PlexMotion.KeyRepeatPaceMs] (80 ms). */
internal class DeleteRepeatPacer(private val paceMs: Long = PlexMotion.KeyRepeatPaceMs) {
    private var lastFiredAtMs: Long = Long.MIN_VALUE

    fun shouldFire(isKeyDown: Boolean, repeatCount: Int, eventTimeMs: Long): Boolean {
        if (!isKeyDown) return false
        if (repeatCount == 0) {
            lastFiredAtMs = eventTimeMs
            return true
        }
        if (lastFiredAtMs == Long.MIN_VALUE || eventTimeMs - lastFiredAtMs >= paceMs) {
            lastFiredAtMs = eventTimeMs
            return true
        }
        return false
    }

    fun reset() {
        lastFiredAtMs = Long.MIN_VALUE
    }
}

/**
 * S1 letter grid. Focus fill is a cut, the key scales to 1.06 (FocusKind.Key). The last key of
 * each row sends Right to [rightTarget] (the results); every key reports itself as the last used.
 */
@Composable
internal fun SearchKeyboard(
    keyRequesters: Map<String, FocusRequester>,
    rightTarget: FocusRequester,
    onKey: (SearchKey) -> Unit,
    onKeyFocused: (SearchKey) -> Unit,
    modifier: Modifier = Modifier,
    voiceAvailable: Boolean = false,
    reducedMotion: Boolean = rememberReducedMotion(),
    lowSpec: Boolean = isLowSpecTv(),
) {
    Column(
        modifier = modifier.trackDpadHold(),
        verticalArrangement = Arrangement.spacedBy(KeyGap),
    ) {
        visibleSearchKeyRows(voiceAvailable).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(KeyGap), modifier = Modifier.fillMaxWidth()) {
                row.forEach { key ->
                    SearchKeyButton(
                        key = key,
                        requester = keyRequesters.getValue(key.id),
                        rightTarget = if (isLastSearchKeyColumn(key)) rightTarget else null,
                        reducedMotion = reducedMotion,
                        lowSpec = lowSpec,
                        onClick = { onKey(key) },
                        onFocused = { onKeyFocused(key) },
                        modifier = Modifier.weight(key.span.toFloat()),
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchKeyButton(
    key: SearchKey,
    requester: FocusRequester,
    rightTarget: FocusRequester?,
    reducedMotion: Boolean,
    lowSpec: Boolean,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val visualState = remember { SearchKeyVisualState() }
    val textColor = remember(visualState) {
        ColorProducer { if (visualState.focused) PlexColors.FocusInk else PlexColors.TextSoft }
    }
    val deletePacer = remember(key.kind) {
        if (key.kind == SearchKeyKind.Delete) DeleteRepeatPacer() else null
    }
    val label = when (key.kind) {
        SearchKeyKind.Char -> key.id
        SearchKeyKind.Space -> SearchCopy.SPACE
        SearchKeyKind.Delete -> SearchCopy.DELETE
        SearchKeyKind.Clear -> SearchCopy.CLEAR
        SearchKeyKind.Voice -> SearchCopy.VOICE
    }
    val deleteRepeatModifier = if (deletePacer != null) {
        Modifier.onPreviewKeyEvent { event ->
            val isSelect = event.key == Key.DirectionCenter ||
                event.key == Key.Enter ||
                event.key == Key.NumPadEnter
            if (!isSelect) return@onPreviewKeyEvent false
            when (event.type) {
                KeyEventType.KeyDown -> {
                    if (deletePacer.shouldFire(
                            isKeyDown = true,
                            repeatCount = event.nativeKeyEvent.repeatCount,
                            eventTimeMs = event.nativeKeyEvent.eventTime,
                        )
                    ) {
                        onClick()
                    }
                    true
                }
                KeyEventType.KeyUp -> {
                    deletePacer.reset()
                    true
                }
                else -> false
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .height(KeyHeight)
            .focusRequester(requester)
            .then(if (rightTarget != null) Modifier.focusProperties { right = rightTarget } else Modifier)
            .then(deleteRepeatModifier)
            .searchKeyFocus(
                visualState = visualState,
                interactionSource = interactionSource,
                reducedMotion = reducedMotion,
                lowSpec = lowSpec,
                cornerRadius = KeyCornerRadius,
                onFocused = onFocused,
                onUnfocused = deletePacer?.let { pacer -> { pacer.reset() } },
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = if (key.kind == SearchKeyKind.Char) SearchKeyCharStyle else SearchKeyActionStyle,
            maxLines = 1,
            color = textColor,
        )
    }
}

private class SearchKeyVisualState {
    var focused by mutableStateOf(false)
    var onDrawChanged: (() -> Unit)? = null
}

private fun Modifier.searchKeyFocus(
    visualState: SearchKeyVisualState,
    interactionSource: InteractionSource,
    reducedMotion: Boolean,
    lowSpec: Boolean,
    cornerRadius: Dp,
    onFocused: () -> Unit,
    onUnfocused: (() -> Unit)?,
): Modifier = this
    .then(
        SearchKeyScaleElement(
            visualState = visualState,
            interactionSource = interactionSource,
            reducedMotion = reducedMotion,
            lowSpec = lowSpec,
            onFocused = onFocused,
            onUnfocused = onUnfocused,
        ),
    )
    .then(
        SearchKeyFillElement(
            visualState = visualState,
            cornerRadius = cornerRadius,
        ),
    )

private data class SearchKeyScaleElement(
    val visualState: SearchKeyVisualState,
    val interactionSource: InteractionSource,
    val reducedMotion: Boolean,
    val lowSpec: Boolean,
    val onFocused: () -> Unit,
    val onUnfocused: (() -> Unit)?,
) : ModifierNodeElement<SearchKeyScaleNode>() {
    override fun create(): SearchKeyScaleNode = SearchKeyScaleNode(
        visualState = visualState,
        interactionSource = interactionSource,
        reducedMotion = reducedMotion,
        lowSpec = lowSpec,
        onFocused = onFocused,
        onUnfocused = onUnfocused,
    )

    override fun update(node: SearchKeyScaleNode) {
        node.updateParams(
            visualState = visualState,
            interactionSource = interactionSource,
            reducedMotion = reducedMotion,
            lowSpec = lowSpec,
            onFocused = onFocused,
            onUnfocused = onUnfocused,
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "searchKeyFocusScale"
    }
}

/**
 * Lightweight zero-recomposition focus scale node for keyboard keys:
 * - Zero active coroutines while unfocused (press interactions are only collected on the 1 focused key).
 * - Scales to 1.06x on focus and dips on press; snaps when DpadHold is active or on LowSpec unfocus.
 */
private class SearchKeyScaleNode(
    private var visualState: SearchKeyVisualState,
    private var interactionSource: InteractionSource,
    private var reducedMotion: Boolean,
    private var lowSpec: Boolean,
    private var onFocused: () -> Unit,
    private var onUnfocused: (() -> Unit)?,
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
        visualState: SearchKeyVisualState,
        interactionSource: InteractionSource,
        reducedMotion: Boolean,
        lowSpec: Boolean,
        onFocused: () -> Unit,
        onUnfocused: (() -> Unit)?,
    ) {
        val sourceChanged = this.interactionSource !== interactionSource
        val motionChanged = this.reducedMotion != reducedMotion || this.lowSpec != lowSpec
        this.visualState = visualState
        this.visualState.focused = focused
        this.interactionSource = interactionSource
        this.reducedMotion = reducedMotion
        this.lowSpec = lowSpec
        this.onFocused = onFocused
        this.onUnfocused = onUnfocused
        if (sourceChanged && focused && isAttached) {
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
        visualState.onDrawChanged?.invoke()
        if (nowFocused) {
            onFocused()
            if (isAttached) collectPressInteractions()
        } else {
            interactionsJob?.cancel()
            interactionsJob = null
            pressCount = 0
            onUnfocused?.invoke()
        }
        invalidatePlacement()
        if (isAttached) {
            animateToTarget()
        }
    }

    private fun animateToTarget() {
        val (target, durationMs) = plexFocusMotion(
            kind = FocusKind.Key,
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
                scaleAnim.animateTo(target, PlexMotion.focusScaleTween(durationMs))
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
            }
        }
    }
}

private data class SearchKeyFillElement(
    val visualState: SearchKeyVisualState,
    val cornerRadius: Dp,
) : ModifierNodeElement<SearchKeyFillNode>() {
    override fun create(): SearchKeyFillNode = SearchKeyFillNode(visualState, cornerRadius)

    override fun update(node: SearchKeyFillNode) = node.updateParams(visualState, cornerRadius)

    override fun InspectorInfo.inspectableProperties() {
        name = "searchKeyFill"
    }
}

/** Draws the key's rounded surface / cream focus fill inside [SearchKeyScaleNode]'s graphics layer. */
private class SearchKeyFillNode(
    private var visualState: SearchKeyVisualState,
    private var cornerRadius: Dp,
) : Modifier.Node(), DrawModifierNode {
    private var cachedRadiusPx = -1f
    private var cachedCornerRadius = CornerRadius.Zero

    override fun onAttach() {
        visualState.onDrawChanged = { invalidateDraw() }
    }

    override fun onDetach() {
        visualState.onDrawChanged = null
    }

    fun updateParams(visualState: SearchKeyVisualState, cornerRadius: Dp) {
        val changed = this.visualState !== visualState || this.cornerRadius != cornerRadius
        if (this.visualState !== visualState) {
            this.visualState.onDrawChanged = null
            this.visualState = visualState
            if (isAttached) this.visualState.onDrawChanged = { invalidateDraw() }
        }
        this.cornerRadius = cornerRadius
        if (changed && isAttached) invalidateDraw()
    }

    override fun ContentDrawScope.draw() {
        val r = cornerRadius.toPx()
        if (r != cachedRadiusPx) {
            cachedRadiusPx = r
            cachedCornerRadius = CornerRadius(r, r)
        }
        drawRoundRect(
            color = if (visualState.focused) PlexColors.FocusFill else PlexColors.Surface,
            cornerRadius = cachedCornerRadius,
        )
        drawContent()
    }
}

/**
 * The query line. At rest it is a text control (cream fill on focus). OK opens the system
 * keyboard or voice (the second path); Search or OK while editing submits.
 */
@Composable
internal fun SearchField(
    field: TextFieldState,
    focus: FocusRequester,
    editing: Boolean,
    onEdit: () -> Unit,
    onLeave: () -> Unit,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val hintInk = if (focused) PlexColors.FocusInk else PlexColors.TextMuted
    BasicTextField(
        state = field,
        modifier = modifier
            .focusRequester(focus)
            .onFocusChanged {
                if (focused && !it.isFocused) onLeave()
                focused = it.isFocused
            }
            .onPreviewKeyEvent { event ->
                when (event.key) {
                    Key.DirectionCenter -> {
                        if (event.type == KeyEventType.KeyUp) {
                            if (editing) onSubmit() else onEdit()
                        }
                        true
                    }
                    Key.Enter, Key.NumPadEnter -> {
                        if (event.type == KeyEventType.KeyUp) {
                            if (field.text.isNotBlank()) onSubmit() else onEdit()
                        }
                        true
                    }
                    Key.Search -> {
                        if (event.type == KeyEventType.KeyUp) onSubmit()
                        true
                    }
                    Key.DirectionUp, Key.DirectionDown -> {
                        if (event.type == KeyEventType.KeyDown) {
                            if (editing) onLeave()
                            focusManager.moveFocus(if (event.key == Key.DirectionUp) FocusDirection.Up else FocusDirection.Down)
                        }
                        true
                    }
                    Key.DirectionLeft, Key.DirectionRight -> {
                        // While editing the IME moves the cursor; at rest Right goes to the scope chips.
                        if (editing) return@onPreviewKeyEvent false
                        if (event.type == KeyEventType.KeyDown) {
                            focusManager.moveFocus(if (event.key == Key.DirectionLeft) FocusDirection.Left else FocusDirection.Right)
                        }
                        true
                    }
                    else -> false
                }
            }
            .semantics { contentDescription = SearchCopy.FIELD_HINT }
            .background(if (focused) PlexColors.FocusFill else PlexColors.Surface, SearchFieldShape),
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, showKeyboardOnFocus = editing),
        onKeyboardAction = { onSubmit() },
        textStyle = if (focused) SearchFieldFocusedStyle else SearchFieldRestStyle,
        cursorBrush = if (editing) ActiveCursorBrush else TransparentCursorBrush,
        decorator = { innerField ->
            Row(
                modifier = Modifier.heightIn(min = 48.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = KitIcons.Search,
                    contentDescription = null,
                    tint = hintInk,
                    modifier = Modifier.size(20.dp),
                )
                Box(Modifier.weight(1f)) {
                    if (field.text.isEmpty()) {
                        Text(SearchCopy.FIELD_HINT, style = MaterialTheme.typography.titleLarge, color = hintInk)
                    }
                    innerField()
                }
            }
        },
    )
}
