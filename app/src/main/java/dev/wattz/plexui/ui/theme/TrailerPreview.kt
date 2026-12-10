package dev.wattz.plexui.ui.theme

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.TrailerFormat
import dev.wattz.plexui.data.TrailerTarget
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.extractDiscoverRatingKey
import dev.wattz.plexui.ui.kit.TrailerPlayer
import dev.wattz.plexui.ui.kit.TrailerPlayerController
import dev.wattz.plexui.ui.kit.rememberTrailerPlayerController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private const val DWELL_MS = 2_500L

@OptIn(UnstableApi::class)
internal class TrailerPreview(internal val controller: TrailerPlayerController) {
    val player: ExoPlayer? get() = controller.player
    internal var presenting by mutableStateOf(false)
    internal var artworkIdentity by mutableStateOf<String?>(null)
    val visible: Boolean get() = presenting && controller.visible
}

@OptIn(UnstableApi::class)
@Composable
internal fun rememberTrailerPlayer(
    app: PlexUiApp,
    server: SelectedServer,
    target: TrailerTarget?,
    focusKey: String?,
    artworkIdentity: String? = null,
): TrailerPreview {
    val enabled by app.sessionStore.trailerPreviewsEnabled.collectAsStateWithLifecycle(initialValue = app.sessionStore.trailerPreviewsDefault)
    val reducedMotion = rememberReducedMotion()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val controller = rememberTrailerPlayerController(muted = true)
    val preview = remember(controller) { TrailerPreview(controller) }
    // Once the page is hidden (the player opened, or the app went to the background), free the
    // preview player and its playback thread. The next dwell builds a new one off the main thread.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { controller.release() }

    val active = enabled && !reducedMotion
    // Keep keys stable as null while previews are disabled so focus moves never restart the effect.
    val effectiveFocusKey = if (active) focusKey else null
    val effectiveTarget = if (active) target else null
    val effectiveArtwork = if (active) artworkIdentity else null
    val activeFocusKey = effectiveFocusKey.takeIf { active && effectiveTarget != null }
    val currentIdentity = remember(activeFocusKey, effectiveTarget, effectiveArtwork) {
        if (activeFocusKey == null) null else Triple(activeFocusKey, effectiveTarget, effectiveArtwork)
    }
    val currentPreview by rememberUpdatedState(currentIdentity)
    var lastArtwork by remember { mutableStateOf(effectiveArtwork) }

    LaunchedEffect(server, effectiveTarget, effectiveFocusKey, active, lifecycle, effectiveArtwork) {
        val sameArtwork = lastArtwork == effectiveArtwork
        lastArtwork = effectiveArtwork
        if (!active || effectiveFocusKey == null || effectiveTarget == null) {
            if (sameArtwork && !reducedMotion && preview.presenting) {
                controller.pause()
                preview.presenting = false
                delay(PlexMotion.Slide.toLong())
            }
            controller.stop()
            preview.presenting = false
            return@LaunchedEffect
        }

        controller.stop()
        preview.presenting = false
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val previewIdentity = Triple(effectiveFocusKey, effectiveTarget, effectiveArtwork)
            fun isCurrent() = previewIdentity == currentPreview && lifecycle.currentState == Lifecycle.State.RESUMED

            delay(DWELL_MS)
            if (!isCurrent()) return@repeatOnLifecycle
            val accountToken = app.sessionStore.sessionFlow.first().authToken ?: return@repeatOnLifecycle
            val clientId = app.sessionStore.getOrCreateClientId()
            if (!isCurrent()) return@repeatOnLifecycle
            val discoverId = effectiveTarget.discoverId ?: effectiveTarget.showRatingKey?.let { key ->
                catalogResult { app.plexServerApi.fetchMetadata(server, clientId, key) }
                    .getOrNull()?.guid?.let(::extractDiscoverRatingKey)
            } ?: return@repeatOnLifecycle

            try {
                for (format in TrailerFormat.entries) {
                    val clip = catalogResult {
                        app.plexDiscoverApi.fetchTrailer(discoverId, accountToken, clientId, format)
                    }.getOrNull()
                    if (!isCurrent()) return@repeatOnLifecycle
                    if (clip == null) continue

                    val ended = controller.play(app, clip, accountToken) {
                        if (isCurrent()) {
                            preview.artworkIdentity = effectiveArtwork
                            preview.presenting = true
                            app.plexDiscoverApi.rememberPlayingTrailer(discoverId, clip)
                        }
                    }
                    if (!isCurrent()) return@repeatOnLifecycle
                    if (preview.presenting) {
                        preview.presenting = false
                        delay(PlexMotion.Slide.toLong())
                    }
                    controller.stop()
                    if (ended) break
                }
            } finally {
                controller.pause()
                if (lifecycle.currentState != Lifecycle.State.RESUMED) {
                    preview.presenting = false
                    controller.stop()
                }
            }
        }
    }
    return preview
}

@Composable
internal fun TrailerSurface(preview: TrailerPreview, modifier: Modifier = Modifier) =
    TrailerSurfaceForArtwork(preview, modifier, null)

@Composable
internal fun TrailerSurfaceForArtwork(preview: TrailerPreview, modifier: Modifier, artworkIdentity: String?) {
    if (preview.player == null && !preview.presenting) return
    val matchingArtwork = artworkIdentity == null || preview.artworkIdentity == artworkIdentity
    TrailerPlayer(
        controller = preview.controller,
        modifier = modifier,
        visibleOverride = preview.presenting && matchingArtwork,
    )
}
