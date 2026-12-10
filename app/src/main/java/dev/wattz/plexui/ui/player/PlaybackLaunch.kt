package dev.wattz.plexui.ui.player

import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import dev.wattz.plexui.BuildConfig
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.PlaybackQuality
import dev.wattz.plexui.data.PlaybackRequestException
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexPartDto
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.StartRetryDelaysMs
import dev.wattz.plexui.data.TranscodeDecision
import dev.wattz.plexui.data.availableQualities
import dev.wattz.plexui.data.directPlayPart
import dev.wattz.plexui.data.isRetryableStartStatus
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.home.noteHomePlaybackStopped
import dev.wattz.plexui.ui.kit.PlaybackModeKind
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PreparedPlaybackSource(
    val id: String,
    val part: PlexPartDto?,
    val decision: TranscodeDecision?,
    val path: String,
    val generation: Int,
)

internal data class PlaybackLaunchMedia(
    val item: PlexMetadataDto,
    val clientId: String,
    val settings: PlaybackSettings,
    val transport: PlaybackTransport,
    val position: Long,
)

// The press owns preflight until its exact player route claims it. All ownership changes are on Main.
private var pendingPlaybackLaunch: PlaybackLaunch? = null

internal fun beginPlaybackLaunch(app: PlexUiApp, server: SelectedServer, request: PlayRequest) {
    pendingPlaybackLaunch?.close()
    val trace = PlaybackStartTrace(request.ratingKey)
    trace.mark("press")
    val launch = PlaybackLaunch(app, server, request, trace)
    pendingPlaybackLaunch = launch
    launch.expire {
        if (pendingPlaybackLaunch === launch) {
            pendingPlaybackLaunch = null
            launch.close()
        }
    }
}

internal fun claimPlaybackLaunch(server: SelectedServer, request: PlayRequest): PlaybackLaunch? {
    val launch = pendingPlaybackLaunch
    pendingPlaybackLaunch = null
    if (launch?.matches(server, request) == true) return launch
    launch?.close()
    return null
}

@OptIn(UnstableApi::class)
internal class PlaybackLaunch(
    private val app: PlexUiApp,
    private val server: SelectedServer,
    private val request: PlayRequest,
    val trace: PlaybackStartTrace,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val metadataBarrier = playbackCleanup.pendingMetadata(server.id, request.ratingKey)
    private val stopBarrier = playbackCleanup.pendingStop()
    private val prefetched = PlaybackMetadataPrefetch.take(server, request.ratingKey)
    private val remembered = RememberedTranscodes(app)
    private var closed = false
    @Volatile private var session: PlaybackSession? = null

    init {
        app.trimImageCacheForPlayback()
        app.catalogRepository.mutations.cancelWatched(request.ratingKey)
    }

    private val client = scope.async { prefetched?.clientId ?: app.sessionStore.getOrCreateClientId() }
    private val quality = scope.async { app.sessionStore.playbackQuality.first() }
    private val codecs = scope.async {
        val warm = prefetched?.codecs
        (warm ?: DeviceCodecs.snapshot(app)).also {
            trace.mark(if (warm == null) "codecs_done" else "codecs_prefetched")
        }
    }
    private val cleanup = scope.async {
        stopBarrier?.join()
        cleanPlaybackStart(remembered, app.plexServerApi, server, client.await())
        trace.mark("cleanup_done")
    }
    val media: Deferred<PlaybackLaunchMedia> = scope.async {
        val clientId = client.await()
        // Read the final position and selection after any same-title cleanup.
        metadataBarrier?.join()
        trace.mark(if (prefetched == null) "metadata_start" else "metadata_prefetched")
        val item = prefetched?.item ?: app.plexServerApi.fetchMetadata(
            server, clientId, request.ratingKey, includePlaybackDetails = true,
        )
        trace.mark("metadata_done")
        val savedQuality = quality.await()
        val supported = availableQualities(item.media.firstOrNull())
        val settings = PlaybackSettings(
            savedQuality.takeIf { it in supported } ?: PlaybackQuality.ORIGINAL,
            item.media.firstOrNull()?.parts?.firstOrNull(),
        )
        val transport = PlaybackTransport(remembered, app.plexServerApi, server, clientId, item.ratingKey, trace)
        PlaybackLaunchMedia(item, clientId, settings, transport, initialPlaybackPosition(item, request.fromStart))
    }

    private var transport: PlaybackTransport? = null
    var decisionRetries = 0
        private set
    val source: Deferred<PreparedPlaybackSource> = scope.async {
        val loaded = media.await()
        transport = loaded.transport
        val device = codecs.await()
        val direct = eligibleDirectPart(loaded.item, loaded.settings) { device }
        cleanup.await()
        var generation = 0
        loaded.transport.select(
            loaded.settings, loaded.position, direct, nextGeneration = { ++generation },
            retry = { StartRetryDelaysMs.getOrNull(decisionRetries++) },
        )
    }

    private val playerThread = HandlerThread("ReelhousePlayer").apply { start() }
    private val playerDispatcher = Handler(playerThread.looper).asCoroutineDispatcher("ReelhousePlayer").immediate

    val playback: Deferred<PlaybackSession> = scope.async(playerDispatcher) {
        val player = createPlaybackPlayer(app, playerThread.looper)
        trace.mark("player_created")
        try {
            val loaded = media.await()
            PlaybackSession(
                app, this@PlaybackLaunch, loaded.transport, player, playerDispatcher,
                app.httpClient, app.plexServerApi, server, loaded.clientId, app.deviceName,
                loaded.item, request.ratingKey, loaded.settings, trace,
            ) { method, path ->
                (BuildConfig.DEBUG && app.dryRunWrites).also { dryRun ->
                    if (dryRun) android.util.Log.i("ReelhouseWrite", "$method $path key=${request.ratingKey}")
                }
            }.also {
                session = it
                it.start(loaded.position)
            }
        } finally {
            if (session == null) player.release()
        }
    }

    @Volatile var pausedDuringStartup = false
        private set

    fun pause() {
        pausedDuringStartup = true
        session?.control { pauseForOverlay() }
    }

    fun matches(server: SelectedServer, request: PlayRequest) = this.server.id == server.id && this.request == request
    fun expire(onExpire: () -> Unit) {
        scope.launch {
            delay(10_000)
            withContext(Dispatchers.Main.immediate) { onExpire() }
        }
    }

    fun close(ended: Boolean = false) {
        if (closed) return
        closed = true
        PlaybackMetadataPrefetch.discard(server, request.ratingKey)
        session?.homeStop(ended)?.let(::noteHomePlaybackStopped)
        scope.cancel()
        // Register before navigation can schedule another launch on Main.
        val shutdown = CoroutineScope(playerDispatcher).async {
            try {
                playback.join()
                val active = session
                if (active != null) active.release(ended, ::joinPreparation)
                else {
                    joinPreparation()
                    transport?.stop()
                }
            } finally {
                playerThread.quitSafely()
            }
        }
        playbackCleanup.enqueue(server.id to request.ratingKey) { shutdown.join() }
        dev.wattz.plexui.data.watchnext.WatchNext.refreshAfter(server) { shutdown.join() }
    }

    private suspend fun joinPreparation() {
        source.join()
        cleanup.join()
    }
}

internal fun initialPlaybackPosition(item: PlexMetadataDto, fromStart: Boolean): Long =
    if (fromStart) 0L else ((item.viewOffset ?: 0L) - 5_000).coerceAtLeast(0)

internal fun eligibleDirectPart(
    item: PlexMetadataDto, settings: PlaybackSettings, device: () -> DeviceCodecs,
): PlexPartDto? {
    if (settings.quality != PlaybackQuality.ORIGINAL || !settings.part.selectedSubtitle()?.key.isNullOrBlank()) return null
    val media = item.media.firstOrNull() ?: return null
    val part = settings.part ?: return null
    val audio = part.selectedAudio()
    val codecs = device()
    return directPlayPart(item.copy(media = listOf(media.copy(parts = listOf(part))))) { codec, type ->
        codecs.supports(codec, type, audio?.channels ?: media.audioChannels)
    }
}

internal class PlaybackTransport(
    private val remembered: RememberedTranscodes,
    private val api: PlexServerApi,
    private val server: SelectedServer,
    private val clientId: String,
    private val ratingKey: String,
    private val trace: PlaybackStartTrace,
) {
    @Volatile var transcodeId: String? = null
        private set

    suspend fun select(
        settings: PlaybackSettings,
        position: Long,
        direct: PlexPartDto?,
        nextGeneration: () -> Int,
        retry: () -> Long?,
    ): PreparedPlaybackSource {
        while (true) {
            val id = UUID.randomUUID().toString()
            val generation = nextGeneration()
            if (direct != null) {
                trace.mark("decision_bypassed", "direct", generation)
                return PreparedPlaybackSource(id, direct, null, "direct", generation)
            }
            transcodeId = id
            trace.mark("transcode_journal_start", "converted", generation)
            remembered.remember(server, id)
            try {
                trace.mark("decision_start", "converted", generation)
                val decision = api.primeTranscode(
                    server, clientId, ratingKey, position, id,
                    settings.quality, settings.part.selectedSubtitle() != null,
                )
                val path = if (playbackMode(false, decision) == PlaybackModeKind.DirectStream) "direct_stream" else "converted"
                trace.mark("decision_done", path, generation)
                return PreparedPlaybackSource(id, null, decision, path, generation)
            } catch (error: IOException) {
                stop()
                if (error is PlaybackRequestException && !isRetryableStartStatus(error.status)) throw error
                delay(retry() ?: throw error)
            }
        }
    }

    suspend fun stop() {
        transcodeId?.let { stopRememberedTranscode(remembered, api, server, clientId, it) }
        transcodeId = null
    }
}
