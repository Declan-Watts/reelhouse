package dev.wattz.plexui.ui.detail

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.PlexSeason
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.applyMutationOverlay
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.data.toMediaItem
import dev.wattz.plexui.data.trailerTarget
import dev.wattz.plexui.ui.PlayRequest
import dev.wattz.plexui.ui.TitleEntry
import dev.wattz.plexui.ui.TitleSeed
import dev.wattz.plexui.ui.home.HomeLogoHeight
import dev.wattz.plexui.ui.home.HomeLogoWidth
import dev.wattz.plexui.ui.kit.BadgePill
import dev.wattz.plexui.ui.kit.BadgesRow
import dev.wattz.plexui.ui.kit.ConfirmDialog
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.OptionsSheet
import dev.wattz.plexui.ui.kit.PlexSpinner
import dev.wattz.plexui.ui.kit.SkeletonBlock
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.kit.TitleActionTarget
import dev.wattz.plexui.ui.kit.TitleActionsCopy
import dev.wattz.plexui.ui.kit.TitleActionsSheet
import dev.wattz.plexui.ui.kit.TitleArt
import dev.wattz.plexui.ui.kit.TitlePageLogoTimeoutMs
import dev.wattz.plexui.ui.kit.ToastHost
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.formatCount
import dev.wattz.plexui.ui.kit.formatEpisodeCode
import dev.wattz.plexui.ui.kit.formatRuntime
import dev.wattz.plexui.ui.kit.formatTimeLeft
import dev.wattz.plexui.ui.kit.moviePrimaryAction
import dev.wattz.plexui.ui.kit.rememberHeldCardFocus
import dev.wattz.plexui.ui.kit.rememberTitleActionRunner
import dev.wattz.plexui.ui.kit.rememberToastController
import dev.wattz.plexui.ui.player.PlaybackMetadataPrefetch
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexBackdrop
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.plexFocus
import dev.wattz.plexui.ui.theme.rememberTrailerPlayer
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Non-state window coordinates for positioning [TitleMoreMenu] without recomposing on layout/focus. */
@Stable
internal class MoreMenuAnchorRef {
    var screenOrigin: Offset = Offset.Zero
    var moreAnchor: Offset = Offset.Zero
}

private val TitleHeroTextStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 30.sp,
    lineHeight = 34.sp,
    letterSpacing = (-0.4).sp,
    color = PlexColors.TextPrimary,
)

@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun DetailScreen(
    app: PlexUiApp,
    viewModel: DetailViewModel,
    server: SelectedServer,
    onPlay: (PlayRequest) -> Unit,
    onOpen: (MediaItem) -> Unit,
    entry: TitleEntry? = null,
    seed: TitleSeed? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val toast = rememberToastController()
    val scope = rememberCoroutineScope()
    // Hold OK on a More like this / More with poster opens the shared title sheet (R5-HOLD).
    var titleSheet by remember { mutableStateOf<MediaItem?>(null) }
    val heldPoster = rememberHeldCardFocus()
    val showTitleSheet = remember { { item: MediaItem -> titleSheet = item } }
    val titleActions = rememberTitleActionRunner(app.catalogRepository, toast)
    val mutationState by app.catalogRepository.mutations.state.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refreshOnResume() }

    val effectiveSeed = state.seed ?: seed
    val metadata = state.effectiveMetadata
    val seasons = state.effectiveSeasons
    val isShow = state.isShow

    val focusedPlaybackKey = remember { MutableStateFlow<String?>(null) }
    LaunchedEffect(server, focusedPlaybackKey) {
        focusedPlaybackKey.collect { key ->
            if (key != null) PlaybackMetadataPrefetch.warm(app, server, key)
        }
    }

    val playWithCancel: (PlayRequest) -> Unit = { req ->
        viewModel.cancelPendingWatchedForPlayback(req.ratingKey)
        onPlay(req)
    }

    // Surface deferred mutation failures assertively with Retry (CONCEPT 5.3)
    val mutationFailure = state.mutationState.failure
    LaunchedEffect(mutationFailure) {
        val failure = mutationFailure ?: return@LaunchedEffect
        val label = when (failure.action) {
            is LibraryMutation.Watched -> "Couldn't update watched status."
            is LibraryMutation.RemoveWatchlist -> "Couldn't remove from your watchlist."
            is LibraryMutation.RemoveContinueWatching -> "Couldn't remove from Continue Watching."
        }
        toast.show(
            text = label,
            actionLabel = Vocabulary.RETRY,
            onAction = { viewModel.retryFailedMutation() },
            assertive = true,
        )
    }

    // Overlays state
    var showMoreMenu by remember { mutableStateOf(false) }
    var optionsEpisode by remember { mutableStateOf<Pair<PlexMetadataDto, Boolean>?>(null) }
    var panelEpisodeKey by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmPlan by remember { mutableStateOf<ScopedMarkPlan?>(null) }
    var showTrailerOverlay by remember { mutableStateOf(false) }

    // Season & episode selection / memory across player returns (anchor key lives off-state -> 0 recompositions on D-pad)
    var selectedSeasonKey by rememberSaveable { mutableStateOf<String?>(null) }
    var landingScrollVersion by remember { mutableIntStateOf(0) }
    var appliedInitialLanding by rememberSaveable { mutableStateOf(false) }
    var handledInitialDetails by rememberSaveable { mutableStateOf(false) }
    val episodeAnchorRef = remember { EpisodeAnchorRef() }
    val rememberedEpisodeBySeason = remember { HashMap<String, String>() }

    // Resolve landing once header/episodes arrive
    LaunchedEffect(isShow, state.resolvedEntry, seasons, state.onDeckEpisode, state.episodesLoaded) {
        if (!isShow) return@LaunchedEffect
        val activeEntry = state.resolvedEntry
        val landing = resolveShowLanding(activeEntry, seasons, state.onDeckEpisode)
        if (!appliedInitialLanding) {
            if (landing.seasonKey != null) selectedSeasonKey = landing.seasonKey
            if (landing.episodeKey != null) {
                episodeAnchorRef.key = landing.episodeKey
                landingScrollVersion++
            }
            if (state.episodesLoaded || (landing.seasonKey != null && landing.episodeKey != null)) {
                appliedInitialLanding = true
            }
        } else if (selectedSeasonKey == null && landing.seasonKey != null) {
            selectedSeasonKey = landing.seasonKey
            episodeAnchorRef.key = landing.episodeKey
            landingScrollVersion++
        }
        val detailsKey = activeEntry.episodeKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: landing.episodeKey?.takeIf { landing.openDetails }
        if (!handledInitialDetails && detailsKey != null) {
            panelEpisodeKey = detailsKey
            handledInitialDetails = true
        }
    }

    val currentSeason: PlexSeason? = remember(seasons, selectedSeasonKey) {
        seasons.firstOrNull { it.metadata.ratingKey == selectedSeasonKey } ?: seasons.firstOrNull()
    }
    val panelEpisode: PlexMetadataDto? = remember(panelEpisodeKey, seasons, state.onDeckEpisode, state.entryEpisode, state.mutationState) {
        val key = panelEpisodeKey ?: return@remember null
        for (season in seasons) {
            season.episodes.firstOrNull { it.ratingKey == key }?.let { return@remember it }
        }
        state.onDeckEpisode?.takeIf { it.ratingKey == key }
            ?.let { applyWatchedOverlayToMetadata(it, state.mutationState) }
            ?: state.entryEpisode?.takeIf { it.ratingKey == key }
                ?.let { applyWatchedOverlayToMetadata(it, state.mutationState) }
    }

    // Active tab management (omit empty tabs; normalize synchronously so frame 1 is always valid)
    val tabs = remember(isShow, state.isLoadingEpisodes, state.episodesError, seasons.size, state.related.size, metadata) {
        availableTitleTabs(
            isShow = isShow,
            episodesLoading = state.isLoadingEpisodes,
            hasSeasons = seasons.isNotEmpty(),
            episodesError = state.episodesError,
            hasRelated = state.related.isNotEmpty(),
            hasCastOrCrew = metadata != null &&
                (metadata.roles.isNotEmpty() || metadata.directors.isNotEmpty() || metadata.writers.isNotEmpty()),
            hasDetails = hasDetailsMetadata(metadata),
        )
    }
    var userPickedTab by rememberSaveable { mutableStateOf(false) }
    var activeTab by rememberSaveable { mutableStateOf(if (isShow) TitleTab.Episodes else TitleTab.MoreLikeThis) }
    val effectiveTab = resolveEffectiveActiveTab(activeTab, tabs, userPickedTab)
    LaunchedEffect(tabs) {
        if (tabs.isNotEmpty() && activeTab !in tabs) userPickedTab = false
    }

    // Focus requesters (T2 D-pad: actions, then the tab strip, then into the pane)
    val primaryFocus = remember { FocusRequester() }
    val trailerFocus = remember { FocusRequester() }
    val moreFocus = remember { FocusRequester() }
    val tabRowFocus = remember { FocusRequester() }
    val episodeAnchorFocus = remember { FocusRequester() }
    val seasonChipFocus = remember { FocusRequester() }
    val relatedAnchorFocus = remember { FocusRequester() }
    val castAnchorFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    var inContentZone by remember { mutableStateOf(false) }
    var hasInitialFocus by remember { mutableStateOf(false) }

    val anyOverlayOpen = showMoreMenu || optionsEpisode != null ||
        panelEpisode != null || confirmPlan != null || showTrailerOverlay

    // Back from the tabs or the pane focuses the primary; nothing moves (the hero never scrolls).
    BackHandler(enabled = inContentZone && !anyOverlayOpen) {
        inContentZone = false
        runCatching { primaryFocus.requestFocus() }
    }

    // Focus primary action once header publishes (never steal focus if user already moved)
    LaunchedEffect(metadata?.ratingKey) {
        if (metadata != null && !hasInitialFocus) {
            hasInitialFocus = true
            runCatching { primaryFocus.requestFocus() }
        }
    }

    // Resolve artwork & backdrop preview (stopped when trailer overlay, modal, or content zone is active)
    val displayTitle = metadata?.title ?: effectiveSeed?.title.orEmpty()
    val displayLogoPath = metadata?.clearLogoPath ?: effectiveSeed?.logoPath
    val displayLogoUrl = remember(displayLogoPath, server) { titleLogoUrl(server, displayLogoPath) }
    val displayArtPath = resolveBackdropPath(
        artPath = metadata?.art,
        seedArtPath = effectiveSeed?.artPath,
        posterPath = metadata?.thumb ?: metadata?.grandparentThumb,
        seedPosterPath = effectiveSeed?.posterPath,
    )
    val item = remember(metadata) { metadata?.toMediaItem() }
    val previewActive = !anyOverlayOpen && !inContentZone
    val previewTarget = remember(item, previewActive) {
        if (previewActive) item?.trailerTarget() else null
    }
    val trailerPreview = rememberTrailerPlayer(
        app = app,
        server = server,
        target = previewTarget,
        focusKey = if (previewActive) item?.ratingKey else null,
    )

    val showToastFor: (String, Boolean, Boolean) -> Unit = { msg, undoable, assertive ->
        if (undoable) {
            toast.show(text = msg, actionLabel = Vocabulary.UNDO, onAction = { viewModel.undoPendingMutation() })
        } else {
            toast.show(text = msg, assertive = assertive)
        }
    }
    val focusAnchoredEpisode: () -> Unit = {
        if (!episodeAnchorRef.requestFocus()) {
            runCatching { episodeAnchorFocus.requestFocus() }
        }
    }
    val focusSeasonChips: () -> Unit = {
        userPickedTab = true
        activeTab = TitleTab.Episodes
        scope.launch {
            delay((PlexMotion.SwapOut + 60).toLong())
            if (!runCatching { seasonChipFocus.requestFocus() }.getOrDefault(false)) {
                focusAnchoredEpisode()
            }
        }
    }

    // Where the More menu pops from (its button's lower-left corner, in this screen's space).
    val menuAnchor = remember { MoreMenuAnchorRef() }

    Box(
        Modifier
            .fillMaxSize()
            .onGloballyPositioned { menuAnchor.screenOrigin = it.positionInWindow() },
    ) {
        if (displayArtPath == null) {
            TitleAmbientBackdrop()
        }
        PlexBackdrop(displayArtPath, server, Modifier.fillMaxSize(), trailer = trailerPreview)

        // Movie data feeds the hero actions and the More menu.
        val movieOffset = if (!isShow) (metadata?.viewOffset ?: 0L).coerceAtLeast(0L) else 0L
        val movieDuration = if (!isShow) (metadata?.duration ?: 0L).coerceAtLeast(0L) else 0L
        val movieInProgress = !isShow && movieOffset > 0L && (movieDuration <= 0L || movieOffset < movieDuration)

        if (metadata == null && effectiveSeed == null && state.error != null) {
            // Hard failure with no seed
            TitleErrorView(
                message = state.error!!,
                retryFocus = retryFocus,
                onRetry = viewModel::refresh,
            )
        } else {
            val showActionCtx = remember(metadata, seasons, state.onDeckEpisode, state.mutationState) {
                if (metadata != null && metadata.isShow) {
                    deriveShowActionContext(
                        metadata = metadata,
                        seasons = seasons,
                        onDeckEpisode = state.onDeckEpisode,
                        mutations = state.mutationState,
                        seasonsAlreadyOverlaid = true,
                    )
                } else {
                    null
                }
            }
            val ratings = remember(metadata) { extractTitleRatings(metadata) }
            val mediaBadges = remember(metadata, showActionCtx?.targetEpisode, seasons) {
                val fallbackEp = showActionCtx?.targetEpisode ?: seasons.firstOrNull()?.episodes?.firstOrNull()
                extractTitleMediaBadges(metadata, fallbackEp)
            }
            val genres = remember(metadata) {
                metadata?.genres?.map { it.tag }?.filter { it.isNotBlank() }?.take(3).orEmpty()
            }
            val durationOrSeasons = remember(isShow, seasons, metadata) {
                if (isShow) {
                    val count = seasons.count { it.metadata.index != 0 }.takeIf { it > 0 }
                        ?: metadata?.childCount
                    count?.let { formatCount(it, "season", "seasons") }
                } else {
                    formatRuntime(metadata?.duration ?: 0L)
                }
            }
            val detailRows = remember(metadata) { titleDetailRows(metadata) }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = PlexDimensions.SafeTop),
            ) {
                // Band 1: the hero. Fixed in the top half; it never scrolls.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PlexDimensions.SafeHorizontal),
                ) {
                    TitleHeroTitle(title = displayTitle, logoUrl = displayLogoUrl, logoKnown = metadata != null, compact = isShow)

                    Spacer(Modifier.height(6.dp))

                    DetailMetaRow(
                        year = metadata?.year ?: effectiveSeed?.year,
                        contentRating = metadata?.contentRating,
                        durationOrSeasons = durationOrSeasons,
                        genres = genres,
                    )

                    if (ratings.isNotEmpty() || mediaBadges.isNotEmpty()) {
                        Spacer(Modifier.height(5.dp))
                        BadgesRow(ratings = ratings, contentRating = null, mediaBadges = mediaBadges)
                    } else if (metadata == null) {
                        Spacer(Modifier.height(27.dp))
                    }

                    // Movies: two lines of synopsis. Shows: the hero is a strip; episode rows carry the text.
                    if (!isShow) {
                        Spacer(Modifier.height(7.dp))
                        val summaryText = (metadata?.summary ?: effectiveSeed?.summary).orEmpty().trim()
                        Text(
                            text = summaryText,
                            style = MaterialTheme.typography.bodyLarge,
                            color = PlexColors.TextSoft,
                            maxLines = 2,
                            minLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(0.56f),
                        )
                    }

                    Spacer(Modifier.height(10.dp))

                    // Action row: one primary, then icon secondaries (skeleton after 150 ms; zero layout jump)
                    if (metadata == null) {
                        Box(modifier = Modifier.height(PlexDimensions.ControlHeightLarge), contentAlignment = Alignment.CenterStart) {
                            SkeletonGroup(delayMs = 150L) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SkeletonBlock(172.dp, PlexDimensions.ControlHeight, radius = PlexDimensions.RadiusControl)
                                    repeat(3) {
                                        SkeletonBlock(PlexDimensions.ControlHeight, PlexDimensions.ControlHeight, radius = PlexDimensions.ControlHeight / 2)
                                    }
                                }
                            }
                        }
                    } else {
                        val discoverKey = item?.discoverRatingKey
                        val membership = state.membershipFor(discoverKey)
                        val movieRemainingMs = if (movieInProgress && movieDuration > movieOffset) movieDuration - movieOffset else 0L

                        val primaryTargetKey = if (isShow) showActionCtx?.targetEpisode?.ratingKey else metadata.ratingKey
                        val primaryLabel = if (isShow) {
                            showActionCtx?.buttonLabel ?: Vocabulary.PLAY
                        } else {
                            moviePrimaryAction(movieInProgress)
                        }
                        val primarySublabel = if (isShow) {
                            showActionCtx?.buttonSublabel
                        } else if (movieInProgress && movieRemainingMs > 0L) {
                            formatTimeLeft(movieRemainingMs)
                        } else {
                            formatRuntime(movieDuration)
                        }
                        val primaryProgress = if (isShow) {
                            showActionCtx?.progressFraction
                        } else if (movieInProgress && movieDuration > 0L) {
                            (movieOffset.toFloat() / movieDuration.toFloat()).coerceIn(0f, 1f)
                        } else {
                            null
                        }
                        val hasTabs = tabs.isNotEmpty()
                        val downFromActions = remember(hasTabs, tabRowFocus) {
                            if (hasTabs) Modifier.focusProperties { down = tabRowFocus } else Modifier
                        }

                        Row(
                            modifier = Modifier
                                .onFocusChanged { if (it.hasFocus) inContentZone = false }
                                .focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (primaryTargetKey != null) {
                                KitButton(
                                    label = primaryLabel,
                                    sublabel = primarySublabel,
                                    icon = KitIcons.Play,
                                    variant = KitButtonVariant.Primary,
                                    progressFraction = primaryProgress,
                                    modifier = Modifier
                                        .focusRequester(primaryFocus)
                                        .onFocusChanged { focusedPlaybackKey.value = primaryTargetKey.takeIf { _ -> it.isFocused } }
                                        .then(downFromActions),
                                    onClick = {
                                        playWithCancel(
                                            PlayRequest(
                                                primaryTargetKey,
                                                fromStart = showActionCtx?.restartingShow == true,
                                            ),
                                        )
                                    },
                                )
                            }

                            if (discoverKey != null) {
                                TitleIconAction(
                                    icon = TitleIcons.Trailer,
                                    label = TitleCopy.TRAILER,
                                    modifier = Modifier
                                        .focusRequester(trailerFocus)
                                        .then(if (primaryTargetKey == null) Modifier.focusRequester(primaryFocus) else Modifier)
                                        .then(downFromActions),
                                    onClick = {
                                        trailerPreview.controller.release()
                                        showTrailerOverlay = true
                                    },
                                )

                                val isSaved = membership == Membership.Member
                                TitleIconAction(
                                    icon = if (isSaved) KitIcons.Check else KitIcons.Plus,
                                    label = if (isSaved) TitleCopy.SAVED else TitleCopy.ADD_TO_WATCHLIST,
                                    enabled = !(state.isUpdatingWatchlist || membership == Membership.Unknown),
                                    modifier = downFromActions,
                                    onClick = { viewModel.toggleWatchlist(showToastFor) },
                                )
                            }

                            TitleIconAction(
                                icon = KitIcons.More,
                                label = TitleCopy.MORE,
                                modifier = Modifier
                                    .focusRequester(moreFocus)
                                    .then(if (primaryTargetKey == null && discoverKey == null) Modifier.focusRequester(primaryFocus) else Modifier)
                                    .onGloballyPositioned {
                                        val b = it.boundsInWindow()
                                        menuAnchor.moreAnchor = Offset(b.left, b.bottom)
                                    }
                                    .then(downFromActions),
                                onClick = { showMoreMenu = true },
                            )

                            // Shows: what the primary will play, beside the actions (T2 f5).
                            if (isShow) {
                                showActionCtx?.headingLine?.let { heading ->
                                    Text(
                                        text = heading,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = PlexColors.TextSoft,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(start = 6.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Bulk mark progress (when executing scoped Season/Show writes)
                    state.bulkMarkProgress?.let { progress ->
                        Spacer(Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PlexSpinner(size = 14.dp, strokeWidth = 2.dp, contentDescription = "Updating")
                            val verb = if (progress.watched) "watched" else "unwatched"
                            Text(
                                text = "Marking ${progress.completed} of ${progress.total} $verb…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = PlexColors.TextMutedAA,
                            )
                        }
                    }

                    if (state.error != null) {
                        Spacer(Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(state.error!!, style = MaterialTheme.typography.bodyMedium, color = PlexColors.TextMutedAA)
                            KitButton(label = Vocabulary.RETRY, variant = KitButtonVariant.Ghost, onClick = viewModel::refresh)
                        }
                    }
                }

                Spacer(Modifier.height(if (isShow) 10.dp else 14.dp))

                if (tabs.isNotEmpty()) {
                    // Band 2: the tab strip. Band 3: the pane that switches with it.
                    TitleTabStrip(
                        tabs = tabs,
                        activeTab = effectiveTab,
                        upToActions = primaryFocus,
                        downToContent = when (effectiveTab) {
                            TitleTab.Episodes -> if (seasons.size > 1) seasonChipFocus else episodeAnchorFocus
                            TitleTab.MoreLikeThis -> relatedAnchorFocus
                            TitleTab.CastAndCrew -> if (metadata?.roles?.isNotEmpty() == true) castAnchorFocus else null
                            TitleTab.Details -> null
                        },
                        activeTabFocus = tabRowFocus,
                        onSelectTab = { tab ->
                            userPickedTab = true
                            activeTab = tab
                        },
                        onFocused = { inContentZone = true },
                    )

                    TitlePaneSwitch(
                        target = effectiveTab,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    ) { tab ->
                        when (tab) {
                            TitleTab.Episodes -> EpisodesPane(
                                seasons = seasons,
                                selectedSeasonKey = currentSeason?.metadata?.ratingKey,
                                anchorRef = episodeAnchorRef,
                                landingScrollVersion = landingScrollVersion,
                                upNextKey = showActionCtx?.targetEpisode?.ratingKey,
                                isLoading = state.isLoadingEpisodes,
                                error = state.episodesError,
                                server = server,
                                upToTabs = tabRowFocus,
                                anchorFocus = episodeAnchorFocus,
                                seasonChipFocus = seasonChipFocus,
                                onSelectSeason = { seasonKey ->
                                    selectedSeasonKey = seasonKey
                                    val nextSeason = seasons.firstOrNull { it.metadata.ratingKey == seasonKey }
                                    if (nextSeason != null) {
                                        episodeAnchorRef.key = pickSeasonAnchorEpisode(
                                            nextSeason,
                                            rememberedEpisodeBySeason[seasonKey],
                                        )?.ratingKey
                                    }
                                },
                                onFocusEpisode = { ep ->
                                    episodeAnchorRef.key = ep.ratingKey
                                    currentSeason?.metadata?.ratingKey?.let { sKey ->
                                        rememberedEpisodeBySeason[sKey] = ep.ratingKey
                                    }
                                },
                                onPlay = playWithCancel,
                                onEpisodeOptions = { ep, longPress -> optionsEpisode = ep to longPress },
                                onRetry = viewModel::retryEpisodes,
                                onZoneFocused = { inContentZone = true },
                            )

                            TitleTab.MoreLikeThis -> MoreLikeThisPane(
                                items = remember(state.related, mutationState) { applyMutationOverlay(state.related, mutationState) },
                                server = server,
                                upToTabs = tabRowFocus,
                                firstItemFocus = relatedAnchorFocus,
                                onOpen = onOpen,
                                onZoneFocused = { inContentZone = true },
                                onOptions = showTitleSheet,
                                held = heldPoster,
                            )

                            TitleTab.CastAndCrew -> CastPane(
                                metadata = metadata,
                                server = server,
                                upToTabs = tabRowFocus,
                                firstCastFocus = castAnchorFocus,
                                moreWithName = state.moreWithActorName,
                                moreWithId = state.moreWithActorId,
                                moreWithCheckedId = state.moreWithCheckedId,
                                moreWithItems = state.moreWithItems,
                                onRequestMoreWith = viewModel::loadMoreWithActor,
                                onNothingMoreWith = { name -> toast.show(TitleCopy.nothingMoreWith(name)) },
                                onOpen = onOpen,
                                onZoneFocused = { inContentZone = true },
                                onOptions = showTitleSheet,
                                held = heldPoster,
                            )

                            TitleTab.Details -> DetailsPane(
                                rows = detailRows,
                                lead = if (isShow) metadata?.summary?.trim() else metadata?.tagline?.trim(),
                                leadLines = if (isShow) 3 else 1,
                            )
                        }
                    }
                }
            }
        }

        // More menu: built only when opened; positioned from non-state coordinates.
        if (metadata != null && showMoreMenu) {
            val moreOptions = remember(
                metadata,
                isShow,
                seasons,
                currentSeason,
                state.episodesLoaded,
                state.bulkMarkProgress,
                movieInProgress,
            ) {
                buildMoreOptions(
                    metadata = metadata,
                    isShow = isShow,
                    seasons = seasons,
                    currentSeason = currentSeason,
                    episodesLoaded = state.episodesLoaded,
                    bulkBusy = state.bulkMarkProgress != null,
                    movieInProgress = movieInProgress,
                    onStartOverMovie = {
                        showMoreMenu = false
                        playWithCancel(PlayRequest(metadata.ratingKey, fromStart = true))
                    },
                    onMarkMovieWatched = { targetWatched ->
                        showMoreMenu = false
                        runCatching { moreFocus.requestFocus() }
                        val verb = if (targetWatched) "watched" else "unwatched"
                        viewModel.enqueueWatched(
                            targetKey = metadata.ratingKey,
                            watched = targetWatched,
                            toastLabel = "Marked $verb",
                            onQueued = { msg ->
                                toast.show(
                                    text = msg,
                                    actionLabel = Vocabulary.UNDO,
                                    onAction = { viewModel.undoPendingMutation() },
                                )
                            },
                            onError = { err -> toast.show(err, assertive = true) },
                        )
                    },
                    onRequestScopedMark = { plan ->
                        showMoreMenu = false
                        confirmPlan = plan
                    },
                    onPlayFromS1E1 = { firstEpKey ->
                        showMoreMenu = false
                        playWithCancel(PlayRequest(firstEpKey, fromStart = true))
                    },
                    onGoToSeason = {
                        showMoreMenu = false
                        focusSeasonChips()
                    },
                )
            }
            val density = LocalDensity.current
            TitleMoreMenu(
                open = true,
                options = moreOptions,
                onDismiss = {
                    showMoreMenu = false
                    scope.launch { runCatching { moreFocus.requestFocus() } }
                },
                modifier = Modifier.offset {
                    val gap = with(density) { 8.dp.roundToPx() }
                    IntOffset(
                        (menuAnchor.moreAnchor.x - menuAnchor.screenOrigin.x).roundToInt(),
                        (menuAnchor.moreAnchor.y - menuAnchor.screenOrigin.y).roundToInt() + gap,
                    )
                },
            )
        }

        // Episode options sheet (Hold OK / Menu)
        val epOptTarget = optionsEpisode?.first
        val epOptLongPress = optionsEpisode?.second == true
        OptionsSheet(
            open = epOptTarget != null,
            title = epOptTarget?.let { ep ->
                formatEpisodeCode(ep.parentIndex, ep.index)?.let { "$it · ${ep.title}" } ?: ep.title
            }.orEmpty(),
            subtitle = metadata?.title,
            openedByLongPress = epOptLongPress,
            options = if (epOptTarget == null) emptyList() else listOf(
                // Same words as the shared title sheet (R5-HOLD); episodes keep their own panel rows.
                OptionItem(
                    id = "play",
                    label = if ((epOptTarget.viewOffset ?: 0L) > 0L) TitleActionsCopy.RESUME else TitleActionsCopy.PLAY,
                    icon = KitIcons.Play,
                    onClick = {
                        optionsEpisode = null
                        playWithCancel(PlayRequest(epOptTarget.ratingKey))
                    },
                ),
                OptionItem(
                    id = "details",
                    label = "Details",
                    icon = KitIcons.Info,
                    onClick = {
                        optionsEpisode = null
                        panelEpisodeKey = epOptTarget.ratingKey
                    },
                ),
                OptionItem(
                    id = "start_over",
                    label = Vocabulary.START_OVER,
                    icon = KitIcons.StartOver,
                    onClick = {
                        optionsEpisode = null
                        playWithCancel(PlayRequest(epOptTarget.ratingKey, fromStart = true))
                    },
                ),
                OptionItem(
                    id = "watched",
                    label = if (epOptTarget.isWatched) TitleActionsCopy.MARK_UNWATCHED else TitleActionsCopy.MARK_WATCHED,
                    icon = KitIcons.Check,
                    onClick = {
                        optionsEpisode = null
                        scope.launch { focusAnchoredEpisode() }
                        val nextWatched = !epOptTarget.isWatched
                        val code = formatEpisodeCode(epOptTarget.parentIndex, epOptTarget.index) ?: epOptTarget.title
                        val verb = if (nextWatched) "watched" else "unwatched"
                        viewModel.enqueueWatched(
                            targetKey = epOptTarget.ratingKey,
                            watched = nextWatched,
                            toastLabel = "Marked $code $verb",
                            onQueued = { msg ->
                                toast.show(
                                    text = msg,
                                    actionLabel = Vocabulary.UNDO,
                                    onAction = { viewModel.undoPendingMutation() },
                                )
                            },
                            onError = { err -> toast.show(err, assertive = true) },
                        )
                    },
                ),
            ) + if (seasons.size > 1) {
                listOf(
                    OptionItem(
                        id = "go_to_season",
                        label = "Go to season",
                        icon = KitIcons.Episodes,
                        onClick = {
                            optionsEpisode = null
                            focusSeasonChips()
                        },
                    ),
                )
            } else {
                emptyList()
            },
            onDismiss = {
                optionsEpisode = null
                scope.launch { focusAnchoredEpisode() }
            },
        )

        // Episode Details side panel; closing it returns focus to the row that opened it.
        EpisodePanel(
            episode = panelEpisode,
            open = panelEpisodeKey != null,
            error = state.entryEpisodeError.takeIf { panelEpisodeKey == state.resolvedEntry.episodeKey?.trim() },
            onRetry = viewModel::retryEntryEpisode,
            showTitle = metadata?.title.orEmpty(),
            server = server,
            onDismiss = {
                panelEpisodeKey = null
                scope.launch {
                    withFrameNanos { }
                    if (inContentZone) {
                        if (!episodeAnchorRef.requestFocus() &&
                            !runCatching { episodeAnchorFocus.requestFocus() }.getOrDefault(false)
                        ) {
                            runCatching { primaryFocus.requestFocus() }
                        }
                    } else {
                        runCatching { primaryFocus.requestFocus() }
                    }
                }
            },
            onPlay = playWithCancel,
            onToggleWatched = { ep, targetWatched ->
                val code = formatEpisodeCode(ep.parentIndex, ep.index) ?: ep.title
                val verb = if (targetWatched) "watched" else "unwatched"
                viewModel.enqueueWatched(
                    targetKey = ep.ratingKey,
                    watched = targetWatched,
                    toastLabel = "Marked $code $verb",
                    onQueued = { msg ->
                        toast.show(
                            text = msg,
                            actionLabel = Vocabulary.UNDO,
                            onAction = { viewModel.undoPendingMutation() },
                        )
                    },
                    onError = { err -> toast.show(err, assertive = true) },
                )
            },
        )

        // Scoped Season / Show Mark confirmation dialog (Cancel focused initially)
        ConfirmDialog(
            open = confirmPlan != null,
            title = confirmPlan?.confirmTitle.orEmpty(),
            body = confirmPlan?.confirmBody.orEmpty(),
            confirmLabel = confirmPlan?.confirmActionLabel.orEmpty(),
            onCancel = {
                confirmPlan = null
                scope.launch { runCatching { moreFocus.requestFocus() } }
            },
            onConfirm = {
                val plan = confirmPlan ?: return@ConfirmDialog
                confirmPlan = null
                viewModel.executeScopedMark(plan) { msg, assertive ->
                    toast.show(text = msg, assertive = assertive)
                }
                scope.launch { runCatching { primaryFocus.requestFocus() } }
            },
        )

        // Full-screen unmuted Trailer overlay
        if (showTrailerOverlay) {
            TrailerOverlay(
                app = app,
                title = displayTitle,
                discoverId = item?.discoverRatingKey,
                onDismiss = {
                    showTrailerOverlay = false
                    scope.launch {
                        delay(40L)
                        runCatching { trailerFocus.requestFocus() }
                    }
                },
            )
        }

        TitleActionsSheet(
            target = titleSheet?.let { TitleActionTarget(it) },
            onClose = { titleSheet = null },
            catalog = app.catalogRepository,
            onOpen = onOpen,
            onPlay = playWithCancel,
            runner = titleActions,
            restoreFocus = { heldPoster.restore() },
        )

        // Top-centre ToastHost; a focused Undo returns to the held poster.
        ToastHost(controller = toast, onFocusReleased = { heldPoster.restore() })
    }
}

private fun buildMoreOptions(
    metadata: PlexMetadataDto,
    isShow: Boolean,
    seasons: List<PlexSeason>,
    currentSeason: PlexSeason?,
    episodesLoaded: Boolean,
    bulkBusy: Boolean,
    movieInProgress: Boolean,
    onStartOverMovie: () -> Unit,
    onMarkMovieWatched: (Boolean) -> Unit,
    onRequestScopedMark: (ScopedMarkPlan) -> Unit,
    onPlayFromS1E1: (String) -> Unit,
    onGoToSeason: () -> Unit,
): List<OptionItem> {
    if (!isShow) {
        val nextWatched = !metadata.isWatched
        val startOver = if (movieInProgress) {
            listOf(
                OptionItem(
                    id = "start_over",
                    label = Vocabulary.START_OVER,
                    icon = KitIcons.StartOver,
                    onClick = onStartOverMovie,
                ),
            )
        } else {
            emptyList()
        }
        return startOver + listOf(
            OptionItem(
                id = "movie_watched",
                label = if (metadata.isWatched) "Mark unwatched" else "Mark watched",
                icon = KitIcons.Check,
                onClick = { onMarkMovieWatched(nextWatched) },
            ),
        )
    }

    val options = mutableListOf<OptionItem>()
    if (!episodesLoaded) {
        options.add(
            OptionItem(
                id = "loading_scope",
                label = "Mark season watched",
                sublabel = "Loading episodes…",
                icon = KitIcons.Check,
                enabled = false,
                onClick = {},
            ),
        )
        options.add(
            OptionItem(
                id = "loading_show",
                label = "Mark show watched",
                sublabel = "Loading episodes…",
                icon = KitIcons.Check,
                enabled = false,
                onClick = {},
            ),
        )
    } else {
        if (currentSeason != null) {
            val seasonLabel = seasonDisplayName(currentSeason)
            val seasonComplete = currentSeason.episodes.isNotEmpty() && currentSeason.episodes.all { it.isWatched }
            val seasonPlan = buildScopedMarkPlan(
                kind = ScopedMarkKind.Season,
                scopeLabel = seasonLabel,
                showTitle = metadata.title,
                scopeEpisodes = currentSeason.episodes,
                targetWatched = !seasonComplete,
            )
            if (seasonPlan != null) {
                options.add(
                    OptionItem(
                        id = "mark_season",
                        label = if (seasonComplete) "Mark $seasonLabel unwatched" else "Mark $seasonLabel watched",
                        sublabel = formatCount(seasonPlan.episodesToWrite.size, "episode", "episodes"),
                        icon = KitIcons.Check,
                        enabled = !bulkBusy,
                        onClick = { onRequestScopedMark(seasonPlan) },
                    ),
                )
            }
        }

        val allEpisodes = seasons.flatMap { it.episodes }
        val showComplete = allEpisodes.isNotEmpty() && allEpisodes.all { it.isWatched }
        val showPlan = buildScopedMarkPlan(
            kind = ScopedMarkKind.Show,
            scopeLabel = metadata.title,
            showTitle = metadata.title,
            scopeEpisodes = allEpisodes,
            targetWatched = !showComplete,
        )
        if (showPlan != null) {
            options.add(
                OptionItem(
                    id = "mark_show",
                    label = if (showComplete) "Mark show unwatched" else "Mark show watched",
                    sublabel = formatCount(showPlan.episodesToWrite.size, "episode", "episodes"),
                    icon = KitIcons.Check,
                    enabled = !bulkBusy,
                    onClick = { onRequestScopedMark(showPlan) },
                ),
            )
        }

        val regularSeasons = seasons.filter { it.metadata.index != 0 }.ifEmpty { seasons }
        val firstEpisode = regularSeasons.firstOrNull()?.episodes?.firstOrNull()
        if (firstEpisode != null) {
            val code = formatEpisodeCode(firstEpisode.parentIndex, firstEpisode.index) ?: "S1 E1"
            options.add(
                OptionItem(
                    id = "play_s1e1",
                    label = "Play from $code",
                    icon = KitIcons.StartOver,
                    onClick = { onPlayFromS1E1(firstEpisode.ratingKey) },
                ),
            )
        }

        if (seasons.size > 1) {
            options.add(
                OptionItem(
                    id = "go_to_season",
                    label = "Go to season",
                    icon = KitIcons.Episodes,
                    onClick = onGoToSeason,
                ),
            )
        }
    }
    return options
}

@Composable
internal fun TitleHeroTitle(
    title: String,
    logoUrl: String?,
    logoKnown: Boolean,
    compact: Boolean = false,
) {
    TitleArt(
        title = title,
        logoUrl = logoUrl,
        logoKnown = logoKnown,
        timeoutMs = TitlePageLogoTimeoutMs,
        maxWidth = 360.dp,
        maxHeight = if (compact) 46.dp else 58.dp,
        textStyle = TitleHeroTextStyle,
        maxLines = 2,
        imageWidthPx = TitleLogoWidth,
        imageHeightPx = TitleLogoHeight,
    )
}

/** Matches Home's warmed clearLogo dimensions (420x126) so logos hit Coil's RAM cache on Frame 0. */
internal const val TitleLogoWidth = HomeLogoWidth
internal const val TitleLogoHeight = HomeLogoHeight

/** The Detail and Title page logo at Home's warmed size; the slot fits it, never crops. */
internal fun titleLogoUrl(server: SelectedServer, path: String?): String? =
    buildTranscodePhotoUrl(server.baseUrl, path, server.accessToken, TitleLogoWidth, TitleLogoHeight)

/**
 * Ambient warm-charcoal radial gradient behind PlexBackdrop when a title has no fanart or poster,
 * cached in [drawWithCache] so it allocates zero [Brush] instances per draw pass.
 */
@Composable
internal fun TitleAmbientBackdrop(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val brush = Brush.radialGradient(
                    0.0f to Color(0x524A2D24),
                    0.46f to Color(0x881D212C),
                    1.0f to PlexColors.Background,
                    center = Offset(1450f, 180f),
                    radius = 1280f,
                )
                onDrawBehind { drawRect(brush) }
            },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DetailMetaRow(
    year: Int?,
    contentRating: String?,
    durationOrSeasons: String?,
    genres: List<String>,
) {
    val cleanYear = year?.takeIf { it > 0 }?.toString()
    val cleanRating = contentRating?.trim()?.takeIf { it.isNotEmpty() }
    val genreText = genres.takeIf { it.isNotEmpty() }?.joinToString(", ")

    val hasAny = cleanYear != null || cleanRating != null || durationOrSeasons != null || genreText != null
    if (!hasAny) return

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        var needsDot = false
        cleanYear?.let { y ->
            Text(y, style = MaterialTheme.typography.bodyMedium, color = PlexColors.TextMutedAA)
            needsDot = true
        }
        cleanRating?.let { r ->
            if (needsDot) Text("·", style = MaterialTheme.typography.bodyMedium, color = PlexColors.TextMuted)
            BadgePill(text = r, soft = false)
            needsDot = true
        }
        durationOrSeasons?.let { d ->
            if (needsDot) Text("·", style = MaterialTheme.typography.bodyMedium, color = PlexColors.TextMuted)
            Text(d, style = MaterialTheme.typography.bodyMedium, color = PlexColors.TextMutedAA)
            needsDot = true
        }
        genreText?.let { g ->
            if (needsDot) Text("·", style = MaterialTheme.typography.bodyMedium, color = PlexColors.TextMuted)
            Text(
                g,
                style = MaterialTheme.typography.bodyMedium,
                color = PlexColors.TextMutedAA,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun TitleErrorView(
    message: String,
    retryFocus: FocusRequester,
    onRetry: () -> Unit,
) {
    LaunchedEffect(message) { runCatching { retryFocus.requestFocus() } }
    Box(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(horizontal = PlexDimensions.SafeHorizontal),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(message, style = MaterialTheme.typography.bodyLarge, color = PlexColors.TextPrimary)
            KitButton(
                label = Vocabulary.RETRY,
                variant = KitButtonVariant.Primary,
                modifier = Modifier.focusRequester(retryFocus),
                onClick = onRetry,
            )
        }
    }
}

/**
 * Retained for cross-package compatibility with BrowseScreen (S3), SearchScreen (S5),
 * and PlayerSettingsPanel (S1).
 */
@Composable
internal fun DetailAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    compact: Boolean = false,
    @DrawableRes icon: Int? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val shape = KitGlass.Shape
    val container = if (highlighted) PlexColors.TextPrimary else PlexColors.GlassFill
    val textColor = if (highlighted) PlexColors.Background else PlexColors.TextPrimary
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier.plexFocus(FocusKind.Button, interactionSource),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = textColor,
            focusedContainerColor = PlexColors.TextPrimary,
            focusedContentColor = PlexColors.Background,
            pressedContainerColor = PlexColors.TextPrimary,
            pressedContentColor = PlexColors.Background,
        ),
        border = KitGlass.border(edge = if (highlighted) Color.Transparent else PlexColors.GlassEdge),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = if (compact) 16.dp else 24.dp, vertical = if (compact) 8.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val color = LocalContentColor.current
            icon?.let { Icon(painterResource(it), contentDescription = null, tint = color, modifier = Modifier.size(16.dp)) }
            Text(label, style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge, color = color)
        }
    }
}
