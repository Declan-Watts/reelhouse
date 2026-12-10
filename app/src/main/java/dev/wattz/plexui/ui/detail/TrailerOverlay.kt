package dev.wattz.plexui.ui.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.TrailerFormat
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.PlexSpinner
import dev.wattz.plexui.ui.kit.TrailerPlayer
import dev.wattz.plexui.ui.kit.rememberTrailerPlayerController
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import kotlinx.coroutines.flow.first

private val TrailerHintShape = RoundedCornerShape(999.dp)

/**
 * Full-screen unmuted trailer overlay using K1's TrailerPlayer (CONCEPT 4.7).
 * OK pauses/resumes; Back stops immediately and closes, restoring focus to the Trailer button.
 */
@Composable
internal fun TrailerOverlay(
    app: PlexUiApp,
    title: String,
    discoverId: String?,
    onDismiss: () -> Unit,
) {
    val controller = rememberTrailerPlayerController(muted = false)
    val surfaceFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    var loading by remember(discoverId) { mutableStateOf(true) }
    var unavailable by remember(discoverId) { mutableStateOf(false) }

    val close = {
        controller.stop()
        onDismiss()
    }
    BackHandler(onBack = close)
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { close() }

    DisposableEffect(controller) {
        onDispose { controller.stop() }
    }

    LaunchedEffect(discoverId) {
        loading = true
        unavailable = false
        val id = discoverId?.trim()?.takeIf { it.isNotEmpty() }
        if (id == null) {
            loading = false
            unavailable = true
            return@LaunchedEffect
        }
        val token = app.sessionStore.sessionFlow.first().authToken
        if (token.isNullOrBlank()) {
            loading = false
            unavailable = true
            return@LaunchedEffect
        }
        val clientId = app.sessionStore.getOrCreateClientId()
        var played = false
        for (format in TrailerFormat.entries) {
            val clip = catalogResult {
                app.plexDiscoverApi.fetchTrailer(id, token, clientId, format)
            }.getOrNull() ?: continue

            val ended = controller.play(app, clip, token) {
                loading = false
                app.plexDiscoverApi.rememberPlayingTrailer(id, clip)
            }
            if (ended) {
                played = true
                break
            }
        }
        loading = false
        if (played) {
            controller.stop()
            onDismiss()
        } else {
            unavailable = true
        }
    }

    LaunchedEffect(unavailable) {
        runCatching {
            if (unavailable) closeFocus.requestFocus() else surfaceFocus.requestFocus()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(surfaceFocus)
            .focusable()
            .onPreviewKeyEvent { event ->
                when (event.key) {
                    Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight ->
                        return@onPreviewKeyEvent true
                }
                if (event.type != KeyEventType.KeyDown || event.nativeKeyEvent.repeatCount > 0) {
                    return@onPreviewKeyEvent false
                }
                when (event.key) {
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.MediaPlayPause -> {
                        if (!unavailable && !loading) {
                            controller.togglePlayPause()
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            },
    ) {
        TrailerPlayer(controller = controller, modifier = Modifier.fillMaxSize(), useSurfaceView = true)

        // Top-left title label while loading or paused
        if (loading || !controller.isPlaying || unavailable) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(horizontal = PlexDimensions.SafeHorizontal, vertical = PlexDimensions.SafeTop),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "$title · Trailer",
                    style = MaterialTheme.typography.titleLarge,
                    color = PlexColors.TextPrimary,
                )
            }
        }

        when {
            loading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PlexSpinner(size = 40.dp, strokeWidth = 3.dp, contentDescription = "Starting trailer")
                    Text(
                        text = "Starting trailer…",
                        style = MaterialTheme.typography.bodyLarge,
                        color = PlexColors.TextMutedAA,
                    )
                }
            }
            unavailable -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(
                        text = "Trailer unavailable",
                        style = MaterialTheme.typography.headlineMedium,
                        color = PlexColors.TextPrimary,
                    )
                    KitButton(
                        label = "Back to title",
                        icon = KitIcons.ChevronLeft,
                        variant = KitButtonVariant.Primary,
                        modifier = Modifier.focusRequester(closeFocus),
                        onClick = {
                            controller.stop()
                            onDismiss()
                        },
                    )
                }
            }
            !controller.isPlaying -> {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(PlexColors.Scrim),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KitIcons.Pause,
                        contentDescription = "Paused",
                        tint = PlexColors.TextPrimary,
                        modifier = Modifier.size(30.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = PlexDimensions.SafeTop)
                        .clip(TrailerHintShape)
                        .background(PlexColors.Scrim)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "OK to resume · Back to close",
                        style = MaterialTheme.typography.labelMedium,
                        color = PlexColors.TextMutedAA,
                    )
                }
            }
        }
    }
}
