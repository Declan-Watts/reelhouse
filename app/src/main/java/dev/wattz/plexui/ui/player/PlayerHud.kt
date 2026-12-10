package dev.wattz.plexui.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.previewThumbnailUrl
import dev.wattz.plexui.ui.kit.*
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.plexFocus
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import java.util.Calendar
import kotlinx.coroutines.delay

internal val PlayerTransportSize = 48.dp
internal val PlayerPlaySize = 64.dp
internal val PlayerControlHeight = 38.dp
internal val PlayerUpNextWidth = 420.dp
private val PreviewWidth = 400.dp
private val PreviewHeight = 225.dp
private val UpNextThumbWidth = 150.dp
private val UpNextThumbHeight = 84.dp

private val HudScrimBrush = Brush.verticalGradient(
    0f to Color.Transparent,
    0.55f to Color(0xC7050609),
    1f to Color(0xF0050609),
)
private val PreviewShape = RoundedCornerShape(12.dp)
private val KeyHintShape = RoundedCornerShape(5.dp)
private val MoreMenuShape = RoundedCornerShape(14.dp)
private val UpNextShape = RoundedCornerShape(16.dp)
private val UpNextThumbShape = RoundedCornerShape(8.dp)
private val StillWatchingShape = RoundedCornerShape(16.dp)
private val HoldingBadgeBg = Color(0xDB0A0B0F)
private val QuietButtonBg = Color(0x4D33353B)
private val QuietButtonEdge = Color(0x1FF4F1EA)
private val StillWatchingScrim = Color(0x8C050609)
private val SeekTrackColor = PlexColors.TextPrimary.copy(alpha = 0.28f)
private val SeekBufferedColor = PlexColors.TextPrimary.copy(alpha = 0.18f)
private val SeekGhostColor = PlexColors.TextPrimary.copy(alpha = 0.6f)
private val SeekHaloColor = PlexColors.TextPrimary.copy(alpha = 0.25f)
private val KeyHintBorderColor = PlexColors.TextPrimary.copy(alpha = 0.35f)
private val DrainTrackColor = PlexColors.TextPrimary.copy(alpha = 0.18f)

/** Every focus target on the P12 HUD. The screen keeps one instance so it can restore focus. */
internal class PlayerHudFocus {
    val timeline = FocusRequester()
    val back10 = FocusRequester()
    val play = FocusRequester()
    val forward10 = FocusRequester()
    val tracks = FocusRequester()
    val next = FocusRequester()
    val more = FocusRequester()
    val menu = FocusRequester()

    /** The button a panel returns to when it closes. Audio and subtitles has its own; the rest live in More. */
    fun triggerOf(panel: PlayerPanel): FocusRequester = if (panel == PlayerPanel.TRACKS) tracks else more
}

/**
 * P12 two-row HUD: title block, the bar and times, then one control row with Play at the centre and
 * a quiet labelled group on the right. While a scrub is held the title fades and a large preview
 * (or a big time and chapter name) takes its place.
 */
@Composable
internal fun PlayerHud(
    item: PlexMetadataDto,
    server: SelectedServer,
    settings: PlaybackSettings,
    position: () -> Long,
    duration: Long,
    buffered: () -> Long,
    scrub: ScrubGesture?,
    playing: Boolean,
    focus: PlayerHudFocus,
    hasNext: Boolean,
    skipFocus: FocusRequester?,
    moreOpen: Boolean,
    onMoreOpen: (Boolean) -> Unit,
    onTimelineFocus: (Boolean) -> Unit,
    onSeek: (Long) -> Unit,
    onPlayPause: () -> Unit,
    onPanel: (PlayerPanel) -> Unit,
    onNext: () -> Unit,
) {
    val reduced = rememberReducedMotion()
    val badges = remember(item, settings.part) {
        val source = item.media.firstOrNull()
        val video = settings.part?.streams?.firstOrNull { it.streamType == 1 }
        val audio = settings.part.selectedAudio()
        formatMediaBadges(
            MediaBadgeInput(
                source?.videoResolution,
                video?.doviPresent == true,
                video?.colorTrc,
                audio?.profile,
                audio?.title ?: audio?.displayTitle,
                audio?.channels,
                settings.part.selectableStreams(3).any { isSdhSubtitleStream(it.hearingImpaired, it.title, it.displayTitle) },
            ),
        )
    }
    val scrubbing = scrub != null
    // Read State.value only inside graphicsLayer so scrub start/end fades never recompose PlayerHud.
    val quietAlpha = animateFloatAsState(
        targetValue = if (scrubbing) 0f else 1f,
        animationSpec = tween(if (reduced) 0 else if (scrubbing) PlexMotion.HudOut else PlexMotion.Reveal, easing = LinearEasing),
        label = "hud-title",
    )
    val showEpisodes = item.isEpisode && item.grandparentRatingKey != null
    val moreItems = remember(item.chapters.isNotEmpty(), showEpisodes) {
        playerMoreItems(item.chapters.isNotEmpty(), showEpisodes)
    }
    val order = remember(focus, hasNext) {
        buildList {
            add(focus.back10)
            add(focus.play)
            add(focus.forward10)
            add(focus.tracks)
            if (hasNext) add(focus.next)
            add(focus.more)
        }
    }
    val shownPosition: () -> Long = remember(scrub, position) {
        if (scrub != null) ({ scrub.preview }) else position
    }

    Box(Modifier.fillMaxWidth()) {
        // One fade band behind the bottom of the HUD only; nothing covers the rest of the video.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(300.dp)
                .background(HudScrimBrush),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .focusGroup()
                .padding(start = PlexDimensions.SafeHorizontal, end = PlexDimensions.SafeHorizontal, bottom = 26.dp),
        ) {
            // Title slot: the title block at rest; the scrub preview while scrubbing.
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .graphicsLayer { alpha = quietAlpha.value },
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    PlayerTitleBlock(item, shownPosition, Modifier.weight(1f))
                    BadgesRow(mediaBadges = badges, modifier = Modifier.padding(bottom = 6.dp))
                }
                if (scrub != null) {
                    ScrubPreview(item, server, settings, scrub, duration)
                    Text(
                        PlayerCopy.holding(scrub.direction, scrub.multiplier(scrub.steppedAt)),
                        Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = 8.dp)
                            .background(HoldingBadgeBg, KitGlass.Shape)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            SeekBar(item, focus, skipFocus, position, duration, buffered, scrub, onTimelineFocus, shownPosition)
            PlayerTimeRow(position, duration, scrub)
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(PlayerPlaySize)) {
                val chainModifiers = remember(order, focus) {
                    order.mapIndexed { index, requester ->
                        requester to Modifier
                            .focusRequester(requester)
                            .focusProperties {
                                up = focus.timeline
                                down = FocusRequester.Cancel
                                left = order.getOrNull(index - 1) ?: FocusRequester.Cancel
                                right = order.getOrNull(index + 1) ?: FocusRequester.Cancel
                            }
                    }.toMap()
                }
                fun chain(requester: FocusRequester): Modifier = chainModifiers[requester] ?: Modifier.focusRequester(requester)

                TransportRow(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = quietAlpha.value },
                    centre = {
                        Row(horizontalArrangement = Arrangement.spacedBy(22.dp), verticalAlignment = Alignment.CenterVertically) {
                            TransportButton(PlayerCopy.BACK_10, KitIcons.Back10, chain(focus.back10)) {
                                onSeek((position() - 10_000).coerceAtLeast(0))
                            }
                            PlayButton(playing, chain(focus.play), onPlayPause)
                            TransportButton(PlayerCopy.FORWARD_10, KitIcons.Forward10, chain(focus.forward10)) {
                                onSeek((position() + 10_000).coerceAtMost(duration))
                            }
                        }
                    },
                    right = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            QuietButton(PlayerCopy.AUDIO_SUBTITLES, KitIcons.AudioSubs, chain(focus.tracks)) {
                                onPanel(PlayerPanel.TRACKS)
                            }
                            if (hasNext) {
                                QuietButton(PlayerCopy.NEXT_EPISODE, KitIcons.Next, chain(focus.next), action = onNext)
                            }
                            QuietButton(PlayerCopy.MORE, KitIcons.More, chain(focus.more), outlined = moreOpen) {
                                onMoreOpen(!moreOpen)
                            }
                        }
                    },
                )
                if (scrub != null) {
                    ScrubHints(Modifier.align(Alignment.CenterStart), formatPosition(scrub.preview), formatPosition(scrub.origin))
                }
                if (moreOpen) {
                    MoreMenu(
                        moreItems,
                        focus.menu,
                        Modifier.align(Alignment.BottomEnd).offset(y = -(PlayerPlaySize + 6.dp)),
                    ) { choice ->
                        when (choice) {
                            PlayerMoreItem.CHAPTERS -> onPanel(PlayerPanel.CHAPTERS)
                            PlayerMoreItem.EPISODES -> onPanel(PlayerPanel.EPISODES)
                            PlayerMoreItem.QUALITY -> onPanel(PlayerPanel.QUALITY)
                            PlayerMoreItem.INFO -> onPanel(PlayerPanel.INFO)
                            PlayerMoreItem.START_OVER -> {
                                onSeek(0)
                                onMoreOpen(false)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerTitleBlock(
    item: PlexMetadataDto,
    shown: () -> Long,
    modifier: Modifier,
) {
    val baseDetail = remember(item) {
        if (item.isEpisode) {
            formatEpisodeJoined(formatEpisodeCode(item.parentIndex, item.index), item.title)
        } else {
            item.year?.toString()
        }
    }
    val chapterName by remember(item.chapters, shown) {
        derivedStateOf { chapterLabelAt(item, shown()) }
    }
    val detail = remember(baseDetail, chapterName) {
        listOfNotNull(baseDetail, chapterName).joinToString(" · ")
    }
    Column(modifier) {
        Text(
            item.grandparentTitle ?: item.title,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (detail.isNotEmpty()) {
            Text(
                detail,
                color = PlexColors.TextSoft,
                fontSize = 18.sp,
                lineHeight = 24.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun chapterLabelAt(item: PlexMetadataDto, positionMs: Long): String? {
    if (item.chapters.isEmpty()) return null
    val index = item.chapters.indexOfLast { positionMs >= it.startTimeOffset }
    val chapter = item.chapters.getOrNull(index) ?: return null
    return chapter.tag?.takeIf(String::isNotBlank) ?: "Chapter ${index + 1}"
}

/** Isolated 1 Hz leaf: only these three time labels recompose each second while the HUD is visible. */
@Composable
private fun PlayerTimeRow(
    position: () -> Long,
    duration: Long,
    scrub: ScrubGesture?,
) {
    val context = LocalContext.current
    val wholeSecond by remember(position) { derivedStateOf { position() / 1_000 * 1_000 } }
    val shown = scrub?.preview ?: wholeSecond
    val remaining = (duration - shown).coerceAtLeast(0)
    val endTime = remember(remaining / 60_000) {
        val clock = Calendar.getInstance().apply { timeInMillis += remaining }
        formatEndsAt(
            clock.get(Calendar.HOUR_OF_DAY),
            clock.get(Calendar.MINUTE),
            android.text.format.DateFormat.is24HourFormat(context),
        )
    }
    Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(formatPosition(shown), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.weight(1f))
        if (duration > 0) {
            Text(endTime, fontSize = 17.sp, color = PlexColors.TextSoft)
            Text(
                formatRemainingPosition(remaining),
                Modifier.padding(start = 14.dp),
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** Centre cluster at the centre of the row unless the right group would overlap it (see [transportStart]). */
@Composable
private fun TransportRow(modifier: Modifier, centre: @Composable () -> Unit, right: @Composable () -> Unit) {
    Layout(content = { centre(); right() }, modifier = modifier) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val r = measurables[1].measure(loose)
        val c = measurables[0].measure(loose)
        val height = constraints.maxHeight.takeIf { it != androidx.compose.ui.unit.Constraints.Infinity } ?: maxOf(c.height, r.height)
        layout(constraints.maxWidth, height) {
            c.place(transportStart(constraints.maxWidth, c.width, r.width, 16.dp.roundToPx()), (height - c.height) / 2)
            r.place(constraints.maxWidth - r.width, (height - r.height) / 2)
        }
    }
}

@Composable
private fun SeekBar(
    item: PlexMetadataDto,
    focus: PlayerHudFocus,
    skipFocus: FocusRequester?,
    position: () -> Long,
    duration: Long,
    buffered: () -> Long,
    scrub: ScrubGesture?,
    onTimelineFocus: (Boolean) -> Unit,
    shown: () -> Long,
) {
    val focused = remember { mutableStateOf(false) }
    val chapterStarts = remember(item.chapters) { item.chapters.map { it.startTimeOffset } }
    // Minute bucket + derived chapter breaks read only in Canvas draw phase so SeekBar never recomposes at 1 Hz.
    val shownMinute = remember(shown) { derivedStateOf { shown() / 60_000L } }
    val breaksState = remember(chapterStarts, duration, shownMinute) {
        derivedStateOf { nearChapterBreaks(chapterStarts, shownMinute.value * 60_000L, duration) }
    }
    fun fraction(time: Long): Float = if (duration > 0) (time.toFloat() / duration).coerceIn(0f, 1f) else 0f
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(24.dp)
            .focusRequester(focus.timeline)
            .focusProperties {
                down = focus.play
                if (skipFocus != null) up = skipFocus
            }
            .onFocusChanged {
                focused.value = it.isFocused
                onTimelineFocus(it.isFocused)
            }
            .semantics { contentDescription = "Seek, ${formatPosition(shown())}" }
            .focusable(),
    ) {
        val active = focused.value || scrub != null
        val thick = (if (active) 8.dp else 4.dp).toPx()
        val gap = 3.dp.toPx()
        val y = center.y - thick / 2
        val radius = CornerRadius(thick / 2)
        val head = scrub?.preview ?: position()
        val headX = size.width * fraction(head)
        val bufferedX = size.width * fraction(buffered())
        val breaks = breaksState.value
        var from = 0L
        for (index in 0..breaks.size) {
            val to = breaks.getOrNull(index) ?: duration
            val x0 = size.width * fraction(from) + if (from > 0) gap / 2 else 0f
            val x1 = size.width * fraction(to) - if (index < breaks.size) gap / 2 else 0f
            if (x1 > x0) {
                drawRoundRect(SeekTrackColor, Offset(x0, y), Size(x1 - x0, thick), radius)
                val b = minOf(x1, bufferedX)
                if (b > x0) drawRoundRect(SeekBufferedColor, Offset(x0, y), Size(b - x0, thick), radius)
                val p = minOf(x1, headX)
                if (p > x0) drawRoundRect(PlexColors.Accent, Offset(x0, y), Size(p - x0, thick), radius)
            }
            from = to
        }
        if (scrub != null) {
            val ghostX = size.width * fraction(scrub.origin)
            drawRoundRect(
                SeekGhostColor,
                Offset(ghostX - 1.5.dp.toPx(), center.y - 8.dp.toPx()),
                Size(3.dp.toPx(), 16.dp.toPx()),
                CornerRadius(1.5.dp.toPx()),
            )
        }
        if (active) drawCircle(SeekHaloColor, 16.dp.toPx(), Offset(headX, center.y))
        drawCircle(PlexColors.TextPrimary, if (active) 12.dp.toPx() else 7.dp.toPx(), Offset(headX, center.y))
    }
}

@Composable
private fun ScrubPreview(
    item: PlexMetadataDto,
    server: SelectedServer,
    settings: PlaybackSettings,
    scrub: ScrubGesture,
    duration: Long,
) {
    // The frame loads only once the target rests for 150 ms; while a key is held only time and thumb move.
    var rested by remember { mutableLongStateOf(scrub.preview) }
    var barWidth by remember { mutableIntStateOf(0) }
    val reduced = rememberReducedMotion()
    val appear = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, tween(if (reduced) 0 else 120, easing = LinearEasing)) }
    LaunchedEffect(scrub.preview) {
        delay(150)
        rested = scrub.preview
    }
    val density = LocalDensity.current
    val previewWidthPx = with(density) { PreviewWidth.roundToPx() }
    val previewHeightPx = with(density) { PreviewHeight.roundToPx() }
    val part = settings.part
    val bif = remember(server, part) { part != null && previewThumbnailUrl(server, part, 0) != null }
    val photo = remember(server, part, item.chapters, bif, rested, previewWidthPx, previewHeightPx) {
        if (bif) {
            previewThumbnailUrl(server, part!!, rested)
        } else {
            val index = item.chapters.indexOfLast { rested >= it.startTimeOffset }
            item.chapters.getOrNull(index)?.thumb?.let {
                buildTranscodePhotoUrl(server.baseUrl, it, server.accessToken, previewWidthPx, previewHeightPx)
            }
        }
    }
    val chapterName = remember(item.chapters, scrub.preview) { chapterLabelAt(item, scrub.preview) }
    val platformContext = LocalPlatformContext.current
    val lastPreviewKey = remember { mutableStateOf<MemoryCache.Key?>(null) }
    val previewRequest = remember(platformContext, photo, previewWidthPx, previewHeightPx) {
        photo?.let { url ->
            ImageRequest.Builder(platformContext)
                .data(url)
                .placeholderMemoryCacheKey(lastPreviewKey.value)
                .size(previewWidthPx, previewHeightPx)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .allowRgb565(true)
                .crossfade(false)
                .build()
        }
    }
    val fraction = if (duration > 0) (scrub.preview.toFloat() / duration).coerceIn(0f, 1f) else 0f

    Box(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 4.dp)
            .onSizeChanged { barWidth = it.width }
            .graphicsLayer { alpha = appear.value },
    ) {
        Column(
            Modifier
                .offset { IntOffset(previewStart(fraction, barWidth, previewWidthPx), 0) }
                .width(PreviewWidth),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (previewRequest != null) {
                Box(
                    Modifier
                        .size(PreviewWidth, PreviewHeight)
                        .clip(PreviewShape)
                        .background(PlexColors.Surface)
                        .border(2.dp, PlexColors.TextPrimary, PreviewShape),
                ) {
                    AsyncImage(
                        model = previewRequest,
                        contentDescription = null,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Crop,
                        onSuccess = { lastPreviewKey.value = it.result.memoryCacheKey },
                    )
                }
                Spacer(Modifier.height(10.dp))
            }
            Text(
                formatPosition(scrub.preview),
                fontSize = if (previewRequest != null) 34.sp else 48.sp,
                lineHeight = if (previewRequest != null) 38.sp else 54.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (chapterName != null) {
                Text(
                    chapterName,
                    color = PlexColors.TextSoft,
                    fontSize = 18.sp,
                    lineHeight = 22.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ScrubHints(modifier: Modifier, target: String, origin: String) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
        KeyHint("OK", PlayerCopy.playFrom(target))
        KeyHint("Back", PlayerCopy.returnTo(origin))
    }
}

@Composable
private fun KeyHint(key: String, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            key,
            Modifier
                .border(1.dp, KeyHintBorderColor, KeyHintShape)
                .padding(horizontal = 6.dp, vertical = 1.dp),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = PlexColors.TextSoft,
        )
        Text(label, fontSize = 17.sp, color = PlexColors.TextSoft)
    }
}

/** Back and Forward 10 s: glass circles; focus is the cream fill. */
@Composable
private fun TransportButton(label: String, image: ImageVector, modifier: Modifier, action: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Surface(
        onClick = action,
        modifier = modifier
            .size(PlayerTransportSize)
            .plexFocus(FocusKind.Button, interactions)
            .semantics { contentDescription = label },
        interactionSource = interactions,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = KitGlass.colors(),
        border = KitGlass.border(shape = CircleShape),
        scale = KitGlass.ScaleNone,
    ) {
        val foreground = LocalContentColor.current
        Box(Modifier.size(PlayerTransportSize), contentAlignment = Alignment.Center) {
            Icon(image, null, Modifier.size(28.dp), tint = foreground)
            Text("10", Modifier.offset(y = 2.dp), color = foreground, fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** The big coral Play/Pause. Coral stays under focus; a cream ring marks it (DS-A primary). */
@Composable
private fun PlayButton(playing: Boolean, modifier: Modifier, action: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val focused = interactions.collectIsFocusedAsState()
    Surface(
        onClick = action,
        modifier = modifier
            .size(PlayerPlaySize)
            .drawWithCache {
                val strokePx = 3.dp.toPx()
                val strokeStyle = Stroke(strokePx)
                val radius = size.minDimension / 2 + 3.dp.toPx() + strokePx / 2
                onDrawBehind {
                    if (!focused.value) return@onDrawBehind
                    drawCircle(PlexColors.FocusFill, radius, style = strokeStyle)
                }
            }
            .plexFocus(FocusKind.Button, interactions)
            .semantics { contentDescription = if (playing) PlayerCopy.PAUSE else PlayerCopy.PLAY },
        interactionSource = interactions,
        shape = ClickableSurfaceDefaults.shape(CircleShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = PlexColors.Accent,
            contentColor = PlexColors.TextPrimary,
            focusedContainerColor = PlexColors.Accent,
            focusedContentColor = PlexColors.TextPrimary,
            pressedContainerColor = PlexColors.Accent,
            pressedContentColor = PlexColors.TextPrimary,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Box(Modifier.size(PlayerPlaySize), contentAlignment = Alignment.Center) {
            Icon(if (playing) KitIcons.Pause else KitIcons.Play, null, Modifier.size(34.dp), tint = LocalContentColor.current)
        }
    }
}

/** The quiet labelled group on the right: soft ink on a faint capsule, cream fill on focus. */
@Composable
private fun QuietButton(label: String, image: ImageVector, modifier: Modifier, outlined: Boolean = false, action: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    Surface(
        onClick = action,
        modifier = modifier.height(PlayerControlHeight).plexFocus(FocusKind.Button, interactions),
        interactionSource = interactions,
        shape = ClickableSurfaceDefaults.shape(KitGlass.Shape),
        colors = KitGlass.colors(container = QuietButtonBg, content = PlexColors.TextSoft),
        border = KitGlass.border(edge = if (outlined) PlexColors.TextPrimary else QuietButtonEdge),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            Modifier.height(PlayerControlHeight).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(image, null, Modifier.size(20.dp), tint = LocalContentColor.current)
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = LocalContentColor.current, maxLines = 1)
        }
    }
}

private fun PlayerMoreItem.label(): String = when (this) {
    PlayerMoreItem.CHAPTERS -> PlayerCopy.CHAPTERS
    PlayerMoreItem.EPISODES -> PlayerCopy.EPISODES
    PlayerMoreItem.QUALITY -> PlayerCopy.QUALITY
    PlayerMoreItem.INFO -> PlayerCopy.INFO
    PlayerMoreItem.START_OVER -> PlayerCopy.START_OVER
}

private fun PlayerMoreItem.icon(): ImageVector = when (this) {
    PlayerMoreItem.CHAPTERS -> KitIcons.Chapters
    PlayerMoreItem.EPISODES -> KitIcons.Episodes
    PlayerMoreItem.QUALITY -> KitIcons.Quality
    PlayerMoreItem.INFO -> KitIcons.Info
    PlayerMoreItem.START_OVER -> KitIcons.StartOver
}

/** Small opaque menu above More. Focus stays inside; Back closes it and returns to More (screen BackHandler). */
@Composable
private fun MoreMenu(items: List<PlayerMoreItem>, requester: FocusRequester, modifier: Modifier, onChoose: (PlayerMoreItem) -> Unit) {
    LaunchedEffect(Unit) {
        repeat(3) {
            if (runCatching { requester.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            androidx.compose.runtime.withFrameNanos { }
        }
    }
    Column(
        modifier
            .widthIn(min = 220.dp)
            .background(PlexColors.Surface, MoreMenuShape)
            .border(PlexDimensions.Hairline, PlexColors.Line, MoreMenuShape)
            .padding(8.dp)
            .focusRequester(requester)
            .focusGroup()
            .focusProperties { onExit = { cancelFocusChange() } },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items.forEach { choice ->
            OptionRow(OptionItem(choice.name, choice.label(), icon = choice.icon(), onClick = { onChoose(choice) }))
        }
    }
}

@Composable
internal fun UpNext(
    server: SelectedServer,
    episode: PlexMetadataDto?,
    ended: Boolean,
    countdown: Boolean,
    countdownRef: IntArray,
    autoplay: Boolean,
    modifier: Modifier,
    active: Boolean,
    onPlay: () -> Unit,
    onCountdownFinished: () -> Unit,
    onWatchCredits: () -> Unit,
    onExit: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(active, episode?.ratingKey, ended) {
        if (active) focus.requestSafely()
    }
    // Isolate the 1 Hz countdown strictly inside UpNext so Playback() never recomposes while counting down.
    var seconds by remember(countdown, episode?.ratingKey) {
        mutableIntStateOf(countdownRef[0].coerceIn(1, 10))
    }
    LaunchedEffect(countdown, active, episode?.ratingKey) {
        if (!countdown || !active || episode == null) return@LaunchedEffect
        seconds = countdownRef[0].coerceIn(1, 10)
        while (seconds > 0) {
            delay(1_000)
            seconds--
            countdownRef[0] = seconds
        }
        onCountdownFinished()
    }
    val activeSeconds = seconds.takeIf { countdown && episode != null }

    Column(
        modifier
            .width(PlayerUpNextWidth)
            .background(PlexColors.Surface, UpNextShape)
            .border(PlexDimensions.Hairline, PlexColors.Line, UpNextShape)
            .padding(14.dp),
    ) {
        if (episode != null) {
            val code = remember(episode.parentIndex, episode.index) { formatEpisodeCode(episode.parentIndex, episode.index) }
            val runtime = remember(episode.duration) { formatRuntime(episode.duration ?: 0L) }
            val density = LocalDensity.current
            val thumbW = with(density) { UpNextThumbWidth.roundToPx() }
            val thumbH = with(density) { UpNextThumbHeight.roundToPx() }
            val platformContext = LocalPlatformContext.current
            val thumbRequest = remember(platformContext, server, episode.thumb, thumbW, thumbH) {
                episode.thumb?.let { path ->
                    buildTranscodePhotoUrl(server.baseUrl, path, server.accessToken, thumbW, thumbH)?.let { url ->
                        ImageRequest.Builder(platformContext)
                            .data(url)
                            .size(thumbW, thumbH)
                            .precision(Precision.INEXACT)
                            .scale(Scale.FILL)
                            .allowRgb565(true)
                            .crossfade(false)
                            .build()
                    }
                }
            }
            var thumbLoaded by remember(thumbRequest) { mutableStateOf(false) }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(UpNextThumbWidth, UpNextThumbHeight).clip(UpNextThumbShape)) {
                    if (thumbRequest == null || !thumbLoaded) {
                        FallbackTile(title = episode.title, showText = false)
                    }
                    if (thumbRequest != null) {
                        AsyncImage(
                            model = thumbRequest,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            onSuccess = { thumbLoaded = true },
                            onError = { thumbLoaded = false },
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(PlayerCopy.upNextLine(code), fontSize = 15.sp, color = PlexColors.TextMutedAA, maxLines = 1)
                    Text(
                        episode.title,
                        fontSize = 19.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        runtime,
                        activeSeconds?.let(::playingInSeconds),
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, fontSize = 15.sp, color = PlexColors.TextMutedAA, maxLines = 1)
                }
            }
            if (activeSeconds != null) {
                DrainBar(activeSeconds, Modifier.padding(vertical = 12.dp))
            } else {
                Text(
                    if (autoplay) PlayerCopy.CHOOSE_NEXT else PlayerCopy.AUTOPLAY_OFF,
                    Modifier.padding(vertical = 10.dp),
                    fontSize = 15.sp,
                    color = PlexColors.TextMutedAA,
                )
            }
        } else {
            Text(PlayerCopy.UP_NEXT, Modifier.padding(bottom = 10.dp), style = MaterialTheme.typography.titleMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (episode != null) {
                KitButton(
                    PlayerCopy.PLAY_NEXT,
                    onPlay,
                    Modifier.focusRequester(focus),
                    icon = KitIcons.Play,
                    variant = KitButtonVariant.Primary,
                    enabled = active,
                )
            }
            if (!ended) {
                KitButton(
                    PlayerCopy.WATCH_CREDITS,
                    onWatchCredits,
                    if (episode == null) Modifier.focusRequester(focus) else Modifier,
                    enabled = active,
                )
            }
            KitButton(
                label = PlayerCopy.BACK_TO_SHOW,
                onClick = onExit,
                modifier = if (episode == null && ended) Modifier.focusRequester(focus) else Modifier,
                enabled = active,
            )
        }
    }
}

/** Thin coral bar that drains over the countdown. Animated in the draw phase only. */
@Composable
private fun DrainBar(seconds: Int, modifier: Modifier) {
    val reducedMotion = rememberReducedMotion()
    val remaining = remember { Animatable(seconds / 10f) }
    LaunchedEffect(seconds, reducedMotion) {
        remaining.snapTo(seconds / 10f)
        if (!reducedMotion) remaining.animateTo(((seconds - 1).coerceAtLeast(0)) / 10f, tween(1_000, easing = LinearEasing))
    }
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .drawBehind {
                val r = CornerRadius(size.height / 2f)
                drawRoundRect(DrainTrackColor, cornerRadius = r)
                val fillW = size.width * remaining.value.coerceIn(0f, 1f)
                if (fillW > 0f) {
                    drawRoundRect(PlexColors.Accent, size = Size(fillW, size.height), cornerRadius = r)
                }
            },
    )
}

/** "Still watching?" after three episodes in a row: one opaque card over one flat dim layer. */
@Composable
internal fun StillWatching(
    episodes: Int,
    show: String?,
    active: Boolean,
    onKeepWatching: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(active) { if (active) focus.requestSafely() }
    Box(modifier.fillMaxSize().background(StillWatchingScrim), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .width(440.dp)
                .background(PlexColors.Surface, StillWatchingShape)
                .border(PlexDimensions.Hairline, PlexColors.Line, StillWatchingShape)
                .padding(26.dp)
                .focusGroup(),
        ) {
            Text(PlayerCopy.STILL_WATCHING, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)
            Text(
                PlayerCopy.stillWatchingBody(episodes, show),
                Modifier.padding(top = 8.dp, bottom = 18.dp),
                color = PlexColors.TextSoft,
                fontSize = 18.sp,
                lineHeight = 24.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KitButton(
                    PlayerCopy.KEEP_WATCHING,
                    onKeepWatching,
                    Modifier.focusRequester(focus),
                    icon = KitIcons.Play,
                    variant = KitButtonVariant.Primary,
                    enabled = active,
                )
                KitButton(PlayerCopy.BACK_TO_SHOW, onExit, enabled = active)
            }
        }
    }
}
