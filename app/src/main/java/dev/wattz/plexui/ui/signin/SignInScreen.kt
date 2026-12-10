package dev.wattz.plexui.ui.signin

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.SkeletonBlock
import dev.wattz.plexui.ui.kit.SkeletonGroup
import dev.wattz.plexui.ui.settings.AccountCopy
import dev.wattz.plexui.ui.settings.AccountIcons
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val PanelShape = RoundedCornerShape(12.dp)
private val QrShape = RoundedCornerShape(8.dp)
private val QrSize = 118.dp
private val ErrorBorderColor = PlexColors.StatusFailed.copy(alpha = 0.45f)

/**
 * A3 Welcome wall (TV): the promise on the left, the sign-in code, QR and three steps on the right.
 * One focus stop: Get new code (Try again in the error state).
 */
@Composable
fun SignInScreen(
    viewModel: SignInViewModel,
    onSignedIn: () -> Unit,
    authNotice: String? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? PlexUiApp
    LaunchedEffect(app, viewModel) {
        app?.networkMonitor?.isOnline?.let(viewModel::attachOnlineState)
    }

    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val actionFocus = remember { FocusRequester() }
    // Encode native-module QR off the Main thread so Frame 1 never blocks on ZXing.
    val qrBitmap by produceState<ImageBitmap?>(null, PLEX_LINK_QR_URL) {
        value = withContext(Dispatchers.Default) {
            renderNativeQrImageBitmap(PLEX_LINK_QR_URL)
        }
    }

    LaunchedEffect(state.signedIn) {
        if (state.signedIn) onSignedIn()
    }

    val showError = state.errorMessage != null || (state.isOffline && state.code == null)

    // The panel's only stop. Re-request when it swaps between Get new code and Try again.
    LaunchedEffect(showError) {
        repeat(4) {
            if (runCatching { actionFocus.requestFocus() }.getOrDefault(false)) return@LaunchedEffect
            withFrameNanos { }
        }
    }

    WelcomeWall {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 64.dp, end = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(36.dp),
        ) {
            Promise(Modifier.width(400.dp))
            Column(
                modifier = Modifier
                    .width(420.dp)
                    .background(PlexColors.PanelFill, PanelShape)
                    .then(
                        if (showError) {
                            Modifier.border(1.dp, ErrorBorderColor, PanelShape)
                        } else {
                            Modifier
                        },
                    )
                    .padding(28.dp),
            ) {
                if (authNotice != null) {
                    Text(
                        text = authNotice,
                        fontSize = 17.sp,
                        lineHeight = 22.sp,
                        color = PlexColors.TextPrimary,
                        modifier = Modifier
                            .padding(bottom = 12.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (showError) {
                    ErrorBody(
                        message = state.errorMessage ?: AccountCopy.OFFLINE_BODY,
                        onRetry = viewModel::retry,
                        focus = actionFocus,
                    )
                } else {
                    CodeBody(state = state, qr = qrBitmap, onNewCode = viewModel::retry, focus = actionFocus)
                }
            }
        }
    }
}

@Composable
private fun Promise(modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Wordmark()
        Text(
            text = AccountCopy.PROMISE,
            fontFamily = OutfitFontFamily,
            fontWeight = FontWeight.SemiBold,
            fontSize = 52.sp,
            lineHeight = 58.sp,
            color = PlexColors.TextPrimary,
        )
        Text(
            text = AccountCopy.PROMISE_SUB,
            fontSize = 19.sp,
            lineHeight = 26.sp,
            color = PlexColors.TextSoft,
        )
    }
}

@Composable
private fun CodeBody(
    state: SignInUiState,
    qr: ImageBitmap?,
    onNewCode: () -> Unit,
    focus: FocusRequester,
) {
    Text(AccountCopy.CODE_LABEL, fontSize = 17.sp, color = PlexColors.TextMutedAA)
    Box(Modifier.heightIn(min = 100.dp), contentAlignment = Alignment.CenterStart) {
        val code = state.code
        if (code == null || state.isRequestingCode) {
            SkeletonGroup(delayMs = 0L) {
                SkeletonBlock(width = 260.dp, height = 84.dp, radius = 10.dp)
            }
        } else {
            // The code arrives: opacity 0 to 1. Its space was already held.
            val reduced = rememberReducedMotion()
            val alpha = remember(code) { Animatable(if (reduced) 1f else 0f) }
            LaunchedEffect(code) { alpha.animateTo(1f, tween(PlexMotion.Enter, easing = PlexMotion.EnterEasing)) }
            Text(
                text = code,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 96.sp,
                lineHeight = 100.sp,
                letterSpacing = 15.sp,
                color = PlexColors.TextPrimary,
                modifier = Modifier
                    .graphicsLayer {
                        this.alpha = alpha.value
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
                    .semantics {
                        contentDescription = "Sign-in code ${code.toCharArray().joinToString(" ")}"
                    },
            )
        }
    }
    Row(
        modifier = Modifier.padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(QrSize)
                .background(Color.White, QrShape)
                .padding(6.dp),
        ) {
            if (qr != null) {
                Image(
                    bitmap = qr,
                    contentDescription = "QR code for $PLEX_LINK_SHORT_URL",
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Step(1, AccountCopy.STEP_1)
            Step(2, AccountCopy.STEP_2)
            Step(3, AccountCopy.STEP_3)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val label = when {
                state.isOffline -> AccountCopy.WAITING_CONNECTION
                state.isRequestingCode -> AccountCopy.GETTING_CODE
                else -> AccountCopy.WAITING
            }
            WaitingLabel(label, pulse = !state.isRequestingCode && !state.isOffline)
            val deadlineMs = state.deadlineMs
            when {
                state.rolloverAnnouncementId > 0 && !state.isOffline -> {
                    Text(
                        text = "New code",
                        fontSize = 15.sp,
                        color = PlexColors.TextMutedAA,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                state.code != null && deadlineMs != null && !state.isRequestingCode && state.errorMessage == null -> {
                    PinCountdown(deadlineMs)
                }
            }
        }
        KitButton(
            label = AccountCopy.NEW_CODE,
            icon = AccountIcons.Refresh,
            onClick = onNewCode,
            modifier = Modifier.focusRequester(focus),
        )
    }
}

/** Isolated 1 Hz countdown leaf so SignInScreen never recomposes every second. */
@Composable
private fun PinCountdown(expiresAtMs: Long) {
    var remainingMs by remember(expiresAtMs) {
        mutableLongStateOf(remainingPinMs(expiresAtMs, System.currentTimeMillis()))
    }
    LaunchedEffect(expiresAtMs) {
        while (true) {
            val remaining = remainingPinMs(expiresAtMs, System.currentTimeMillis())
            remainingMs = remaining
            if (remaining <= 0L) break
            val nextTickMs = (remaining % 1_000L).let { if (it == 0L) 1_000L else it }
            delay(nextTickMs)
        }
    }
    Text(
        text = formatPinCountdown(remainingMs),
        fontSize = 15.sp,
        color = PlexColors.TextMutedAA,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Step(n: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(28.dp)
                .background(PlexColors.RaisedSurface, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$n", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.TextPrimary)
        }
        Text(text, fontSize = 18.sp, lineHeight = 23.sp, color = PlexColors.TextSoft)
    }
}

@Composable
private fun ErrorBody(message: String, onRetry: () -> Unit, focus: FocusRequester) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(AccountIcons.Warn, contentDescription = null, tint = PlexColors.StatusFailed, modifier = Modifier.size(22.dp))
        Text(
            text = AccountCopy.CANT_REACH,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = PlexColors.StatusFailed,
        )
    }
    Text(
        text = message,
        fontSize = 19.sp,
        lineHeight = 26.sp,
        color = PlexColors.TextSoft,
        modifier = Modifier
            .padding(top = 10.dp, bottom = 20.dp)
            .semantics { liveRegion = LiveRegionMode.Assertive },
    )
    KitButton(
        label = AccountCopy.TRY_AGAIN,
        icon = AccountIcons.Refresh,
        onClick = onRetry,
        modifier = Modifier.focusRequester(focus),
    )
    Spacer(Modifier.height(2.dp))
}

/** "Waiting for sign-in" pulses its opacity, 1.0 s per cycle, drawn in the draw phase without an offscreen FBO. */
@Composable
private fun WaitingLabel(label: String, pulse: Boolean) {
    val reduced = rememberReducedMotion()
    val pulseAlpha = if (!pulse || reduced) {
        null
    } else {
        rememberInfiniteTransition(label = "a3_wait").animateFloat(
            initialValue = 1f,
            targetValue = 0.45f,
            animationSpec = infiniteRepeatable(tween(500, easing = LinearEasing), RepeatMode.Reverse),
            label = "a3_wait_alpha",
        )
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .graphicsLayer {
                alpha = pulseAlpha?.value ?: 1f
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Box(Modifier.size(8.dp).background(PlexColors.StatusWaiting, CircleShape))
        Text(label, fontSize = 17.sp, color = PlexColors.StatusWaiting)
    }
}
