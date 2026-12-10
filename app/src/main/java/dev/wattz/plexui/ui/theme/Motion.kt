package dev.wattz.plexui.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.wattz.plexui.data.ReduceMotion
import dev.wattz.plexui.ui.components.DpadHold
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Adaptive rendering and motion tier for Android TV hardware. */
enum class PerformanceTier {
    Standard,
    LowSpec,
}

val LocalPerformanceTier = staticCompositionLocalOf { PerformanceTier.Standard }

@Composable
fun isLowSpecTv(): Boolean = LocalPerformanceTier.current == PerformanceTier.LowSpec

/**
 * Shared motion tokens tuned for snappy Android TV D-pad navigation.
 * Budget: transform and opacity only, 50 to 150 ms or a cut, no blur,
 * nothing that loops except the Standard-tier skeleton pulse and loading spinners.
 */
object PlexMotion {
    /** Card and button focus scale, in and out. The ring or cream fill itself is a cut. */
    const val Focus = 75
    /** Press dip: scale down by [PressDip] and back. */
    const val Press = 50
    /** Text leaving / arriving when a label or detail line swaps. */
    const val SwapOut = 50
    const val SwapIn = 75
    /** Page and overlay entry: content rises [Rise] and fades in; bands [Stagger] apart. */
    const val Enter = 100
    const val Stagger = 20
    /** Backdrop crossfade. */
    const val Art = 140
    /** Row and section scroll, list reflow, lane slide. */
    const val Slide = 140
    /** Drawer and side panel in / out. */
    const val Drawer = 150
    const val Leave = 110
    /** Player HUD fading away. */
    const val HudOut = 140
    /** Menus, choice lists, toggle thumb. */
    const val Menu = 70
    /** A wait, not a tween: focus sits this long on a tab, chip, season or scope before its view loads. */
    const val Settle = 85
    /** Progress bar scaleX step (at most once per poll). */
    const val Bar = 120
    /** A wait, not a tween: focus must rest this long before art or detail text follows it. */
    const val Rest = 150
    /** Held-key pace: one step per this many ms (~12.5 steps/s). */
    const val KeyRepeatPaceMs = 80L

    /* Older names kept so screens compile; each maps onto a current token. */
    const val Exit = SwapOut
    const val Out = SwapIn
    const val Fast = Focus
    const val Reveal = Enter
    const val Standard = Leave
    const val Page = Enter
    const val PageDelay = 0
    const val Row = Slide
    const val Panel = Drawer
    const val Emphasis = Slide
    /** Over the UI budget: kept for long non-UI fades only; never for UI motion. */
    const val Slow = 400
    /** Backdrop art crossfade. */
    const val Backdrop = Art
    const val Trailer = 280

    /** Arrive: fast initial pop, crisp settle. */
    val EnterEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
    /** Leave: anything going away. */
    val ExitEasing = CubicBezierEasing(0.4f, 0f, 1f, 1f)

    /** Cached reusable tween specs so focus and press events allocate zero TweenSpec instances. */
    val FocusTween: TweenSpec<Float> = tween(Focus, easing = EnterEasing)
    val PressTween: TweenSpec<Float> = tween(Press, easing = EnterEasing)

    internal fun focusScaleTween(durationMs: Int): TweenSpec<Float> = when (durationMs) {
        Focus -> FocusTween
        Press -> PressTween
        else -> tween(durationMs, easing = EnterEasing)
    }

    const val ScaleCard = 1.04f
    const val ScaleButton = 1.04f
    /** Wide cards: S1 best match, W2 Ready cards, A3 server cards, large genre tiles. */
    const val ScaleRow = 1.02f
    /** Small targets: S1 keys, P12 transport buttons. */
    const val ScaleKey = 1.06f
    const val PressDip = 0.04f
    const val PopScale = 0.96f
    val Rise = 8.dp
    val ArtShift = 12.dp
    /** Results waiting for a new query dim to this alpha (S1). */
    const val DimAlpha = 0.6f
}

enum class ReduceMotionPref {
    System,
    On,
    Off,
}

/** A resolved preference in the app, or null for standalone kit components. */
val LocalReducedMotion = staticCompositionLocalOf<Boolean?> { null }

@Composable
fun rememberReducedMotion(): Boolean =
    LocalReducedMotion.current ?: rememberReducedMotion(ReduceMotionPref.System)

@Composable
fun rememberReducedMotion(pref: ReduceMotion): Boolean = rememberReducedMotion(
    when (pref) {
        ReduceMotion.System -> ReduceMotionPref.System
        ReduceMotion.On -> ReduceMotionPref.On
        ReduceMotion.Off -> ReduceMotionPref.Off
    },
)

@Composable
fun rememberReducedMotion(pref: ReduceMotionPref): Boolean {
    if (pref == ReduceMotionPref.On) return true
    if (pref == ReduceMotionPref.Off) return false

    val resolver = LocalContext.current.contentResolver
    val setting = Settings.Global.ANIMATOR_DURATION_SCALE
    fun readSystem() = Settings.Global.getFloat(resolver, setting, 1f) == 0f
    var systemReduced by remember(resolver) { mutableStateOf(readSystem()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                systemReduced = readSystem()
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(setting), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return systemReduced
}

enum class FocusKind(val focusedScale: Float, val pressDip: Float) {
    /** Poster and landscape cards, genre tiles. */
    Card(PlexMotion.ScaleCard, PlexMotion.PressDip),
    Button(PlexMotion.ScaleButton, PlexMotion.PressDip),
    Chip(PlexMotion.ScaleButton, PlexMotion.PressDip),
    /** Wide cards (best match, Ready cards, server cards): the edge still grows about 3 to 4 dp. */
    WideCard(PlexMotion.ScaleRow, PlexMotion.PressDip),
    /** Small targets: keyboard keys, player transport buttons. */
    Key(PlexMotion.ScaleKey, PlexMotion.PressDip),
    /** Menu, settings, episode, download and panel rows: fill only, no scale. */
    ListRow(1.0f, 0.02f),
    FreeRow(1.0f, 0.02f),
}

/**
 * Scale target and duration (ms) for a control in the given state. 0 ms means snap.
 * Snaps during held D-pad traversal and on unfocus on LowSpec TVs to avoid concurrent animations.
 */
internal fun plexFocusMotion(
    kind: FocusKind,
    focused: Boolean,
    pressed: Boolean,
    reducedMotion: Boolean,
    lowSpec: Boolean = false,
    held: Boolean = false,
): Pair<Float, Int> = when {
    reducedMotion -> 1f to 0
    pressed -> {
        val target = (if (focused) kind.focusedScale else 1f) - kind.pressDip
        target to if (held) 0 else PlexMotion.Press
    }
    focused -> kind.focusedScale to if (held) 0 else PlexMotion.Focus
    else -> 1f to if (held || lowSpec) 0 else PlexMotion.Focus
}

/**
 * Shared focus and press scale modifier (75 ms in and out, 50 ms press dip, no glow).
 * Always pair with tv-material `scale(focusedScale = 1f)` so its built-in 300/500 ms scale is off.
 *
 * A modifier node: focus and press never recompose the control, and the animated scale is read
 * only in the layer block, so each frame costs a layer update and nothing else.
 */
fun Modifier.plexFocus(
    kind: FocusKind,
    interactionSource: InteractionSource,
    reducedMotion: Boolean? = null,
): Modifier = this then PlexFocusElement(kind, interactionSource, reducedMotion)

private data class PlexFocusElement(
    val kind: FocusKind,
    val interactionSource: InteractionSource,
    val reducedMotion: Boolean?,
) : ModifierNodeElement<PlexFocusNode>() {
    override fun create() = PlexFocusNode(kind, interactionSource, reducedMotion)

    override fun update(node: PlexFocusNode) = node.update(kind, interactionSource, reducedMotion)

    override fun InspectorInfo.inspectableProperties() {
        name = "plexFocus"
        properties["kind"] = kind
    }
}

private class PlexFocusNode(
    private var kind: FocusKind,
    private var interactionSource: InteractionSource,
    private var reducedMotion: Boolean?,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    private val scale = Animatable(1f)
    private var focusCount = 0
    private var pressCount = 0
    private var lastReducedMotion = false
    private var lastLowSpec = false
    private var interactionsJob: Job? = null
    private var scaleJob: Job? = null

    private val focused get() = focusCount > 0

    override fun onAttach() {
        focusCount = 0
        pressCount = 0
        if (scale.value != 1f) coroutineScope.launch { scale.snapTo(1f) }
        lastReducedMotion = readReducedMotion()
        lastLowSpec = readLowSpec()
        collectInteractions()
    }

    override fun onDetach() {
        interactionsJob?.cancel()
        interactionsJob = null
        scaleJob?.cancel()
        scaleJob = null
        focusCount = 0
        pressCount = 0
    }

    fun update(kind: FocusKind, interactionSource: InteractionSource, reducedMotion: Boolean?) {
        val sourceChanged = this.interactionSource !== interactionSource
        val kindChanged = this.kind != kind
        val reducedParamChanged = this.reducedMotion != reducedMotion
        this.kind = kind
        this.interactionSource = interactionSource
        this.reducedMotion = reducedMotion
        val reducedNow = if (isAttached) readReducedMotion() else lastReducedMotion
        val lowSpecNow = if (isAttached) readLowSpec() else lastLowSpec
        val localsChanged = reducedNow != lastReducedMotion || lowSpecNow != lastLowSpec
        lastReducedMotion = reducedNow
        lastLowSpec = lowSpecNow
        if (sourceChanged) {
            focusCount = 0
            pressCount = 0
            if (kind.focusedScale > 1f) invalidatePlacement()
            if (isAttached) collectInteractions()
        }
        if (sourceChanged || kindChanged || reducedParamChanged || localsChanged) animateToTarget()
    }

    private fun readReducedMotion(): Boolean = reducedMotion ?: currentValueOf(LocalReducedMotion) ?: run {
        // Outside the app root (previews, the kit gallery) follow the system animator scale.
        val resolver = currentValueOf(LocalContext).contentResolver
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }

    private fun readLowSpec(): Boolean = currentValueOf(LocalPerformanceTier) == PerformanceTier.LowSpec

    private fun collectInteractions() {
        interactionsJob?.cancel()
        interactionsJob = coroutineScope.launch {
            interactionSource.interactions.collect { interaction ->
                val wasFocused = focused
                when (interaction) {
                    is FocusInteraction.Focus -> focusCount++
                    is FocusInteraction.Unfocus -> focusCount = (focusCount - 1).coerceAtLeast(0)
                    is PressInteraction.Press -> pressCount++
                    is PressInteraction.Release,
                    is PressInteraction.Cancel,
                    -> pressCount = (pressCount - 1).coerceAtLeast(0)
                    else -> return@collect
                }
                if (focused != wasFocused && kind.focusedScale > 1f) invalidatePlacement()
                animateToTarget()
            }
        }
    }

    private fun animateToTarget() {
        if (!isAttached) return
        val (target, durationMs) = plexFocusMotion(
            kind = kind,
            focused = focused,
            pressed = pressCount > 0,
            reducedMotion = lastReducedMotion,
            lowSpec = lastLowSpec,
            held = DpadHold.isHeld(),
        )
        if (target == scale.value && !scale.isRunning) return
        if (target == scale.targetValue && scale.isRunning) return
        scaleJob?.cancel()
        scaleJob = coroutineScope.launch {
            if (durationMs == 0) {
                scale.snapTo(target)
            } else {
                scale.animateTo(target, PlexMotion.focusScaleTween(durationMs))
            }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        val z = if (focused && kind.focusedScale > 1f) 1f else 0f
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0, zIndex = z) {
                val value = scale.value
                scaleX = value
                scaleY = value
            }
        }
    }
}

private val SkeletonPulseSpec = infiniteRepeatable<Float>(
    animation = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
    repeatMode = RepeatMode.Reverse,
)

/**
 * Opacity pulse (1.0 -> 0.55 -> 1.0 over 1000 ms) for skeleton groups.
 * Implemented as a ModifierNode (no deprecated composed {} overhead) and disabled on LowSpec TVs
 * or Reduced Motion so loading frames keep all CPU/GPU headroom for real content.
 */
fun Modifier.skeletonPulse(enabled: Boolean = true): Modifier =
    if (!enabled) this else this then SkeletonPulseElement(enabled = true)

private data class SkeletonPulseElement(
    val enabled: Boolean,
) : ModifierNodeElement<SkeletonPulseNode>() {
    override fun create() = SkeletonPulseNode(enabled)

    override fun update(node: SkeletonPulseNode) = node.update(enabled)

    override fun InspectorInfo.inspectableProperties() {
        name = "skeletonPulse"
        properties["enabled"] = enabled
    }
}

private class SkeletonPulseNode(
    private var enabled: Boolean,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {
    private val alphaAnim = Animatable(1f)
    private var pulseJob: Job? = null
    private var active = false

    override fun onAttach() {
        syncPulse()
    }

    override fun onDetach() {
        pulseJob?.cancel()
        pulseJob = null
        active = false
    }

    fun update(enabled: Boolean) {
        this.enabled = enabled
        if (isAttached) syncPulse()
    }

    private fun shouldPulse(): Boolean {
        if (!enabled) return false
        if (currentValueOf(LocalPerformanceTier) == PerformanceTier.LowSpec) return false
        val reduced = currentValueOf(LocalReducedMotion) ?: run {
            val resolver = currentValueOf(LocalContext).contentResolver
            Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }
        return !reduced
    }

    private fun syncPulse() {
        val nowActive = shouldPulse()
        if (nowActive == active && (pulseJob?.isActive == true || !nowActive)) return
        active = nowActive
        pulseJob?.cancel()
        if (nowActive) {
            pulseJob = coroutineScope.launch {
                alphaAnim.snapTo(1f)
                alphaAnim.animateTo(0.55f, SkeletonPulseSpec)
            }
        } else {
            pulseJob = null
            if (alphaAnim.value != 1f) {
                coroutineScope.launch { alphaAnim.snapTo(1f) }
            }
        }
        invalidatePlacement()
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            if (!active) {
                placeable.place(0, 0)
            } else {
                // Skeleton blocks never overlap, so alpha can be applied per draw with no offscreen FBO.
                placeable.placeWithLayer(0, 0) {
                    alpha = alphaAnim.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
            }
        }
    }
}
