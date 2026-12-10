package dev.wattz.plexui.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.BuildConfig
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.update.AppUpdates
import dev.wattz.plexui.data.update.UpdatePrompt
import dev.wattz.plexui.data.update.UpdateRelease
import dev.wattz.plexui.data.update.UpdateState
import dev.wattz.plexui.ui.kit.KitButton
import dev.wattz.plexui.ui.kit.KitButtonVariant
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion

private val UpdateBarShape = RoundedCornerShape(16.dp)
private val UpdateIconShape = RoundedCornerShape(10.dp)
private val AppVersionCardShape = RoundedCornerShape(PlexDimensions.RadiusCard)
private val ProgressTrackColor = PlexColors.TextPrimary.copy(alpha = 0.18f)
private const val UPDATE_BAR_SUB = "Takes about a minute. Home stays usable while it downloads."

@Composable
internal fun rememberAppUpdates(app: PlexUiApp): AppUpdates {
    val activity = LocalActivity.current
    return remember(app) {
        val override = if (BuildConfig.DEBUG) activity?.intent?.getStringExtra(AppUpdates.DEBUG_FEED_EXTRA) else null
        AppUpdates.get(app, app.startupScope, override)
    }
}

@Composable
internal fun AppUpdateSystemPrompts(updates: AppUpdates) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        updates.onPermissionsResult()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { updates.onResumed() }
    LaunchedEffect(updates, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            updates.prompt.collect { prompt ->
                if (prompt == null || !updates.takePrompt(prompt)) return@collect
                when (prompt) {
                    UpdatePrompt.AllowInstalls -> {
                        Toast.makeText(context, "Allow Reelhouse to install updates.", Toast.LENGTH_LONG).show()
                        val intent = Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.fromParts("package", context.packageName, null),
                        )
                        runCatching { permissions.launch(intent) }.onFailure { updates.onPermissionsResult() }
                    }
                    is UpdatePrompt.ConfirmInstall -> {
                        prompt.launched.complete(runCatching { context.startActivity(prompt.intent) }.isSuccess)
                    }
                }
            }
        }
    }
}

/**
 * A3 update notice: a calm bar at the bottom of Home (Update, Later, Hide), never a dialog.
 * Update state collection lives strictly inside [HomeUpdateBarOverlay] so update ticks never
 * recompose [content] (MainShell).
 */
@Composable
internal fun HomeUpdateNotice(updates: AppUpdates, active: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        content()
        HomeUpdateBarOverlay(
            updates = updates,
            active = active,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun HomeUpdateBarOverlay(
    updates: AppUpdates,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val state by updates.state.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    var notice by remember { mutableStateOf<UpdateRelease?>(null) }
    var chosen by remember { mutableStateOf(false) }
    var barHasFocus by remember { mutableStateOf(false) }
    val reduced = rememberReducedMotion()

    LaunchedEffect(updates, active, lifecycleState) {
        if (!active || lifecycleState != Lifecycle.State.RESUMED) return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        updates.check(manual = false)
    }

    val available = (state as? UpdateState.Available)?.release
    LaunchedEffect(available, active, lifecycleState) {
        if (active && available != null && lifecycleState == Lifecycle.State.RESUMED) {
            withFrameNanos { }
            withFrameNanos { }
            if (updates.claimNotice(available)) {
                chosen = false
                notice = available
            }
        }
    }

    val release = notice
    val showProgress = chosen && (state.installInProgress() || state.release == release || state == UpdateState.Installed)
    val visible = active && release != null && (available == release || showProgress)

    BackHandler(enabled = visible && barHasFocus) { notice = null }

    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = if (reduced) fadeIn(tween(0)) else fadeIn(tween(PlexMotion.Enter)) + slideInVertically(tween(PlexMotion.Enter)) { it / 6 },
        exit = fadeOut(tween(if (reduced) 0 else PlexMotion.Leave)),
    ) {
        val current = release ?: return@AnimatedVisibility
        UpdateBar(
            release = current,
            state = state,
            chosen = chosen,
            onUpdate = {
                chosen = true
                updates.start()
            },
            onLater = { notice = null },
            onHide = {
                if (!chosen) updates.hideNotice(current)
                notice = null
            },
            onFocusChange = { barHasFocus = it },
        )
    }
}

@Composable
private fun UpdateBar(
    release: UpdateRelease,
    state: UpdateState,
    chosen: Boolean,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
    onHide: () -> Unit,
    onFocusChange: (Boolean) -> Unit,
) {
    val first = remember { FocusRequester() }
    val error = chosen && state is UpdateState.Error
    val working = chosen && !error
    // Focus once when the bar arrives (and again if Retry appears); never steal it on progress ticks.
    LaunchedEffect(error) {
        withFrameNanos { }
        runCatching { first.requestFocus() }
    }
    Row(
        modifier = Modifier
            .padding(start = 48.dp, end = 48.dp, bottom = 28.dp)
            .fillMaxWidth()
            .height(72.dp)
            .background(PlexColors.RaisedSurface, UpdateBarShape)
            .onFocusChanged { onFocusChange(it.hasFocus) }
            .padding(start = 22.dp, end = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(40.dp).background(PlexColors.Background, UpdateIconShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (error) AccountIcons.Warn else AccountIcons.Download,
                contentDescription = null,
                tint = if (error) PlexColors.StatusFailed else PlexColors.Accent,
                modifier = Modifier.size(22.dp),
            )
        }
        Column(
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val title = if (!chosen) AccountCopy.updateReady(release.versionName) else state.status() ?: AccountCopy.updateReady(release.versionName)
            Text(title, fontSize = 18.sp, color = PlexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val percent = (state as? UpdateState.Downloading)?.percent
            if (working && percent != null) {
                ProgressLine(percent / 100f, Modifier.widthIn(max = 420.dp).fillMaxWidth())
            } else if (!chosen) {
                Text(UPDATE_BAR_SUB, fontSize = 16.sp, color = PlexColors.TextMutedAA, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!chosen || error) {
            KitButton(
                label = if (error) AccountCopy.RETRY else AccountCopy.UPDATE,
                icon = AccountIcons.Download,
                onClick = onUpdate,
                modifier = Modifier.focusRequester(first),
            )
        }
        if (!chosen) {
            KitButton(label = AccountCopy.LATER, onClick = onLater, variant = KitButtonVariant.Ghost)
        }
        KitButton(
            label = AccountCopy.HIDE,
            onClick = onHide,
            variant = KitButtonVariant.Ghost,
            modifier = if (working) Modifier.focusRequester(first) else Modifier,
        )
    }
}

/** Progress drawn in draw phase only (zero recompositions during download progress animation). */
@Composable
private fun ProgressLine(fraction: Float, modifier: Modifier) {
    val reduced = rememberReducedMotion()
    val animated = animateFloatAsState(
        targetValue = fraction.coerceIn(0f, 1f),
        animationSpec = tween(if (reduced) 0 else PlexMotion.Bar),
        label = "upd_prog",
    )
    Box(
        modifier
            .height(4.dp)
            .drawBehind {
                val radius = CornerRadius(size.height / 2f)
                drawRoundRect(ProgressTrackColor, cornerRadius = radius)
                val fillW = size.width * animated.value.coerceIn(0f, 1f)
                if (fillW > 0f) {
                    drawRoundRect(PlexColors.Accent, size = Size(fillW, size.height), cornerRadius = radius)
                }
            },
    )
}

@Composable
internal fun AppVersionRow(updates: AppUpdates) {
    val state by updates.state.collectAsStateWithLifecycle()
    val checking = state == UpdateState.Checking
    val installing = state.installInProgress()
    val error = state is UpdateState.Error
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(PlexColors.Surface, AppVersionCardShape)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = "App version ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.titleMedium,
                color = PlexColors.TextPrimary,
            )
            state.status()?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = PlexColors.TextMutedAA)
            }
        }

        KitButton(
            label = if (error && state.release == null) "Retry" else "Check for updates",
            enabled = !checking && !installing,
            onClick = { updates.check(manual = true) },
        )
        if (state.release != null || installing) {
            KitButton(
                label = if (error) "Retry" else "Update",
                enabled = !installing,
                onClick = updates::start,
            )
        }
    }
}

internal fun UpdateState.installInProgress(): Boolean =
    this is UpdateState.Downloading || this == UpdateState.AllowInstalls || this == UpdateState.Installing

internal fun UpdateState.status(): String? = when (this) {
    UpdateState.Idle -> null
    UpdateState.Checking -> "Checking…"
    UpdateState.UpToDate -> "Up to date"
    is UpdateState.Available -> "Version ${release.versionName} is ready"
    UpdateState.AllowInstalls -> "Allow Reelhouse to install updates."
    is UpdateState.Downloading -> percent?.let { "Downloading $it%" } ?: "Downloading…"
    UpdateState.Installing -> "Waiting for Android installer…"
    UpdateState.Installed -> "Update installed"
    is UpdateState.Error -> message
}
