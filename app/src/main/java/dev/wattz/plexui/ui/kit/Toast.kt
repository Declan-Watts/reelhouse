package dev.wattz.plexui.ui.kit

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.plexFocus
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

object ToastDurations {
    const val InfoMs = 2_500L
    const val UndoMs = 5_000L
}

/** A focus-taking toast waits for its enter motion before claiming the D-pad. */
internal const val ToastFocusDelayMs = PlexMotion.Standard.toLong()

data class ToastMessage(
    val id: Long,
    val text: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val durationMs: Long = if (actionLabel != null) ToastDurations.UndoMs else ToastDurations.InfoMs,
    val assertive: Boolean = false,
    /** Undo / Retry after a user action: the action takes D-pad focus and the toast stays while focused. */
    val takeFocus: Boolean = false,
)

/** Holds at most one active toast at a time; newer toasts replace the current one. */
@Stable
class ToastController {
    private var nextId = 1L
    var current by mutableStateOf<ToastMessage?>(null)
        private set

    fun show(
        text: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        durationMs: Long? = null,
        assertive: Boolean = false,
        takeFocus: Boolean = false,
    ): Long {
        val id = nextId++
        val resolvedDuration = durationMs
            ?: if (actionLabel != null) ToastDurations.UndoMs else ToastDurations.InfoMs
        current = ToastMessage(
            id = id,
            text = text,
            actionLabel = actionLabel,
            onAction = onAction,
            durationMs = resolvedDuration,
            assertive = assertive,
            takeFocus = takeFocus && actionLabel != null && onAction != null,
        )
        return id
    }

    fun dismiss(id: Long? = null) {
        if (id == null || current?.id == id) {
            current = null
        }
    }

    /** Id of the toast whose action holds focus; it survives the toast leaving so focus can be handed back. */
    private var focusedId: Long? = null
    private var actionUsed = false

    internal fun onActionFocusChanged(id: Long, focused: Boolean) {
        if (focused) {
            focusedId = id
            actionUsed = false
        } else if (focusedId == id && current?.id == id) {
            // The user moved off a toast that is still showing; nothing to hand back later.
            focusedId = null
        }
    }

    internal fun runAction(msg: ToastMessage) {
        actionUsed = focusedId == msg.id
        dismiss(msg.id)
        msg.onAction?.invoke()
    }

    /**
     * Called once the shown toast changed. Returns whether focus must be handed back, and whether
     * the toast's own action caused it (Undo restores its card itself), or null when nothing to do.
     */
    internal fun takeFocusRelease(): Boolean? {
        val held = focusedId ?: return null
        if (current?.id == held) return null
        focusedId = null
        val afterAction = actionUsed
        actionUsed = false
        return afterAction
    }
}

@Composable
fun rememberToastController(): ToastController = remember { ToastController() }

/** Toasts sit just under the 84 dp header on every tab (the shell layer adds no inset of its own). */
internal val ToastTopInset: Dp = 88.dp

/**
 * Top-centre toast host (travels 8 dp down on enter in 110 ms, fades out 75 ms).
 * Unmounts from [ShellOverlayLayer] while idle so screens never hold unused toast hosts.
 * Announces info politely and failures assertively (CONCEPT 4.14, 5.3, MOTION-SPEC 4).
 */
@Composable
fun ToastHost(
    controller: ToastController,
    modifier: Modifier = Modifier,
    onFocusReleased: ((afterAction: Boolean) -> Unit)? = null,
) {
    val toast = controller.current
    var actionFocused by remember { mutableStateOf(false) }
    val releaseFocus by rememberUpdatedState(onFocusReleased)

    var lastToast by remember { mutableStateOf(toast) }
    var mounted by remember { mutableStateOf(toast != null) }
    if (toast != null) {
        lastToast = toast
        if (!mounted) mounted = true
    }

    // Hand focus back (Back, timeout, replaced) to the screen when the focused toast leaves.
    LaunchedEffect(toast?.id) {
        actionFocused = false
        controller.takeFocusRelease()?.let { afterAction ->
            if (toast?.takeFocus != true) releaseFocus?.invoke(afterAction)
        }
    }

    // Timer pauses while the action is focused, so the toast never vanishes under the D-pad.
    LaunchedEffect(toast?.id, actionFocused) {
        if (toast != null && toast.durationMs > 0L && !actionFocused) {
            delay(toast.durationMs)
            controller.dismiss(toast.id)
        }
    }

    BackHandler(enabled = toast != null && actionFocused) {
        toast?.let { controller.dismiss(it.id) }
    }

    if (!mounted) return

    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    val risePx = with(LocalDensity.current) { PlexMotion.Rise.roundToPx() }
    val actionFocus = remember { FocusRequester() }
    val visibleState = remember { MutableTransitionState(false) }
    visibleState.targetState = toast != null

    LaunchedEffect(toast?.id) {
        if (toast?.takeFocus != true) return@LaunchedEffect
        // Let the screen settle its own focus (e.g. the next card after a removal) first.
        delay(ToastFocusDelayMs)
        repeat(4) {
            if (runCatching { actionFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            withFrameNanos { }
        }
    }

    LaunchedEffect(toast == null, visibleState.isIdle, visibleState.currentState) {
        if (toast == null && visibleState.isIdle && !visibleState.currentState) {
            mounted = false
            lastToast = null
        }
    }

    OverlayBox(
        isToast = true,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = ToastTopInset),
        contentAlignment = Alignment.TopCenter,
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = when {
                reducedMotion -> fadeIn(tween(0))
                lowSpec -> fadeIn(tween(60, easing = LinearEasing))
                else -> fadeIn(tween(PlexMotion.Standard, easing = LinearEasing)) +
                    slideInVertically(tween(PlexMotion.Standard, easing = PlexMotion.EnterEasing)) { -risePx }
            },
            exit = fadeOut(
                tween(
                    durationMillis = when {
                        reducedMotion -> 0
                        lowSpec -> 60
                        else -> PlexMotion.Fast
                    },
                    easing = LinearEasing,
                ),
            ),
        ) {
            val msg = toast ?: lastToast
            if (msg != null) {
                val borderColor = if (msg.assertive) PlexColors.Accent.copy(alpha = 0.65f) else PlexColors.GlassEdge
                Row(
                    modifier = Modifier
                        .background(PlexColors.Glass, KitGlass.Shape)
                        .border(BorderStroke(PlexDimensions.Hairline, borderColor), KitGlass.Shape)
                        .padding(start = 12.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
                        .semantics {
                            liveRegion = if (msg.assertive) LiveRegionMode.Assertive else LiveRegionMode.Polite
                        },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .background(if (msg.assertive) PlexColors.Accent else PlexColors.TextPrimary, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (msg.assertive) KitIcons.Info else KitIcons.Check,
                            contentDescription = null,
                            tint = if (msg.assertive) PlexColors.TextPrimary else PlexColors.Background,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                    Text(
                        text = msg.text,
                        style = PlexTextStyles.ToastText,
                        color = PlexColors.TextPrimary,
                    )
                    if (!msg.actionLabel.isNullOrBlank() && msg.onAction != null) {
                        val actionSource = remember { MutableInteractionSource() }
                        Surface(
                            onClick = { controller.runAction(msg) },
                            interactionSource = actionSource,
                            modifier = Modifier
                                .focusRequester(actionFocus)
                                .onFocusChanged { state ->
                                    controller.onActionFocusChanged(msg.id, state.isFocused)
                                    if (controller.current?.id == msg.id) actionFocused = state.isFocused
                                }
                                .plexFocus(FocusKind.Chip, actionSource, reducedMotion),
                            shape = ClickableSurfaceDefaults.shape(KitGlass.Shape),
                            colors = KitGlass.colors(),
                            border = KitGlass.border(),
                            scale = KitGlass.ScaleNone,
                        ) {
                            Text(
                                text = msg.actionLabel,
                                style = PlexTextStyles.LabelMediumSemiBold,
                                color = LocalContentColor.current,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
