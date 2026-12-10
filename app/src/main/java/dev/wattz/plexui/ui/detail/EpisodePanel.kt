package dev.wattz.plexui.ui.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.components.ProgressStrip
import dev.wattz.plexui.ui.kit.FallbackTile
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.PlexSpinner
import dev.wattz.plexui.ui.kit.SidePanel
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatDate
import dev.wattz.plexui.ui.kit.formatEpisodeCode
import dev.wattz.plexui.ui.kit.formatRuntime
import dev.wattz.plexui.ui.kit.formatTimeLeft
import dev.wattz.plexui.ui.player.requestSafely
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions

private val EpisodePanelWidth = 430.dp
private val EpisodePanelStillWidth = EpisodePanelWidth - 28.dp - PlexDimensions.SafeHorizontal
private val EpisodePanelStillHeight = 148.dp
private val EpisodePanelStillShape = RoundedCornerShape(PlexDimensions.RadiusCard)

/**
 * TV Episode Details side panel (CONCEPT 4.9).
 * Opens over the show page without moving the episode rail; Back restores the episode.
 */
@Composable
internal fun EpisodePanel(
    episode: PlexMetadataDto?,
    open: Boolean,
    error: String?,
    onRetry: () -> Unit,
    showTitle: String,
    server: SelectedServer,
    onDismiss: () -> Unit,
    onPlay: (PlayRequest) -> Unit,
    onToggleWatched: (PlexMetadataDto, Boolean) -> Unit,
) {
    val playFocus = remember { FocusRequester() }
    val code = episode?.let { formatEpisodeCode(it.parentIndex, it.index) }
    val panelTitle = episode?.let(::formatEpisodeHeading) ?: "Episode details"
    val primaryAvailable = episode != null || error != null
    LaunchedEffect(open, primaryAvailable, episode?.ratingKey) {
        if (open) playFocus.requestSafely()
    }

    SidePanel(
        open = open,
        title = panelTitle,
        subtitle = showTitle.takeIf { it.isNotBlank() },
        onDismiss = onDismiss,
        width = EpisodePanelWidth,
        initialFocus = playFocus,
    ) {
        if (episode == null) {
            if (error != null) {
                Text(error)
                Spacer(Modifier.height(10.dp))
                KitButton(Vocabulary.RETRY, onRetry, Modifier.focusRequester(playFocus), variant = KitButtonVariant.Primary)
            } else {
                PlexSpinner(size = 24.dp)
                Text("Loading episode details…")
                KitButton("Close", onDismiss, Modifier.focusRequester(playFocus))
            }
            return@SidePanel
        }
        val density = LocalDensity.current
        val stillWidthPx = with(density) { EpisodePanelStillWidth.roundToPx() }
        val stillHeightPx = with(density) { EpisodePanelStillHeight.roundToPx() }
        val stillPath = episode.episodeStillPath()
        val thumbUrl = remember(stillPath, server, stillWidthPx, stillHeightPx) {
            buildTranscodePhotoUrl(server.baseUrl, stillPath, server.accessToken, stillWidthPx, stillHeightPx)
        }
        val context = LocalPlatformContext.current
        val thumbRequest = remember(context, thumbUrl, stillWidthPx, stillHeightPx) {
            thumbUrl?.let { url ->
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
        val offset = (episode.viewOffset ?: 0L).coerceAtLeast(0L)
        val duration = (episode.duration ?: 0L).coerceAtLeast(0L)
        val inProgress = offset > 0L && (duration <= 0L || offset < duration)
        val remainingMs = if (inProgress && duration > offset) duration - offset else 0L
        val timeLeft = if (remainingMs > 0L) formatTimeLeft(remainingMs) else null
        val progress = if (inProgress && duration > 0L) (offset.toFloat() / duration.toFloat()).coerceIn(0f, 1f) else null
        val metaLine = remember(episode) {
            listOfNotNull(
                formatDate(episode.originallyAvailableAt),
                formatRuntime(duration),
                episodeStateSummary(episode),
            ).joinToString(" · ")
        }
        var imageFailed by remember(thumbUrl) { mutableStateOf(false) }

        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(EpisodePanelStillHeight)
                        .clip(EpisodePanelStillShape)
                        .background(PlexColors.Surface),
                ) {
                    if (thumbRequest == null || imageFailed) {
                        FallbackTile(title = episode.title, subtitle = code)
                    } else {
                        AsyncImage(
                            model = thumbRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                            onError = { imageFailed = true },
                        )
                    }
                    if (episode.isWatched) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(8.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(PlexColors.TextPrimary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = KitIcons.Check,
                                contentDescription = Vocabulary.WATCHED,
                                tint = PlexColors.Background,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                    if (progress != null && progress > 0f) {
                        ProgressStrip(
                            fraction = progress,
                            modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth(),
                        )
                    }
                }

                if (metaLine.isNotEmpty()) {
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexColors.TextMutedAA,
                    )
                }

                episode.summary?.trim()?.takeIf { it.isNotEmpty() }?.let { summary ->
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexColors.TextPrimary.copy(alpha = 0.9f),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                KitButton(
                    label = if (inProgress) Vocabulary.RESUME else Vocabulary.PLAY,
                    sublabel = timeLeft,
                    icon = KitIcons.Play,
                    variant = KitButtonVariant.Primary,
                    progressFraction = progress,
                    modifier = Modifier.fillMaxWidth().focusRequester(playFocus),
                    onClick = {
                        onDismiss()
                        onPlay(PlayRequest(episode.ratingKey, fromStart = false))
                    },
                )
                if (inProgress || episode.isWatched) {
                    KitButton(
                        label = Vocabulary.START_OVER,
                        icon = KitIcons.StartOver,
                        variant = KitButtonVariant.Secondary,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = {
                            onDismiss()
                            onPlay(PlayRequest(episode.ratingKey, fromStart = true))
                        },
                    )
                }
                KitButton(
                    label = if (episode.isWatched) "Mark unwatched" else "Mark watched",
                    icon = KitIcons.Check,
                    variant = KitButtonVariant.Ghost,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        onToggleWatched(episode, !episode.isWatched)
                    },
                )
            }
        }
    }
}
