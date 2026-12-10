package dev.wattz.plexui.ui.kit

import dev.wattz.plexui.ui.components.TimeLeftChip
import dev.wattz.plexui.ui.components.CardBadge
import dev.wattz.plexui.ui.components.AvailabilityBadge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.components.GenreTileCard
import dev.wattz.plexui.ui.components.MainTab
import dev.wattz.plexui.ui.components.TopTabs
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions

/**
 * Debug-only TV Kit Gallery showcasing every K1 component and state using pure local fixtures.
 * Reachable via `reelhouse.route = "kit"` in debug builds (LP1).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KitGallery() {
    var selectedTab by remember { mutableStateOf(MainTab.Home) }
    var headerScrolled by remember { mutableStateOf(false) }
    var segment by remember { mutableStateOf("movies") }
    var selectedChip by remember { mutableStateOf("genres") }
    var showPanel by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }
    val toast = rememberToastController()

    val ratings = remember {
        listOfNotNull(
            formatRating("rottentomatoes://image.rating.ripe", 9.2),
            formatRating("rottentomatoes://image.rating.upright", 9.5),
            formatRating("rottentomatoes://image.rating.rotten", 0.0),
            formatRating("imdb://image.rating", 7.8),
            formatRating("themoviedb://image.rating", 7.8),
        )
    }
    val mediaBadges = remember {
        formatMediaBadges(
            MediaBadgeInput(
                videoResolution = "4k",
                doviPresent = true,
                audioProfile = "truehd atmos",
                audioChannels = 8,
                hasSdhSubtitle = true,
            ),
        )
    }
    val allIcons = remember {
        listOf(
            "Play" to KitIcons.Play,
            "Pause" to KitIcons.Pause,
            "Back 10" to KitIcons.Back10,
            "Fwd 10" to KitIcons.Forward10,
            "Chapters" to KitIcons.Chapters,
            "Episodes" to KitIcons.Episodes,
            "Audio" to KitIcons.AudioSubs,
            "Quality" to KitIcons.Quality,
            "Info" to KitIcons.Info,
            "Start over" to KitIcons.StartOver,
            "Next" to KitIcons.Next,
            "Plus" to KitIcons.Plus,
            "Check" to KitIcons.Check,
            "More" to KitIcons.More,
            "Cloud" to KitIcons.Cloud,
            "Tomato" to KitIcons.Tomato,
            "Popcorn" to KitIcons.Popcorn,
            "Star" to KitIcons.Star,
            "Close" to KitIcons.Close,
            "Search" to KitIcons.Search,
            "Volume" to KitIcons.Volume,
            "Full" to KitIcons.Fullscreen,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PlexColors.Background),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 100.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            item(key = "header") {
                Column(
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    TitleArt(title = "Reelhouse Kit Gallery", logoUrl = null, maxWidth = 640.dp)
                    Text(
                        text = "${formatRuntime(166 * 60_000L)} · ${formatTimeLeft(49 * 60_000L)} · ${formatDate("2016-05-24")}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = PlexColors.TextMutedAA,
                    )
                    BadgesRow(
                        ratings = ratings,
                        contentRating = "PG-13",
                        mediaBadges = mediaBadges,
                    )
                }
            }

            item(key = "controls") {
                Column(
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Controls & Overlays", style = MaterialTheme.typography.titleLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        BackButton(onClick = { toast.show("Back pressed") })
                        KitButton(
                            label = Vocabulary.RESUME,
                            sublabel = formatTimeLeft(49 * 60_000L),
                            icon = KitIcons.Play,
                            variant = KitButtonVariant.Primary,
                            progressFraction = 0.64f,
                            onClick = { toast.show(resumedAtToast(43 * 60_000L + 10_000L)) },
                        )
                        KitButton(
                            label = Vocabulary.WATCHLIST,
                            icon = KitIcons.Plus,
                            onClick = {
                                toast.show(
                                    text = Vocabulary.TOAST_WATCHLIST_REMOVED,
                                    actionLabel = Vocabulary.UNDO,
                                    onAction = { toast.show(Vocabulary.TOAST_WATCHLIST_SAVED) },
                                )
                            },
                        )
                        KitButton(
                            label = "Error toast",
                            variant = KitButtonVariant.Ghost,
                            onClick = { toast.show("Couldn't remove", actionLabel = Vocabulary.RETRY, onAction = {}, assertive = true) },
                        )
                        KitButton(
                            label = "Side panel",
                            onClick = { showPanel = true },
                        )
                        KitButton(
                            label = "Options",
                            onClick = { showOptions = true },
                        )
                        KitButton(
                            label = "Confirm",
                            onClick = { showConfirm = true },
                        )
                        KitButton(
                            label = if (headerScrolled) "Header: Solid" else "Header: Clear",
                            variant = KitButtonVariant.Ghost,
                            onClick = { headerScrolled = !headerScrolled },
                        )
                        KitButton(
                            label = "Remove",
                            variant = KitButtonVariant.Destructive,
                            onClick = { toast.show(Vocabulary.TOAST_WATCHLIST_REMOVED) },
                        )
                        KitButton(label = "Unavailable", enabled = false, onClick = {})
                        KitIconButton(KitIcons.ChevronLeft, "Previous", onClick = {})
                        KitIconButton(KitIcons.ChevronRight, "Next", onClick = {})
                        KitIconButton(KitIcons.More, "More options", onClick = { showOptions = true })
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SegmentedControl(
                            options = listOf(
                                SegmentOption("movies", "Movies"),
                                SegmentOption("shows", "TV Shows"),
                            ),
                            selectedId = segment,
                            onSelect = { segment = it },
                        )
                        Chip("Genres", selected = selectedChip == "genres", onClick = { selectedChip = "genres" })
                        Chip("All", selected = selectedChip == "all", onClick = { selectedChip = "all" })
                        Chip("Unwatched", selected = selectedChip == "unwatched", onClick = { selectedChip = "unwatched" })
                        Chip("Collections", selected = selectedChip == "collections", onClick = { selectedChip = "collections" })
                    }
                }
            }

            item(key = "badges") {
                Column(
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Badges and status (one style)", style = MaterialTheme.typography.titleLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        KitBadge("4K")
                        KitBadge("PG-13", outlined = true)
                        KitBadge("Ready to watch", tone = KitTone.Ready, icon = KitIcons.Check)
                        KitBadge("Looking", tone = KitTone.Waiting)
                        KitBadge("Failed", tone = KitTone.Failed)
                        CardBadge.entries.forEach { AvailabilityBadge(it) }
                        TimeLeftChip(minutesLeft = 49)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        KitTone.entries.forEach { tone ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                KitStatusDot(tone)
                                Text(tone.name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }

            item(key = "landscape") {
                PosterRow(
                    title = "Landscape Cards",
                    subtitle = "Continue Watching & Episodes",
                    items = listOf("cw", "ep", "fallback"),
                    key = { it },
                    itemSpacing = PlexDimensions.GapLandscape,
                ) { _, kind ->
                    when (kind) {
                        "cw" -> LandscapeCard(
                            title = "Dune: Part Two",
                            subtitle = "2024",
                            imageUrl = null,
                            progressFraction = 0.42f,
                            timeLeftLabel = formatTimeLeft(96 * 60_000L),
                            onClick = { toast.show("Opened Dune: Part Two") },
                            onOptions = { showOptions = true },
                        )
                        "ep" -> LandscapeCard(
                            title = "Below Deck Mediterranean",
                            subtitle = "S1 E4 · Lovesick Danny",
                            imageUrl = null,
                            progressFraction = 0.25f,
                            episodeCodeLabel = "S1 E4",
                            timeLeftLabel = formatTimeLeft(34 * 60_000L),
                            onClick = { toast.show("Opened S1 E4") },
                            onOptions = { showOptions = true },
                        )
                        else -> LandscapeCard(
                            title = "Completed Episode",
                            subtitle = "S1 E3 · Watched",
                            imageUrl = null,
                            watched = true,
                            episodeCodeLabel = "S1 E3",
                            onClick = { toast.show("Opened S1 E3") },
                        )
                    }
                }
            }

            item(key = "posters") {
                PosterRow(
                    title = "Poster Cards",
                    subtitle = "States: New, Watched, Progress, Cloud, Fallback",
                    items = listOf("new", "watched", "progress", "cloud", "plain"),
                    key = { it },
                ) { _, kind ->
                    when (kind) {
                        "new" -> PosterCard(
                            title = "Arrival",
                            subtitle = "2016",
                            imageUrl = null,
                            badgeLabel = Vocabulary.NEW,
                            onClick = { toast.show("Arrival") },
                        )
                        "watched" -> PosterCard(
                            title = "Blade Runner 2049",
                            subtitle = "Watched",
                            imageUrl = null,
                            watched = true,
                            onClick = { toast.show("Blade Runner 2049") },
                        )
                        "progress" -> PosterCard(
                            title = "GoodFellas",
                            subtitle = "1h 45m left",
                            imageUrl = null,
                            progressFraction = 0.35f,
                            onClick = { toast.show("GoodFellas") },
                        )
                        "cloud" -> PosterCard(
                            title = "Interstellar",
                            subtitle = "2014",
                            imageUrl = null,
                            notOnServer = true,
                            onClick = { toast.show(Vocabulary.NOT_ON_YOUR_SERVER) },
                        )
                        else -> PosterCard(
                            title = "The Bear",
                            subtitle = showProgressLabel(3, 28, 3),
                            imageUrl = null,
                            onClick = { toast.show("The Bear") },
                        )
                    }
                }
            }

            item(key = "genres") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Genre Tiles",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = PlexDimensions.SafeHorizontal, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        val samples = listOf("Action" to 112, "Sci-Fi" to 64, "Drama" to 189, "Comedy" to null)
                        items(samples.indices.toList()) { idx ->
                            val (label, count) = samples[idx]
                            GenreTileCard(
                                name = label,
                                index = idx,
                                count = count,
                                onClick = { toast.show(label) },
                            )
                        }
                    }
                }
            }

            item(key = "loading") {
                Column(
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text("Loading States", style = MaterialTheme.typography.titleLarge)
                        PlexSpinner(size = 24.dp, strokeWidth = 2.5.dp)
                    }
                    SkeletonGroup(delayMs = 0L) {
                        SkeletonLandscapeRow(count = 2, showHeading = false)
                    }
                }
            }

            item(key = "icons") {
                Column(
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Icon Set", style = MaterialTheme.typography.titleLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        allIcons.forEach { (name, icon) ->
                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(PlexColors.Surface)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(icon, contentDescription = null, tint = PlexColors.TextPrimary, modifier = Modifier.size(16.dp))
                                Text(name, style = MaterialTheme.typography.labelSmall, color = PlexColors.TextMutedAA)
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    KitButton(
                        label = "Open overlays demo",
                        variant = KitButtonVariant.Ghost,
                        onClick = { showPanel = true },
                    )
                }
            }
        }

        TopTabs(
            selected = selectedTab,
            serverName = "Home Server",
            accountName = "Sam",
            scrolled = headerScrolled,
            onSelect = { selectedTab = it },
            onAccount = { showOptions = true },
            modifier = Modifier.align(Alignment.TopCenter),
        )

        SidePanel(
            open = showPanel,
            title = Vocabulary.HUD_AUDIO_SUBTITLES,
            subtitle = "Dune: Part Two",
            onDismiss = { showPanel = false },
        ) {
            Text(
                text = "Side panel slides in from the right in 260 ms and traps D-pad focus.",
                style = MaterialTheme.typography.bodyMedium,
                color = PlexColors.TextMutedAA,
            )
            Spacer(Modifier.height(14.dp))
            // No Close focus stop on TV: the remote's Back closes the panel.
            KitButton(label = "Apply", variant = KitButtonVariant.Primary, onClick = { showPanel = false })
        }

        OptionsSheet(
            open = showOptions,
            title = "Options",
            subtitle = "Dune: Part Two",
            options = listOf(
                OptionItem(
                    id = "playing",
                    label = "English (US)",
                    sublabel = "TrueHD Atmos 7.1",
                    aside = Vocabulary.ROW_PLAYING,
                    applied = true,
                    onClick = { showOptions = false },
                ),
                OptionItem(
                    id = "applying",
                    label = "French (FR)",
                    pending = true,
                    onClick = {},
                ),
                OptionItem(
                    id = "error",
                    label = "Spanish (ES)",
                    sublabel = switchFailedMessage("English (US)"),
                    aside = Vocabulary.RETRY,
                    error = true,
                    onClick = { showOptions = false },
                ),
                OptionItem(
                    id = "remove",
                    label = "Remove from Continue Watching",
                    icon = KitIcons.Close,
                    onClick = {
                        showOptions = false
                        toast.show("Removed from Continue Watching", actionLabel = Vocabulary.UNDO, onAction = {})
                    },
                ),
            ),
            onDismiss = { showOptions = false },
        )

        ConfirmDialog(
            open = showConfirm,
            title = "Mark Season 1 watched?",
            body = "10 episodes will be marked watched. S1 E4 loses its place.",
            confirmLabel = "Mark watched",
            onConfirm = {
                showConfirm = false
                toast.show("Marked Season 1 watched")
            },
            onCancel = { showConfirm = false },
        )

        ToastHost(controller = toast, modifier = Modifier.align(Alignment.TopCenter))
    }
}
