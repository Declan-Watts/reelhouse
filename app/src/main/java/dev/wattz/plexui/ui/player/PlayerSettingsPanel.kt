package dev.wattz.plexui.ui.player

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.data.PlaybackQuality
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexPartDto
import dev.wattz.plexui.data.PlexStreamDto
import dev.wattz.plexui.data.TranscodeDecision
import dev.wattz.plexui.data.TranscodeStreamDecision
import dev.wattz.plexui.ui.kit.*
import dev.wattz.plexui.ui.theme.PlexColors
import java.util.Locale
import kotlinx.coroutines.CancellationException

private val RegionParenRegex = Regex("\\(([A-Z]{2})\\)")

internal enum class PlayerPanel(val label: String, val icon: ImageVector) {
    CHAPTERS(PlayerCopy.CHAPTERS, KitIcons.Chapters),
    EPISODES(PlayerCopy.EPISODES, KitIcons.Episodes),
    TRACKS(PlayerCopy.AUDIO_SUBTITLES, KitIcons.AudioSubs),
    QUALITY(PlayerCopy.QUALITY, KitIcons.Quality),
    INFO(PlayerCopy.INFO, KitIcons.Info),
}

internal data class TrackRow(val id: Long, val label: String, val detail: String?, val nativeName: String?)

internal fun orderedTracks(
    streams: List<PlexStreamDto>,
    audio: PlexStreamDto?,
    locale: Locale = Locale.getDefault(),
): List<TrackRow> {
    fun PlexStreamDto.languageId() = languageTag?.substringBefore('-')?.lowercase(Locale.ROOT)
        ?: languageCode?.lowercase(Locale.ROOT) ?: language?.lowercase(Locale.ROOT)
    fun PlexStreamDto.priority(): Int = when {
        forced -> 3
        audio != null && languageId() != null && languageId() == audio.languageId() -> 0
        languageId() in listOf(
            locale.language,
            runCatching { locale.isO3Language }.getOrNull(),
            locale.getDisplayLanguage(Locale.ENGLISH).lowercase(Locale.ROOT),
        ) -> 1
        else -> 2
    }

    val labels = streams.filter { it.id != null }.sortedWith(
        compareBy(
            { it.priority() },
            { (it.language ?: it.displayTitle).orEmpty().lowercase(Locale.ROOT) },
        ),
    ).map { stream ->
        val language = stream.language ?: stream.displayTitle?.substringBefore(" (")
        val region = stream.languageTag?.let(Locale::forLanguageTag)?.country?.takeIf { it.isNotBlank() }
            ?: RegionParenRegex.find(stream.displayTitle.orEmpty())?.groupValues?.get(1)
                ?.takeUnless { it == "CC" }
        val text = listOfNotNull(stream.title, stream.displayTitle, stream.extendedDisplayTitle)
            .joinToString(" ")
            .lowercase(Locale.ROOT)
        val display = formatTrackLabel(
            TrackLabelInput(
                language,
                region,
                stream.forced || "forced" in text,
                stream.streamType == 3 && isSdhSubtitleStream(stream.hearingImpaired, stream.title, stream.displayTitle),
                "commentary" in text,
                "descriptive" in text || "audio description" in text,
            ),
        )
        stream to (listOf(display.label) + display.chips).joinToString(" · ")
    }
    val counts = labels.groupingBy { it.second }.eachCount()
    return labels.map { (stream, label) ->
        val siblings = labels.filter { it.second == label }
        val duplicateCodec = siblings.count { it.first.codec == stream.codec } > 1
        val nativeName = stream.languageTag?.let(Locale::forLanguageTag)?.let { it.getDisplayLanguage(it) }
            ?.takeIf { it.isNotBlank() && !it.equals(stream.language, true) }
        val details = buildList {
            if (counts.getValue(label) > 1) {
                stream.codec?.uppercase(Locale.ROOT)?.let(::add)
                val title = stream.title ?: stream.extendedDisplayTitle
                if (duplicateCodec) {
                    add(
                        title?.takeIf { value ->
                            siblings.count { (it.first.title ?: it.first.extendedDisplayTitle) == value } == 1
                        } ?: "Track ${siblings.indexOfFirst { it.first.id == stream.id } + 1}",
                    )
                }
            }
        }
        TrackRow(checkNotNull(stream.id), label, details.joinToString(" · ").takeIf(String::isNotBlank), nativeName)
    }
}

internal fun trackChoiceLabel(part: PlexPartDto?, choice: StreamChoice.Track): String =
    if (choice.id == 0L) "Off" else orderedTracks(part.selectableStreams(choice.type), part.selectedAudio())
        .firstOrNull { it.id == choice.id }?.label ?: Vocabulary.MODE_UNKNOWN

internal fun qualityDisplay(quality: PlaybackQuality): QualityOptionDisplay = QualityOptions[quality.ordinal]

private fun outputResolution(output: PlaybackOutput?): String? {
    val width = output?.width ?: return null
    val height = output.height ?: return null
    return "${width} × ${height}"
}

private fun outputBitrate(output: PlaybackOutput?): String? = output?.bitrate?.let {
    String.format(Locale.getDefault(), "%.1f Mbps", it / 1_000_000.0)
}

@Composable
internal fun PlayerSettingsPanel(
    panel: PlayerPanel?,
    item: PlexMetadataDto,
    settings: PlaybackSettings,
    output: PlaybackOutput?,
    qualities: List<PlaybackQuality>,
    episodes: List<PlexMetadataDto>?,
    episodesFailed: Boolean,
    onlineSubtitles: OnlineSubtitles,
    findingSubtitles: Boolean,
    onFindSubtitles: () -> Unit,
    onBack: () -> Unit,
    refreshSubtitleTracks: suspend () -> Set<Long>,
    onChoose: (StreamChoice, String) -> Unit,
    onChapter: (Long) -> Unit,
    onEpisode: (PlexMetadataDto) -> Unit,
    onShuffle: () -> Unit,
    onEpisodesRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    var download by remember(onlineSubtitles) { mutableStateOf<OnlineSubtitle?>(null) }
    var importNote by remember(onlineSubtitles) { mutableStateOf<String?>(null) }
    var acceptedTrackIds by remember(onlineSubtitles) { mutableStateOf<Set<Long>?>(null) }
    var refreshAttempt by remember(onlineSubtitles) { mutableIntStateOf(0) }
    var refreshResult by remember(onlineSubtitles) { mutableStateOf<SubtitleRefresh?>(null) }
    LaunchedEffect(onlineSubtitles, download) {
        val chosen = download ?: return@LaunchedEffect
        val previousTrackIds = settings.part.selectableStreams(3).mapNotNull { it.id }.toSet()
        importNote = "Downloading subtitles…"
        try {
            if (onlineSubtitles.download(chosen)) {
                importNote = null
                refreshResult = null
                acceptedTrackIds = previousTrackIds
            } else {
                importNote = "Subtitle downloads are disabled for this session."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            importNote = "Couldn't download subtitles."
        } finally {
            download = null
        }
    }
    LaunchedEffect(onlineSubtitles, acceptedTrackIds, refreshAttempt) {
        val previousTrackIds = acceptedTrackIds ?: return@LaunchedEffect
        refreshResult = pollSubtitleTracks(previousTrackIds, refreshSubtitleTracks)
        if (refreshResult == SubtitleRefresh.ADDED) acceptedTrackIds = null
    }
    val note = importNote ?: when (refreshResult) {
        SubtitleRefresh.ADDED -> "Subtitles added. Choose a track in Audio & Subtitles."
        SubtitleRefresh.PENDING -> "Download accepted. Your server is still adding the track."
        SubtitleRefresh.FAILED -> "Download accepted. Couldn't refresh the subtitle list."
        null -> if (acceptedTrackIds != null) "Refreshing subtitle tracks…" else null
    }

    // Keep the last panel's content mounted for the kit exit animation.
    val last = remember { arrayOfNulls<PlayerPanel>(1) }
    if (panel != null) last[0] = panel
    val shown = last[0] ?: return
    val focus = remember(shown) { FocusRequester() }
    val pending = settings.pending
    val failure = settings.failure
    val part = settings.part
    val quality = qualityDisplay(settings.quality)
    val mode = output?.let { playbackModeLabel(playbackMode(it.direct, it.decision)) } ?: "Updating…"
    val limit = if (settings.quality == PlaybackQuality.ORIGINAL) {
        "Your limit · Original"
    } else {
        "Your limit · ${quality.id} · ${quality.detail}"
    }

    fun row(
        choice: StreamChoice,
        label: String,
        detail: String?,
        applied: Boolean,
        previous: String,
        nativeName: String? = null,
    ): OptionItem {
        val failed = failure?.takeIf { it.choice == choice }
        return OptionItem(
            id = choice.toString(),
            label = label,
            sublabel = failed?.let { switchFailedMessage(it.previousLabel) } ?: detail,
            // P12: the check alone means selected, so no "Playing" on the row.
            aside = if (failed != null) Vocabulary.RETRY else nativeName,
            applied = applied,
            pending = pending == choice,
            error = failed != null,
            enabled = !settings.changing,
            onClick = { if (applied) onDismiss() else onChoose(choice, previous) },
        )
    }

    SidePanel(
        open = panel != null,
        title = shown.label,
        subtitle = item.grandparentTitle ?: item.title,
        width = if (shown == PlayerPanel.INFO) 620.dp else 380.dp,
        initialFocus = focus,
        scrim = false,
        onDismiss = onBack,
    ) {
        when (shown) {
            PlayerPanel.TRACKS -> {
                val trackListState = rememberLazyListState()
                val findFocus = remember { FocusRequester() }
                var restoreFindFocus by remember { mutableStateOf(false) }
                if (findingSubtitles) {
                    FindSubtitles(
                        service = onlineSubtitles,
                        downloading = download,
                        canDownload = download == null && acceptedTrackIds == null,
                        note = note,
                        onDownload = { download = it },
                        onRefreshAgain = if (acceptedTrackIds != null && refreshResult != null) {
                            {
                                refreshResult = null
                                refreshAttempt++
                            }
                        } else {
                            null
                        },
                        onClose = onBack,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                    return@SidePanel
                }
                val selectedAudio = part.selectedAudio()
                val selectedSub = part.selectedSubtitle()
                val audio = remember(part) { orderedTracks(part.selectableStreams(2), selectedAudio) }
                val subs = remember(part) { orderedTracks(part.selectableStreams(3), selectedAudio) }
                val audioLabel = remember(audio, selectedAudio) {
                    audio.firstOrNull { it.id == selectedAudio?.id }?.label ?: Vocabulary.MODE_UNKNOWN
                }
                val subtitleLabel = remember(subs, selectedSub) {
                    subs.firstOrNull { it.id == selectedSub?.id }?.label ?: "Off"
                }
                LaunchedEffect(panel, restoreFindFocus) {
                    if (panel == PlayerPanel.TRACKS && restoreFindFocus) {
                        val lastIndex = trackListState.layoutInfo.totalItemsCount - 1
                        if (lastIndex >= 0) trackListState.scrollToItem(lastIndex)
                        withFrameNanos { }
                        findFocus.requestSafely()
                        restoreFindFocus = false
                    }
                }
                // P12 f3: one lazy column. Audio, then Subtitles, then Find subtitles online as the last row.
                LazyColumn(
                    state = trackListState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    item(key = "header-audio", contentType = "header") {
                        TrackSectionHeader("Audio")
                    }
                    if (audio.isEmpty()) {
                        item(key = "empty-audio", contentType = "empty") {
                            Text("No audio tracks", Modifier.padding(start = 12.dp))
                        }
                    } else {
                        items(audio, key = { "audio-${it.id}" }, contentType = { "track" }) { track ->
                            OptionRow(
                                row(
                                    StreamChoice.Track(2, track.id),
                                    track.label,
                                    track.detail,
                                    track.id == selectedAudio?.id,
                                    audioLabel,
                                    track.nativeName,
                                ),
                            )
                        }
                    }
                    item(key = "header-subtitles", contentType = "header") {
                        TrackSectionHeader("Subtitles")
                    }
                    if (subs.isEmpty()) {
                        item(key = "empty-subtitles", contentType = "empty") {
                            Text("No subtitles available", Modifier.padding(start = 12.dp))
                        }
                    } else {
                        item(key = "sub-off", contentType = "track") {
                            OptionRow(row(StreamChoice.Track(3, 0), "Off", null, selectedSub == null, subtitleLabel))
                        }
                        items(subs, key = { "sub-${it.id}" }, contentType = { "track" }) { track ->
                            OptionRow(
                                row(
                                    StreamChoice.Track(3, track.id),
                                    track.label,
                                    track.detail,
                                    track.id == selectedSub?.id,
                                    subtitleLabel,
                                    track.nativeName,
                                ),
                            )
                        }
                    }
                    if (pending != null || failure != null) {
                        item(key = "switch-status", contentType = "status") {
                            SwitchStatus(pending != null, failure)
                        }
                    }
                    item(key = "find-subtitles", contentType = "action") {
                        OptionRow(
                            OptionItem(
                                "find-subtitles",
                                PlayerCopy.FIND_SUBTITLES,
                                icon = KitIcons.Search,
                                enabled = !settings.changing,
                                onClick = {
                                    restoreFindFocus = true
                                    onFindSubtitles()
                                },
                            ),
                            Modifier.padding(top = 10.dp).focusRequester(findFocus),
                        )
                    }
                }
            }
            PlayerPanel.QUALITY -> Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(listOfNotNull("Now playing: $mode", outputResolution(output), outputBitrate(output)).joinToString(" · "))
                Text(limit, color = PlexColors.TextMutedAA)
                for (value in qualities) {
                    val option = qualityDisplay(value)
                    OptionRow(row(StreamChoice.Quality(value), option.label, option.detail, value == settings.quality, quality.label))
                }
                if (pending != null || failure != null) SwitchStatus(pending != null, failure)
            }
            PlayerPanel.INFO -> Column(Modifier.focusable().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val source = item.media.firstOrNull()
                val audio = part.selectedAudio()
                val subtitle = part.selectedSubtitle()
                val decision = output?.decision
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    InfoColumn(
                        "Source",
                        listOf(
                            "Container" to (part?.container ?: source?.container)?.uppercase(Locale.ROOT),
                            "Video" to details(codecLabel(source?.videoCodec), source?.videoResolution),
                            "Audio" to details(
                                codecLabel(audio?.codec ?: source?.audioCodec),
                                (audio?.channels ?: source?.audioChannels)?.let { "$it channels" },
                                audio?.let { trackChoiceLabel(part, StreamChoice.Track(2, it.id ?: 0)) },
                            ),
                            "Subtitles" to (subtitle?.let { trackChoiceLabel(part, StreamChoice.Track(3, it.id ?: 0)) } ?: "Off"),
                        ),
                        Modifier.weight(1f),
                    )
                    if (decision != null || output == null) {
                        InfoColumn(
                            "Server decision",
                            buildList {
                                add("Playback" to mode)
                                decision?.streams.orEmpty().forEach { stream ->
                                    val type = when (stream.streamType) {
                                        1 -> "Video"
                                        2 -> "Audio"
                                        else -> "Subtitles"
                                    }
                                    add(type to decisionStreamLabel(stream))
                                }
                                add("Reason" to decision?.let(::decisionReason))
                            },
                            Modifier.weight(1f),
                        )
                    }
                    InfoColumn(
                        "Output",
                        if (output == null) {
                            listOf("Playback" to "Updating…")
                        } else {
                            listOf(
                                "Resolution" to outputResolution(output),
                                "Bitrate" to outputBitrate(output),
                                "Video" to codecLabel(output.videoCodec),
                                "Audio" to details(codecLabel(output.audioCodec), output.channels?.let { "$it channels" }),
                            )
                        },
                        Modifier.weight(1f),
                    )
                }
                Text(limit, color = PlexColors.TextMutedAA)
            }
            PlayerPanel.CHAPTERS -> LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(
                    item.chapters,
                    key = { index, chapter -> "chapter-$index-${chapter.startTimeOffset}" },
                    contentType = { _, _ -> "chapter" },
                ) { index, chapter ->
                    OptionRow(
                        OptionItem(
                            "chapter-$index",
                            chapter.tag?.takeIf(String::isNotBlank) ?: "Chapter ${index + 1}",
                            aside = formatPosition(chapter.startTimeOffset),
                            onClick = { onChapter(chapter.startTimeOffset) },
                        ),
                    )
                }
            }
            PlayerPanel.EPISODES -> {
                val showShuffle = remember(episodes, item.ratingKey) {
                    episodes.orEmpty().asSequence().map { it.ratingKey }.filter { it != item.ratingKey }.distinct().take(2).count() == 2
                }
                val activeEpisodeIndex = remember(episodes, item.ratingKey) {
                    episodes?.indexOfFirst { it.ratingKey == item.ratingKey } ?: -1
                }
                val initialIndex = remember(activeEpisodeIndex, showShuffle) {
                    if (activeEpisodeIndex >= 0) {
                        (activeEpisodeIndex + (if (showShuffle) 1 else 0) - 1).coerceAtLeast(0)
                    } else {
                        0
                    }
                }
                val episodesState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
                val activeEpisodeFocus = remember { FocusRequester() }
                LaunchedEffect(episodes != null, activeEpisodeIndex, panel) {
                    if (episodes != null && panel == PlayerPanel.EPISODES) {
                        if (activeEpisodeIndex >= 0) {
                            episodesState.scrollToItem(initialIndex)
                            withFrameNanos { }
                            if (!runCatching { activeEpisodeFocus.requestFocus() }.getOrDefault(false)) {
                                focus.requestSafely()
                            }
                        } else {
                            focus.requestSafely()
                        }
                    }
                }
                LazyColumn(
                    state = episodesState,
                    // While loading (or empty) the list itself holds focus, so Back still closes the panel.
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .focusProperties { canFocus = episodes.isNullOrEmpty() && !episodesFailed }
                        .focusable(),
                ) {
                    if (episodes == null) {
                        item(key = "episodes-loading", contentType = "state") {
                            if (episodesFailed) {
                                KitButton(PlayerCopy.EPISODES_FAILED, onEpisodesRetry)
                            } else {
                                PlexSpinner(size = 24.dp)
                            }
                        }
                    } else if (episodes.isEmpty()) {
                        item(key = "episodes-empty", contentType = "state") {
                            Text(PlayerCopy.NO_EPISODES)
                        }
                    } else {
                        if (showShuffle) {
                            item(key = "episodes-shuffle", contentType = "action") {
                                KitButton(PlayerCopy.SHUFFLE, onShuffle, Modifier.padding(bottom = 6.dp))
                            }
                        }
                        items(episodes.distinctBy { it.ratingKey }, key = { it.ratingKey }, contentType = { "episode" }) { episode ->
                            val current = episode.ratingKey == item.ratingKey
                            OptionRow(
                                OptionItem(
                                    episode.ratingKey,
                                    formatEpisodeJoined(formatEpisodeCode(episode.parentIndex, episode.index), episode.title),
                                    applied = current,
                                    onClick = { if (current) onDismiss() else onEpisode(episode) },
                                ),
                                modifier = if (current) Modifier.focusRequester(activeEpisodeFocus) else Modifier,
                            )
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(failure) { if (failure != null && panel != null) focus.requestSafely() }
}

@Composable
private fun TrackSectionHeader(title: String) {
    Text(
        title,
        Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = PlexColors.TextMutedAA,
    )
}

@Composable
private fun FindSubtitles(
    service: OnlineSubtitles,
    downloading: OnlineSubtitle?,
    canDownload: Boolean,
    note: String?,
    onDownload: (OnlineSubtitle) -> Unit,
    onRefreshAgain: (() -> Unit)?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val locale = Locale.getDefault()
    val language = locale.language.takeIf { it.length == 2 } ?: "en"
    val focus = remember { FocusRequester() }
    var attempt by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<List<OnlineSubtitle>?>(null) }
    var searchFailed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focus.requestSafely() }
    LaunchedEffect(attempt) {
        searchFailed = false
        results = null
        try {
            results = service.search(language)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            searchFailed = true
        }
    }
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "find-back", contentType = "action") {
            KitButton("Back to tracks", onClose, Modifier.focusRequester(focus))
        }
        item(key = "find-title", contentType = "header") {
            Text("Find subtitles online", style = MaterialTheme.typography.titleMedium)
        }
        item(key = "find-language", contentType = "header") {
            Text(Locale.forLanguageTag(language).getDisplayLanguage(locale))
        }
        when {
            searchFailed -> item(key = "find-failed", contentType = "state") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Couldn't search for subtitles.")
                    KitButton(Vocabulary.RETRY, { attempt++ })
                }
            }
            results == null -> item(key = "find-loading", contentType = "state") {
                PlexSpinner(size = 24.dp)
            }
            results?.isEmpty() == true -> item(key = "find-empty", contentType = "state") {
                Text("No subtitles found.")
            }
        }
        if (note != null) {
            item(key = "find-note", contentType = "status") {
                Text(note, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
        }
        if (onRefreshAgain != null) {
            item(key = "find-retry-refresh", contentType = "action") {
                KitButton("Retry refresh", onRefreshAgain)
            }
        }
        itemsIndexed(
            results.orEmpty(),
            key = { index, _ -> "online-subtitle-$index" },
            contentType = { _, _ -> "online_subtitle" },
        ) { index, result ->
            OptionRow(
                OptionItem(
                    id = "online-subtitle-$index",
                    label = result.label,
                    sublabel = result.detail,
                    aside = "Download",
                    enabled = canDownload,
                    pending = downloading == result,
                    onClick = { onDownload(result) },
                ),
            )
        }
    }
}

@Composable
private fun SwitchStatus(pending: Boolean, failure: SwitchFailure?) {
    Text(
        if (pending) Vocabulary.ROW_APPLYING else failure?.let { switchFailedMessage(it.previousLabel) }.orEmpty(),
        Modifier.semantics { liveRegion = if (pending) LiveRegionMode.Polite else LiveRegionMode.Assertive },
        color = PlexColors.TextMutedAA,
    )
}

internal fun decisionReason(decision: TranscodeDecision): String? = when {
    decision.streams.any { it.streamType == 3 && it.decision.equals("burn", true) } ->
        "The server is adding subtitles to the picture."
    else -> when (playbackMode(false, decision)) {
        PlaybackModeKind.ConvertingVideo -> "The server is converting the video for playback."
        PlaybackModeKind.ConvertingAudio -> "The server is converting the audio for playback."
        PlaybackModeKind.DirectStream -> "The server is repackaging the stream for playback."
        else -> null
    }
}

internal fun decisionStreamLabel(stream: TranscodeStreamDecision): String? {
    val action = when (stream.decision.lowercase(Locale.ROOT)) {
        "copy" -> "copied"
        "transcode" -> "converted"
        "burn" -> "burned in"
        else -> return null
    }
    return codecLabel(stream.codec)?.let { "$it ($action)" } ?: action.replaceFirstChar { it.uppercaseChar() }
}

private fun knownValue(value: String?): String? =
    value?.trim()?.takeUnless { it.isEmpty() || it.equals(Vocabulary.MODE_UNKNOWN, true) }

private fun details(vararg values: String?): String? =
    values.mapNotNull(::knownValue).joinToString(" · ").takeIf(String::isNotEmpty)

private fun codecLabel(codec: String?): String? = knownValue(codec)?.let { value ->
    when (value.lowercase(Locale.ROOT).let { if ('/' in it) it else it.substringBefore('.') }) {
        "video/avc", "avc1", "avc3", "h264" -> "H.264"
        "video/hevc", "hvc1", "hev1", "hevc", "h265" -> "HEVC"
        "audio/ac3", "ac3", "ac-3" -> "AC-3"
        "audio/eac3", "eac3", "ec-3" -> "E-AC-3"
        "audio/mp4a-latm", "aac", "mp4a" -> "AAC"
        "video/av01", "av01" -> "AV1"
        "video/x-vnd.on2.vp9", "vp09" -> "VP9"
        else -> value.uppercase(Locale.ROOT)
    }
}

@Composable
private fun InfoColumn(title: String, rows: List<Pair<String, String?>>, modifier: Modifier) {
    val values = rows.mapNotNull { (label, value) -> knownValue(value)?.let { label to it } }
    if (values.isEmpty()) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        values.forEach { (label, value) ->
            Column {
                Text(label, style = MaterialTheme.typography.labelMedium, color = PlexColors.TextMutedAA)
                Text(value, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
