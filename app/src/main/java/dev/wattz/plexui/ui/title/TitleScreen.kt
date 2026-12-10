package dev.wattz.plexui.ui.title

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.LibraryMutation
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.Membership
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.TrailerTarget
import dev.wattz.plexui.ui.EntrySeeds
import dev.wattz.plexui.ui.browse.requestFocusReliably
import dev.wattz.plexui.ui.detail.CastPane
import dev.wattz.plexui.ui.detail.DetailMetaRow
import dev.wattz.plexui.ui.detail.DetailsPane
import dev.wattz.plexui.ui.detail.MoreLikeThisPane
import dev.wattz.plexui.ui.detail.MoreMenuAnchorRef
import dev.wattz.plexui.ui.detail.TitleAmbientBackdrop
import dev.wattz.plexui.ui.detail.TitleCopy
import dev.wattz.plexui.ui.detail.TitleErrorView
import dev.wattz.plexui.ui.detail.TitleHeroTitle
import dev.wattz.plexui.ui.detail.TitleIconAction
import dev.wattz.plexui.ui.detail.TitleIcons
import dev.wattz.plexui.ui.detail.TitleMoreMenu
import dev.wattz.plexui.ui.detail.TitlePaneSwitch
import dev.wattz.plexui.ui.detail.TitleTab
import dev.wattz.plexui.ui.detail.TitleTabStrip
import dev.wattz.plexui.ui.detail.TrailerOverlay
import dev.wattz.plexui.ui.detail.availableTitleTabs
import dev.wattz.plexui.ui.detail.extractTitleRatings
import dev.wattz.plexui.ui.detail.hasDetailsMetadata
import dev.wattz.plexui.ui.detail.resolveBackdropPath
import dev.wattz.plexui.ui.detail.resolveEffectiveActiveTab
import dev.wattz.plexui.ui.detail.titleDetailRows
import dev.wattz.plexui.ui.detail.titleLogoUrl
import dev.wattz.plexui.ui.kit.AvailabilityDisplayState
import dev.wattz.plexui.ui.kit.BadgesRow
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.PlexSpinner
import dev.wattz.plexui.ui.kit.SkeletonBlock
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.kit.TitleActionTarget
import dev.wattz.plexui.ui.kit.TitleActionsSheet
import dev.wattz.plexui.ui.kit.ToastHost
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.availabilityLabel
import dev.wattz.plexui.ui.kit.formatRuntime
import dev.wattz.plexui.ui.kit.rememberHeldCardFocus
import dev.wattz.plexui.ui.kit.rememberTitleActionRunner
import dev.wattz.plexui.ui.kit.rememberToastController
import dev.wattz.plexui.ui.kit.saveActionLabel
import dev.wattz.plexui.ui.theme.PlexBackdrop
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.rememberTrailerPlayer
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val AvailabilityPillShape = RoundedCornerShape(999.dp)
private val AvailabilityPillTextColor = Color(0xFFCFCBC1)

/**
 * Catalog-only title page (2A.6, CONCEPT 4.6 & 4.7).
 * Seeds immediately from EntrySeeds, resolves availability in place without blocking,
 * and reads/writes Watchlist exclusively through WatchlistStore.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun TitleScreen(
    app: PlexUiApp,
    server: SelectedServer,
    discoverKey: String,
    onOpen: (MediaItem) -> Unit,
    onOpenLibraryItem: (String) -> Unit,
) {
    val seed = remember(discoverKey) { EntrySeeds.peek(discoverKey) }
    val model = viewModel(key = "title/${server.id}/$discoverKey") {
        TitleViewModel(app, discoverKey, seed)
    }
    val state by model.uiState.collectAsStateWithLifecycle()
    val toast = rememberToastController()
    val scope = rememberCoroutineScope()
    // Hold OK on a More like this poster opens the shared title sheet (R5-HOLD).
    var titleSheet by remember { mutableStateOf<MediaItem?>(null) }
    val heldPoster = rememberHeldCardFocus()
    val showTitleSheet = remember { { item: MediaItem -> titleSheet = item } }
    val titleActions = rememberTitleActionRunner(app.catalogRepository, toast)

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.refreshOnResume() }
    LaunchedEffect(state.libraryKey) { state.libraryKey?.let(onOpenLibraryItem) }

    val mutationFailure = state.mutationState.failure
    LaunchedEffect(mutationFailure) {
        val failure = mutationFailure ?: return@LaunchedEffect
        if (failure.action is LibraryMutation.RemoveWatchlist) {
            toast.show(
                text = "Couldn't remove from your watchlist.",
                actionLabel = Vocabulary.RETRY,
                onAction = { model.retryFailedMutation() },
                assertive = true,
                takeFocus = true,
            )
        }
    }

    var showTrailerOverlay by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var inContentZone by remember { mutableStateOf(false) }
    var hasInitialFocus by remember { mutableStateOf(false) }

    val primaryFocus = remember { FocusRequester() }
    val trailerFocus = remember { FocusRequester() }
    val moreFocus = remember { FocusRequester() }
    val tabRowFocus = remember { FocusRequester() }
    val relatedAnchorFocus = remember { FocusRequester() }
    val castAnchorFocus = remember { FocusRequester() }
    val retryFocus = remember { FocusRequester() }

    val metadata = state.metadata
    val effectiveSeed = state.seed ?: seed
    val displayTitle = metadata?.title ?: effectiveSeed?.title.orEmpty()
    val displayLogoPath = metadata?.clearLogoPath ?: effectiveSeed?.logoPath
    val displayLogoUrl = remember(displayLogoPath, server) { titleLogoUrl(server, displayLogoPath) }
    val displayArtPath = resolveBackdropPath(
        artPath = metadata?.art,
        seedArtPath = effectiveSeed?.artPath,
        posterPath = metadata?.thumb ?: metadata?.grandparentThumb,
        seedPosterPath = effectiveSeed?.posterPath,
    )

    val tabs = remember(state.related.size, metadata) {
        availableTitleTabs(
            isShow = false,
            episodesLoading = false,
            hasSeasons = false,
            hasRelated = state.related.isNotEmpty(),
            hasCastOrCrew = metadata != null &&
                (metadata.roles.isNotEmpty() || metadata.directors.isNotEmpty() || metadata.writers.isNotEmpty()),
            hasDetails = hasDetailsMetadata(metadata),
        )
    }
    var userPickedTab by rememberSaveable { mutableStateOf(false) }
    var activeTab by rememberSaveable { mutableStateOf(TitleTab.MoreLikeThis) }
    val effectiveTab = resolveEffectiveActiveTab(activeTab, tabs, userPickedTab)
    LaunchedEffect(tabs, userPickedTab) {
        if (tabs.isEmpty()) return@LaunchedEffect
        if (!userPickedTab || activeTab !in tabs) {
            activeTab = tabs.first()
        }
    }

    val anyOverlayOpen = showTrailerOverlay || showMoreMenu

    // Back from the tabs or the pane focuses the primary; the hero never scrolls (T2).
    BackHandler(enabled = inContentZone && !anyOverlayOpen) {
        inContentZone = false
        runCatching { primaryFocus.requestFocus() }
    }

    // Mark initial focus done only once it lands; membership resolving re-runs this if it missed.
    LaunchedEffect(metadata?.ratingKey, state.membershipFor(discoverKey)) {
        if (metadata == null || hasInitialFocus) return@LaunchedEffect
        repeat(4) {
            withFrameNanos { }
            if (runCatching { primaryFocus.requestFocus() }.getOrDefault(false)) {
                hasInitialFocus = true
                return@LaunchedEffect
            }
        }
    }

    val previewKey = discoverKey.takeUnless { anyOverlayOpen || inContentZone || state.libraryKey != null }
    val previewTarget = remember(previewKey) { previewKey?.let(::TrailerTarget) }
    val trailerPreview = rememberTrailerPlayer(app, server, previewTarget, previewKey)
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

        if (metadata == null && effectiveSeed == null && state.loadError != null) {
            TitleErrorView(
                message = state.loadError!!,
                retryFocus = retryFocus,
                onRetry = model::refresh,
            )
        } else if (state.libraryKey == null) {
            val ratings = remember(metadata) { extractTitleRatings(metadata) }
            val genres = remember(metadata) {
                metadata?.genres?.map { it.tag }?.filter { it.isNotBlank() }?.take(2).orEmpty()
            }
            val membership = state.membershipFor(discoverKey)
            val isSaved = membership == Membership.Member
            val watchlistPending = state.isUpdatingWatchlist || membership == Membership.Unknown
            val missing = state.availabilityState == AvailabilityDisplayState.Missing
            val where = if (missing) TitleCopy.NOT_ON_SERVER_WHERE else availabilityLabel(state.availabilityState)
            val detailRows = remember(metadata, where) { titleDetailRows(metadata, where) }
            val hasTabs = tabs.isNotEmpty()
            val downFromActions = remember(hasTabs, tabRowFocus) {
                if (hasTabs) Modifier.focusProperties { down = tabRowFocus } else Modifier
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = PlexDimensions.SafeTop),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PlexDimensions.SafeHorizontal),
                ) {
                    TitleHeroTitle(title = displayTitle, logoUrl = displayLogoUrl, logoKnown = metadata != null)

                    Spacer(Modifier.height(6.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        DetailMetaRow(
                            year = metadata?.year ?: effectiveSeed?.year,
                            contentRating = metadata?.contentRating,
                            durationOrSeasons = formatRuntime(metadata?.duration ?: 0L),
                            genres = genres,
                        )
                        // Availability resolves in place; it never shifts the buttons.
                        AvailabilityStatusRow(state = state.availabilityState)
                    }

                    if (ratings.isNotEmpty()) {
                        Spacer(Modifier.height(5.dp))
                        BadgesRow(ratings = ratings)
                    } else if (metadata == null) {
                        Spacer(Modifier.height(27.dp))
                    }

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

                    Spacer(Modifier.height(10.dp))

                    if (metadata == null) {
                        Box(modifier = Modifier.height(PlexDimensions.ControlHeightLarge), contentAlignment = Alignment.CenterStart) {
                            SkeletonGroup(delayMs = 150L) {
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    SkeletonBlock(150.dp, PlexDimensions.ControlHeight, radius = PlexDimensions.RadiusControl)
                                    repeat(2) {
                                        SkeletonBlock(PlexDimensions.ControlHeight, PlexDimensions.ControlHeight, radius = PlexDimensions.ControlHeight / 2)
                                    }
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .onFocusChanged { if (it.hasFocus) inContentZone = false }
                                .focusGroup(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val saveLabel = saveActionLabel(isSaved, !missing)
                            KitButton(
                                label = saveLabel,
                                icon = when {
                                    isSaved -> KitIcons.Check
                                    saveLabel == TitleCopy.DOWNLOAD -> TitleIcons.Download
                                    else -> KitIcons.Plus
                                },
                                variant = KitButtonVariant.Primary,
                                enabled = !watchlistPending,
                                minWidth = 140.dp,
                                modifier = Modifier
                                    .focusRequester(primaryFocus)
                                    .then(downFromActions),
                                onClick = {
                                    model.toggleWatchlist { msg, undoable, assertive ->
                                        if (undoable) {
                                            toast.show(
                                                text = msg,
                                                actionLabel = Vocabulary.UNDO,
                                                onAction = { model.undoPendingMutation() },
                                                takeFocus = true,
                                            )
                                        } else {
                                            val displayMsg = if (!assertive && msg == Vocabulary.TOAST_WATCHLIST_SAVED && missing) {
                                                Vocabulary.TOAST_DOWNLOAD_SAVED
                                            } else {
                                                msg
                                            }
                                            toast.show(text = displayMsg, assertive = assertive)
                                        }
                                    }
                                },
                            )

                            TitleIconAction(
                                icon = TitleIcons.Trailer,
                                label = TitleCopy.TRAILER,
                                modifier = Modifier
                                    .focusRequester(trailerFocus)
                                    .then(downFromActions),
                                onClick = {
                                    trailerPreview.controller.release()
                                    showTrailerOverlay = true
                                },
                            )

                            TitleIconAction(
                                icon = KitIcons.More,
                                label = TitleCopy.MORE,
                                modifier = Modifier
                                    .focusRequester(moreFocus)
                                    .onGloballyPositioned {
                                        val b = it.boundsInWindow()
                                        menuAnchor.moreAnchor = Offset(b.left, b.bottom)
                                    }
                                    .then(downFromActions),
                                onClick = { showMoreMenu = true },
                            )
                        }
                    }

                    if (state.loadError != null) {
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(state.loadError!!, style = MaterialTheme.typography.bodyMedium, color = PlexColors.TextMutedAA)
                            KitButton(label = Vocabulary.RETRY, variant = KitButtonVariant.Ghost, onClick = model::refresh)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                if (tabs.isNotEmpty()) {
                    TitleTabStrip(
                        tabs = tabs,
                        activeTab = effectiveTab,
                        upToActions = primaryFocus,
                        downToContent = when (effectiveTab) {
                            TitleTab.MoreLikeThis -> relatedAnchorFocus
                            TitleTab.CastAndCrew -> if (metadata?.roles?.isNotEmpty() == true) castAnchorFocus else null
                            else -> null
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
                            TitleTab.MoreLikeThis -> MoreLikeThisPane(
                                items = state.related,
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
                                moreWithName = null,
                                moreWithId = null,
                                moreWithCheckedId = null,
                                moreWithItems = emptyList(),
                                onRequestMoreWith = null,
                                onNothingMoreWith = {},
                                onOpen = onOpen,
                                onZoneFocused = { inContentZone = true },
                            )
                            TitleTab.Details -> DetailsPane(rows = detailRows, lead = metadata?.tagline?.trim())
                            TitleTab.Episodes -> Unit
                        }
                    }
                }
            }
        }

        if (showMoreMenu) {
            val density = LocalDensity.current
            TitleMoreMenu(
                open = true,
                options = listOf(
                    OptionItem(
                        id = "check_server",
                        label = TitleCopy.CHECK_SERVER_AGAIN,
                        icon = KitIcons.Cloud,
                        onClick = {
                            showMoreMenu = false
                            scope.launch { runCatching { moreFocus.requestFocus() } }
                            model.retryAvailability()
                        },
                    ),
                ),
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

        if (showTrailerOverlay) {
            TrailerOverlay(
                app = app,
                title = displayTitle,
                discoverId = discoverKey,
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
            onPlay = null,
            runner = titleActions,
            restoreFocus = { heldPoster.restore() },
        )

        // Back, timeout or the action on a focused toast returns focus to the primary
        // (or to the poster a title sheet was opened from).
        ToastHost(
            controller = toast,
            onFocusReleased = {
                if (heldPoster.key != null) {
                    heldPoster.restore()
                    heldPoster.key = null
                } else {
                    scope.launch { primaryFocus.requestFocusReliably() }
                }
            },
        )
    }
}

@Composable
private fun AvailabilityStatusRow(state: AvailabilityDisplayState) {
    Row(
        modifier = Modifier
            .height(28.dp)
            .clip(AvailabilityPillShape)
            .background(PlexColors.GlassFill)
            .border(PlexDimensions.Hairline, PlexColors.GlassEdge, AvailabilityPillShape)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state == AvailabilityDisplayState.UnknownPending) {
            PlexSpinner(
                size = 12.dp,
                strokeWidth = 2.dp,
                color = PlexColors.TextPrimary,
                contentDescription = Vocabulary.CHECKING_YOUR_SERVER,
            )
        }
        Text(
            text = availabilityLabel(state),
            style = PlexTextStyles.LabelSmall13,
            color = if (state == AvailabilityDisplayState.UnknownFailed) PlexColors.Accent else AvailabilityPillTextColor,
        )
    }
}
