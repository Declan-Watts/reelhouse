package dev.wattz.plexui.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
import dev.wattz.plexui.data.DownloadsRepository
import dev.wattz.plexui.R
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.plexFocus
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay

enum class MainTab(val label: String) {
    Home("Home"),
    Browse("Browse"),
    Search("Search"),
    Watchlist("Watchlist"),
    Downloads("Downloads"),
    ;

    companion object {
        /** Tabs this build shows: Downloads only when a downloads relay is configured. */
        val shown: List<MainTab> = entries.filter { it != Downloads || DownloadsRepository.enabled }
    }
}

private val PillShape = RoundedCornerShape(50)
private val AccountPillContainer = PlexColors.RaisedSurface.copy(alpha = 0.78f)
private val AccountPillContent = PlexColors.TextPrimary.copy(alpha = 0.9f)

/**
 * Top bar: Reelhouse wordmark, five tabs with coral underline, and account pill with avatar.
 * Backward-compatible overload accepting a plain [Boolean] [scrolled] flag.
 */
@Composable
fun TopTabs(
    selected: MainTab,
    serverName: String,
    onSelect: (MainTab) -> Unit,
    onAccount: () -> Unit,
    modifier: Modifier = Modifier,
    selectedTabFocus: FocusRequester? = null,
    scrolled: Boolean = false,
    accountName: String? = null,
    avatarUrl: String? = null,
    accountFocus: FocusRequester? = null,
    focusable: Boolean = true,
) {
    TopTabs(
        selected = selected,
        serverName = serverName,
        onSelect = onSelect,
        onAccount = onAccount,
        scrolled = { scrolled },
        modifier = modifier,
        selectedTabFocus = selectedTabFocus,
        accountName = accountName,
        avatarUrl = avatarUrl,
        accountFocus = accountFocus,
        focusable = focusable,
    )
}

/**
 * Top bar: Reelhouse wordmark, five tabs with coral underline, and account pill with avatar.
 * Reads [scrolled] lazily inside [derivedStateOf] and drawBehind so parent screens never recompose
 * on scroll transitions, and Home focus changes never recompose the bar.
 */
@Composable
fun TopTabs(
    selected: MainTab,
    serverName: String,
    onSelect: (MainTab) -> Unit,
    onAccount: () -> Unit,
    scrolled: () -> Boolean,
    modifier: Modifier = Modifier,
    selectedTabFocus: FocusRequester? = null,
    accountName: String? = null,
    avatarUrl: String? = null,
    accountFocus: FocusRequester? = null,
    focusable: Boolean = true,
) {
    val reducedMotion = rememberReducedMotion()
    var barHasFocus by remember { mutableStateOf(false) }
    var arrowPressed by remember { mutableStateOf(false) }
    var pendingArrowTab by remember { mutableStateOf<MainTab?>(null) }

    LaunchedEffect(pendingArrowTab, selected) {
        val target = pendingArrowTab ?: return@LaunchedEffect
        if (target != selected) {
            delay(if (reducedMotion) 0L else PlexMotion.Settle.toLong())
            onSelect(target)
        }
        pendingArrowTab = null
    }

    // DS-A: the header turns solid as a cut (MOTION-SPEC "Header turns solid"): a fade would be a
    // translucent full-width layer over moving rows. Read lazily via derivedStateOf + drawBehind.
    val scrolledProvider by rememberUpdatedState(scrolled)
    val dimChrome by remember {
        derivedStateOf { scrolledProvider() && !barHasFocus }
    }
    val chromeAlphaState = animateFloatAsState(
        targetValue = if (dimChrome) 0.55f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else PlexMotion.Fast, easing = LinearEasing),
        label = "topTabsChromeDim",
    )
    val selectedTabAlphaState = animateFloatAsState(
        targetValue = if (dimChrome) 0.82f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else PlexMotion.Fast, easing = LinearEasing),
        label = "topTabsSelectedDim",
    )

    val displayName = accountName?.trim()?.takeIf { it.isNotEmpty() }
    val _unusedServerName = serverName

    Row(
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { barHasFocus = it.hasFocus }
            .drawBehind {
                if (scrolledProvider()) {
                    drawRect(PlexColors.HeaderSolid)
                    val strokePx = 1.dp.toPx()
                    drawLine(
                        color = PlexColors.Line,
                        start = Offset(0f, size.height - strokePx / 2f),
                        end = Offset(size.width, size.height - strokePx / 2f),
                        strokeWidth = strokePx,
                    )
                }
            }
            .padding(
                start = PlexDimensions.SafeHorizontal,
                end = PlexDimensions.SafeHorizontal,
                top = PlexDimensions.SafeTop,
                bottom = 12.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            // Icon and wordmark never overlap: per-draw alpha gives the same pixels without a layer buffer.
            modifier = Modifier.graphicsLayer {
                alpha = chromeAlphaState.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_brand_mark),
                contentDescription = null,
                tint = Color.Unspecified,
                modifier = Modifier.size(26.dp),
            )
            Text(
                text = "Reelhouse",
                style = PlexTextStyles.BrandWordmark,
                color = PlexColors.TextPrimary,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(24.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown &&
                    (event.key == Key.DirectionLeft || event.key == Key.DirectionRight)
                ) {
                    arrowPressed = true
                }
                false
            },
        ) {
            MainTab.shown.forEach { tab ->
                val isSelected = tab == selected
                TabItem(
                    tab = tab,
                    selected = isSelected,
                    dimAlpha = if (isSelected) selectedTabAlphaState else chromeAlphaState,
                    focusable = focusable,
                    onFocused = {
                        if (arrowPressed && !isSelected) {
                            pendingArrowTab = tab
                        } else if (arrowPressed && isSelected) {
                            pendingArrowTab = null
                        }
                        arrowPressed = false
                    },
                    onClick = {
                        pendingArrowTab = null
                        if (!isSelected) onSelect(tab)
                    },
                    modifier = if (isSelected && selectedTabFocus != null) {
                        Modifier.focusRequester(selectedTabFocus)
                    } else {
                        Modifier
                    },
                )
            }
        }
        Spacer(Modifier.weight(1f))
        AccountPill(
            displayName = displayName,
            avatarUrl = avatarUrl,
            dimAlpha = chromeAlphaState,
            focusable = focusable,
            onClick = onAccount,
            modifier = if (accountFocus != null) Modifier.focusRequester(accountFocus) else Modifier,
        )
    }
}

@Composable
private fun AccountPill(
    displayName: String?,
    avatarUrl: String?,
    dimAlpha: State<Float>,
    focusable: Boolean,
    onClick: () -> Unit,
    modifier: Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val initial = displayName?.trim()?.firstOrNull()?.uppercaseChar()?.toString()
    val context = LocalPlatformContext.current
    val avatarSizePx = with(LocalDensity.current) { 24.dp.roundToPx() }
    val avatarRequest = remember(context, avatarUrl, avatarSizePx) {
        avatarUrl?.takeIf { it.isNotBlank() }?.let { url ->
            ImageRequest.Builder(context)
                .data(url)
                .size(avatarSizePx, avatarSizePx)
                .precision(Precision.INEXACT)
                .scale(Scale.FILL)
                .allowRgb565(true)
                .crossfade(false)
                .build()
        }
    }

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            .graphicsLayer {
                alpha = dimAlpha.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .focusProperties { canFocus = focusable }
            .plexFocus(FocusKind.Chip, interactionSource)
            .semantics {
                contentDescription = if (displayName != null) "Account: $displayName" else "Account"
            },
        shape = ClickableSurfaceDefaults.shape(PillShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = AccountPillContainer,
            contentColor = AccountPillContent,
            focusedContainerColor = PlexColors.TextPrimary,
            focusedContentColor = PlexColors.Background,
            pressedContainerColor = PlexColors.TextPrimary,
            pressedContentColor = PlexColors.Background,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(PlexColors.RaisedSurface),
                contentAlignment = Alignment.Center,
            ) {
                if (initial != null) {
                    Text(
                        text = initial,
                        style = PlexTextStyles.MicroBadge,
                        color = PlexColors.TextPrimary,
                    )
                } else {
                    Icon(
                        imageVector = KitIcons.Account,
                        contentDescription = null,
                        tint = PlexColors.TextPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                }
                if (avatarRequest != null) {
                    AsyncImage(
                        model = avatarRequest,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            // While the name loads the pill reads "Account", as on web.
            Text(
                text = displayName ?: "Account",
                style = MaterialTheme.typography.labelMedium,
                color = LocalContentColor.current,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp),
            )
            Icon(
                imageVector = KitIcons.ChevronDown,
                contentDescription = null,
                tint = LocalContentColor.current,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun TabItem(
    tab: MainTab,
    selected: Boolean,
    dimAlpha: State<Float>,
    focusable: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        modifier = modifier
            // Dimmed only while the bar has no focus, so the cream fill is never under the text at
            // alpha < 1: label and bar do not overlap and per-draw alpha gives the same pixels.
            .graphicsLayer {
                alpha = dimAlpha.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .focusProperties { canFocus = focusable }
            .plexFocus(FocusKind.Chip, interactionSource)
            .onFocusChanged { if (it.isFocused) onFocused() },
        shape = ClickableSurfaceDefaults.shape(PillShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (selected) PlexColors.TextPrimary else PlexColors.TextMuted,
            focusedContainerColor = PlexColors.TextPrimary,
            focusedContentColor = PlexColors.Background,
            pressedContainerColor = PlexColors.TextPrimary,
            pressedContentColor = PlexColors.Background,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Text(
            text = tab.label,
            style = MaterialTheme.typography.titleMedium,
            color = LocalContentColor.current,
            modifier = Modifier
                .drawBehind {
                    if (!selected) return@drawBehind
                    val barW = 20.dp.toPx()
                    val barH = 3.dp.toPx()
                    val bottomPad = 7.dp.toPx()
                    val radius = barH / 2f
                    drawRoundRect(
                        color = PlexColors.Accent,
                        topLeft = Offset((size.width - barW) / 2f, size.height - bottomPad - barH),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(radius, radius),
                    )
                }
                .padding(start = 14.dp, end = 14.dp, top = 7.dp, bottom = 13.dp),
        )
    }
}
