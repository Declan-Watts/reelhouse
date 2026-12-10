package dev.wattz.plexui.ui.kit

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.first

private const val SidePanelScrimMaxAlpha = 0.58f

/**
 * In-tree TV side panel overlay (slides in from the right in 150 ms, out in 110 ms, scrim 75 ms).
 * Unmounts completely from [ShellOverlayLayer] while closed and draws its scrim directly in the
 * draw phase with zero full-screen offscreen FBO allocation.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun SidePanel(
    open: Boolean,
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    width: Dp = 380.dp,
    initialFocus: FocusRequester = remember { FocusRequester() },
    /** False draws the opaque panel alone, with no full-screen scrim behind it (DS-A, P12 player). */
    scrim: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    var mounted by remember { mutableStateOf(open) }
    if (open && !mounted) mounted = true

    BackHandler(enabled = open) {
        onDismiss()
    }

    if (!mounted) return

    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    val visibleState = remember { MutableTransitionState(false) }
    visibleState.targetState = open

    val scrimAlpha = remember { Animatable(0f) }
    val scrimDurationMs = when {
        reducedMotion -> 0
        lowSpec -> 60
        open -> PlexMotion.Fast
        else -> PlexMotion.Out
    }
    LaunchedEffect(open, scrim, scrimDurationMs) {
        val target = if (open && scrim) 1f else 0f
        if (scrimDurationMs == 0) {
            scrimAlpha.snapTo(target)
        } else {
            scrimAlpha.animateTo(target, tween(scrimDurationMs, easing = LinearEasing))
        }
    }

    LaunchedEffect(open, visibleState.isIdle, visibleState.currentState) {
        if (!open && visibleState.isIdle && !visibleState.currentState) {
            if (scrimAlpha.value > 0f) {
                snapshotFlow { scrimAlpha.value <= 0f }.first { it }
            }
            mounted = false
        }
    }

    val panelEnterMs = if (lowSpec) 110 else PlexMotion.Drawer
    val panelExitMs = if (lowSpec) 80 else PlexMotion.Leave

    OverlayBox(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val a = scrimAlpha.value
                if (a > 0f) drawRect(Color.Black, alpha = SidePanelScrimMaxAlpha * a)
            },
    ) {
        LaunchedEffect(open) {
            if (open) {
                repeat(4) {
                    if (runCatching { initialFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                    withFrameNanos { }
                }
            }
        }

        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.CenterEnd),
            enter = if (reducedMotion) {
                fadeIn(tween(0))
            } else {
                slideInHorizontally(tween(panelEnterMs, easing = PlexMotion.EnterEasing)) { it }
            },
            exit = if (reducedMotion) {
                fadeOut(tween(0))
            } else {
                slideOutHorizontally(tween(panelExitMs, easing = PlexMotion.ExitEasing)) { it }
            },
        ) {
            Column(
                modifier = Modifier
                    .width(width)
                    .fillMaxHeight()
                    .background(PlexColors.PanelFill)
                    .drawBehind {
                        // Hairline on the open edge, as on the web panel.
                        drawRect(PlexColors.Line, size = Size(PlexDimensions.Hairline.toPx(), size.height))
                    }
                    .padding(
                        start = 28.dp,
                        end = PlexDimensions.SafeHorizontal,
                        top = PlexDimensions.SafeTop,
                        bottom = PlexDimensions.SafeTop,
                    )
                    .focusGroup()
                    .focusRequester(initialFocus)
                    .focusProperties {
                        exit = { FocusRequester.Cancel }
                    },
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = PlexColors.TextPrimary,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexColors.TextMutedAA,
                    )
                }
                Spacer(Modifier.height(14.dp))
                content()
            }
        }
    }
}

/** Cross-platform alias matching Web's Sheet / SidePanel contract. */
@Composable
fun Sheet(
    open: Boolean,
    title: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    width: Dp = 380.dp,
    scrim: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    SidePanel(
        open = open,
        scrim = scrim,
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        width = width,
        modifier = modifier,
        content = content,
    )
}
