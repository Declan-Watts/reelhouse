package dev.wattz.plexui.ui.kit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

internal val LocalShellOverlayLayer = staticCompositionLocalOf<ShellOverlayLayer?> { null }

internal class ShellOverlayLayer {
    val overlays = mutableStateListOf<@Composable () -> Unit>()
    val toasts = mutableStateListOf<@Composable () -> Unit>()

    /** Toasts carry their own top inset (ToastTopInset), so they sit under the header on every tab. */
    @Composable
    fun Content() {
        for (overlay in overlays) {
            key(overlay) { overlay() }
        }
        if (toasts.isNotEmpty()) {
            Box(Modifier.fillMaxWidth()) {
                for (toast in toasts) {
                    key(toast) { toast() }
                }
            }
        }
    }
}

/** Tab overlays draw as siblings of TopTabs while retaining their screen's locals. */
@Composable
internal fun OverlayBox(
    modifier: Modifier,
    contentAlignment: Alignment = Alignment.TopStart,
    isToast: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val layer = LocalShellOverlayLayer.current
    if (layer == null) {
        Box(modifier, contentAlignment, content = content)
        return
    }

    val locals = currentCompositionLocalContext
    val box = rememberUpdatedState<@Composable () -> Unit> {
        CompositionLocalProvider(locals) {
            Box(modifier, contentAlignment, content = content)
        }
    }
    val destination = if (isToast) layer.toasts else layer.overlays
    DisposableEffect(layer, isToast) {
        val entry: @Composable () -> Unit = { box.value() }
        destination.add(entry)
        onDispose { destination.remove(entry) }
    }
}
