package dev.wattz.plexui.ui.player

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.plexArtworkCacheKey
import dev.wattz.plexui.ui.EntrySeeds
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.kit.*
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.withContext
import okhttp3.Request

private val BackdropOverlayDim = Color.Black.copy(alpha = 0.67f)
private const val PlayerBackdropWidthPx = 1280
private const val PlayerBackdropHeightPx = 720
private const val MediaArtworkSettleDelayMs = 1_500L

private data class PlaybackMedia(
    val item: PlexMetadataDto,
    val clientId: String,
    val session: PlaybackSession,
    val opening: PlaybackLaunch,
)

private data class EpisodeAdvance(
    val serverId: String,
    val episodeKey: String,
    val consecutive: Int,
    val returnToShow: Boolean,
    val shuffledRemaining: List<PlexMetadataDto>?,
)

private var episodeAdvance: EpisodeAdvance? = null

private data class UpNextContent(
    val episode: PlexMetadataDto?,
    val ended: Boolean,
    val countdown: Boolean,
)

@OptIn(UnstableApi::class)
@Composable
internal fun PlayerScreen(
    app: PlexUiApp,
    server: SelectedServer,
    ratingKey: String,
    fromStart: Boolean,
    onExit: () -> Unit,
    onStopped: () -> Unit,
    onNext: (PlexMetadataDto) -> Unit,
    onBackToShow: ((PlexMetadataDto) -> Unit)? = null,
) {
    var attempt by remember(server.id, ratingKey) { mutableIntStateOf(0) }
    var leaving by remember(server.id, ratingKey, attempt) { mutableStateOf(false) }
    val seed = remember(ratingKey) { EntrySeeds.peek(ratingKey) }
    val advance = remember(server.id, ratingKey) {
        episodeAdvance.also { episodeAdvance = null }
            ?.takeIf { it.serverId == server.id && it.episodeKey == ratingKey }
    }
    val startAtBeginning = fromStart || advance?.shuffledRemaining != null
    var currentLaunch by remember(server.id, ratingKey, attempt) { mutableStateOf<PlaybackLaunch?>(null) }
    var foreground by remember { mutableStateOf(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { foreground = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        foreground = false
        currentLaunch?.pause()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        currentLaunch?.close()
        onStopped()
    }
    val media by produceState<Result<PlaybackMedia>?>(null, server.id, ratingKey, attempt) {
        value = null
        // Release Coil bitmap RAM before ExoPlayer allocates playback buffers.
        app.trimImageCacheForPlayback()
        val request = PlayRequest(ratingKey, startAtBeginning)
        val opening = claimPlaybackLaunch(server, request)
            ?: PlaybackLaunch(app, server, request, PlaybackStartTrace(ratingKey))
        currentLaunch = opening
        if (!foreground) opening.pause()
        opening.trace.mark("route")
        try {
            val loaded = opening.media.await()
            val session = opening.playback.await()
            value = Result.success(PlaybackMedia(loaded.item, loaded.clientId, session, opening))
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            value = Result.failure(e)
        } finally {
            opening.close()
        }
    }

    Box(Modifier.fillMaxSize().background(PlexColors.Background), contentAlignment = Alignment.Center) {
        val result = media
        val loaded = result?.getOrNull()
        val backdropArt = loaded?.item?.let { it.art ?: it.grandparentArt ?: it.thumb }
            ?: (seed?.artPath ?: seed?.posterPath)
        // Mount a single persistent SurfaceView + backdrop at route entry so SurfaceView initializes
        // in parallel with metadata fetch and ExoPlayer creation without remounting on playback ready.
        PlayerVideoSurface(session = loaded?.session, leaving = leaving)
        PlayerBackdropLayer(server = server, art = backdropArt, session = loaded?.session)
        if (loaded == null) {
            BackHandler {
                currentLaunch?.close()
                onExit()
            }
            PlayerFeedback(
                seed?.title,
                result?.let { PlaybackStatus.FAILED } ?: PlaybackStatus.STARTING,
                { 0L },
                onRetry = { attempt++ },
                onExit = onExit,
            )
        } else {
            androidx.compose.runtime.key(ratingKey) {
                Playback(
                    app = app,
                    server = server,
                    ratingKey = ratingKey,
                    media = loaded,
                    fromStart = startAtBeginning,
                    advance = advance,
                    leaving = leaving,
                    onLeaving = { leaving = true },
                    onExit = onExit,
                    onNext = onNext,
                    onBackToShow = onBackToShow,
                )
            }
        }
    }
}

/** Isolated leaf for video surface, aspect ratio and subtitle cues so cue updates never recompose Playback(). */
@OptIn(UnstableApi::class)
@Composable
private fun PlayerVideoSurface(
    session: PlaybackSession?,
    leaving: Boolean,
) {
    val videoSize = session?.videoSize?.collectAsStateWithLifecycle()?.value ?: VideoSize.UNKNOWN
    val cues = session?.cues?.collectAsStateWithLifecycle()?.value ?: emptyList()
    val playing = session?.playingIntent?.collectAsStateWithLifecycle()?.value ?: false
    AndroidView(
        // Letterbox bars are black, not the app's navy background.
        modifier = Modifier.fillMaxSize().background(Color.Black),
        factory = ::TvPlayerView,
        update = { view ->
            view.show(session, videoSize, cues)
            view.keepScreenOn = playing && !leaving
        },
        onRelease = { it.detach() },
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun PlayerBackdropLayer(
    server: SelectedServer,
    art: String?,
    session: PlaybackSession?,
) {
    val revealed = session?.reveal?.collectAsStateWithLifecycle()?.value?.revealed ?: false
    val reduced = rememberReducedMotion()
    AnimatedVisibility(
        visible = !revealed,
        enter = EnterTransition.None,
        exit = fadeOut(tween(if (reduced) 0 else PlexMotion.Reveal, easing = LinearEasing)),
    ) {
        PlayerBackdrop(server, art)
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun Playback(
    app: PlexUiApp,
    server: SelectedServer,
    ratingKey: String,
    media: PlaybackMedia,
    fromStart: Boolean,
    advance: EpisodeAdvance?,
    leaving: Boolean,
    onLeaving: () -> Unit,
    onExit: () -> Unit,
    onNext: (PlexMetadataDto) -> Unit,
    onBackToShow: ((PlexMetadataDto) -> Unit)?,
) {
    val focusManager = LocalFocusManager.current
    val item = media.item
    val saved = item.viewOffset?.takeIf { !fromStart && it > 0 }
    val initial = initialPlaybackPosition(item, fromStart)
    val art = item.art ?: item.grandparentArt ?: item.thumb
    val title = item.grandparentTitle ?: item.title
    val active = media.session
    val onlineSubtitles = remember(server.id, item.ratingKey, media.clientId) {
        OnlineSubtitles(app, server, media.clientId, item.ratingKey)
    }

    // Defer MediaSession artwork fetch until startup playback settles, preferring Coil's disk cache.
    LaunchedEffect(active) {
        active.reveal.first { it.revealed }
        delay(MediaArtworkSettleDelayMs)
        val url = buildTranscodePhotoUrl(server.baseUrl, item.thumb ?: art, server.accessToken, 384, 384)
            ?: return@LaunchedEffect
        val bytes = withContext(Dispatchers.IO) {
            val cacheKey = plexArtworkCacheKey(url) ?: url
            val cached = runCatching {
                val snapshot = SingletonImageLoader.get(app).diskCache?.openSnapshot(cacheKey)
                if (snapshot != null) {
                    try {
                        snapshot.data.toFile().readBytes()
                    } finally {
                        snapshot.close()
                    }
                } else {
                    null
                }
            }.getOrNull()
            cached ?: runCatching {
                app.imageHttpClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (response.isSuccessful) response.body?.bytes() else null
                }
            }.getOrNull()
        }
        if (bytes != null) active.control { updateArtwork(bytes) }
    }

    val status by active.status.collectAsStateWithLifecycle()
    val reveal by active.reveal.collectAsStateWithLifecycle()
    val output by active.output.collectAsStateWithLifecycle()
    val buffering by active.buffering.collectAsStateWithLifecycle()
    val settings by active.settings.collectAsStateWithLifecycle()
    val playing by active.playingIntent.collectAsStateWithLifecycle()
    val generation by active.sourceGeneration.collectAsStateWithLifecycle()
    val autoplay by app.sessionStore.autoplayNext.collectAsStateWithLifecycle(initialValue = true)
    val toast = rememberToastController()
    var hud by remember { mutableStateOf(true) }
    var upNextFocused by remember { mutableStateOf(false) }
    var rootFocused by remember { mutableStateOf(false) }
    var timelineFocused by remember { mutableStateOf(false) }
    // Conflated channel drives the 5 s HUD idle timer without recomposing Playback() on remote presses.
    val activityCh = remember { Channel<Unit>(Channel.CONFLATED) }
    var panel by remember { mutableStateOf<PlayerPanel?>(null) }
    var findingSubtitles by remember { mutableStateOf(false) }
    var returnToControl by remember { mutableStateOf<PlayerPanel?>(null) }
    var moreOpen by remember { mutableStateOf(false) }
    var dismissedSkip by remember { mutableStateOf<dev.wattz.plexui.data.PlexMarker?>(null) }
    // Progress ticks several times a second. Only derived values, the HUD time labels (1 Hz) and the
    // timeline draw read it, so the screen does not recompose on every tick.
    var position by remember { mutableLongStateOf(initial) }
    val progress = active.progress.collectAsStateWithLifecycle()
    val duration by remember { derivedStateOf { progress.value.duration } }
    var scrub by remember { mutableStateOf<ScrubGesture?>(null) }
    var scrubEvent by remember { mutableIntStateOf(0) }
    var revealFromKey by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    val root = remember { FocusRequester() }
    val hudTargets = remember { PlayerHudFocus() }
    val skipFocus = remember { FocusRequester() }
    val shuffledRemaining = advance?.shuffledRemaining
    var nextEpisode by remember { mutableStateOf(shuffledRemaining?.firstOrNull()) }
    var nextLoaded by remember { mutableStateOf(!item.isEpisode || shuffledRemaining != null) }
    var episodes by remember { mutableStateOf<List<PlexMetadataDto>?>(null) }
    var episodesFailed by remember { mutableStateOf(false) }
    var episodeAttempt by remember { mutableIntStateOf(0) }
    var watchCredits by remember { mutableStateOf(false) }
    val countdownRef = remember { IntArray(1) { 10 } }
    var nextTimedOut by remember { mutableStateOf(false) }
    var consecutive by remember { mutableIntStateOf(advance?.consecutive ?: 0) }
    val finalCreditsStart = remember(item.markers) { finalCreditsStartOffset(item.markers) }
    val postPlay by remember(item, finalCreditsStart) {
        derivedStateOf {
            postPlayWindow(
                markers = item.markers,
                position = position,
                episode = item.isEpisode,
                ended = status == PlaybackStatus.ENDED,
                watchingCredits = watchCredits,
                finalCreditsStart = finalCreditsStart,
            )
        }
    }
    val upNext = !leaving && (status == PlaybackStatus.ACTIVE || status == PlaybackStatus.ENDED) && postPlay.visible
    val skip = postPlay.skip?.takeIf { status == PlaybackStatus.ACTIVE && panel == null && scrub == null && !upNext }
    // Skip intro leaves after 10 s or on Back while the HUD is hidden; showing the HUD brings it back above the bar.
    val skipShown = skip?.takeIf { hud || it != dismissedSkip }
    val next = nextEpisode.takeUnless { upNext && nextTimedOut }
    val card = postPlayCard(upNext, next != null, nextLoaded || nextTimedOut, autoplay, watchCredits, consecutive)
    val stillWatching = card == PostPlayCard.StillWatching
    val showUpNext = card != PostPlayCard.Hidden && card != PostPlayCard.Waiting && !stillWatching && panel == null && scrub == null
    val showStillWatching = stillWatching && panel == null && scrub == null
    val upNextContent = remember { arrayOfNulls<UpNextContent>(1) }
    if (showUpNext) {
        upNextContent[0] = UpNextContent(next, status == PlaybackStatus.ENDED, card == PostPlayCard.Countdown)
    }
    LaunchedEffect(showUpNext, showStillWatching) {
        if (!showUpNext && !showStillWatching && upNextFocused && panel == null && !leaving) {
            if (hud) hudTargets.play.requestSafely() else root.requestSafely()
        }
    }

    fun leave(
        target: PlexMetadataDto? = null,
        complete: Boolean = false,
        automatic: Boolean = false,
        backToShow: Boolean = false,
        shuffleQueue: List<PlexMetadataDto>? = shuffledRemaining
            ?.takeIf { it.firstOrNull()?.ratingKey == target?.ratingKey }?.drop(1),
    ) {
        if (leaving) return
        onLeaving()
        media.opening.close(ended = complete || status == PlaybackStatus.ENDED)
        when {
            target != null -> {
                episodeAdvance = EpisodeAdvance(
                    server.id,
                    target.ratingKey,
                    if (automatic) consecutive + 1 else 0,
                    complete || shuffleQueue != null || advance?.returnToShow == true,
                    shuffleQueue,
                )
                onNext(target)
            }
            onBackToShow != null && (backToShow || advance?.returnToShow == true) && item.grandparentRatingKey != null ->
                onBackToShow(item)
            else -> onExit()
        }
    }

    fun endScrub(commit: Boolean) {
        val current = scrub ?: return
        scrub = null
        active.control { finishScrub(current.preview.takeIf { commit }) }
        position = current.preview.takeIf { commit } ?: current.origin
    }

    fun closePanel() {
        val trigger = panel ?: return
        returnToControl = trigger
        findingSubtitles = false
        panel = null
    }

    fun closeMore() {
        moreOpen = false
        hudTargets.more.requestSafely()
    }

    fun dismissPanel() {
        if (findingSubtitles) findingSubtitles = false else closePanel()
    }

    fun hideHud() {
        root.requestSafely()
        hud = false
    }

    fun choose(choice: StreamChoice, previous: String) {
        active.control { changeSelection(choice, previous, app.sessionStore::savePlaybackQuality) }
    }

    // Back order (P12): panel, More menu, scrub, Skip intro, Up next, HUD, then leave.
    fun back() {
        when {
            panel != null -> dismissPanel()
            moreOpen -> closeMore()
            scrub != null -> endScrub(false)
            skipShown != null && !hud -> {
                dismissedSkip = skipShown
                root.requestSafely()
            }
            upNext -> leave()
            hud && status == PlaybackStatus.ACTIVE -> hideHud()
            else -> leave()
        }
    }

    BackHandler { back() }

    LaunchedEffect(Unit) { root.requestSafely() }
    LaunchedEffect(returnToControl, panel, status) {
        val trigger = returnToControl ?: return@LaunchedEffect
        if (panel != null) return@LaunchedEffect
        if (!leaving && status == PlaybackStatus.ACTIVE) {
            withFrameNanos { }
            focusManager.clearFocus(force = true)
            moreOpen = false
            hudTargets.triggerOf(trigger).requestSafely()
        }
        returnToControl = null
    }
    LaunchedEffect(active) {
        snapshotFlow { progress.value.position }.collect { if (scrub == null) position = it }
    }
    LaunchedEffect(item.ratingKey) {
        if (item.isEpisode && shuffledRemaining == null) {
            nextEpisode = try {
                app.plexServerApi.fetchNextEpisode(server, media.clientId, item)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            nextLoaded = true
        }
    }
    LaunchedEffect(panel, episodeAttempt) {
        if (panel != PlayerPanel.EPISODES || episodes != null) return@LaunchedEffect
        val show = item.grandparentRatingKey ?: return@LaunchedEffect
        episodesFailed = false
        try {
            episodes = app.plexServerApi.fetchShowEpisodes(server, media.clientId, show)
                .flatMap { it.episodes }
                .filter { it.media.isNotEmpty() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            episodesFailed = true
        }
    }

    LaunchedEffect(generation) {
        if (scrub != null) endScrub(false)
    }
    LaunchedEffect(scrubEvent) {
        if (scrub != null) {
            delay(600)
            endScrub(true)
        }
    }
    // Owner rule: while playing, 5 s without a remote press hides the HUD even when it holds focus.
    LaunchedEffect(hud, playing, panel, status, upNext, scrub) {
        if (hud && playing && panel == null && scrub == null && status == PlaybackStatus.ACTIVE && !upNext) {
            activityCh.tryReceive()
            activityCh.receiveAsFlow()
                .onStart { emit(Unit) }
                .collectLatest {
                    delay(PlayerHudIdleMs)
                    hideHud()
                }
        }
    }
    LaunchedEffect(hud, revealFromKey, status) {
        if (hud && revealFromKey && status == PlaybackStatus.ACTIVE) {
            withFrameNanos { }
            // The HUD opens on Play; a scrub that opened it keeps focus on the bar.
            (if (scrub != null) hudTargets.timeline else hudTargets.play).requestSafely()
            revealFromKey = false
        }
    }
    LaunchedEffect(skipShown, hud) {
        if (skipShown != null && !hud) {
            withFrameNanos { }
            skipFocus.requestSafely()
        } else if (!hud && !upNext && status == PlaybackStatus.ACTIVE) {
            root.requestSafely()
        }
    }
    LaunchedEffect(skip) {
        val marker = skip ?: return@LaunchedEffect
        delay(10_000)
        dismissedSkip = marker
    }
    LaunchedEffect(hud) { if (!hud) moreOpen = false }
    LaunchedEffect(status) {
        if (status == PlaybackStatus.ACTIVE && !resumed) {
            resumed = true
            if (saved != null) toast.show(resumedAtToast(initial))
        }
        if (status == PlaybackStatus.FAILED) panel = null
        if (status == PlaybackStatus.ENDED && !item.isEpisode) leave(complete = true)
    }
    LaunchedEffect(settings.committed) {
        val choice = settings.committed ?: return@LaunchedEffect
        closePanel()
        toast.show(
            when (choice) {
                is StreamChoice.Quality -> qualityDisplay(choice.value).label
                is StreamChoice.Track -> if (choice.type == 2) {
                    audioToast(trackChoiceLabel(settings.part, choice))
                } else {
                    subtitlesToast(trackChoiceLabel(settings.part, choice))
                }
            },
        )
        active.control { clearCommitted() }
    }
    LaunchedEffect(upNext, nextLoaded) {
        if (!upNext) {
            countdownRef[0] = 10
            nextTimedOut = false
        } else if (!nextLoaded) {
            delay(3_000)
            nextTimedOut = true
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                val key = event.key
                val down = event.type == KeyEventType.KeyDown
                val direction = when (key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> 0
                }
                if (down) {
                    if (!stillWatching && consecutive != 0) consecutive = 0
                    activityCh.trySend(Unit)
                }
                if (key == Key.Escape) {
                    if (!down) back()
                    return@onPreviewKeyEvent true
                }
                if (status != PlaybackStatus.ACTIVE || panel != null || moreOpen) return@onPreviewKeyEvent false
                val skipHasPriority = !hud && skipShown != null
                if (direction != 0 && skipHasPriority) return@onPreviewKeyEvent true
                if (direction != 0 && (!hud || timelineFocused || scrub != null)) {
                    if (down && duration > 0) {
                        val stepped = stepScrub(
                            scrub,
                            progress.value.position,
                            duration,
                            direction,
                            SystemClock.elapsedRealtime(),
                            event.nativeKeyEvent.repeatCount > 0,
                        )
                        if (stepped != null) {
                            if (scrub == null) active.control { holdScrub() }
                            scrub = stepped
                            scrubEvent++
                            if (!hud) revealFromKey = true
                            hud = true
                        }
                    } else if (!down && scrub?.direction == direction) {
                        endScrub(true)
                    }
                    return@onPreviewKeyEvent true
                }
                val select = key == Key.Enter || key == Key.DirectionCenter || key == Key.NumPadEnter
                val vertical = key == Key.DirectionUp || key == Key.DirectionDown
                if ((rootFocused && vertical) || (!hud && (vertical || (select && !skipHasPriority && !upNext)))) {
                    if (down && event.nativeKeyEvent.repeatCount == 0) {
                        if (select) active.control { togglePlayback() }
                        revealFromKey = true
                        hud = true
                    }
                    return@onPreviewKeyEvent true
                }
                if (select && !skipHasPriority && (revealFromKey || timelineFocused || rootFocused)) {
                    if (down && event.nativeKeyEvent.repeatCount == 0) {
                        active.control { togglePlayback() }
                        if (rootFocused) hudTargets.play.requestSafely()
                    }
                    return@onPreviewKeyEvent true
                }
                false
            },
    ) {
        val reduced = rememberReducedMotion()
        Box(Modifier.size(1.dp).focusRequester(root).onFocusChanged { rootFocused = it.isFocused }.focusable())

        val ready = status == PlaybackStatus.ACTIVE || status == PlaybackStatus.ENDED
        val feedback = when {
            status == PlaybackStatus.FAILED || status == PlaybackStatus.RECONNECTING -> status
            !ready && !reveal.revealed -> status
            else -> null
        }
        if (feedback != null && !leaving) {
            PlayerFeedback(
                title,
                feedback,
                { position },
                onRetry = { active.control { retry() } },
                onExit = { leave() },
            )
        }
        val rise = with(LocalDensity.current) { PlexMotion.Rise.roundToPx() }
        val hudEnter = remember(reduced, rise) {
            fadeIn(tween(if (reduced) 0 else PlexMotion.Reveal, easing = LinearEasing)) +
                slideInVertically(tween(if (reduced) 0 else PlexMotion.Reveal, easing = PlexMotion.EnterEasing)) {
                    if (reduced) 0 else rise
                }
        }
        val hudExit = remember(reduced) {
            fadeOut(tween(if (reduced) 0 else PlexMotion.HudOut, easing = LinearEasing))
        }
        val hudVisible = hud && !leaving && (status == PlaybackStatus.ACTIVE || upNext)
        LaunchedEffect(hudVisible) { active.setHudVisible(hudVisible) }
        // The hint and the bottom band fade on their own, so no fade layer covers the whole video.
        AnimatedVisibility(hudVisible, Modifier.align(Alignment.BottomCenter), enter = hudEnter, exit = hudExit) {
            PlayerHud(
                item,
                server,
                settings,
                { position },
                duration,
                { progress.value.buffered },
                scrub,
                playing,
                hudTargets,
                next != null,
                skipFocus.takeIf { skipShown != null },
                moreOpen,
                { moreOpen = it },
                onTimelineFocus = { focused ->
                    timelineFocused = focused
                    if (!focused && scrub != null) endScrub(true)
                },
                onSeek = { targetPosition -> active.control { seek(targetPosition) } },
                onPlayPause = { active.control { togglePlayback() } },
                onPanel = {
                    endScrub(true)
                    returnToControl = null
                    moreOpen = false
                    panel = it
                },
                onNext = { next?.let { leave(it, complete = upNext) } },
            )
        }
        if (status == PlaybackStatus.ACTIVE && reveal.revealed && buffering && playing && scrub == null && !leaving) {
            PlayerBuffering(Modifier.align(Alignment.TopEnd).padding(top = PlexDimensions.SafeTop, end = PlexDimensions.SafeHorizontal))
        }
        val skipLast = remember { arrayOfNulls<dev.wattz.plexui.data.PlexMarker>(1) }
        if (skipShown != null) skipLast[0] = skipShown
        AnimatedVisibility(
            visible = skipShown != null,
            // Above the bar on the right when the HUD shows; where the bar would be when it is hidden.
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = if (hud) 196.dp else 56.dp),
            enter = hudEnter,
            exit = fadeOut(tween(if (reduced) 0 else PlexMotion.Leave, easing = LinearEasing)),
        ) {
            val marker = skipLast[0] ?: return@AnimatedVisibility
            KitButton(
                if (marker.type == "intro") PlayerCopy.SKIP_INTRO else PlayerCopy.SKIP_CREDITS,
                {
                    active.control { seek(marker.endTimeOffset) }
                    if (!hud) root.requestSafely()
                },
                Modifier.focusRequester(skipFocus).focusProperties { if (hud) down = hudTargets.timeline },
                icon = KitIcons.Forward10,
                enabled = skipShown != null,
            )
        }
        val cardOut = if (reduced) 0 else PlexMotion.Leave
        AnimatedVisibility(
            visible = showUpNext,
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 48.dp, bottom = if (hud) 196.dp else 48.dp),
            enter = hudEnter,
            exit = fadeOut(tween(cardOut, easing = LinearEasing)),
        ) {
            val content = upNextContent[0] ?: return@AnimatedVisibility
            UpNext(
                server = server,
                episode = content.episode,
                ended = content.ended,
                countdown = content.countdown,
                countdownRef = countdownRef,
                autoplay = autoplay,
                modifier = Modifier.onFocusChanged { upNextFocused = it.hasFocus }.focusGroup(),
                active = showUpNext,
                onPlay = { content.episode?.let { leave(it, complete = true) } },
                onCountdownFinished = { content.episode?.let { leave(it, complete = true, automatic = true) } },
                onWatchCredits = {
                    watchCredits = true
                    countdownRef[0] = 10
                    if (hud) hudTargets.play.requestSafely() else root.requestSafely()
                },
                onExit = { leave(backToShow = true) },
            )
        }
        AnimatedVisibility(
            visible = showStillWatching,
            enter = fadeIn(tween(if (reduced) 0 else PlexMotion.Out, easing = LinearEasing)) +
                scaleIn(tween(if (reduced) 0 else PlexMotion.Out, easing = PlexMotion.EnterEasing), initialScale = 0.96f),
            exit = fadeOut(tween(if (reduced) 0 else PlexMotion.Out, easing = LinearEasing)),
        ) {
            StillWatching(
                episodes = consecutive + 1,
                show = item.grandparentTitle,
                active = showStillWatching,
                onKeepWatching = { next?.let { leave(it, complete = true) } },
                onExit = { leave(backToShow = true) },
                modifier = Modifier.onFocusChanged { upNextFocused = it.hasFocus },
            )
        }
        PlayerSettingsPanel(
            panel,
            item,
            settings,
            output,
            active.qualities,
            episodes,
            episodesFailed,
            onlineSubtitles = onlineSubtitles,
            findingSubtitles = findingSubtitles,
            onFindSubtitles = { findingSubtitles = true },
            onBack = ::dismissPanel,
            refreshSubtitleTracks = {
                val metadata = app.plexServerApi.fetchMetadata(server, media.clientId, item.ratingKey)
                active.refreshSubtitleTracks(metadata)
            },
            onChoose = ::choose,
            onChapter = { targetPosition ->
                active.control { seek(targetPosition) }
                closePanel()
            },
            onEpisode = { leave(it) },
            onShuffle = {
                val queue = episodes.orEmpty().filter { it.ratingKey != item.ratingKey }.distinctBy { it.ratingKey }.shuffled()
                queue.firstOrNull()?.let { leave(it, shuffleQueue = queue.drop(1)) }
            },
            onEpisodesRetry = { episodeAttempt++ },
            onDismiss = ::closePanel,
        )
        ToastHost(toast, Modifier.align(Alignment.TopCenter))
    }
}

internal fun FocusRequester.requestSafely() {
    runCatching { requestFocus() }
}

@Composable
private fun PlayerBackdrop(server: SelectedServer, art: String?) {
    val platformContext = LocalPlatformContext.current
    val lastKey = remember { mutableStateOf<MemoryCache.Key?>(null) }
    val request = remember(platformContext, server, art) {
        buildTranscodePhotoUrl(server.baseUrl, art, server.accessToken, PlayerBackdropWidthPx, PlayerBackdropHeightPx)?.let { url ->
            ImageRequest.Builder(platformContext)
                .data(url)
                .placeholderMemoryCacheKey(lastKey.value)
                .size(PlayerBackdropWidthPx, PlayerBackdropHeightPx)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .allowRgb565(true)
                .crossfade(false)
                .build()
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val brush = Brush.verticalGradient(listOf(PlexColors.RaisedSurface, PlexColors.Background))
                onDrawBehind { drawRect(brush) }
            },
    ) {
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                onSuccess = { lastKey.value = it.result.memoryCacheKey },
            )
        }
    }
}

@Composable
private fun PlayerBuffering(modifier: Modifier) {
    var showSpinner by remember { mutableStateOf(false) }
    var showLabel by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(400)
        showSpinner = true
        delay(1_600)
        showLabel = true
    }
    if (showSpinner) {
        Row(
            modifier.background(BackdropOverlayDim, CircleShape).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlexSpinner(size = 20.dp, strokeWidth = 2.dp, contentDescription = "Buffering")
            if (showLabel) Text("Buffering…", style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun PlayerFeedback(
    title: String?,
    status: PlaybackStatus,
    position: () -> Long,
    onRetry: () -> Unit,
    onExit: () -> Unit,
) {
    var slow by remember(status) { mutableStateOf(false) }
    LaunchedEffect(status) {
        if (status == PlaybackStatus.STARTING) {
            delay(4_000)
            slow = true
        }
    }
    val retry = remember { FocusRequester() }
    LaunchedEffect(status) { if (status == PlaybackStatus.FAILED) retry.requestSafely() }
    Box(Modifier.fillMaxSize().background(BackdropOverlayDim), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (status != PlaybackStatus.FAILED) PlexSpinner()
            title?.let { Text(it, style = MaterialTheme.typography.titleLarge) }
            Text(
                when (status) {
                    PlaybackStatus.FAILED -> Vocabulary.PLAYBACK_STOPPED
                    PlaybackStatus.RECONNECTING -> "Reconnecting"
                    else -> if (slow) "Still getting this ready…" else "Starting…"
                },
                style = MaterialTheme.typography.bodyLarge,
            )
            if (status == PlaybackStatus.RECONNECTING) Text("Resuming at ${formatPosition(position())}")
            if (status == PlaybackStatus.FAILED) {
                Text(lastPositionLine(position()))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    KitButton(Vocabulary.RETRY, onRetry, Modifier.focusRequester(retry), variant = KitButtonVariant.Primary)
                    KitButton(Vocabulary.BACK_TO_TITLE, onExit)
                }
            }
        }
    }
}
