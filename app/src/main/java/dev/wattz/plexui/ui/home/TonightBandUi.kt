package dev.wattz.plexui.ui.home

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.decode.DataSource
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.catalogResult
import dev.wattz.plexui.data.selectContinueEpisode
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.components.ProgressStrip
import dev.wattz.plexui.ui.kit.KitCardFrame
import dev.wattz.plexui.ui.kit.TitleArt
import dev.wattz.plexui.ui.player.PlaybackMetadataPrefetch
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

private val BandGap = BAND_GAP_DP.dp
private const val BandTitleShare = 0.3f
private val BandShadeEnd = PlexColors.Background.copy(alpha = 0.92f)
private val BandShadeModifier = Modifier.fillMaxSize().bandShade(0.6f)

private class JobRef(var job: Job? = null)

/**
 * Non-state focus tracker for the Tonight band so Left/Right across the 5 cards never mutates
 * Compose state or recomposes [TonightBandHeader], while Up from Row 0 still returns to the last
 * focused band card.
 */
@Stable
internal class BandFocusState {
    var lastFocusedIndex: Int = 0
    var lastFocusedId: String? = null
    var cardRequesters: List<FocusRequester> = emptyList()
    var cardIds: List<String> = emptyList()

    fun resolveTargetIndex(cardCount: Int): Int {
        if (cardCount <= 0) return -1
        val byId = lastFocusedId?.let { id -> cardIds.indexOf(id) }?.takeIf { it in 0 until cardCount }
        return byId ?: lastFocusedIndex.coerceIn(0, cardCount - 1)
    }

    fun requestLastFocused(): Boolean {
        val reqs = cardRequesters
        val idx = resolveTargetIndex(reqs.size)
        if (idx !in reqs.indices) return false
        return runCatching { reqs[idx].requestFocus() }.getOrDefault(false)
    }
}

/**
 * H1 Tonight band, Google TV style (owner feedback on 1.0.12): a labelled row of small landscape cards
 * low in the header, like "Top picks". Every card is ONE focus stop: OK plays (Resume on the resume
 * card); on a pick Menu or a held OK opens Details, on the resume card its Continue Watching options.
 * The title, reason and synopsis of the focused card show in the hero ([HomeHeroLayer]), which also
 * owns the backdrop and the trailer.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TonightBandHeader(
    app: PlexUiApp,
    server: SelectedServer,
    band: TonightBand,
    geometry: HeroGeometry,
    firstAction: FocusRequester,
    /** Tracks the last focused band card without recomposing (Up from the first row returns there). */
    bandFocus: BandFocusState,
    firstCard: FocusRequester?,
    canMoveDownToFirstCard: () -> Boolean,
    restoreKey: String?,
    restoreRequester: FocusRequester,
    onFocus: (String) -> Unit,
    onPlay: (PlayRequest) -> Unit,
    /** Item, band focus key, and whether it is the resume card. */
    onOptions: (MediaItem, String, Boolean) -> Unit,
    onFailure: (String) -> Unit,
    modifier: Modifier = Modifier,
    allowFocusEnter: () -> Boolean = { true },
    onArtworkLoaded: ((DataSource) -> Unit)? = null,
) {
    if (band.cards.isEmpty()) return
    val scope = rememberCoroutineScope()
    val resolving = remember { JobRef() }
    val warmKeyFlow = remember { MutableStateFlow<String?>(null) }

    // Warm the resume title's playback metadata once focus rests on it, without mutating Compose state.
    LaunchedEffect(app, server, warmKeyFlow) {
        warmKeyFlow.collectLatest { warmKey ->
            if (warmKey == null) return@collectLatest
            delay(PlexMotion.Rest.toLong())
            PlaybackMetadataPrefetch.warm(app, server, warmKey)
        }
    }

    val playCard = remember(app, server, scope, resolving, onPlay, onFailure) {
        { card: BandCard ->
            val directPlayKey = card.playKey
            if (directPlayKey != null) {
                onPlay(PlayRequest(directPlayKey))
            } else if (resolving.job?.isActive != true) {
                resolving.job = scope.launch {
                    val clientId = app.sessionStore.getOrCreateClientId()
                    val seasons = catalogResult { app.plexServerApi.fetchShowEpisodes(server, clientId, card.id) }.getOrNull()
                    if (seasons == null) {
                        onFailure("Couldn't load episodes. Try again.")
                        return@launch
                    }
                    val preferred = seasons.firstOrNull { it.metadata.ratingKey == card.detailEntry.seasonKey }
                    val target = selectContinueEpisode(preferred?.episodes ?: seasons.flatMap { it.episodes })
                    if (target != null) onPlay(PlayRequest(target.episode.ratingKey, fromStart = target.restartingShow))
                    else onFailure("No playable episodes found")
                }
            }
        }
    }

    val cardRequesters = remember(band.cards) { List(band.cards.size) { FocusRequester() } }
    val cardIds = remember(band.cards) { band.cards.map { it.id } }
    DisposableEffect(bandFocus, cardRequesters, cardIds) {
        bandFocus.cardRequesters = cardRequesters
        bandFocus.cardIds = cardIds
        onDispose {
            if (bandFocus.cardRequesters === cardRequesters) {
                bandFocus.cardRequesters = emptyList()
                bandFocus.cardIds = emptyList()
            }
        }
    }

    val containerFocusModifier = remember(allowFocusEnter) {
        Modifier.focusProperties { onEnter = { if (!allowFocusEnter()) cancelFocusChange() } }
    }

    val cardHeight = geometry.cardHeight.dp
    Box(
        modifier
            .fillMaxWidth()
            .height(geometry.headerHeight.dp)
            .focusGroup()
            .then(containerFocusModifier),
    ) {
        Text(
            HomeCopy.BAND_LABEL,
            modifier = Modifier.padding(start = PlexDimensions.SafeHorizontal, top = geometry.bandLabelTop.dp),
            style = MaterialTheme.typography.titleMedium,
            color = PlexColors.TextPrimary,
            maxLines = 1,
        )
        Row(
            Modifier.padding(start = PlexDimensions.SafeHorizontal, top = geometry.cardTop.dp),
            horizontalArrangement = Arrangement.spacedBy(BandGap),
        ) {
            band.cards.forEachIndexed { index, card ->
                key(card.id) {
                    val width = (if (card.resume) geometry.resumeWidth else geometry.pickWidth).dp
                    val focusKey = bandFocusKey(card)
                    val cardRequester = cardRequesters[index]
                    val isFirst = index == 0
                    val isRestore = focusKey == restoreKey
                    val downTarget = if (isFirst) firstCard else null
                    val control = remember(
                        card.id,
                        card.resume,
                        card.playKey,
                        index,
                        focusKey,
                        isFirst,
                        isRestore,
                        cardRequester,
                        firstAction,
                        restoreRequester,
                        downTarget,
                        canMoveDownToFirstCard,
                        bandFocus,
                        onFocus,
                        warmKeyFlow,
                    ) {
                        var m: Modifier = Modifier.focusRequester(cardRequester)
                        if (isFirst) m = m.focusRequester(firstAction)
                        if (isRestore) m = m.focusRequester(restoreRequester)
                        m = m.onFocusChanged {
                            if (it.isFocused) {
                                bandFocus.lastFocusedIndex = index
                                bandFocus.lastFocusedId = card.id
                                onFocus(focusKey)
                                warmKeyFlow.value = if (card.resume) card.playKey else null
                            }
                        }
                        if (downTarget != null) {
                            m = m.focusProperties {
                                if (canMoveDownToFirstCard()) down = downTarget
                            }
                        }
                        m
                    }
                    val onPlayCard = remember(card, playCard) { { playCard(card) } }
                    // Hold OK opens the shared title sheet on every band card (R5-HOLD).
                    val onOptionsCard = remember(card, focusKey, onOptions) {
                        { onOptions(card.item, focusKey, card.resume) }
                    }
                    BandCardView(
                        card = card,
                        server = server,
                        width = width,
                        height = cardHeight,
                        modifier = control,
                        onPlay = onPlayCard,
                        onOptions = onOptionsCard,
                        onArtworkLoaded = onArtworkLoaded.takeIf { isFirst },
                    )
                }
            }
        }
    }
}

internal fun Modifier.bandShade(fraction: Float): Modifier = drawWithCache {
    val top = size.height * (1f - fraction)
    val topLeft = Offset(0f, top)
    val shadeSize = Size(size.width, size.height - top)
    val brush = Brush.verticalGradient(
        0f to Color.Transparent,
        1f to BandShadeEnd,
        startY = top,
        endY = size.height,
    )
    onDrawBehind {
        drawRect(brush = brush, topLeft = topLeft, size = shadeSize)
    }
}

/**
 * A small landscape band card: the art, the title as a logo, and on the resume card the progress
 * strip. One focus stop; the hero carries the reason, meta line and the OK / hold hints.
 */
@Composable
private fun BandCardView(
    card: BandCard,
    server: SelectedServer,
    width: Dp,
    height: Dp,
    modifier: Modifier,
    onPlay: () -> Unit,
    onOptions: (() -> Unit)?,
    onArtworkLoaded: ((DataSource) -> Unit)?,
) {
    val item = card.item
    val density = LocalDensity.current
    val widthPx = with(density) { width.roundToPx() }
    val heightPx = with(density) { height.roundToPx() }
    val path = item.landscapePath ?: item.artPath
    // Match HomeContinueImageWidth x HomeContinueImageHeight so the warmed startup resume card hits Coil memory cache on frame 1.
    val imageUrl = remember(server, path) {
        homeImageUrl(server, path, HomeContinueImageWidth, HomeContinueImageHeight)
    }
    val label = remember(card) {
        listOfNotNull(
            item.primaryTitle,
            if (card.resume) bandResumeLine(item) else card.reason,
            if (card.resume) HomeCopy.HINT_RESUME else HomeCopy.HINT_PICK,
        ).joinToString(". ")
    }
    KitCardFrame(
        title = item.primaryTitle,
        subtitle = null,
        imageUrl = imageUrl,
        accessibleLabel = label,
        onClick = onPlay,
        onFocus = null,
        onOptions = onOptions,
        modifier = modifier.size(width, height),
        imageWidthPx = widthPx,
        imageHeightPx = heightPx,
        onArtworkLoaded = onArtworkLoaded,
    ) {
        Box(BandShadeModifier)
        Box(Modifier.align(Alignment.BottomStart).padding(start = 8.dp, end = 8.dp, bottom = 10.dp)) {
            BandTitle(item, server, maxWidth = width * 0.7f, maxHeight = height * BandTitleShare)
        }
        if (card.resume && item.progressFraction > 0f) {
            ProgressStrip(item.progressFraction, Modifier.align(Alignment.BottomStart).fillMaxWidth())
        }
    }
}

@Composable
internal fun BandTitle(item: MediaItem, server: SelectedServer, maxWidth: Dp, maxHeight: Dp) {
    TitleArt(
        title = item.primaryTitle,
        logoUrl = remember(server, item.clearLogoPath) {
            homeImageUrl(server, item.clearLogoPath, HomeLogoWidth, HomeLogoHeight)
        },
        modifier = Modifier.height(maxHeight).width(maxWidth),
        maxWidth = maxWidth,
        maxHeight = maxHeight,
        textStyle = MaterialTheme.typography.labelLarge,
        maxLines = 1,
        imageWidthPx = HomeLogoWidth,
        imageHeightPx = HomeLogoHeight,
    )
}
