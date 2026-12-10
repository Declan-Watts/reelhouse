package dev.wattz.plexui.ui.player

import android.app.ActivityManager
import android.content.Context
import android.os.Looper
import android.view.Surface
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import dev.wattz.plexui.data.PlaybackQuality
import dev.wattz.plexui.data.RecoveryDelaysMs
import dev.wattz.plexui.data.StartRetryDelaysMs
import dev.wattz.plexui.data.isRetryableStartStatus
import dev.wattz.plexui.data.PlexClientHeaders
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexPartDto
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.PlexStreamDto
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.TimelineState
import dev.wattz.plexui.data.availableQualities
import dev.wattz.plexui.data.TranscodeDecision
import dev.wattz.plexui.data.directPlayUrl
import dev.wattz.plexui.data.transcodeUrl
import dev.wattz.plexui.ui.home.HomePlaybackStop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal enum class PlaybackStatus { STARTING, ACTIVE, RECONNECTING, ENDED, FAILED }

internal data class PlaybackProgress(val position: Long, val duration: Long, val buffered: Long = 0L)

internal data class PlaybackOutput(
    val direct: Boolean,
    val decision: TranscodeDecision?,
    val width: Int?,
    val height: Int?,
    val bitrate: Int?,
    val videoCodec: String?,
    val audioCodec: String?,
    val channels: Int?,
)

internal sealed interface StreamChoice {
    data class Quality(val value: PlaybackQuality) : StreamChoice
    data class Track(val type: Int, val id: Long) : StreamChoice
}

internal data class SwitchFailure(val choice: StreamChoice, val previousLabel: String)

internal data class PlaybackSettings(
    val quality: PlaybackQuality,
    val part: PlexPartDto?,
    val changing: Boolean = false,
    val pending: StreamChoice? = null,
    val failure: SwitchFailure? = null,
    val committed: StreamChoice? = null,
)

internal fun PlexPartDto?.selectableStreams(type: Int): List<PlexStreamDto> =
    this?.streams.orEmpty().filter { it.streamType == type && it.id != null }

internal fun PlexPartDto?.selectedAudio(): PlexStreamDto? =
    selectableStreams(2).let { streams ->
        streams.firstOrNull { it.selected } ?: streams.firstOrNull { it.default } ?: streams.firstOrNull()
    }

internal fun PlexPartDto?.selectedSubtitle(): PlexStreamDto? =
    selectableStreams(3).firstOrNull { it.selected }

@OptIn(UnstableApi::class)
internal class PlaybackSession(
    private val context: Context,
    private val opening: PlaybackLaunch,
    private val transport: PlaybackTransport,
    private val player: ExoPlayer,
    private val dispatcher: CoroutineDispatcher,
    private val httpClient: OkHttpClient,
    private val api: PlexServerApi,
    private val server: SelectedServer,
    private val clientId: String,
    private val deviceName: String,
    private val item: PlexMetadataDto,
    private val ratingKey: String,
    initialSettings: PlaybackSettings,
    private val trace: PlaybackStartTrace,
    private val suppressWrite: (String, String) -> Boolean,
) {
    private data class TimelineUpdate(
        val sessionId: String,
        val state: TimelineState,
        val positionMs: Long,
        val durationMs: Long,
        val completed: Boolean,
    )

    private val updates = Channel<TimelineUpdate>(Channel.UNLIMITED)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val surfaceReady = CompletableDeferred<Unit>()

    private val progressFlow = MutableStateFlow(PlaybackProgress(0L, item.duration ?: 0L))
    val progress = progressFlow.asStateFlow()
    private val videoSizeFlow = MutableStateFlow(VideoSize.UNKNOWN)
    val videoSize = videoSizeFlow.asStateFlow()
    private val cuesFlow = MutableStateFlow<List<Cue>>(emptyList())
    val cues = cuesFlow.asStateFlow()

    private val bufferingFlow = MutableStateFlow(false)
    val buffering = bufferingFlow.asStateFlow()
    private val revealFlow = MutableStateFlow(PlaybackReveal())
    val reveal = revealFlow.asStateFlow()

    private val statusFlow = MutableStateFlow(PlaybackStatus.STARTING)
    val status = statusFlow.asStateFlow()
    val qualities = availableQualities(item.media.firstOrNull())
    private val settingsFlow = MutableStateFlow(initialSettings)
    val settings = settingsFlow.asStateFlow()
    private val outputFlow = MutableStateFlow<PlaybackOutput?>(null)
    val output = outputFlow.asStateFlow()
    private val sourceFlow = MutableStateFlow(0)
    val sourceGeneration = sourceFlow.asStateFlow()
    private val intentFlow = MutableStateFlow(true)
    val playingIntent = intentFlow.asStateFlow()
    private var decision: TranscodeDecision? = null
    private var readiness: CompletableDeferred<Unit>? = null
    private var wantedPlay = true
    private var scrubbing = false
    private var resumeConversion = false
    private var pendingCompensation: (suspend () -> Unit)? = null

    private var sessionId = UUID.randomUUID().toString()
    private val transcodeSessionId: String? get() = transport.transcodeId
    private var parkedPosition: Long? = null
    private var hasPlayback = false
    private var activated = false
    private var readyPositionMs = 0L
    private var firstFramePositionMs: Long? = null
    private var movingVideoLogged = false
    private var startPath = "direct"
    private var startRetries = 0
    private var recoveryAttempts = 0
    @Volatile private var lastTimelineSessionId: String? = null
    private var lastReportAt = 0L
    private var lastPingAt = 0L
    private var finished = false
    private var initialTrackSelection = false
    private var lastState: TimelineState? = null
    private var changeJob: Job? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                bufferingFlow.value = playbackState == Player.STATE_BUFFERING
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                videoSizeFlow.value = videoSize
            }

            override fun onCues(cueGroup: CueGroup) {
                cuesFlow.value = cueGroup.cues
            }

            override fun onEvents(player: Player, events: Player.Events) {
                if (finished || parkedPosition != null) return
                if (player.currentMediaItem?.mediaId != sessionId) return
                if (events.contains(Player.EVENT_RENDERED_FIRST_FRAME)) {
                    if (firstFramePositionMs == null && !movingVideoLogged) {
                        firstFramePositionMs = positionMs()
                        trace.mark("first_frame", startPath, sourceFlow.value)
                    }
                    revealFlow.update { it.onFirstFrame() }
                } else if (events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_IS_PLAYING_CHANGED)) {
                    revealFlow.update { it.onPosition(null) }
                }
                if (player.playbackState == Player.STATE_ENDED) {
                    statusFlow.value = PlaybackStatus.ENDED
                    return
                }
                if (player.playbackState == Player.STATE_READY) {
                    if (!hasPlayback) {
                        hasPlayback = true
                        startRetries = 0
                        readyPositionMs = positionMs()
                        trace.mark("ready", startPath, sourceFlow.value)
                    }
                    val video = this@PlaybackSession.player.videoFormat
                    val audio = this@PlaybackSession.player.audioFormat
                    outputFlow.value = PlaybackOutput(
                        transcodeSessionId == null, decision,
                        video?.width?.takeIf { it > 0 }, video?.height?.takeIf { it > 0 },
                        video?.bitrate?.takeIf { it > 0 }, video?.codecs ?: video?.sampleMimeType,
                        audio?.codecs ?: audio?.sampleMimeType, audio?.channelCount?.takeIf { it > 0 },
                    )
                    val waiting = readiness
                    if (waiting != null) waiting.complete(Unit)
                    else if (activated) statusFlow.value = PlaybackStatus.ACTIVE
                }
                if (activated && hasPlayback && readiness == null && !scrubbing) {
                    val playing = player.playWhenReady &&
                        player.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
                    val state = if (playing) TimelineState.PLAYING else TimelineState.PAUSED
                    if (state != lastState) report(state)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!activated || scrubbing || readiness != null || parkedPosition != null) return
                wantedPlay = playWhenReady
                intentFlow.value = playWhenReady
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (finished || !initialTrackSelection || tracks.isEmpty || player.currentMediaItem?.mediaId != sessionId) return
                initialTrackSelection = false
                val current = preparedSettings ?: settingsFlow.value
                val audios = current.part.selectableStreams(2)
                val audio = current.part.selectedAudio()
                val unsupportedAudio = audio != null && !overrideTrack(current.part, 2, audio.id) &&
                    audio.id != (audios.firstOrNull { it.default } ?: audios.firstOrNull())?.id
                val subtitle = current.part.selectedSubtitle()
                if (unsupportedAudio || (subtitle != null && !overrideTrack(current.part, 3, subtitle.id))) {
                    val waiting = readiness
                    if (waiting != null) waiting.completeExceptionally(
                        PlaybackException("Selected track unavailable", null, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED),
                    ) else fallback()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                if (finished || parkedPosition != null || player.currentMediaItem?.mediaId != sessionId) return
                val waiting = readiness
                if (waiting != null) waiting.completeExceptionally(error)
                else recover(error)
            }
        })
    }

    fun start(positionMs: Long) {
        parkedPosition = positionMs
        progressFlow.value = PlaybackProgress(positionMs, item.duration ?: 0L)
        change {
            val source = opening.source.await()
            awaitSelection(settingsFlow.value, positionMs, source.part, initialSource = source)
            surfaceReady.await()
            activate(wantedPlay && !opening.pausedDuringStartup)
        }
    }

    // Compose only sends commands and reads snapshots. Media3 stays on its application looper.
    fun control(action: PlaybackSession.() -> Unit) {
        scope.launch { if (!finished) action() }
    }

    fun bindSurface(surface: Surface) {
        if (!surface.isValid) return
        player.setVideoSurface(surface)
        trace.mark("surface_bound")
        surfaceReady.complete(Unit)
    }

    fun unbindSurface(surface: Surface) {
        player.clearVideoSurface(surface)
    }

    private val hudVisible = MutableStateFlow(true)

    /** Called from Main (StateFlow is thread-safe): sampling slows while only markers read progress. */
    fun setHudVisible(visible: Boolean) {
        hudVisible.value = visible
    }

    private val sampling = scope.launch {
        while (true) {
            progressFlow.value = PlaybackProgress(samplePositionMs(), durationMs(), player.bufferedPosition.coerceAtLeast(0L))
            val interval = progressSampleIntervalMs(hudVisible.value)
            // Showing the HUD takes a fresh sample at once instead of waiting out the slow interval.
            withTimeoutOrNull(interval) { hudVisible.first { progressSampleIntervalMs(it) < interval } }
        }
    }

    private val mediaSession = scope.launch {
        reveal.first { it.revealed }
        val session = runCatching {
            MediaSession.Builder(context, player)
                .setId(UUID.randomUUID().toString())
                .build()
        }.getOrNull()
        try {
            awaitCancellation()
        } finally {
            session?.release()
        }
    }

    private val reporting = scope.launch {
        for (update in updates) {
            try {
                if (update.completed && suppressWrite("GET", "/:/timeline")) continue
                api.reportTimeline(
                    server, clientId, update.sessionId, item.ratingKey,
                    update.state, update.positionMs, update.durationMs,
                )
            } catch (_: IOException) {
                // The next timeline update also carries the current position.
            }
        }
    }

    private val heartbeat = scope.launch {
        while (true) {
            delay(10_000)
            if (!hasPlayback || parkedPosition != null || readiness != null || scrubbing) continue
            val state = lastState ?: continue
            val now = SystemClock.elapsedRealtime()
            if (now - lastReportAt >= (if (state == TimelineState.PAUSED) 30_000 else 10_000)) report(state)
            val transcodeId = transcodeSessionId
            if (transcodeId != null && state == TimelineState.PAUSED && now - lastPingAt >= 30_000) {
                lastPingAt = now
                try {
                    api.pingTranscode(server, clientId, transcodeId)
                } catch (_: IOException) {
                    // Recovery will start a new session if the media becomes unavailable.
                }
            }
        }
    }

    suspend fun refreshSubtitleTracks(metadata: PlexMetadataDto): Set<Long> = withContext(dispatcher) {
        val latest = metadata.media.firstOrNull()?.parts?.firstOrNull()
        val settings = settingsFlow.value
        val part = settings.part
        check(!finished && !settings.changing && metadata.ratingKey == item.ratingKey && part != null &&
            latest != null && part.id == latest.id) { "Playback part changed during subtitle refresh" }
        val selected = part.selectedSubtitle()?.id
        val subtitles = latest.selectableStreams(3).map { it.copy(selected = it.id == selected) }
        settingsFlow.value = settings.copy(part = part.copy(streams = part.streams.filter { it.streamType != 3 } + subtitles))
        subtitles.mapNotNull { it.id }.toSet()
    }

    fun clearCommitted() = settingsFlow.update { it.copy(committed = null) }

    fun changeSelection(choice: StreamChoice, previousLabel: String, persist: suspend (PlaybackQuality) -> Unit) {
        val current = settingsFlow.value
        if (current.changing || finished || status.value != PlaybackStatus.ACTIVE) return
        val previousPathWasDirect = transcodeSessionId == null
        val position = positionMs()
        val intended = wantedPlay
        val partId = current.part?.id
        val previousId = if (choice is StreamChoice.Track) {
            if (partId == null) return
            if (choice.type == 2) current.part.selectedAudio()?.id ?: return
            else current.part.selectedSubtitle()?.id ?: 0L
        } else null
        val replacement = when (choice) {
            is StreamChoice.Quality -> {
                if (choice.value !in qualities || choice.value == current.quality) return
                current.copy(quality = choice.value)
            }
            is StreamChoice.Track -> {
                if (choice.id == previousId) return
                val part = checkNotNull(current.part)
                current.copy(part = part.copy(streams = part.streams.map {
                    if (it.streamType == choice.type) it.copy(selected = it.id == choice.id) else it
                }))
            }
        }

        settingsFlow.value = current.copy(changing = true, pending = choice, failure = null, committed = null)
        changeJob = scope.launch {
            val parkAndStop: suspend () -> Unit = {
                park(position)
                stopCurrentTranscode()
            }
            val result = switchStreamSelection(
                beforeWrite = parkAndStop,
                write = if (choice is StreamChoice.Track) {
                    { writeTrack(checkNotNull(partId), choice.type, choice.id) }
                } else null,
                compensate = {
                    if (choice is StreamChoice.Track) writeTrack(checkNotNull(partId), choice.type, checkNotNull(previousId))
                },
                prepare = { awaitSelection(replacement, position, eligibleDirectPart(replacement)) },
                persist = { if (choice is StreamChoice.Quality) persist(choice.value) },
                beforeRollback = parkAndStop,
                restore = { awaitSelection(current, position, eligibleDirectPart(current).takeIf { previousPathWasDirect }) },
                retainCompensation = { pendingCompensation = it },
            )
            if (finished) return@launch
            when (result) {
                SelectionResult.Committed -> {
                    settingsFlow.value = replacement.copy(changing = false, pending = null, failure = null, committed = choice)
                    activate(intended)
                }
                SelectionResult.RolledBack, SelectionResult.Failed -> {
                    settingsFlow.value = current.copy(failure = SwitchFailure(choice, previousLabel))
                    if (result == SelectionResult.RolledBack) activate(intended)
                    else {
                        resumeConversion = !previousPathWasDirect
                        failPlayback()
                    }
                }
            }
        }
    }

    private suspend fun writeTrack(partId: Long, type: Int, id: Long) {
        if (!suppressWrite("PUT", "/library/parts/$partId")) {
            api.selectStream(server, clientId, partId, type, id)
        }
    }

    private suspend fun awaitSelection(
        settings: PlaybackSettings,
        position: Long,
        initialDirect: PlexPartDto?,
        playOnReady: Boolean = false,
        initialSource: PreparedPlaybackSource? = null,
        resetRetries: Boolean = true,
    ) {
        var direct = initialDirect
        var prepared = initialSource
        if (resetRetries) {
            startRetries = if (initialSource == null) 0 else opening.decisionRetries
            recoveryAttempts = 0
        }
        while (!finished) {
            val waiting = CompletableDeferred<Unit>()
            readiness = waiting
            try {
                val source = prepared
                prepared = null
                if (source == null) startStream(position, settings, direct, playOnReady)
                else applySource(source, position, settings, playOnReady)
                if (!awaitSourceReadiness(waiting)) {
                    throw PlaybackException(
                        "Media source did not become ready",
                        null,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
                    )
                }
                return
            } catch (error: PlaybackException) {
                park(position)
                stopCurrentTranscode()
                val delayMs = when {
                    direct != null -> 0L
                    isRetryableStartStatus(error.httpStatus() ?: 0) -> StartRetryDelaysMs.getOrNull(startRetries++)
                    else -> null
                } ?: throw error
                direct = null
                delay(delayMs)
            } finally {
                readiness = null
            }
        }
    }

    private fun activate(playing: Boolean) {
        activated = true
        wantedPlay = playing
        intentFlow.value = playing
        statusFlow.value = PlaybackStatus.ACTIVE
        player.playWhenReady = playing
        report(if (playing) TimelineState.PLAYING else TimelineState.PAUSED)
    }

    fun pauseForOverlay() {
        wantedPlay = false
        intentFlow.value = false
        player.pause()
    }

    fun togglePlayback() {
        if (status.value == PlaybackStatus.ACTIVE && readiness == null) player.playWhenReady = !wantedPlay
    }

    fun holdScrub() {
        if (scrubbing) return
        scrubbing = true
        player.pause()
    }

    fun finishScrub(target: Long?) {
        if (!scrubbing) return
        scrubbing = false
        if (target != null) seek(target)
        if (status.value == PlaybackStatus.ACTIVE && parkedPosition == null) player.playWhenReady = wantedPlay
    }

    fun seek(target: Long) {
        if (status.value != PlaybackStatus.ACTIVE && status.value != PlaybackStatus.ENDED) return
        statusFlow.value = PlaybackStatus.ACTIVE
        player.seekTo(target.coerceAtLeast(0))
    }

    fun retry() {
        if (status.value != PlaybackStatus.FAILED || finished || settingsFlow.value.changing) return
        val settings = settingsFlow.value
        val position = positionMs()
        startRetries = 0
        recoveryAttempts = 0
        statusFlow.value = PlaybackStatus.RECONNECTING
        change {
            stopCurrentTranscode()
            pendingCompensation?.invoke()
            pendingCompensation = null
            awaitSelection(settings, position, eligibleDirectPart(settings).takeUnless { resumeConversion })
            activate(wantedPlay)
        }
    }

    private fun fallback() {
        change {
            restart(settingsFlow.value, direct = null)
        }
    }

    private fun recover(error: PlaybackException) {
        val transcoding = transcodeSessionId != null
        if (!transcoding && error.isFormatError()) {
            fallback()
            return
        }
        val httpStatus = error.httpStatus()
        val networkError = error.errorCode in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        val delayMs = when {
            !hasPlayback && transcoding && networkError && isRetryableStartStatus(httpStatus ?: 0) ->
                StartRetryDelaysMs.getOrNull(startRetries++)
            hasPlayback && (networkError || (transcoding && error.isFormatError())) -> {
                if (positionMs() - readyPositionMs >= 30_000) recoveryAttempts = 0
                RecoveryDelaysMs.getOrNull(recoveryAttempts++)
            }
            !transcoding && networkError -> 0L
            else -> null
        }
        if (delayMs == null) {
            failPlayback()
            return
        }
        change {
            val current = settingsFlow.value
            val direct = eligibleDirectPart(current).takeIf { !transcoding && recoveryAttempts == 1 }
            restart(current, direct, delayMs)
        }
    }

    private fun failPlayback() {
        resumeConversion = resumeConversion || transcodeSessionId != null
        park(positionMs())
        statusFlow.value = PlaybackStatus.FAILED
        scope.launch { stopCurrentTranscode() }.also { stopping = it }
    }

    private var stopping: Job? = null

    private fun change(block: suspend () -> Unit) {
        if (finished || settingsFlow.value.changing) return
        settingsFlow.update { it.copy(changing = true) }
        changeJob = scope.launch {
            try {
                stopping?.join()
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failPlayback()
            } finally {
                settingsFlow.update { it.copy(changing = false) }
            }
        }
    }

    private fun park(position: Long) {
        parkedPosition = position
        sourceFlow.value += 1
        scrubbing = false
        revealFlow.value = PlaybackReveal()
        outputFlow.value = null
        player.stop()
        player.clearMediaItems()
    }

    private suspend fun restart(settings: PlaybackSettings, direct: PlexPartDto?, delayMs: Long = 0) {
        val position = positionMs()
        park(position)
        statusFlow.value = PlaybackStatus.RECONNECTING
        stopCurrentTranscode()
        delay(delayMs)
        awaitSelection(settings, position, direct, resetRetries = false)
        activate(wantedPlay)
    }

    private suspend fun startStream(
        position: Long,
        settings: PlaybackSettings,
        direct: PlexPartDto?,
        playOnReady: Boolean,
    ) {
        if (finished) return
        val source = transport.select(settings, position, direct, nextGeneration = {
            sourceFlow.value += 1
            sourceFlow.value
        }, retry = { StartRetryDelaysMs.getOrNull(startRetries++) })
        applySource(source, position, settings, playOnReady)
    }

    private suspend fun applySource(source: PreparedPlaybackSource, position: Long, settings: PlaybackSettings, play: Boolean) {
        sourceFlow.value = source.generation
        sessionId = source.id
        decision = source.decision
        startPath = source.path
        player.playWhenReady = play
        parkedPosition = null
        prepare(position, settings, source.part)
    }

    private fun eligibleDirectPart(settings: PlaybackSettings): PlexPartDto? =
        eligibleDirectPart(item, settings) { DeviceCodecs.snapshot(context) }

    private var preparedSettings: PlaybackSettings? = null
    private var sourceAnalytics: AnalyticsListener? = null

    private fun traceLoads(isHls: Boolean) {
        sourceAnalytics?.let(player::removeAnalyticsListener)
        val id = sessionId
        val path = startPath
        val generation = sourceFlow.value
        val window = Timeline.Window()
        sourceAnalytics = object : AnalyticsListener {
            private var firstData = false
            private var decoderReady = false

            private fun matches(eventTime: AnalyticsListener.EventTime): Boolean {
                val timeline = eventTime.timeline
                return !finished && id == sessionId && eventTime.windowIndex in 0 until timeline.windowCount &&
                    timeline.getWindow(eventTime.windowIndex, window).mediaItem.mediaId == id
            }

            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String,
                initializedTimestampMs: Long, initializationDurationMs: Long,
            ) {
                if (!decoderReady && matches(eventTime)) {
                    decoderReady = true
                    trace.mark("video_decoder_ready", path, generation, initializationDurationMs)
                }
            }

            override fun onLoadCompleted(
                eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData,
            ) {
                if (!matches(eventTime)) return
                when (mediaLoadData.dataType) {
                    C.DATA_TYPE_MANIFEST -> {
                        val request = loadEventInfo.dataSpec.uri.lastPathSegment
                        trace.mark(if (request == "start.m3u8") "playlist_done" else "media_playlist_done",
                            path, generation, loadEventInfo.loadDurationMs)
                    }
                    C.DATA_TYPE_MEDIA -> if (isHls && !firstData) {
                        firstData = true
                        trace.mark("first_segment_done", path, generation, loadEventInfo.loadDurationMs)
                    }
                }
            }
        }.also(player::addAnalyticsListener)
    }

    private suspend fun prepare(positionMs: Long, settings: PlaybackSettings, direct: PlexPartDto?) {
        trace.mark("prepare", startPath, sourceFlow.value)
        firstFramePositionMs = null
        movingVideoLogged = false
        preparedSettings = settings
        hasPlayback = false
        lastState = null
        initialTrackSelection = false
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, direct != null && settings.part.selectedSubtitle() == null)
            .build()

        val activeServer = api.currentServerFor(server)
        val httpFactory = OkHttpDataSource.Factory(httpClient).setDefaultRequestProperties(
            mapOf(
                "X-Plex-Token" to activeServer.accessToken,
                "X-Plex-Client-Identifier" to clientId,
                "X-Plex-Product" to PlexClientHeaders.PRODUCT,
                "X-Plex-Platform" to PlexClientHeaders.PLATFORM,
                "X-Plex-Device-Name" to deviceName,
                "X-Plex-Session-Identifier" to sessionId,
            ),
        )
        if (direct != null) {
            val generation = sourceFlow.value
            httpFactory.setTransferListener(object : TransferListener {
                private val firstByte = AtomicBoolean()

                override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
                override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
                override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
                override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
                    if (bytesTransferred > 0 && firstByte.compareAndSet(false, true)) {
                        trace.mark("direct_first_byte", "direct", generation)
                    }
                }
            })
        }
        val media = MediaItem.Builder().setMediaId(sessionId).setMediaMetadata(
            androidx.media3.common.MediaMetadata.Builder().setTitle(item.title)
                .setArtist(item.grandparentTitle).setArtworkData(artworkBytes, null).build(),
        )
        if (direct == null) {
            // Plex keeps the full playlist and its original timestamps with fastSeek enabled.
            media.setUri(transcodeUrl(
                activeServer, clientId, item.ratingKey, positionMs, sessionId,
                settings.quality, settings.part.selectedSubtitle() != null, deviceName = deviceName,
            ).toString()).setMimeType(MimeTypes.APPLICATION_M3U8)
        } else {
            media.setUri(directPlayUrl(activeServer, direct).toString())
        }
        val sourceFactory = DefaultMediaSourceFactory(httpFactory)
        if (direct == null) sourceFactory.setLoadErrorHandlingPolicy(PlexPlaylistErrorPolicy)
        val source = sourceFactory.createMediaSource(media.build())
        traceLoads(isHls = direct == null)
        player.setMediaSource(source, positionMs)
        initialTrackSelection = direct != null
        trace.mark("prepare_called", startPath, sourceFlow.value)
        player.prepare()
    }

    private fun overrideTrack(part: PlexPartDto?, plexType: Int, streamId: Long?): Boolean {
        val type = if (plexType == 2) C.TRACK_TYPE_AUDIO else C.TRACK_TYPE_TEXT
        val parameters = player.trackSelectionParameters.buildUpon().clearOverridesOfType(type)
        if (streamId == null) {
            player.trackSelectionParameters = parameters.setTrackTypeDisabled(type, true).build()
            return true
        }

        val streams = part?.streams.orEmpty().filter { it.streamType == plexType && it.key.isNullOrBlank() }
            .sortedBy { it.index ?: Int.MAX_VALUE }
        val tracks = player.currentTracks.groups.filter { it.type == type }
            .flatMap { group -> (0 until group.length).map { group to it } }
        // Embedded stream indexes are container-wide. Match order within each type only when complete.
        if (tracks.size != streams.size) return false
        val (group, index) = tracks.getOrNull(streams.indexOfFirst { it.id == streamId }) ?: return false
        if (!group.isTrackSupported(index)) return false
        player.trackSelectionParameters = parameters.setTrackTypeDisabled(type, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
        return true
    }

    private suspend fun stopCurrentTranscode() = transport.stop()

    var artworkBytes: ByteArray? = null

    fun updateArtwork(bytes: ByteArray) {
        artworkBytes = bytes
        val media = player.currentMediaItem ?: return
        player.replaceMediaItem(0, media.buildUpon().setMediaMetadata(
            media.mediaMetadata.buildUpon().setArtworkData(bytes, null).build(),
        ).build())
    }

    private fun durationMs(): Long = item.duration?.takeIf { it > 0 } ?: player.duration.coerceAtLeast(0L)
    private fun positionMs(): Long = parkedPosition ?: player.currentPosition.coerceAtLeast(0L)

    private fun samplePositionMs(): Long {
        val position = positionMs()
        val firstFrame = firstFramePositionMs
        if (firstFrame != null && position > firstFrame && player.isPlaying && !finished && parkedPosition == null) {
            trace.mark("moving_video", startPath, sourceFlow.value)
            movingVideoLogged = true
            firstFramePositionMs = null
        }
        if (!revealFlow.value.revealed && !finished && parkedPosition == null &&
            player.currentMediaItem?.mediaId == sessionId
        ) {
            // Media3's isPlaying requires READY, playWhenReady and no suppression.
            revealFlow.update { it.onPosition(position.takeIf { player.isPlaying }) }
        }
        return position
    }

    private fun report(state: TimelineState, ended: Boolean = false): TimelineUpdate? {
        val reportId = if (state == TimelineState.STOPPED) lastTimelineSessionId ?: return null else sessionId
        val duration = durationMs()
        val position = when {
            ended && duration > 0 -> duration
            duration > 0 -> positionMs().coerceAtMost(duration)
            else -> positionMs()
        }
        lastTimelineSessionId = reportId
        lastState = state
        lastReportAt = SystemClock.elapsedRealtime()
        val update = TimelineUpdate(reportId, state, position, duration, ended)
        return update.takeIf { updates.trySend(it).isSuccess }?.also {
            if (state == TimelineState.STOPPED) trace.mark(if (ended) "complete_queued" else "stop_queued")
        }
    }

    /** Called on Main just before return to Home. The actual stopped report uses the worker's final position. */
    fun homeStop(ended: Boolean): HomePlaybackStop? {
        if (lastTimelineSessionId == null) return null
        val sample = progress.value
        val position = if (ended && sample.duration > 0) sample.duration else sample.position
        return HomePlaybackStop(server.id, ratingKey, position, sample.duration) { reporting.join() }
    }

    suspend fun release(ended: Boolean, joinPreparation: suspend () -> Unit) {
        finished = true
        val completed = ended || player.playbackState == Player.STATE_ENDED
        val changing = changeJob
        changing?.cancel()
        heartbeat.cancel()
        sampling.cancel()
        mediaSession.cancel()
        report(TimelineState.STOPPED, completed)
        updates.close()
        player.stop()
        try {
            mediaSession.join()
            changing?.join()
            joinPreparation()
            stopping?.join()
            stopCurrentTranscode()
            runCatching { pendingCompensation?.invoke() }
            reporting.join()
        } finally {
            scope.cancel()
            player.release()
        }
    }
}

@OptIn(UnstableApi::class)
private object PlexPlaylistErrorPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val httpError = loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException
        if (loadErrorInfo.mediaLoadData.dataType == C.DATA_TYPE_MANIFEST && httpError != null) {
            // Let the session retry with a fresh ID instead of repeating the same refused playlist.
            return C.TIME_UNSET
        }
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

private fun PlaybackException.isFormatError(): Boolean = when (errorCode) {
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FAILED,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
    PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED -> true
    else -> false
}

private fun PlaybackException.httpStatus(): Int? = generateSequence<Throwable>(this) { it.cause }
    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
    .firstOrNull()?.responseCode

/** Preview builds keep these marks. Include only a library key and timings, never stream URLs. */
internal class PlaybackStartTrace(private val ratingKey: String) {
    private val startMs = SystemClock.elapsedRealtime()

    fun mark(stage: String, path: String? = null, generation: Int? = null, loadMs: Long? = null) {
        val source = if (path == null) "" else " path=$path generation=$generation"
        val load = loadMs?.let { " load_ms=$it" }.orEmpty()
        android.util.Log.i("ReelhousePlayback", "key=$ratingKey start_ms=$startMs stage=$stage elapsed_ms=${SystemClock.elapsedRealtime() - startMs}$source$load")
    }
}


@OptIn(UnstableApi::class)
private val HardwareFirstCodecSelector = MediaCodecSelector { mimeType, secure, tunneling ->
    val decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mimeType, secure, tunneling)
    if (MimeTypes.isVideo(mimeType)) preferHardwareDecoders(decoders) { it.softwareOnly } else decoders
}

@OptIn(UnstableApi::class)
internal fun createPlaybackPlayer(context: Context, looper: Looper): ExoPlayer {
    // Media3 exceptions may include a media URI containing the Plex token.
    Log.setLogLevel(Log.LOG_LEVEL_OFF)
    val memoryClassMb = context.getSystemService(ActivityManager::class.java)?.memoryClass ?: 128
    val loadControl = DefaultLoadControl.Builder().setBufferDurationsMs(
        DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
        DefaultLoadControl.DEFAULT_MAX_BUFFER_MS,
        500,
        DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    ).setTargetBufferBytes(playbackTargetBufferBytes(memoryClassMb)).build()
    // Hardware video decoders first; a software decoder is used only when no hardware one exists.
    val renderers = DefaultRenderersFactory(context)
        .setMediaCodecSelector(HardwareFirstCodecSelector)
        .setEnableDecoderFallback(true)
    return ExoPlayer.Builder(context, renderers).setLooper(looper).setLoadControl(loadControl).build().apply {
        setAudioAttributes(AudioAttributes.DEFAULT, true)
        setHandleAudioBecomingNoisy(true)
    }
}

internal suspend fun cleanPlaybackStart(
    remembered: RememberedTranscodes, api: PlexServerApi, server: SelectedServer, clientId: String,
) = coroutineScope {
    remembered.forServer(server).map { id ->
        async { stopRememberedTranscode(remembered, api, server, clientId, id) }
    }.awaitAll()
    Unit
}

internal suspend fun stopRememberedTranscode(
    remembered: RememberedTranscodes, api: PlexServerApi, server: SelectedServer, clientId: String, id: String,
) {
    try {
        api.stopTranscode(server, clientId, id)
        remembered.forget(id)
    } catch (_: IOException) {
        // Keep it for the next launch if the server is unreachable.
    }
}
