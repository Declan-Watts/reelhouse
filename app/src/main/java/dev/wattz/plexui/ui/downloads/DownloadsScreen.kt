package dev.wattz.plexui.ui.downloads

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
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
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.DownloadItem
import dev.wattz.plexui.data.DownloadsRepository
import dev.wattz.plexui.data.DownloadsResult
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.RetryOutcome
import dev.wattz.plexui.data.RetryResult
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.downloadSections
import dev.wattz.plexui.ui.LocalShellState
import dev.wattz.plexui.ui.LocalTopTabFocusState
import dev.wattz.plexui.ui.browse.requestFocusReliably
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.home.cardImageUrl
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.OptionsSheet
import dev.wattz.plexui.ui.kit.ToastHost
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.kit.rememberToastController
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.plexFocus
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val RowShape = RoundedCornerShape(12.dp)
private val ThumbShape = RoundedCornerShape(4.dp)
private val ChipShape = RoundedCornerShape(PlexDimensions.RadiusControl)
private val ThumbWidth = 34.dp
private val ThumbHeight = 50.dp
private val StatusColumnWidth = 300.dp
private val RowHeight = 54.dp
private val ChildRowHeight = 40.dp
private val BarTrack = Color(0x38F4F1EA)
private val BarTrackFocused = Color(0x2E0F1117)
private val FailedDotFocused = Color(0xFFD2402A)

@Stable
private class DownloadsFocusPool {
    private val map = HashMap<String, FocusRequester>()
    operator fun get(key: String): FocusRequester? = map[key]
    fun getOrPut(key: String): FocusRequester = map.getOrPut(key) { FocusRequester() }
    fun prune(activeKeys: Set<String>) {
        val iterator = map.keys.iterator()
        while (iterator.hasNext()) {
            if (iterator.next() !in activeKeys) iterator.remove()
        }
    }
}

private class RowOrderHolder {
    var keys: List<String> = emptyList()
}

internal fun ListTone.color(): Color = when (this) {
    ListTone.Progress -> PlexColors.Accent
    ListTone.Waiting -> PlexColors.StatusWaiting
    ListTone.Ready -> PlexColors.StatusReady
    ListTone.Failed -> PlexColors.StatusFailed
}

/**
 * Downloads tab (W12): a summary line, then one row per film or show, the viewer's own first.
 * Refreshes every 5 s while shown; rows keep their place while the screen is open and re-sort on
 * the next visit. Up/Down only; OK opens the title or opens a show's episodes; on a failed title OK
 * opens a small choice (Try again, Open title), and on a show group with failed episodes (Try again
 * for all of them, Open), so each row stays one focus stop. Back closes an
 * open group first, then the shell takes it (the tab, then Home).
 */
@Composable
fun DownloadsScreen(
    app: PlexUiApp,
    server: SelectedServer,
    onOpen: (MediaItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val result by rememberDownloads(app, SCREEN_DOWNLOADS_REFRESH_MS)
    val viewer by rememberDownloadViewer(app)
    // "Still looking" stays open or closed for the session (Round 9 rule).
    var lookingExpanded by rememberSaveable { mutableStateOf(false) }
    var expandedRows by remember { mutableStateOf(emptySet<String>()) }
    var focusedKey by rememberSaveable { mutableStateOf<String?>(null) }
    val toast = rememberToastController()
    val listState = rememberLazyListState()
    val requesters = remember { DownloadsFocusPool() }
    val shellState = LocalShellState.current
    val tabFocus by rememberUpdatedState(LocalTopTabFocusState.current)
    val scrollThresholdPx = with(LocalDensity.current) { 8.dp.roundToPx() }
    val reducedMotion = rememberReducedMotion()

    LaunchedEffect(listState, scrollThresholdPx) {
        snapshotFlow {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > scrollThresholdPx
        }.collect { shellState.headerScrolled = it }
    }

    val loaded = result as? DownloadsResult.Loaded
    val sections = remember(loaded, viewer) {
        loaded?.let { downloadSections(it.snapshot, viewer::owns, System.currentTimeMillis()) }.orEmpty()
    }
    // The order rows had on this visit; polls never move a row under the remote.
    val rowOrder = remember { RowOrderHolder() }
    val entries = remember(sections, expandedRows, lookingExpanded) {
        downloadsEntries(sections, rowOrder.keys, expandedRows, lookingExpanded)
    }
    LaunchedEffect(entries) {
        val updated = (rowOrder.keys + downloadsRowOrder(entries)).distinct()
        if (updated != rowOrder.keys) rowOrder.keys = updated
    }
    val summary = remember(sections) { downloadsSummary(sections) }
    // While away from home the last list would be stale, so only the message shows.
    val message = downloadsMessage(result, sections.isNotEmpty())
    val focusKeys = remember(entries) { entries.filter { it.isFocusable() }.map { it.key } }
    val focusKeySet = remember(focusKeys) { focusKeys.toHashSet() }
    LaunchedEffect(focusKeySet) { requesters.prune(focusKeySet) }
    val nowMs = remember(sections) { System.currentTimeMillis() }
    var pendingFocus by remember { mutableStateOf<String?>(null) }

    suspend fun focusKey(target: String) {
        if (requesters[target]?.requestFocusReliably() == true) return
        val index = entries.indexOfFirst { it.key == target }
        if (index >= 0) listState.scrollToItem(index + HEAD_ITEMS)
        requesters[target]?.requestFocusReliably()
    }

    // Focus the remembered row (else the first) when coming back from a title. Never pulls focus
    // out of the tab bar, so moving along the tabs (or "See all" parking on the tab) stays put.
    var focusGeneration by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { focusGeneration++ }
    LaunchedEffect(focusGeneration, focusKeys.isNotEmpty()) {
        if (focusGeneration == 0 || focusKeys.isEmpty()) return@LaunchedEffect
        if (tabFocus.hasFocus || tabFocus.restoring) return@LaunchedEffect
        focusKey(focusedKey?.takeIf { it in focusKeySet } ?: focusKeys.first())
    }
    LaunchedEffect(pendingFocus, focusKeys) {
        val target = pendingFocus?.takeIf { it in focusKeySet } ?: return@LaunchedEffect
        focusKey(target)
        pendingFocus = null
    }

    // Back closes an open show group first, then "Still looking"; after that the shell has it.
    BackHandler(enabled = !tabFocus.hasFocus && (expandedRows.isNotEmpty() || lookingExpanded)) {
        if (expandedRows.isNotEmpty()) {
            pendingFocus = focusAfterCollapse(focusedKey, entries)
            expandedRows = emptySet()
        } else {
            pendingFocus = LOOKING_KEY
            lookingExpanded = false
        }
    }

    fun focusModifier(key: String): Modifier {
        val requester = requesters.getOrPut(key)
        return Modifier
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) focusedKey = key }
    }

    fun open(item: DownloadItem, match: MediaItem?) {
        val target = downloadOpenTarget(item, match)
        if (target != null) onOpen(target) else toast.show(Vocabulary.DOWNLOADS_NOT_FOUND)
    }

    // Try again on failed titles: item ids or group row keys with a call running, and the OK choice
    // that is open. A show group sends all its failed ids in one call, busy under its row key.
    val repository = remember(app) { DownloadsRepository.shared(app.httpClient) }
    val scope = rememberCoroutineScope()
    var retrying by remember { mutableStateOf(emptySet<String>()) }
    var choice by remember { mutableStateOf<RetryChoice?>(null) }

    fun tryAgain(busyKey: String, ids: List<String>) {
        if (busyKey in retrying || ids.isEmpty()) return
        retrying = retrying + busyKey
        scope.launch {
            try {
                val token = app.sessionStore.sessionFlow.first().authToken
                val retryResult = when {
                    token.isNullOrBlank() -> RetryResult(RetryOutcome.Failed)
                    ids.size == 1 && busyKey == ids.first() -> RetryResult(repository.retry(token, busyKey))
                    else -> repository.retryAll(token, ids)
                }
                toast.show(retryToast(retryResult.outcome, retryResult.count))
                if (retryResult.outcome == RetryOutcome.Started && token != null) repository.refresh(token)
            } finally {
                retrying = retrying - busyKey
            }
        }
    }

    fun press(key: String, item: DownloadItem, match: MediaItem?) {
        if (downloadOkAction(item, grouped = false) == DownloadOkAction.Choose) {
            choice = RetryChoice(key, item, match)
        } else {
            open(item, match)
        }
    }

    val itemFadeInSpec = remember { tween<Float>(PlexMotion.SwapIn) }
    val itemPlacementSpec = remember { tween<IntOffset>(PlexMotion.Slide, easing = PlexMotion.EnterEasing) }
    val itemFadeOutSpec = remember { tween<Float>(PlexMotion.SwapOut) }

    Box(
        modifier
            .fillMaxSize()
            .background(PlexColors.Background),
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().trackDpadHold(),
            contentPadding = PaddingValues(
                start = PlexDimensions.SafeHorizontal,
                end = PlexDimensions.SafeHorizontal,
                top = 12.dp,
                bottom = 48.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item(key = "title", contentType = "title") {
                DownloadsTitleLine(summary)
            }
            item(key = "message", contentType = "message") {
                if (message != null) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodyLarge,
                        color = PlexColors.TextMutedAA,
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
            if (loaded == null) return@LazyColumn
            items(
                entries,
                key = { it.key },
                contentType = { entry ->
                    when (entry) {
                        is DownloadsEntry.Section -> "section"
                        is DownloadsEntry.FailedHeader -> "failed_header"
                        is DownloadsEntry.Row -> "row"
                        is DownloadsEntry.Child -> "child"
                        is DownloadsEntry.Looking -> "looking"
                    }
                },
            ) { entry ->
                val motion = if (reducedMotion) {
                    Modifier
                } else {
                    Modifier.animateItem(
                        fadeInSpec = itemFadeInSpec,
                        placementSpec = itemPlacementSpec,
                        fadeOutSpec = itemFadeOutSpec,
                    )
                }
                when (entry) {
                    is DownloadsEntry.Section -> SectionHeader(entry, motion)
                    is DownloadsEntry.FailedHeader -> FailedHeader(entry, motion)
                    is DownloadsEntry.Row -> {
                        val match = rememberDownloadMatch(app, server, entry.row.lead, viewer.watchlist)
                        val detail = remember(entry.row, nowMs) { downloadRowDetail(entry.row, nowMs) }
                        DownloadListRow(
                            entry = entry,
                            thumbUrl = cardImageUrl(server, match?.posterPath, ThumbWidth, ThumbHeight),
                            detail = detail,
                            busy = if (entry.row.grouped) entry.key in retrying else entry.row.lead.id in retrying,
                            onClick = {
                                val failed = if (entry.row.grouped) failedItems(entry.row.items) else emptyList()
                                when (downloadOkAction(entry.row.lead, entry.row.grouped, failed.size)) {
                                    DownloadOkAction.Toggle ->
                                        expandedRows = if (entry.expanded) expandedRows - entry.key else expandedRows + entry.key
                                    DownloadOkAction.ChooseGroup ->
                                        choice = RetryChoice(entry.key, entry.row.lead, match, failed, entry.expanded)
                                    else -> press(entry.key, entry.row.lead, match)
                                }
                            },
                            modifier = motion.then(focusModifier(entry.key)),
                        )
                    }
                    is DownloadsEntry.Child -> {
                        val match = rememberDownloadMatch(app, server, entry.item, viewer.watchlist)
                        DownloadChildRow(
                            item = entry.item,
                            busy = entry.item.id in retrying || entry.parentKey in retrying,
                            onClick = { press(entry.key, entry.item, match) },
                            modifier = motion.then(focusModifier(entry.key)),
                        )
                    }
                    is DownloadsEntry.Looking -> LookingRow(
                        entry = entry,
                        onClick = { lookingExpanded = !lookingExpanded },
                        modifier = motion.then(focusModifier(entry.key)),
                    )
                }
            }
        }
        choice?.let { picked ->
            fun close() {
                choice = null
                scope.launch { requesters[picked.key]?.requestFocusReliably() }
            }
            OptionsSheet(
                open = true,
                title = picked.item.title,
                subtitle = downloadStatus(picked.item).label,
                onDismiss = ::close,
                options = if (picked.failed != null) {
                    listOf(
                        OptionItem("retry", tryAgainAllLabel(picked.failed)) {
                            close()
                            tryAgain(picked.key, picked.failed.map { it.id })
                        },
                        OptionItem(
                            "open",
                            if (picked.expanded) DownloadsCopy.CLOSE_GROUP_CHOICE else DownloadsCopy.OPEN_GROUP_CHOICE,
                        ) {
                            close()
                            expandedRows = if (picked.expanded) expandedRows - picked.key else expandedRows + picked.key
                        },
                    )
                } else {
                    listOf(
                        OptionItem("retry", DownloadsCopy.TRY_AGAIN) {
                            close()
                            tryAgain(picked.item.id, listOf(picked.item.id))
                        },
                        OptionItem("open", DownloadsCopy.OPEN_TITLE) {
                            choice = null
                            open(picked.item, picked.match)
                        },
                    )
                },
            )
        }
        ToastHost(controller = toast)
    }
}

/**
 * A failed line whose OK choice (Try again, Open title) is open, or a show group with failed
 * episodes ([failed] set: Try again for all, Open). [key] gets focus back on close.
 */
private data class RetryChoice(
    val key: String,
    val item: DownloadItem,
    val match: MediaItem?,
    val failed: List<DownloadItem>? = null,
    val expanded: Boolean = false,
)

/** Items above the entries in the LazyColumn (title line, message). */
private const val HEAD_ITEMS = 2

@Composable
private fun DownloadsTitleLine(summary: List<DownloadsSummaryChip>) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = Vocabulary.DOWNLOADS,
            style = MaterialTheme.typography.headlineMedium,
            color = PlexColors.TextPrimary,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            summary.forEach { chip ->
                Row(
                    modifier = Modifier
                        .height(PlexDimensions.ChipHeight)
                        .clip(ChipShape)
                        .background(PlexColors.Surface)
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    StatusDot(chip.tone.color())
                    Text(
                        text = chip.count.toString(),
                        color = PlexColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(chip.label, fontSize = 16.sp, color = PlexColors.TextSoft)
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(entry: DownloadsEntry.Section, modifier: Modifier) {
    Row(
        modifier = modifier.padding(start = 8.dp, top = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(entry.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.TextPrimary)
        Text(entry.count.toString(), fontSize = 16.sp, color = PlexColors.TextMutedAA)
    }
}

@Composable
private fun FailedHeader(entry: DownloadsEntry.FailedHeader, modifier: Modifier) {
    Row(
        modifier = modifier.padding(start = 8.dp, top = 6.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(Vocabulary.DOWNLOADS_GROUP_FAILED, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.StatusFailed)
        Text(DownloadsCopy.failedCount(entry.count, entry.titles), fontSize = 16.sp, color = PlexColors.TextMutedAA)
    }
}

@Composable
private fun ListRowSurface(
    onClick: () -> Unit,
    height: Dp,
    description: String,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .plexFocus(FocusKind.ListRow, interactionSource)
            .semantics { contentDescription = description },
        shape = ClickableSurfaceDefaults.shape(RowShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = PlexColors.TextPrimary,
            focusedContainerColor = PlexColors.FocusFill,
            focusedContentColor = PlexColors.FocusInk,
            pressedContainerColor = PlexColors.FocusFill,
            pressedContentColor = PlexColors.FocusInk,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        content()
    }
}

@Composable
private fun DownloadThumb(thumbUrl: String?) {
    val density = LocalDensity.current
    val thumbW = with(density) { ThumbWidth.roundToPx() }
    val thumbH = with(density) { ThumbHeight.roundToPx() }
    val platformContext = LocalPlatformContext.current
    val request = remember(platformContext, thumbUrl, thumbW, thumbH) {
        thumbUrl?.takeIf { it.isNotBlank() }?.let { url ->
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
    Box(
        Modifier
            .size(ThumbWidth, ThumbHeight)
            .clip(ThumbShape)
            .background(PlexColors.Surface),
    ) {
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun QuietRowText(
    text: String,
    fontSize: Int,
    modifier: Modifier = Modifier,
    lineHeight: Int? = null,
) {
    val focused = LocalContentColor.current == PlexColors.FocusInk
    Text(
        text = text,
        fontSize = fontSize.sp,
        lineHeight = lineHeight?.sp ?: (fontSize + 4).sp,
        color = if (focused) PlexColors.FocusInk else PlexColors.TextMutedAA,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun DownloadListRow(
    entry: DownloadsEntry.Row,
    thumbUrl: String?,
    detail: String?,
    busy: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val row = entry.row
    val leadStatus = remember(row.lead) { downloadStatus(row.lead) }
    val status = if (busy) RetryingStatus else leadStatus
    val meta = remember(row) { downloadRowMeta(row) }
    val hint = when {
        !row.grouped -> null
        entry.expanded -> DownloadsCopy.CLOSE_GROUP
        else -> DownloadsCopy.OPEN_GROUP
    }
    val description = remember(row.lead.title, meta, detail, status, hint) {
        listOfNotNull(row.lead.title, meta, detail, status.label, status.extra, hint).joinToString(", ")
    }
    ListRowSurface(
        onClick = onClick,
        height = RowHeight,
        description = description,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            DownloadThumb(thumbUrl)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = row.lead.title,
                        fontSize = 18.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (meta != null) {
                        Spacer(Modifier.width(8.dp))
                        QuietRowText(meta, fontSize = 16)
                    }
                }
                if (detail != null) {
                    QuietRowText(detail, fontSize = 15, lineHeight = 19)
                }
            }
            StatusColumn(status)
        }
    }
}

@Composable
private fun DownloadChildRow(item: DownloadItem, busy: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val itemStatus = remember(item) { downloadStatus(item) }
    val status = if (busy) RetryingStatus else itemStatus
    val title = remember(item) { downloadChildTitle(item) }
    val description = remember(item.title, title, status) {
        listOfNotNull(item.title, title, status.label, status.extra).joinToString(", ")
    }
    ListRowSurface(
        onClick = onClick,
        height = ChildRowHeight,
        description = description,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp + ThumbWidth + 16.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ChildTitleText(title, Modifier.weight(1f))
            StatusColumn(status)
        }
    }
}

@Composable
private fun ChildTitleText(title: String, modifier: Modifier) {
    val focused = LocalContentColor.current == PlexColors.FocusInk
    Text(
        text = title,
        fontSize = 16.sp,
        color = if (focused) PlexColors.FocusInk else PlexColors.TextSoft,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

@Composable
private fun LookingRow(entry: DownloadsEntry.Looking, onClick: () -> Unit, modifier: Modifier) {
    val hint = if (entry.expanded) DownloadsCopy.OK_TO_HIDE else DownloadsCopy.OK_TO_SHOW
    val description = remember(entry.count, hint) {
        listOf(DownloadsCopy.STILL_LOOKING, entry.count.toString(), DownloadsCopy.STILL_LOOKING_LINE, hint).joinToString(", ")
    }
    ListRowSurface(
        onClick = onClick,
        height = RowHeight,
        description = description,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 8.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LookingIconBox()
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(DownloadsCopy.STILL_LOOKING, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(8.dp))
                    QuietRowText(entry.count.toString(), fontSize = 16)
                }
                QuietRowText(DownloadsCopy.STILL_LOOKING_LINE, fontSize = 15, lineHeight = 19)
            }
            QuietRowText(hint, fontSize = 16, modifier = Modifier.width(StatusColumnWidth))
        }
    }
}

@Composable
private fun LookingIconBox() {
    val focused = LocalContentColor.current == PlexColors.FocusInk
    Box(
        Modifier
            .size(ThumbWidth, ThumbHeight)
            .clip(ThumbShape)
            .background(if (focused) BarTrackFocused else PlexColors.RaisedSurface),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = KitIcons.Search,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Status words, the time left or %, and a real bar while bytes move. Focus turns it all ink on cream. */
@Composable
private fun StatusColumn(status: DownloadStatus) {
    val focused = LocalContentColor.current == PlexColors.FocusInk
    Column(Modifier.width(StatusColumnWidth), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val dot = when {
                focused && status.tone == ListTone.Failed -> FailedDotFocused
                focused -> PlexColors.FocusInk
                else -> status.tone.color()
            }
            StatusDot(dot)
            Spacer(Modifier.width(7.dp))
            Text(
                text = status.label,
                color = if (focused) PlexColors.FocusInk else status.tone.color(),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            status.extra?.let {
                Text(
                    it,
                    fontSize = 16.sp,
                    color = if (focused) PlexColors.FocusInk else PlexColors.TextSoft,
                    maxLines = 1,
                )
            }
        }
        status.progress?.let { ProgressBar(it, status.tone, focused) }
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(
        Modifier
            .size(8.dp)
            .background(color, CircleShape),
    )
}

/** Single-node draw-phase progress bar: one step per poll, no nested Box, clip, or graphicsLayer. */
@Composable
internal fun ProgressBar(fraction: Float, tone: ListTone, focused: Boolean, modifier: Modifier = Modifier) {
    val reducedMotion = rememberReducedMotion()
    val scale = remember { Animatable(fraction.coerceIn(0f, 1f)) }
    LaunchedEffect(fraction, reducedMotion) {
        val target = fraction.coerceIn(0f, 1f)
        if (reducedMotion) {
            scale.snapTo(target)
        } else {
            scale.animateTo(target, tween(PlexMotion.Bar, easing = PlexMotion.EnterEasing))
        }
    }
    val trackColor = if (focused) BarTrackFocused else BarTrack
    val fillColor = if (focused) PlexColors.FocusInk else tone.color()
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .drawBehind {
                val radius = CornerRadius(size.height / 2f)
                drawRoundRect(trackColor, cornerRadius = radius)
                val fillW = size.width * scale.value.coerceIn(0f, 1f)
                if (fillW > 0f) {
                    drawRoundRect(fillColor, size = Size(fillW, size.height), cornerRadius = radius)
                }
            },
    )
}
