package dev.wattz.plexui.ui.detail

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.allowRgb565
import coil3.request.crossfade
import coil3.size.Precision
import coil3.size.Scale
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexCredit
import dev.wattz.plexui.data.PlexMetadataDto
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.WatchState
import dev.wattz.plexui.data.buildTranscodePhotoUrl
import dev.wattz.plexui.ui.components.DpadHold
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.kit.HeldCardFocus
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.OptionItem
import dev.wattz.plexui.ui.kit.OptionRow
import dev.wattz.plexui.ui.kit.PosterCard
import dev.wattz.plexui.ui.kit.SelectedMark
import dev.wattz.plexui.ui.kit.focusRing
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.plexFocus
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/** Poster width in the More like this and More with panes (one full row fits the pane). */
internal val TitlePanePosterWidth = 112.dp

private val MoreMenuShape = RoundedCornerShape(PlexDimensions.RadiusPanel)
private val CastCardShape = RoundedCornerShape(PlexDimensions.RadiusCard)
private val TitlePaneRowPadding = PaddingValues(horizontal = PlexDimensions.SafeHorizontal, vertical = 10.dp)

private val CastNameStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 19.sp,
    color = PlexColors.TextPrimary,
)
private val CastRoleStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 15.sp,
    lineHeight = 18.sp,
    color = PlexColors.TextMutedAA,
)
private val DetailFactStyle = TextStyle(
    fontFamily = OutfitFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 17.sp,
    lineHeight = 22.sp,
    color = PlexColors.TextSoft,
)

private class BooleanRef(var value: Boolean = false)

/** Icons the kit does not have yet (Trailer, Download), drawn like KitIcons strokes. */
internal object TitleIcons {
    private fun builder(name: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)

    val Trailer: ImageVector by lazy {
        builder("Trailer").apply {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(6f, 5.5f)
                horizontalLineTo(18f)
                arcTo(2.5f, 2.5f, 0f, false, true, 20.5f, 8f)
                verticalLineTo(16f)
                arcTo(2.5f, 2.5f, 0f, false, true, 18f, 18.5f)
                horizontalLineTo(6f)
                arcTo(2.5f, 2.5f, 0f, false, true, 3.5f, 16f)
                verticalLineTo(8f)
                arcTo(2.5f, 2.5f, 0f, false, true, 6f, 5.5f)
                close()
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(10.5f, 9.5f)
                verticalLineTo(14.5f)
                lineTo(14.5f, 12f)
                close()
            }
        }.build()
    }

    val Download: ImageVector by lazy {
        builder("Download").apply {
            path(
                fill = null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 4f)
                verticalLineTo(14f)
                moveTo(7.5f, 9.5f)
                lineTo(12f, 14f)
                lineTo(16.5f, 9.5f)
                moveTo(5f, 18.5f)
                horizontalLineTo(19f)
            }
        }.build()
    }
}

/**
 * A secondary action as a round glass icon. Focus fills it cream and shows its label beside the
 * icon (a cut, as drawn in T2 f2). The label is always the accessibility name.
 */
@Composable
internal fun TitleIconAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .heightIn(min = PlexDimensions.ControlHeight)
            .widthIn(min = PlexDimensions.ControlHeight)
            .plexFocus(FocusKind.Button, interactionSource)
            .semantics { contentDescription = label },
        shape = ClickableSurfaceDefaults.shape(KitGlass.Shape),
        colors = KitGlass.colors(),
        border = KitGlass.border(),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = if (focused) 16.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(icon, contentDescription = null, tint = LocalContentColor.current, modifier = Modifier.size(20.dp))
            if (focused) {
                Text(label, style = MaterialTheme.typography.labelLarge, color = LocalContentColor.current, maxLines = 1)
            }
        }
    }
}

/**
 * Small opaque menu that pops from the More button's corner (T2 f2, MOTION 4.8 menu).
 * Focus stays inside; Back or a choice closes it and the caller returns focus to More.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TitleMoreMenu(
    open: Boolean,
    options: List<OptionItem>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!open) return
    val requester = remember { FocusRequester() }
    val reducedMotion = rememberReducedMotion()
    val pop = remember { Animatable(if (reducedMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        repeat(3) {
            if (runCatching { requester.requestFocus() }.getOrDefault(false)) return@repeat
            withFrameNanos { }
        }
    }
    LaunchedEffect(Unit) {
        if (!reducedMotion) pop.animateTo(1f, tween(PlexMotion.Menu, easing = PlexMotion.EnterEasing))
    }
    BackHandler(onBack = onDismiss)
    Column(
        modifier = modifier
            .graphicsLayer {
                val p = pop.value
                alpha = p
                val s = PlexMotion.PopScale + (1f - PlexMotion.PopScale) * p
                scaleX = s
                scaleY = s
                transformOrigin = TransformOrigin(0f, 0f)
            }
            .widthIn(min = 240.dp)
            .background(PlexColors.PanelFill, MoreMenuShape)
            .border(PlexDimensions.Hairline, PlexColors.Line, MoreMenuShape)
            .padding(8.dp)
            .focusRequester(requester)
            .focusGroup()
            .focusProperties { onExit = { cancelFocusChange() } },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { OptionRow(it) }
    }
}

/**
 * The tab strip under the hero. Moving across tabs switches the pane after [PlexMotion.Settle];
 * a tab passed within that time never loads. Selected is the coral underline; focus is cream.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TitleTabStrip(
    tabs: List<TitleTab>,
    activeTab: TitleTab,
    upToActions: FocusRequester,
    downToContent: FocusRequester?,
    activeTabFocus: FocusRequester,
    onSelectTab: (TitleTab) -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    val focusManager = LocalFocusManager.current
    val focusedCandidate = remember { MutableStateFlow<TitleTab?>(null) }
    val movingAcrossTabs = remember { BooleanRef(false) }
    val currentActiveTab by rememberUpdatedState(activeTab)
    val currentOnSelectTab by rememberUpdatedState(onSelectTab)

    LaunchedEffect(focusedCandidate) {
        focusedCandidate.collectLatest { candidate ->
            if (candidate == null || candidate == currentActiveTab) return@collectLatest
            delay(PlexMotion.Settle.toLong())
            currentOnSelectTab(candidate)
        }
    }

    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .padding(horizontal = PlexDimensions.SafeHorizontal - 14.dp)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    val direction = when (event.key) {
                        Key.DirectionLeft -> FocusDirection.Left
                        Key.DirectionRight -> FocusDirection.Right
                        else -> return@onPreviewKeyEvent false
                    }
                    movingAcrossTabs.value = true
                    focusManager.moveFocus(direction)
                    movingAcrossTabs.value = false
                    true
                }
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                key(tab) {
                    val isSelected = tab == activeTab
                    val interactionSource = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { onSelectTab(tab) },
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .heightIn(min = PlexDimensions.ControlHeight)
                            .then(if (isSelected) Modifier.focusRequester(activeTabFocus) else Modifier)
                            .plexFocus(FocusKind.Chip, interactionSource, reducedMotion)
                            .onFocusChanged { focusState ->
                                if (focusState.isFocused) {
                                    onFocused()
                                    if (movingAcrossTabs.value) focusedCandidate.value = tab
                                } else if (focusedCandidate.value == tab) {
                                    focusedCandidate.value = null
                                }
                            }
                            .focusProperties {
                                up = upToActions
                                if (downToContent != null) down = downToContent
                            }
                            .semantics {
                                role = Role.Tab
                                selected = isSelected
                            },
                        shape = ClickableSurfaceDefaults.shape(KitGlass.Shape),
                        colors = KitGlass.colors(
                            container = Color.Transparent,
                            content = if (isSelected) PlexColors.TextPrimary else PlexColors.TextMutedAA,
                        ),
                        scale = KitGlass.ScaleNone,
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.titleMedium,
                            color = LocalContentColor.current,
                            maxLines = 1,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
                        )
                        if (isSelected) {
                            SelectedMark(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .padding(bottom = 4.dp),
                                width = PlexDimensions.SelectedMarkWidth,
                            )
                        }
                    }
                }
            }
        }
        Box(
            Modifier
                .padding(horizontal = PlexDimensions.SafeHorizontal)
                .padding(top = 4.dp)
                .fillMaxWidth()
                .height(1.dp)
                .background(PlexColors.Line),
        )
    }
}

/** Swaps pane content in place: crisp fade on Standard TVs, direct cut on LowSpec / reduced motion. */
@Composable
internal fun <T> TitlePaneSwitch(
    target: T,
    modifier: Modifier = Modifier,
    content: @Composable (T) -> Unit,
) {
    val reducedMotion = rememberReducedMotion()
    val lowSpec = isLowSpecTv()
    if (reducedMotion || lowSpec) {
        Box(modifier = modifier, contentAlignment = Alignment.TopStart) {
            content(target)
        }
        return
    }
    AnimatedContent(
        targetState = target,
        modifier = modifier,
        contentAlignment = Alignment.TopStart,
        transitionSpec = {
            fadeIn(tween(PlexMotion.SwapIn, delayMillis = PlexMotion.SwapOut, easing = PlexMotion.EnterEasing)) togetherWith
                fadeOut(tween(PlexMotion.SwapOut, easing = PlexMotion.ExitEasing)) using null
        },
        label = "titlePane",
    ) { content(it) }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun MoreLikeThisPane(
    items: List<MediaItem>,
    server: SelectedServer,
    upToTabs: FocusRequester,
    firstItemFocus: FocusRequester,
    onOpen: (MediaItem) -> Unit,
    onZoneFocused: () -> Unit,
    onOptions: ((MediaItem) -> Unit)? = null,
    held: HeldCardFocus? = null,
) {
    val posters = remember(items) { items.distinctBy { "${it.type}/${it.ratingKey}" } }
    if (posters.isEmpty()) return
    TitlePosterLazyRow(
        items = posters,
        server = server,
        modifier = Modifier.onFocusChanged { if (it.hasFocus) onZoneFocused() },
        itemModifier = { index ->
            Modifier
                .then(if (index == 0) Modifier.focusRequester(firstItemFocus) else Modifier)
                .focusProperties { up = upToTabs }
        },
        onOpen = onOpen,
        onOptions = onOptions,
        held = held,
    )
}

@Composable
private fun TitlePosterLazyRow(
    items: List<MediaItem>,
    server: SelectedServer,
    modifier: Modifier = Modifier,
    itemModifier: (Int) -> Modifier,
    onOpen: (MediaItem) -> Unit,
    onOptions: ((MediaItem) -> Unit)? = null,
    held: HeldCardFocus? = null,
) {
    val density = LocalDensity.current
    val widthPx = with(density) { TitlePanePosterWidth.roundToPx() }
    val heightPx = widthPx * 3 / 2
    val listState = rememberLazyListState()
    val context = LocalPlatformContext.current
    val lowSpec = isLowSpecTv()
    val prefetched = remember(items, server, widthPx, heightPx) { HashSet<String>() }

    LaunchedEffect(listState, items, server, widthPx, heightPx, lowSpec) {
        val loader = SingletonImageLoader.get(context)
        val lookahead = if (lowSpec) 2 else 3
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .distinctUntilChanged()
            .collect { lastVisible ->
                if (lastVisible == null) return@collect
                if (DpadHold.isHeld()) DpadHold.held.first { !it }
                val start = lastVisible + 1
                val end = (lastVisible + lookahead).coerceAtMost(items.lastIndex)
                for (i in start..end) {
                    val url = buildTranscodePhotoUrl(
                        server.baseUrl,
                        items[i].posterPath,
                        server.accessToken,
                        widthPx,
                        heightPx,
                    ) ?: continue
                    if (!prefetched.add(url)) continue
                    loader.enqueue(
                        ImageRequest.Builder(context)
                            .data(url)
                            .size(widthPx, heightPx)
                            .precision(Precision.INEXACT)
                            .scale(Scale.FILL)
                            .allowRgb565(true)
                            .build(),
                    )
                }
            }
    }

    LazyRow(
        state = listState,
        contentPadding = TitlePaneRowPadding,
        horizontalArrangement = Arrangement.spacedBy(PlexDimensions.GapPoster),
        modifier = modifier.trackDpadHold(),
    ) {
        itemsIndexed(items, key = { _, it -> "${it.type}/${it.ratingKey}" }, contentType = { _, _ -> "poster" }) { index, media ->
            val key = "${media.type}/${media.ratingKey}"
            val imageUrl = remember(server, media.posterPath, widthPx, heightPx) {
                buildTranscodePhotoUrl(server.baseUrl, media.posterPath, server.accessToken, widthPx, heightPx)
            }
            PosterCard(
                title = media.primaryTitle,
                subtitle = media.year?.toString(),
                imageUrl = imageUrl,
                watched = media.watchState is WatchState.Watched,
                progressFraction = if (media.isPartiallyWatched) media.progressFraction else 0f,
                notOnServer = !media.isInLibrary,
                width = TitlePanePosterWidth,
                showCaption = false,
                modifier = itemModifier(index).then(
                    if (held != null && held.key == key) Modifier.focusRequester(held.requester) else Modifier,
                ),
                onClick = { onOpen(media) },
                onOptions = onOptions?.let { options ->
                    {
                        held?.key = key
                        options(media)
                    }
                },
            )
        }
    }
}

/**
 * Cast and crew pane: one row of round photos (cream ring on the photo only), the crew on one
 * line under it. OK on a person swaps the pane to "More with {name}"; Back returns to that person.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun CastPane(
    metadata: PlexMetadataDto?,
    server: SelectedServer,
    upToTabs: FocusRequester,
    firstCastFocus: FocusRequester,
    moreWithName: String?,
    moreWithId: String?,
    moreWithCheckedId: String?,
    moreWithItems: List<MediaItem>,
    onRequestMoreWith: ((PlexCredit) -> Unit)?,
    onNothingMoreWith: (String) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onZoneFocused: () -> Unit,
    onOptions: ((MediaItem) -> Unit)? = null,
    held: HeldCardFocus? = null,
) {
    if (metadata == null) return
    val cast = remember(metadata.roles) { metadata.roles.take(MAX_CAST_DISPLAY) }
    val crew = remember(metadata) { crewLine(metadata) }
    val reducedMotion = rememberReducedMotion()
    val density = LocalDensity.current
    val castSizePx = with(density) { 96.dp.roundToPx() }
    // The person whose "More with" was asked for; the cast row stays until the lookup answers.
    var openedFor by remember { mutableStateOf<PlexCredit?>(null) }
    var returnIndex by remember { mutableIntStateOf(0) }
    var restoreTick by remember { mutableIntStateOf(0) }
    val returnFocus = remember { FocusRequester() }
    val moreWithFirst = remember { FocusRequester() }
    // Hoisted so the row keeps its scroll while "More with" shows, and Back finds the person.
    val castListState = rememberLazyListState()

    val person = openedFor
    val ready = person != null && moreWithId == person.id && moreWithItems.isNotEmpty()
    val checkedEmpty = person != null && moreWithCheckedId == person.id && moreWithId != person.id

    LaunchedEffect(checkedEmpty) {
        if (checkedEmpty) {
            openedFor = null
            onNothingMoreWith(person.tag)
        }
    }
    LaunchedEffect(restoreTick) {
        if (restoreTick == 0) return@LaunchedEffect
        repeat(3) {
            withFrameNanos { }
            if (runCatching { returnFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
        }
    }
    BackHandler(enabled = person != null) {
        openedFor = null
        restoreTick++
    }

    TitlePaneSwitch(
        target = if (ready) person else null,
        modifier = Modifier.onFocusChanged { if (it.hasFocus) onZoneFocused() },
    ) { shown ->
        if (shown == null) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (cast.isNotEmpty()) {
                    LazyRow(
                        state = castListState,
                        contentPadding = TitlePaneRowPadding,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.trackDpadHold(),
                    ) {
                        itemsIndexed(cast, key = { idx, c -> c.id ?: "${c.tag}_$idx" }, contentType = { _, _ -> "cast" }) { index, credit ->
                            CastFace(
                                person = credit,
                                server = server,
                                sizePx = castSizePx,
                                reducedMotion = reducedMotion,
                                modifier = Modifier
                                    .then(if (index == 0) Modifier.focusRequester(firstCastFocus) else Modifier)
                                    .then(if (index == returnIndex) Modifier.focusRequester(returnFocus) else Modifier)
                                    .focusProperties { up = upToTabs },
                                onClick = onRequestMoreWith?.let { request ->
                                    {
                                        if (!credit.id.isNullOrBlank()) {
                                            returnIndex = index
                                            openedFor = credit
                                            request(credit)
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                val line = if (person != null) listOf(DetailRow(TitleCopy.LOOKING, "")) else crew
                if (line.isNotEmpty()) {
                    Row(
                        modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        line.forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    row.label,
                                    style = PlexTextStyles.BodyLargeSemiBold,
                                    color = PlexColors.TextSoft,
                                    maxLines = 1,
                                )
                                if (row.value.isNotEmpty()) {
                                    Text(
                                        row.value,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = PlexColors.TextMutedAA,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            LaunchedEffect(shown.id) {
                repeat(3) {
                    withFrameNanos { }
                    if (runCatching { moreWithFirst.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = TitleCopy.moreWith(moreWithName ?: shown.tag),
                    style = MaterialTheme.typography.titleLarge,
                    color = PlexColors.TextPrimary,
                    modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal),
                )
                TitlePosterLazyRow(
                    items = moreWithItems,
                    server = server,
                    itemModifier = { index ->
                        Modifier
                            .then(if (index == 0) Modifier.focusRequester(moreWithFirst) else Modifier)
                            .focusProperties { up = upToTabs }
                    },
                    onOpen = onOpen,
                    onOptions = onOptions,
                    held = held,
                )
            }
        }
    }
}

@Composable
private fun CastFace(
    person: PlexCredit,
    server: SelectedServer,
    sizePx: Int,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)?,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused = interactionSource.collectIsFocusedAsState()
    val context = LocalPlatformContext.current
    val thumbUrl = remember(person.thumb, server, sizePx) {
        buildTranscodePhotoUrl(server.baseUrl, person.thumb, server.accessToken, sizePx, sizePx)
    }
    val thumbRequest = remember(context, thumbUrl, sizePx) {
        thumbUrl?.let { url ->
            ImageRequest.Builder(context)
                .data(url)
                .size(sizePx, sizePx)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .allowRgb565(true)
                .crossfade(false)
                .build()
        }
    }
    val initials = remember(person.tag) { castInitials(person.tag) }
    val accessible = remember(person.tag, person.role) {
        listOfNotNull(person.tag, person.role).joinToString(", ")
    }
    var imgFailed by remember(thumbUrl) { mutableStateOf(false) }

    Surface(
        onClick = { onClick?.invoke() },
        interactionSource = interactionSource,
        modifier = modifier
            .width(104.dp)
            .plexFocus(FocusKind.Card, interactionSource, reducedMotion)
            .semantics { contentDescription = accessible },
        shape = ClickableSurfaceDefaults.shape(CastCardShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = PlexColors.TextPrimary,
            focusedContainerColor = Color.Transparent,
            focusedContentColor = PlexColors.TextPrimary,
            pressedContainerColor = Color.Transparent,
            pressedContentColor = PlexColors.TextPrimary,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .padding(top = 6.dp)
                    .size(96.dp)
                    .focusRing(focused, CircleShape, gap = 2.dp)
                    .clip(CircleShape)
                    .background(PlexColors.RaisedSurface),
                contentAlignment = Alignment.Center,
            ) {
                if (thumbRequest == null || imgFailed) {
                    Text(initials, style = MaterialTheme.typography.titleLarge, color = PlexColors.TextPrimary)
                } else {
                    AsyncImage(
                        model = thumbRequest,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onError = { imgFailed = true },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = person.tag,
                style = CastNameStyle,
                color = PlexColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            person.role?.trim()?.takeIf { it.isNotEmpty() }?.let { role ->
                Text(
                    text = role,
                    style = CastRoleStyle,
                    color = PlexColors.TextMutedAA,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Details in two columns (T2 f4). Not focusable; [lead] is an optional synopsis or tagline line. */
@Composable
internal fun DetailsPane(rows: List<DetailRow>, lead: String? = null, leadLines: Int = 1) {
    val (left, right) = remember(rows) { splitDetailColumns(rows) }
    Column(
        modifier = Modifier.padding(horizontal = PlexDimensions.SafeHorizontal, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!lead.isNullOrBlank()) {
            Text(
                text = lead,
                style = MaterialTheme.typography.bodyLarge,
                color = PlexColors.TextSoft,
                maxLines = leadLines,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(0.8f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(40.dp)) {
            DetailColumn(left, Modifier.weight(1f))
            DetailColumn(right, Modifier.weight(1f))
        }
    }
}

@Composable
private fun DetailColumn(rows: List<DetailRow>, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(
                    row.label,
                    style = DetailFactStyle,
                    color = PlexColors.TextMutedAA,
                    maxLines = 1,
                    modifier = Modifier.width(130.dp),
                )
                Text(
                    row.value,
                    style = DetailFactStyle,
                    color = PlexColors.TextSoft,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
