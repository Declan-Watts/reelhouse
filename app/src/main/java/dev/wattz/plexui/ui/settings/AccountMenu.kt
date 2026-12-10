package dev.wattz.plexui.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.PlexIdentity
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val MenuShape = RoundedCornerShape(14.dp)
private val ItemShape = RoundedCornerShape(10.dp)

/**
 * A2 account menu: three items anchored under the account pill (Switch server, Settings, Sign out)
 * and one quiet "who on where" line. Grows from the pill's corner (scale 0.96 + fade).
 * Back reverses it and MainShell returns focus to the pill.
 */
@Composable
internal fun AccountMenu(
    serverName: String,
    @Suppress("UNUSED_PARAMETER") soundsEnabled: Boolean,
    @Suppress("UNUSED_PARAMETER") trailersEnabled: Boolean,
    @Suppress("UNUSED_PARAMETER") onToggleSounds: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onToggleTrailers: () -> Unit,
    onSwitchServer: () -> Unit,
    onOpenSettings: () -> Unit,
    onSignOut: () -> Unit,
    onDismiss: () -> Unit,
    accountName: String? = null,
    @Suppress("UNUSED_PARAMETER") avatarUrl: String? = null,
    @Suppress("UNUSED_PARAMETER") serverId: String? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? PlexUiApp
    val scope = rememberCoroutineScope()
    val reduced = rememberReducedMotion()
    var loadedIdentity by remember { mutableStateOf<PlexIdentity?>(null) }
    var showSignOutConfirm by remember { mutableStateOf(false) }
    val progress = remember { Animatable(if (reduced) 1f else 0f) }

    LaunchedEffect(app, accountName) {
        if (app == null || !accountName.isNullOrBlank()) return@LaunchedEffect
        val token = runCatching { app.sessionStore.sessionFlow.first().authToken }.getOrNull() ?: return@LaunchedEffect
        val clientId = runCatching { app.sessionStore.getOrCreateClientId() }.getOrNull() ?: return@LaunchedEffect
        loadedIdentity = try {
            app.plexAuthApi.fetchIdentity(clientId, token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    val resolvedName = accountName?.takeIf { it.isNotBlank() }
        ?: formatAccountDisplayName(loadedIdentity, "Plex account")

    val switchFocus = remember { FocusRequester() }
    val signOutFocus = remember { FocusRequester() }

    // Run entrance animation and initial focus acquisition in parallel so focus retry never stalls open.
    LaunchedEffect(Unit) {
        if (!reduced) progress.animateTo(1f, tween(PlexMotion.Menu, easing = PlexMotion.EnterEasing))
    }
    LaunchedEffect(Unit) {
        for (attempt in 0 until 4) {
            if (runCatching { switchFocus.requestFocus() }.getOrDefault(false)) break
            withFrameNanos { }
        }
    }

    // Back reverses the open before MainShell removes the menu.
    BackHandler(enabled = !showSignOutConfirm) {
        scope.launch {
            if (!reduced) progress.animateTo(0f, tween(PlexMotion.Menu, easing = PlexMotion.ExitEasing))
            onDismiss()
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
        if (!showSignOutConfirm) {
            Column(
                modifier = Modifier
                    .padding(top = 66.dp, end = 48.dp)
                    .width(280.dp)
                    .graphicsLayer {
                        val p = progress.value
                        alpha = p
                        scaleX = 0.96f + 0.04f * p
                        scaleY = 0.96f + 0.04f * p
                        transformOrigin = TransformOrigin(1f, 0f)
                    }
                    .background(PlexColors.PanelFill, MenuShape)
                    .border(PlexDimensions.Hairline, PlexColors.Line, MenuShape)
                    .padding(8.dp)
                    .focusGroup()
                    .focusProperties { onExit = { cancelFocusChange() } },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                MenuItem(AccountIcons.Server, AccountCopy.SWITCH_SERVER, onSwitchServer, Modifier.focusRequester(switchFocus))
                MenuItem(AccountIcons.Gear, AccountCopy.SETTINGS, onOpenSettings)
                MenuItem(
                    AccountIcons.SignOut,
                    AccountCopy.SIGN_OUT,
                    { showSignOutConfirm = true },
                    Modifier.focusRequester(signOutFocus),
                    danger = true,
                )
                Text(
                    text = AccountCopy.menuFooter(resolvedName, serverName),
                    fontSize = 15.sp,
                    lineHeight = 19.sp,
                    color = PlexColors.TextMutedAA,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 4.dp),
                )
            }
        }

        SignOutConfirmDialog(
            open = showSignOutConfirm,
            onConfirm = {
                showSignOutConfirm = false
                onSignOut()
            },
            onCancel = {
                showSignOutConfirm = false
                scope.launch {
                    repeat(4) {
                        withFrameNanos { }
                        if (runCatching { signOutFocus.requestFocus() }.getOrDefault(false)) return@launch
                    }
                }
            },
        )
    }
}

/** One A2 menu row: icon + label; cream fill on focus; danger is soft red at rest and cream when focused. */
@Composable
internal fun MenuItem(
    icon: ImageVector?,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    trailing: String? = null,
) {
    val rest = if (danger) PlexColors.StatusFailed else PlexColors.TextPrimary
    Surface(
        onClick = onClick,
        interactionSource = remember { MutableInteractionSource() },
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp),
        shape = ClickableSurfaceDefaults.shape(ItemShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = rest,
            focusedContainerColor = PlexColors.FocusFill,
            focusedContentColor = PlexColors.FocusInk,
            pressedContainerColor = PlexColors.FocusFill,
            pressedContentColor = PlexColors.FocusInk,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val ink = LocalContentColor.current
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (danger || ink == PlexColors.FocusInk) ink else PlexColors.TextMutedAA,
                    modifier = Modifier.size(20.dp),
                )
            }
            Text(label, fontSize = 18.sp, color = ink, modifier = Modifier.weight(1f), maxLines = 1)
            if (trailing != null) Text(trailing, fontSize = 16.sp, color = ink.copy(alpha = 0.75f))
        }
    }
}
