package dev.wattz.plexui.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.kit.Chip
import dev.wattz.plexui.ui.kit.FallbackTile
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.SkeletonBlock
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.kit.focusRing
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.plexFocus
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first

private val EpisodeRowHeight = 78.dp
private val EpisodeStillWidth = 117.dp
private val EpisodeStillHeight = 66.dp
private val EpisodeRowShape = RoundedCornerShape(PlexDimensions.RadiusCard)
private val EpisodeStillShape = RoundedCornerShape(8.dp)
private val WatchedBadgeShape = RoundedCornerShape(6.dp)
private val EpisodeProgressTrackColor = PlexColors.TextPrimary.copy(alpha = 0.24f)
private val EpisodeListContentPadding = PaddingValues(
    start = PlexDimensions.SafeHorizontal,
    end = PlexDimensions.SafeHorizontal,
    top = 4.dp,
    bottom = 16.dp,
)
private val SeasonChipContentPadding = PaddingValues(
    horizontal = PlexDimensions.SafeHorizontal,
    vertical = 8.dp,
)
private val EpisodeSummaryStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 16.sp,
    lineHeight = 20.sp,
    color = PlexColors.TextSoft,
)

/**
 * Non-state holder for the currently anchored episode key and per-row [FocusRequester]s.
 * Updating [key] as the user steps through episodes triggers zero recompositions.
 */
@Stable
internal class EpisodeAnchorRef(initialKey: String? = null) {
    var key: String? = initialKey
    private val requesters = HashMap<String, FocusRequester>()

    fun requesterFor(episodeKey: String): FocusRequester =
        requesters.getOrPut(episodeKey) { FocusRequester() }

    fun retainKeys(validKeys: Set<String>) {
        requesters.keys.retainAll(validKeys)
    }

    fun requestFocus(fallbackKey: String? = null): Boolean {
        val primary = key?.let { requesters[it] }
        if (primary != null && runCatching { primary.requestFocus() }.getOrDefault(false)) return true
        val fallback = fallbackKey?.let { requesters[it] }
        if (fallback != null && runCatching { fallback.requestFocus() }.getOrDefault(false)) return true
        return false
    }
}

internal fun PlexMetadataDto.episodeStillPath(): String? =
    thumb?.takeIf { it.isNotBlank() }
        ?: art?.takeIf { it.isNotBlank() }
        ?: grandparentArt?.takeIf { it.isNotBlank() }

/**
 * T3 episode list in the Episodes pane: season chips "S1 · 3/13" that switch on focus after the
 * settle, then a vertical list of rows opening at the next episode. OK plays; Hold OK or Menu
 * opens the episode options. Rows are list rows: fill and ring, no scale.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun EpisodesPane(
    seasons: List<PlexSeason>,
    selectedSeasonKey: String?,
    anchorRef: EpisodeAnchorRef,
    landingScrollVersion: Int,
    upNextKey: String?,
    isLoading: Boolean,
    error: String?,
    server: SelectedServer,
    upToTabs: FocusRequester,
    anchorFocus: FocusRequester,
    seasonChipFocus: FocusRequester,
    onSelectSeason: (String) -> Unit,
    onFocusEpisode: (PlexMetadataDto) -> Unit,
    onPlay: (PlayRequest) -> Unit,
    onEpisodeOptions: (PlexMetadataDto, Boolean) -> Unit,
    onRetry: () -> Unit,
    onZoneFocused: () -> Unit,
) {
    if (isLoading && seasons.isEmpty()) {
        SkeletonGroup(
            delayMs = 150L,
            modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 10.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SkeletonBlock(96.dp, PlexDimensions.ChipHeight, radius = PlexDimensions.RadiusControl)
                repeat(3) { SkeletonBlock(864.dp, EpisodeRowHeight - 6.dp, radius = PlexDimensions.RadiusCard) }
            }
        }
        return
    }

    if (error != null && seasons.isEmpty()) {
        Row(
            modifier = Modifier
                .padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 12.dp)
                .onFocusChanged { if (it.hasFocus) onZoneFocused() },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(error, style = MaterialTheme.typography.bodyLarge, color = PlexColors.TextMutedAA)
            KitButton(
                label = "Retry",
                variant = KitButtonVariant.Primary,
                modifier = Modifier
                    .focusRequester(anchorFocus)
                    .focusProperties { up = upToTabs },
                onClick = onRetry,
            )
        }
        return
    }

    if (seasons.isEmpty()) return

    val selected = seasons.firstOrNull { it.metadata.ratingKey == selectedSeasonKey } ?: seasons.first()
    val hasChips = seasons.size > 1
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val stillWidthPx = with(density) { EpisodeStillWidth.roundToPx() }
    val stillHeightPx = with(density) { EpisodeStillHeight.roundToPx() }

    // Chips switch on focus after the settle without recomposing EpisodesPane while gliding across chips.
    val focusedChipKey = remember { MutableStateFlow<String?>(null) }
    val currentSelectedKey by rememberUpdatedState(selected.metadata.ratingKey)
    val currentOnSelectSeason by rememberUpdatedState(onSelectSeason)
    LaunchedEffect(focusedChipKey) {
        focusedChipKey.collectLatest { key ->
            if (key == null || key == currentSelectedKey) return@collectLatest
            delay(PlexMotion.Settle.toLong())
            currentOnSelectSeason(key)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .onFocusChanged { if (it.hasFocus) onZoneFocused() },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasChips) {
                val chipState = rememberLazyListState(
                    initialFirstVisibleItemIndex = (seasons.indexOf(selected) - 2).coerceAtLeast(0),
                )
                LazyRow(
                    state = chipState,
                    contentPadding = SeasonChipContentPadding,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .trackDpadHold(),
                ) {
                    items(seasons, key = { it.metadata.ratingKey }, contentType = { "season" }) { season ->
                        val isSelected = season.metadata.ratingKey == selected.metadata.ratingKey
                        Chip(
                            label = seasonChipLabel(season),
                            selected = isSelected,
                            onClick = { onSelectSeason(season.metadata.ratingKey) },
                            modifier = Modifier
                                .then(if (isSelected) Modifier.focusRequester(seasonChipFocus) else Modifier)
                                .onFocusChanged { state ->
                                    if (state.isFocused) {
                                        focusedChipKey.value = season.metadata.ratingKey
                                    } else if (focusedChipKey.value == season.metadata.ratingKey) {
                                        focusedChipKey.value = null
                                    }
                                }
                                .focusProperties {
                                    up = upToTabs
                                    down = anchorFocus
                                },
                        )
                    }
                }
            } else {
                Text(
                    text = seasonChipLabel(selected),
                    style = MaterialTheme.typography.titleMedium,
                    color = PlexColors.TextSoft,
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 12.dp),
                )
            }
            Text(
                text = TitleCopy.EPISODE_HINT,
                style = MaterialTheme.typography.bodyMedium,
                color = PlexColors.TextMutedAA,
                maxLines = 1,
                modifier = Modifier.padding(end = PlexDimensions.SafeHorizontal, start = 8.dp),
            )
        }

        // Single-slot season list (no nested AnimatedContent dual-mounting two LazyColumns).
        key(selected.metadata.ratingKey) {
            val initialAnchorKey = remember(selected.metadata.ratingKey, landingScrollVersion) {
                anchorRef.key?.takeIf { k -> selected.episodes.any { it.ratingKey == k } }
                    ?: pickSeasonAnchorEpisode(selected)?.ratingKey
            }
            val anchorIdx = remember(selected.episodes, initialAnchorKey) {
                selected.episodes.indexOfFirst { it.ratingKey == initialAnchorKey }.coerceAtLeast(0)
            }
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = (anchorIdx - 1).coerceAtLeast(0))
            val rowUp = if (hasChips) seasonChipFocus else upToTabs

            LaunchedEffect(selected.metadata.ratingKey, landingScrollVersion) {
                if (landingScrollVersion > 0 && selected.episodes.isNotEmpty()) {
                    val visible = listState.layoutInfo.visibleItemsInfo
                    if (visible.isNotEmpty() && visible.none { it.index == anchorIdx }) {
                        listState.scrollToItem((anchorIdx - 1).coerceAtLeast(0))
                    }
                }
            }
            LaunchedEffect(selected.metadata.ratingKey, selected.episodes) {
                anchorRef.retainKeys(selected.episodes.mapTo(HashSet(selected.episodes.size)) { it.ratingKey })
            }

            LazyColumn(
                state = listState,
                contentPadding = EpisodeListContentPadding,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .focusRequester(anchorFocus)
                    .focusProperties {
                        onEnter = {
                            val fallback = pickSeasonAnchorEpisode(selected)?.ratingKey
                            anchorRef.requestFocus(fallback)
                        }
                    }
                    .focusGroup()
                    .trackDpadHold(),
            ) {
                items(selected.episodes, key = { it.ratingKey }, contentType = { "episode" }) { episode ->
                    val isFirst = episode.ratingKey == selected.episodes.firstOrNull()?.ratingKey
                    val rowRequester = remember(episode.ratingKey) { anchorRef.requesterFor(episode.ratingKey) }
                    EpisodeRow(
                        episode = episode,
                        upNextKey = upNextKey,
                        server = server,
                        stillWidthPx = stillWidthPx,
                        stillHeightPx = stillHeightPx,
                        reducedMotion = reducedMotion,
                        modifier = Modifier
                            .focusRequester(rowRequester)
                            .focusProperties { if (isFirst) up = rowUp },
                        onFocus = { onFocusEpisode(episode) },
                        onPlay = { onPlay(PlayRequest(episode.ratingKey, fromStart = false)) },
                        onOptions = { longPress -> onEpisodeOptions(episode, longPress) },
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: PlexMetadataDto,
    upNextKey: String?,
    server: SelectedServer,
    stillWidthPx: Int,
    stillHeightPx: Int,
    reducedMotion: Boolean,
    modifier: Modifier,
    onFocus: () -> Unit,
    onPlay: () -> Unit,
    onOptions: (Boolean) -> Unit,
) {
    val info = remember(episode, upNextKey) { episodeRowInfo(episode, upNextKey) }
    val interactionSource = remember { MutableInteractionSource() }
    val focused = interactionSource.collectIsFocusedAsState()
    val context = LocalPlatformContext.current
    val stillPath = episode.episodeStillPath()
    val stillUrl = remember(stillPath, server, stillWidthPx, stillHeightPx) {
        buildTranscodePhotoUrl(server.baseUrl, stillPath, server.accessToken, stillWidthPx, stillHeightPx)
    }
    val stillRequest = remember(context, stillUrl, stillWidthPx, stillHeightPx) {
        stillUrl?.let { url ->
            ImageRequest.Builder(context)
                .data(url)
                .size(stillWidthPx, stillHeightPx)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .allowRgb565(true)
                .crossfade(false)
                .build()
        }
    }
    // Rows that scroll in while a key is held draw a flat placeholder until DpadHold releases.
    var showArt by remember(stillUrl) { mutableStateOf(!DpadHold.isHeld()) }
    LaunchedEffect(stillUrl, showArt) {
        if (showArt) return@LaunchedEffect
        DpadHold.held.first { !it }
        showArt = true
    }
    var artFailed by remember(stillUrl) { mutableStateOf(false) }
    val accessibleLabel = remember(info) {
        listOfNotNull(info.title, info.meta, statusLabel(info.status)).joinToString(", ")
    }

    Surface(
        onClick = onPlay,
        onLongClick = { onOptions(true) },
        interactionSource = interactionSource,
        modifier = modifier
            .fillMaxWidth()
            .height(EpisodeRowHeight)
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Menu && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                    onOptions(false)
                    true
                } else {
                    false
                }
            }
            .onFocusChanged { if (it.isFocused) onFocus() }
            .plexFocus(FocusKind.ListRow, interactionSource, reducedMotion)
            .focusRing(focused, EpisodeRowShape, gap = 0.dp)
            .semantics { contentDescription = accessibleLabel },
        shape = ClickableSurfaceDefaults.shape(EpisodeRowShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = PlexColors.TextPrimary,
            focusedContainerColor = PlexColors.Surface,
            focusedContentColor = PlexColors.TextPrimary,
            pressedContainerColor = PlexColors.Surface,
            pressedContentColor = PlexColors.TextPrimary,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            modifier = Modifier.padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(EpisodeStillWidth, EpisodeStillHeight)
                    .clip(EpisodeStillShape)
                    .background(PlexColors.RaisedSurface),
            ) {
                if (stillRequest == null || artFailed) {
                    FallbackTile(title = episode.title, showText = false)
                } else if (showArt) {
                    AsyncImage(
                        model = stillRequest,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onError = { artFailed = true },
                    )
                }
                if (info.status == EpisodeRowStatus.Watched) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(20.dp)
                            .clip(WatchedBadgeShape)
                            .background(PlexColors.BadgeFill),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(KitIcons.Check, contentDescription = null, tint = PlexColors.StatusReady, modifier = Modifier.size(14.dp))
                    }
                }
                if (info.progress > 0f) {
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(EpisodeProgressTrackColor),
                    ) {
                        Box(Modifier.fillMaxWidth(info.progress).fillMaxHeight().background(PlexColors.Accent))
                    }
                }
            }
            Column(modifier = Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        info.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = PlexColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    info.meta?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = PlexColors.TextMutedAA, maxLines = 1) }
                    statusLabel(info.status)?.let { label ->
                        Text(
                            label,
                            style = PlexTextStyles.BodyLargeSemiBold,
                            color = if (info.status == EpisodeRowStatus.UpNext) PlexColors.TextPrimary else PlexColors.StatusReady,
                            maxLines = 1,
                        )
                    }
                }
                episode.summary?.trim()?.takeIf { it.isNotEmpty() }?.let { summary ->
                    Text(
                        summary,
                        style = EpisodeSummaryStyle,
                        color = PlexColors.TextSoft,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(660.dp),
                    )
                }
            }
        }
    }
}

private fun statusLabel(status: EpisodeRowStatus): String? = when (status) {
    EpisodeRowStatus.Watched -> TitleCopy.WATCHED
    EpisodeRowStatus.UpNext -> TitleCopy.UP_NEXT
    EpisodeRowStatus.None -> null
}
