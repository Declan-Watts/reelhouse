package dev.wattz.plexui.ui.kit

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.first

private val DialogShape = RoundedCornerShape(PlexDimensions.RadiusDialog)
private val DialogScrimColor = Color(0xFF08090D)
private const val DialogScrimMaxAlpha = 0xB8 / 255f

/**
 * In-tree confirmation dialog (110 ms pop-in, 75 ms out, draw-phase scrim with zero FBO).
 * Unmounts completely from [ShellOverlayLayer] while closed.
 * Cancel receives initial focus so an accidental OK press never confirms a destructive action.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun ConfirmDialog(
    open: Boolean,
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    cancelLabel: String = "Cancel",
    destructive: Boolean = false,
) {
    var mounted by remember { mutableStateOf(open) }
    if (open && !mounted) mounted = true

    BackHandler(enabled = open) {
        onCancel()
    }

    if (!mounted) return

    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    val cancelFocus = remember { FocusRequester() }
    val visibleState = remember { MutableTransitionState(false) }
    visibleState.targetState = open

    val scrimAlpha = remember { Animatable(0f) }
    val scrimDurationMs = when {
        reducedMotion -> 0
        lowSpec -> 60
        open -> PlexMotion.Fast
        else -> PlexMotion.Out
    }
    LaunchedEffect(open, scrimDurationMs) {
        val target = if (open) 1f else 0f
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

    OverlayBox(
        modifier = modifier
            .fillMaxSize()
            .drawBehind {
                val a = scrimAlpha.value
                if (a > 0f) drawRect(DialogScrimColor, alpha = DialogScrimMaxAlpha * a)
            },
    ) {
        LaunchedEffect(open) {
            if (open) {
                repeat(4) {
                    if (runCatching { cancelFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                    withFrameNanos { }
                }
            }
        }

        AnimatedVisibility(
            visibleState = visibleState,
            modifier = Modifier.align(Alignment.Center),
            enter = when {
                reducedMotion -> fadeIn(tween(0))
                lowSpec -> fadeIn(tween(60, easing = LinearEasing))
                else -> fadeIn(tween(PlexMotion.Leave, easing = LinearEasing)) +
                    scaleIn(tween(PlexMotion.Leave, easing = PlexMotion.EnterEasing), initialScale = PlexMotion.PopScale)
            },
            exit = when {
                reducedMotion -> fadeOut(tween(0))
                lowSpec -> fadeOut(tween(60, easing = LinearEasing))
                else -> fadeOut(tween(PlexMotion.Out, easing = LinearEasing)) +
                    scaleOut(tween(PlexMotion.Out, easing = PlexMotion.ExitEasing), targetScale = PlexMotion.PopScale)
            },
        ) {
            Column(
                modifier = Modifier
                    .width(440.dp)
                    .background(PlexColors.Surface, DialogShape)
                    .border(BorderStroke(PlexDimensions.Hairline, PlexColors.GlassEdge), DialogShape)
                    .padding(horizontal = 28.dp, vertical = 24.dp)
                    .focusGroup()
                    .focusProperties { exit = { FocusRequester.Cancel } },
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = PlexColors.TextPrimary,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyLarge,
                    color = PlexColors.TextSoft,
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KitButton(
                        label = cancelLabel,
                        onClick = onCancel,
                        variant = KitButtonVariant.Primary,
                        modifier = Modifier.focusRequester(cancelFocus),
                    )
                    KitButton(
                        label = confirmLabel,
                        onClick = onConfirm,
                        variant = if (destructive) KitButtonVariant.Destructive else KitButtonVariant.Secondary,
                    )
                }
            }
        }
    }
}
