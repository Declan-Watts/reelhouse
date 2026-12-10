package dev.wattz.plexui.ui.kit

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Gravity
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.OptIn
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.TrailerClip
import dev.wattz.plexui.data.TrailerFormat
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/**
 * Single reusable ExoPlayer controller for muted backdrop previews and unmuted trailer overlays.
 * Runs ExoPlayer on a dedicated [HandlerThread] so build, prepare, stop and release never stall
 * the UI thread. Fades presentation in over [PlexMotion.Trailer] and out over [PlexMotion.Slide].
 */
@Stable
@OptIn(UnstableApi::class)
class TrailerPlayerController(
    private val context: Context,
    val muted: Boolean = true,
) {
    var player by mutableStateOf<ExoPlayer?>(null)
        private set
    var visible by mutableStateOf(false)
    var isPlaying by mutableStateOf(false)
        private set
    /** True from [play] until [stop]: the video view must be attached for the first frame to render. */
    var loading by mutableStateOf(false)
        private set
    internal var videoAspectRatio by mutableFloatStateOf(0f)
        private set

    private val mainHandler = Handler(Looper.getMainLooper())
    private var playerThread: HandlerThread? = null
    private var playerHandler: Handler? = null
    private var playerDispatcher: CoroutineDispatcher? = null
    // Owned exclusively by [playerThread] so FIFO release handles builds racing with release().
    private var workerPlayer: ExoPlayer? = null
    private var activeListener: Player.Listener? = null
    @Volatile private var boundSurface: Surface? = null
    @Volatile private var releases = 0

    // Reused across trailer plays so play() never rebuilds an OkHttpClient on the main thread.
    @Volatile private var activeAuth: Pair<HttpUrl, String>? = null
    private var sharedHttpClient: OkHttpClient? = null
    private var baseHttpClient: OkHttpClient? = null

    private fun trailerHttpClient(app: PlexUiApp): OkHttpClient {
        val current = sharedHttpClient
        if (current != null && baseHttpClient === app.httpClient) return current
        val built = app.httpClient.newBuilder().addNetworkInterceptor { chain ->
            val request = chain.request()
            val builder = request.newBuilder().removeHeader("X-Plex-Token")
            val auth = activeAuth
            if (auth != null && request.url == auth.first && request.url.isHttps) {
                builder.header("X-Plex-Token", auth.second)
            }
            chain.proceed(builder.build())
        }.build()
        baseHttpClient = app.httpClient
        sharedHttpClient = built
        return built
    }

    private fun postToPlayer(action: () -> Unit) {
        val handler = playerHandler ?: return
        if (Looper.myLooper() == handler.looper) action() else handler.post(action)
    }

    private fun postToMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else mainHandler.post(action)
    }

    private fun ensurePlayerThread(): Pair<Handler, CoroutineDispatcher> {
        val existingHandler = playerHandler
        val existingDispatcher = playerDispatcher
        if (existingHandler != null && existingDispatcher != null && playerThread?.isAlive == true) {
            return existingHandler to existingDispatcher
        }
        val thread = HandlerThread("ReelhouseTrailer").apply { start() }
        val handler = Handler(thread.looper)
        val dispatcher = handler.asCoroutineDispatcher("ReelhouseTrailer").immediate
        playerThread = thread
        playerHandler = handler
        playerDispatcher = dispatcher
        return handler to dispatcher
    }

    /**
     * Builds the player on its dedicated [HandlerThread] so renderer, looper and MediaCodec
     * teardown never land on the UI thread.
     */
    private suspend fun ensurePlayer(): Pair<ExoPlayer, CoroutineDispatcher> {
        val existing = player
        val existingDispatcher = playerDispatcher
        if (existing != null && existingDispatcher != null) {
            return existing to existingDispatcher
        }
        val generation = releases
        val (handler, dispatcher) = ensurePlayerThread()
        val built = withContext(dispatcher + NonCancellable) {
            if (generation != releases) return@withContext null
            buildTrailerPlayer(context.applicationContext, muted, handler.looper).apply {
                volume = if (muted) 0f else 1f
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, muted)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .apply { if (muted) setMaxVideoSize(PreviewMaxWidth, PreviewMaxHeight) }
                    .build()
                boundSurface?.takeIf { it.isValid }?.let { setVideoSurface(it) }
                workerPlayer = this
            }
        }
        val current = player
        if (built == null || current != null || generation != releases) {
            if (current != null && playerDispatcher != null) return current to checkNotNull(playerDispatcher)
            throw CancellationException("Trailer player released while building")
        }
        player = built
        return built to dispatcher
    }

    internal fun bindSurface(surface: Surface) {
        boundSurface = surface
        val active = player ?: return
        postToPlayer {
            if (boundSurface === surface && surface.isValid) {
                active.setVideoSurface(surface)
            }
        }
    }

    internal fun unbindSurface(
        surface: Surface,
        releaseSurface: Boolean = false,
        surfaceTexture: SurfaceTexture? = null,
    ) {
        if (boundSurface === surface) boundSurface = null
        val active = player
        val handler = playerHandler
        if (active != null && handler != null) {
            handler.post {
                active.clearVideoSurface(surface)
                if (releaseSurface) surface.release()
                surfaceTexture?.release()
            }
        } else {
            if (releaseSurface) surface.release()
            surfaceTexture?.release()
        }
    }

    /** Plays [clip] until completion or error; returns true if playback reached STATE_ENDED. */
    internal suspend fun play(
        app: PlexUiApp,
        clip: TrailerClip,
        accountToken: String,
        onFirstFrame: () -> Unit = {},
    ): Boolean {
        val (exo, dispatcher) = ensurePlayer()
        val ended = CompletableDeferred<Boolean>()
        val listener = object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                val ratio = if (videoSize.height == 0) {
                    0f
                } else {
                    videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
                postToMain { videoAspectRatio = ratio }
            }

            override fun onRenderedFirstFrame() {
                postToMain {
                    visible = true
                    isPlaying = true
                    onFirstFrame()
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                postToMain { isPlaying = playing }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    postToMain { isPlaying = false }
                    ended.complete(true)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                postToMain { isPlaying = false }
                ended.complete(false)
            }
        }

        loading = true
        return try {
            withContext(dispatcher) {
                // If release() already quit the player thread, the dispatcher falls back to another
                // thread; touching the player there throws "accessed on the wrong thread".
                if (Looper.myLooper() !== exo.applicationLooper) return@withContext
                activeListener?.let { exo.removeListener(it) }
                activeListener = listener
                activeAuth = clip.url to accountToken
                val client = trailerHttpClient(app)
                val mimeType = if (clip.format == TrailerFormat.HLS) MimeTypes.APPLICATION_M3U8 else MimeTypes.VIDEO_MP4
                val item = MediaItem.Builder().setUri(clip.url.toString()).setMimeType(mimeType).build()
                val source = DefaultMediaSourceFactory(OkHttpDataSource.Factory(client)).createMediaSource(item)
                exo.addListener(listener)
                exo.volume = if (muted) 0f else 1f
                boundSurface?.takeIf { it.isValid }?.let { exo.setVideoSurface(it) }
                exo.setMediaSource(source)
                exo.prepare()
                exo.play()
            }
            ended.await()
        } finally {
            withContext(dispatcher + NonCancellable) {
                if (Looper.myLooper() !== exo.applicationLooper) return@withContext
                exo.removeListener(listener)
                if (activeListener === listener) activeListener = null
            }
        }
    }

    fun pause() {
        isPlaying = false
        val active = player ?: return
        postToPlayer { active.pause() }
    }

    fun resume() {
        isPlaying = true
        val active = player ?: return
        postToPlayer { active.play() }
    }

    fun togglePlayPause() {
        val active = player ?: return
        val nextPlaying = !isPlaying
        isPlaying = nextPlaying
        postToPlayer {
            if (nextPlaying) active.play() else active.pause()
        }
    }

    /** Immediately halts playback and hides the surface without stalling the main thread. */
    fun stop() {
        visible = false
        isPlaying = false
        loading = false
        val active = player ?: return
        postToPlayer {
            activeListener?.let { active.removeListener(it) }
            activeListener = null
            active.stop()
            active.clearMediaItems()
        }
    }

    fun release() {
        visible = false
        isPlaying = false
        loading = false
        videoAspectRatio = 0f
        releases++
        val active = player
        val handler = playerHandler
        val thread = playerThread
        player = null
        playerHandler = null
        playerDispatcher = null
        playerThread = null
        boundSurface = null
        activeAuth = null
        if (handler != null && thread != null) {
            handler.post {
                val worker = workerPlayer ?: active
                workerPlayer = null
                if (worker != null) {
                    activeListener?.let { worker.removeListener(it) }
                    activeListener = null
                    worker.stop()
                    worker.clearMediaItems()
                    worker.release()
                }
                thread.quitSafely()
            }
        } else {
            active?.release()
            thread?.quitSafely()
        }
    }
}

/** Muted backdrop previews get a small buffer (and a 720p cap in ensurePlayer); explicit trailers keep the defaults. */
@OptIn(UnstableApi::class)
private fun buildTrailerPlayer(context: Context, muted: Boolean, looper: Looper): ExoPlayer {
    Log.setLogLevel(Log.LOG_LEVEL_OFF)
    val builder = ExoPlayer.Builder(context).setLooper(looper)
    if (muted) {
        builder.setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(5_000, 15_000, 1_000, 2_000)
                .setTargetBufferBytes(PreviewBufferBytes)
                .build(),
        )
    }
    return builder.build()
}

private const val PreviewMaxWidth = 1280
private const val PreviewMaxHeight = 720
private const val PreviewBufferBytes = 8 * 1024 * 1024

@Composable
fun rememberTrailerPlayerController(muted: Boolean = true): TrailerPlayerController {
    val context = LocalContext.current.applicationContext
    val controller = remember(context, muted) { TrailerPlayerController(context, muted = muted) }
    DisposableEffect(controller) {
        onDispose { controller.release() }
    }
    return controller
}

/**
 * Video view for [TrailerPlayerController].
 * Pass [useSurfaceView] = true for full-screen overlays to render via a zero-copy hardware
 * [SurfaceView]; keep false (default) for backdrop previews that alpha-blend over artwork.
 */
@OptIn(UnstableApi::class)
@Composable
fun TrailerPlayer(
    controller: TrailerPlayerController,
    modifier: Modifier = Modifier,
    useSurfaceView: Boolean = false,
    visibleOverride: Boolean? = null,
) {
    if (controller.player == null) return
    val effectiveVisible = if (visibleOverride != null) visibleOverride && controller.visible else controller.visible

    if (useSurfaceView) {
        val attached by remember(controller, visibleOverride) {
            derivedStateOf {
                val visible = if (visibleOverride != null) visibleOverride && controller.visible else controller.visible
                controller.loading || visible
            }
        }
        if (!attached) return
        val aspectRatio = controller.videoAspectRatio
        AndroidView(
            modifier = modifier,
            factory = { context ->
                TrailerVideoView(context, useSurfaceView = true).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                }
            },
            update = { view ->
                view.bind(controller, aspectRatio)
            },
            onRelease = { view ->
                view.unbind()
            },
        )
        return
    }

    val reducedMotion = rememberReducedMotion()
    val durationMs = when {
        reducedMotion -> 0
        effectiveVisible -> PlexMotion.Trailer
        else -> PlexMotion.Slide
    }
    val opacity = animateFloatAsState(
        targetValue = if (effectiveVisible) 1f else 0f,
        animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
        label = "trailerOpacity",
    )
    // Detach the TextureView once a stopped trailer has faded out, so it stops costing a layer and
    // its video buffers while the backdrop shows art.
    val attached by remember(controller, visibleOverride) {
        derivedStateOf {
            val visible = if (visibleOverride != null) visibleOverride && controller.visible else controller.visible
            controller.loading || visible || opacity.value > 0f
        }
    }
    if (!attached) return
    val aspectRatio = controller.videoAspectRatio
    AndroidView(
        modifier = modifier.graphicsLayer { alpha = opacity.value },
        factory = { context ->
            TrailerVideoView(context, useSurfaceView = false).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        },
        update = { view ->
            view.bind(controller, aspectRatio)
        },
        onRelease = { view ->
            view.unbind()
        },
    )
}

@OptIn(UnstableApi::class)
private class TrailerVideoView(
    context: Context,
    private val useSurfaceView: Boolean,
) : FrameLayout(context) {
    private val content = AspectRatioFrameLayout(context).apply {
        resizeMode = if (useSurfaceView) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT
        } else {
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        }
    }
    private val surfaceView: SurfaceView? = if (useSurfaceView) SurfaceView(context) else null
    private val textureView: TextureView? = if (useSurfaceView) null else TextureView(context)
    private var controller: TrailerPlayerController? = null
    private var textureSurface: Surface? = null

    init {
        isFocusable = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        surfaceView?.let { sv ->
            content.addView(sv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            sv.holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    val surface = holder.surface
                    if (surface.isValid) controller?.bindSurface(surface)
                }

                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    controller?.unbindSurface(holder.surface)
                }
            })
        }
        textureView?.let { tv ->
            content.addView(tv, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
                    val surface = Surface(st)
                    textureSurface = surface
                    controller?.bindSurface(surface)
                }

                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) = Unit

                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    val surface = textureSurface
                    textureSurface = null
                    val current = controller
                    if (surface != null && current != null) {
                        current.unbindSurface(surface, releaseSurface = true, surfaceTexture = st)
                        return false
                    }
                    surface?.release()
                    return true
                }

                override fun onSurfaceTextureUpdated(st: SurfaceTexture) = Unit
            }
        }
    }

    fun bind(next: TrailerPlayerController, aspectRatio: Float) {
        if (controller !== next) {
            unbind()
            controller = next
            val svSurface = surfaceView?.holder?.surface
            if (svSurface != null && svSurface.isValid) {
                next.bindSurface(svSurface)
            } else {
                val tv = textureView
                val existing = textureSurface
                if (existing != null && existing.isValid) {
                    next.bindSurface(existing)
                } else if (tv != null && tv.isAvailable) {
                    tv.surfaceTexture?.let { st ->
                        val created = Surface(st)
                        textureSurface = created
                        next.bindSurface(created)
                    }
                }
            }
        }
        if (aspectRatio > 0f) {
            content.setAspectRatio(aspectRatio)
        }
    }

    fun unbind() {
        val current = controller ?: return
        controller = null
        surfaceView?.holder?.surface?.let { current.unbindSurface(it) }
        textureSurface?.let { surface ->
            current.unbindSurface(surface, releaseSurface = true)
            textureSurface = null
        }
    }
}
