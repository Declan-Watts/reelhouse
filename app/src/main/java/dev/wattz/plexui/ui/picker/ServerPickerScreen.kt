package dev.wattz.plexui.ui.picker

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.PlexSpinner
import dev.wattz.plexui.ui.kit.SkeletonBlock
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.settings.AccountCopy
import dev.wattz.plexui.ui.settings.AccountIcons
import dev.wattz.plexui.ui.settings.SignOutConfirmDialog
import dev.wattz.plexui.ui.signin.WelcomeWall
import dev.wattz.plexui.ui.signin.Wordmark
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.plexFocus

private val CardShape = RoundedCornerShape(16.dp)
private val CurrentBadgeShape = RoundedCornerShape(6.dp)
private val CardWidth = 268.dp
private val CardHeight = 200.dp
private val DisabledCardContainer = PlexColors.Surface.copy(alpha = 0.65f)
private val FocusedMutedInk = PlexColors.FocusInk.copy(alpha = 0.75f)
private val FailedDotFocused = Color(0xFFD2402A)

@Stable
private class ServerFocusPool {
    private val map = HashMap<String, FocusRequester>()
    operator fun get(id: String): FocusRequester? = map[id]
    fun getOrPut(id: String): FocusRequester = map.getOrPut(id) { FocusRequester() }
    fun prune(activeIds: Set<String>) {
        val iterator = map.keys.iterator()
        while (iterator.hasNext()) {
            if (iterator.next() !in activeIds) iterator.remove()
        }
    }
}

/**
 * A3 server pick: large cards, Left/Right between servers, OK connects, Down to Sign out.
 * Switch mode: Back cancels and keeps your place (the account pill takes focus in MainShell).
 */
@Composable
fun ServerPickerScreen(
    viewModel: ServerPickerViewModel,
    onServerSelected: () -> Unit,
    onSignedOut: () -> Unit,
    mode: PickerMode = PickerMode.Onboarding,
    onCancel: () -> Unit = {},
    authNotice: String? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val cardFocus = remember { ServerFocusPool() }
    val retryFocus = remember { FocusRequester() }
    val signOutFocus = remember { FocusRequester() }
    var lastChosenServerId by remember { mutableStateOf<String?>(null) }
    var hasFocusedOnce by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(state.servers) {
        if (state.servers.isNotEmpty()) {
            cardFocus.prune(state.servers.mapTo(HashSet(state.servers.size * 2)) { it.id })
        }
    }

    BackHandler(enabled = mode == PickerMode.Switch && !showSignOutConfirm) {
        if (viewModel.cancel()) onCancel()
    }

    LaunchedEffect(state.serverReady) {
        if (state.serverReady) {
            viewModel.commitSelection()
            onServerSelected()
        }
    }

    LaunchedEffect(state.servers, state.isLoading, state.noServersFound, state.errorMessage) {
        if (state.isLoading) return@LaunchedEffect
        if (state.servers.isNotEmpty() && !hasFocusedOnce) {
            val target = lastChosenServerId
                ?: state.currentServerId?.takeIf { id -> state.servers.any { it.id == id } }
                ?: state.servers.first().id
            cardFocus[target]?.let {
                hasFocusedOnce = true
                runCatching { it.requestFocus() }
            }
        } else if (state.servers.isEmpty() && (state.noServersFound || state.errorMessage != null)) {
            runCatching { retryFocus.requestFocus() }
        }
    }

    LaunchedEffect(state.connectingServerId) {
        state.connectingServerId?.let { lastChosenServerId = it }
    }

    // A failed connect keeps focus on that card so OK retries at once.
    LaunchedEffect(state.connectingServerId, state.failedConnectIds) {
        val chosen = lastChosenServerId
        if (state.connectingServerId == null && chosen != null && chosen in state.failedConnectIds) {
            cardFocus[chosen]?.let { runCatching { it.requestFocus() } }
        }
    }

    WelcomeWall(dim = 0.6f) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 64.dp, bottom = 40.dp),
        ) {
            Column(Modifier.padding(horizontal = 64.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Wordmark(fontSize = 22.sp)
                Text(
                    text = when {
                        state.isLoading -> AccountCopy.FINDING_SERVERS
                        state.noServersFound -> AccountCopy.NO_SERVERS
                        mode == PickerMode.Switch -> AccountCopy.SWITCH_SERVER
                        else -> AccountCopy.CHOOSE_SERVER
                    },
                    fontFamily = OutfitFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 40.sp,
                    lineHeight = 46.sp,
                    color = PlexColors.TextPrimary,
                )
                Text(
                    text = authNotice ?: if (state.noServersFound) AccountCopy.NO_SERVERS_BODY else AccountCopy.PICK_SUB,
                    fontSize = 19.sp,
                    lineHeight = 26.sp,
                    color = PlexColors.TextSoft,
                    modifier = Modifier
                        .width(720.dp)
                        .semantics { if (authNotice != null) liveRegion = LiveRegionMode.Polite },
                )
            }

            Spacer(Modifier.height(36.dp))

            when {
                state.isLoading -> SkeletonGroup(delayMs = 0L) {
                    Row(Modifier.padding(horizontal = 64.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        repeat(3) { SkeletonBlock(width = CardWidth, height = CardHeight, radius = 16.dp) }
                    }
                }

                state.servers.isEmpty() && (state.noServersFound || state.errorMessage != null) -> {
                    Column(Modifier.padding(horizontal = 64.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        state.errorMessage?.let {
                            Text(
                                text = it,
                                fontSize = 19.sp,
                                color = PlexColors.StatusFailed,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                            )
                        }
                        KitButton(
                            label = AccountCopy.TRY_AGAIN,
                            icon = AccountIcons.Refresh,
                            variant = KitButtonVariant.Primary,
                            onClick = {
                                hasFocusedOnce = false
                                viewModel.loadServers()
                            },
                            modifier = Modifier.focusRequester(retryFocus),
                        )
                    }
                }

                else -> LazyRow(
                    modifier = Modifier.trackDpadHold(),
                    contentPadding = PaddingValues(horizontal = 64.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    items(state.servers, key = { it.id }, contentType = { "server" }) { server ->
                        val requester = remember(server.id) { cardFocus.getOrPut(server.id) }
                        val isCurrent = mode == PickerMode.Switch && server.id == state.currentServerId
                        ServerCard(
                            server = server,
                            ownership = formatServerOwnership(server),
                            isCurrent = isCurrent,
                            status = formatServerCardStatus(
                                isCurrent = isCurrent,
                                currentKind = state.currentConnectionKind,
                                probeStatus = state.probeStatuses[server.id] ?: ServerProbeStatus.NotChecked,
                                isConnecting = state.connectingServerId == server.id,
                                failedConnect = server.id in state.failedConnectIds,
                            ),
                            enabled = state.connectingServerId == null || state.connectingServerId == server.id,
                            onClick = {
                                lastChosenServerId = server.id
                                viewModel.selectServer(server)
                            },
                            modifier = Modifier.focusRequester(requester),
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            if (!state.isLoading) {
                Row(
                    modifier = Modifier.padding(horizontal = 64.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(AccountCopy.NOT_RIGHT_ACCOUNT, fontSize = 17.sp, color = PlexColors.TextMutedAA)
                    KitButton(
                        label = AccountCopy.SIGN_OUT,
                        variant = KitButtonVariant.Ghost,
                        onClick = { showSignOutConfirm = true },
                        modifier = Modifier.focusRequester(signOutFocus),
                    )
                }
            }
        }

        SignOutConfirmDialog(
            open = showSignOutConfirm,
            onConfirm = {
                showSignOutConfirm = false
                if (viewModel.cancel()) onSignedOut()
            },
            onCancel = {
                showSignOutConfirm = false
                runCatching { signOutFocus.requestFocus() }
            },
        )
    }
}

@Composable
private fun ServerCard(
    server: PlexServer,
    ownership: String,
    isCurrent: Boolean,
    status: ServerRowStatusDisplay,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .size(CardWidth, CardHeight)
            .plexFocus(FocusKind.WideCard, interactionSource),
        shape = ClickableSurfaceDefaults.shape(CardShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = PlexColors.Surface,
            contentColor = PlexColors.TextPrimary,
            focusedContainerColor = PlexColors.FocusFill,
            focusedContentColor = PlexColors.FocusInk,
            pressedContainerColor = PlexColors.FocusFill,
            pressedContentColor = PlexColors.FocusInk,
            disabledContainerColor = DisabledCardContainer,
            disabledContentColor = PlexColors.TextMutedAA,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        val ink = LocalContentColor.current
        val focused = ink == PlexColors.FocusInk
        val muted = if (focused) FocusedMutedInk else PlexColors.TextMutedAA
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(AccountIcons.Server, contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
            Text(
                text = server.name,
                fontSize = 22.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
            Text(ownership, fontSize = 16.sp, lineHeight = 21.sp, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                StatusLine(status, focused, Modifier.weight(1f))
                if (isCurrent) {
                    Text(
                        text = AccountCopy.CURRENT,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ink,
                        modifier = Modifier
                            .border(1.dp, ink.copy(alpha = 0.5f), CurrentBadgeShape)
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusLine(status: ServerRowStatusDisplay, focused: Boolean, modifier: Modifier) {
    val tone = when (status.tone) {
        ServerStatusTone.Current, ServerStatusTone.Available -> PlexColors.StatusReady
        ServerStatusTone.Checking -> PlexColors.StatusWaiting
        ServerStatusTone.Unreachable -> PlexColors.StatusFailed
        ServerStatusTone.Neutral -> PlexColors.TextMutedAA
    }
    // On the cream focus fill every status reads in ink; failed keeps a darker red dot.
    val text = if (focused) PlexColors.FocusInk else tone
    val dot = if (focused) (if (status.tone == ServerStatusTone.Unreachable) FailedDotFocused else PlexColors.FocusInk) else tone
    Row(
        modifier = modifier.semantics { if (status.tone == ServerStatusTone.Unreachable) liveRegion = LiveRegionMode.Assertive },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (status.showSpinner) {
            PlexSpinner(size = 14.dp, strokeWidth = 2.dp, contentDescription = "Connecting")
        } else {
            Box(Modifier.size(8.dp).background(dot, CircleShape))
        }
        Text(status.text, fontSize = 16.sp, color = text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
