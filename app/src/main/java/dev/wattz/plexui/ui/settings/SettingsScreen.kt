package dev.wattz.plexui.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.wattz.plexui.BuildConfig
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.PlaybackQuality
import dev.wattz.plexui.data.PlexIdentity
import dev.wattz.plexui.data.PlexServer
import dev.wattz.plexui.data.ReduceMotion
import dev.wattz.plexui.data.update.AppUpdates
import dev.wattz.plexui.data.update.UpdateState
import dev.wattz.plexui.ui.EntrySeeds
import dev.wattz.plexui.ui.browse.requestFocusReliably
import dev.wattz.plexui.ui.kit.KitGlass
import dev.wattz.plexui.ui.kit.KitIcons
import dev.wattz.plexui.ui.kit.QualityOptions
import dev.wattz.plexui.ui.kit.SidePanel
import dev.wattz.plexui.ui.kit.Vocabulary
import dev.wattz.plexui.ui.theme.OutfitFontFamily
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val RowShape = RoundedCornerShape(12.dp)
private val ChoiceShape = RoundedCornerShape(10.dp)
private val ColumnWidth = 420.dp
private val HelpBarHeight = 56.dp
private val ToggleTrackFocused = PlexColors.FocusInk.copy(alpha = 0.25f)
private val ToggleTrackRest = PlexColors.TextPrimary.copy(alpha = 0.22f)
private val ToggleThumbChecked = Color(0xFFFFF8F2)

private val QualityChoiceOptions: List<ChoiceOption> = QualityOptions.map {
    ChoiceOption(it.id, it.label, it.detail.takeIf { _ -> it.id != "original" } ?: "No limit")
}
private val ReduceMotionChoiceOptions: List<ChoiceOption> = ReduceMotion.entries.map {
    ChoiceOption(reduceMotionToId(it), reduceMotionLabel(it), null)
}
private val SignOutChoiceOptions: List<ChoiceOption> = listOf(
    ChoiceOption("cancel", "Cancel", null),
    ChoiceOption("signout", "Sign out", "Sign in again to return", danger = true),
)

private class LastFocusedRowRef(var id: String)

private val LastFocusedRowSaver = Saver<LastFocusedRowRef, String>(
    save = { it.id },
    restore = { LastFocusedRowRef(it) },
)

/**
 * A2 Settings: one dense list in two columns with section labels, values on the right,
 * small choices opening in place, a fixed help bar for the focused row and Sign out last.
 * Back returns to the account pill (MainShell restores it).
 */
@Composable
internal fun SettingsScreen(
    app: PlexUiApp,
    updates: AppUpdates,
    onBack: () -> Unit,
    onSwitchServer: (() -> Unit)? = null,
    onSignOut: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val session by app.sessionStore.sessionFlow.collectAsStateWithLifecycle(initialValue = null)
    val autoplayNext by app.sessionStore.autoplayNext.collectAsStateWithLifecycle(initialValue = true)
    val quality by app.sessionStore.playbackQuality.collectAsStateWithLifecycle(initialValue = PlaybackQuality.ORIGINAL)
    val soundsEnabled by app.sessionStore.soundsEnabled.collectAsStateWithLifecycle(initialValue = true)
    val trailersEnabled by app.sessionStore.trailerPreviewsEnabled.collectAsStateWithLifecycle(initialValue = app.sessionStore.trailerPreviewsDefault)
    val reduceMotion by app.sessionStore.reduceMotion.collectAsStateWithLifecycle(initialValue = ReduceMotion.System)
    val updateState by updates.state.collectAsStateWithLifecycle()

    var identity by remember { mutableStateOf<PlexIdentity?>(null) }
    var serverInfo by remember { mutableStateOf<PlexServer?>(null) }
    var openChoice by remember { mutableStateOf<String?>(null) }
    var showAbout by remember { mutableStateOf(false) }
    // Help text flows directly to HelpBar so D-pad focus moves cause 0 SettingsScreen recompositions.
    val helpFlow = remember { MutableStateFlow(SettingsHelpText.autoplay) }
    // Plain ref saved across navigation to ServerPicker without causing recompositions on focus move.
    val lastFocusedRow = rememberSaveable(saver = LastFocusedRowSaver) { LastFocusedRowRef("autoplay") }

    val rows = remember { SettingsRowFocus() }

    val selectedServer = session?.selectedServer
    val authToken = session?.authToken

    LaunchedEffect(authToken, selectedServer?.id) {
        if (authToken.isNullOrBlank()) return@LaunchedEffect
        val clientId = runCatching { app.sessionStore.getOrCreateClientId() }.getOrNull() ?: return@LaunchedEffect
        identity = try {
            app.plexAuthApi.fetchIdentity(clientId, authToken)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        val activeId = selectedServer?.id ?: return@LaunchedEffect
        serverInfo = try {
            app.plexAuthApi.fetchServers(clientId, authToken).firstOrNull { it.id == activeId }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
    }

    LaunchedEffect(Unit) {
        rows[lastFocusedRow.id].requestFocusReliably()
    }

    fun refocus(id: String) {
        scope.launch { rows[id].requestFocusReliably() }
    }

    BackHandler(enabled = openChoice == null && !showAbout) { onBack() }
    BackHandler(enabled = openChoice != null) {
        val id = openChoice ?: return@BackHandler
        openChoice = null
        refocus(id)
    }

    val performSignOut: () -> Unit = {
        if (onSignOut != null) {
            onSignOut()
        } else {
            scope.launch {
                app.catalogRepository.invalidateCache(clearDisk = true)
                app.homeSnapshotStore.clear()
                EntrySeeds.clear()
                app.sessionStore.signOut()
                onBack()
            }
        }
    }

    fun tracked(id: String, h: SettingsHelp): Modifier = Modifier
        .focusRequester(rows[id])
        .onFocusChanged {
            if (it.isFocused) {
                helpFlow.value = h
                lastFocusedRow.id = id
            }
        }

    val accountName = formatAccountDisplayName(identity, "Plex account")

    Box(Modifier.fillMaxSize().background(PlexColors.Background)) {
        Row(
            modifier = Modifier.padding(start = 48.dp, top = 36.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                AccountCopy.SETTINGS,
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 28.sp,
                color = PlexColors.TextPrimary,
            )
            Text(AccountCopy.SETTINGS_SUB, fontSize = 17.sp, color = PlexColors.TextMutedAA, modifier = Modifier.padding(bottom = 3.dp))
        }

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 48.dp, top = 84.dp, bottom = HelpBarHeight + 8.dp),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            SettingsColumn {
                SectionLabel("Playback")
                ToggleRow(
                    "Autoplay next episode",
                    autoplayNext,
                    onToggle = {
                        val next = !autoplayNext
                        scope.launch { withContext(NonCancellable) { app.sessionStore.setAutoplayNext(next) } }
                    },
                    modifier = tracked("autoplay", SettingsHelpText.autoplay),
                )
                ValueRow(
                    "Default quality",
                    value = qualityShortLabel(quality),
                    open = openChoice == "quality",
                    onClick = { openChoice = if (openChoice == "quality") null else "quality" },
                    modifier = tracked("quality", qualityHelp(quality)),
                )
                InlineChoices(
                    open = openChoice == "quality",
                    options = QualityChoiceOptions,
                    selectedId = playbackQualityToId(quality),
                    onFocus = { helpFlow.value = qualityHelp(playbackQualityFromId(it)) },
                    onChoose = { id ->
                        val target = playbackQualityFromId(id)
                        scope.launch { withContext(NonCancellable) { app.sessionStore.savePlaybackQuality(target) } }
                        openChoice = null
                        refocus("quality")
                    },
                )
                SectionLabel("Experience", top = 8.dp)
                ToggleRow(
                    "Navigation sounds",
                    soundsEnabled,
                    onToggle = { scope.launch { withContext(NonCancellable) { app.sessionStore.toggleSounds() } } },
                    modifier = tracked("sounds", SettingsHelpText.sounds),
                )
                ToggleRow(
                    "Trailer previews",
                    trailersEnabled,
                    onToggle = { scope.launch { withContext(NonCancellable) { app.sessionStore.toggleTrailerPreviews() } } },
                    modifier = tracked("trailers", SettingsHelpText.trailers),
                )
                ValueRow(
                    "Reduce motion",
                    value = reduceMotionLabel(reduceMotion),
                    open = openChoice == "motion",
                    onClick = { openChoice = if (openChoice == "motion") null else "motion" },
                    // Down from the last row of the left column crosses to the top of the right column.
                    modifier = tracked("motion", SettingsHelpText.reduceMotion)
                        .focusProperties { if (openChoice != "motion") down = rows["server"] },
                )
                InlineChoices(
                    open = openChoice == "motion",
                    options = ReduceMotionChoiceOptions,
                    selectedId = reduceMotionToId(reduceMotion),
                    onFocus = { helpFlow.value = reduceMotionHelp(reduceMotionFromId(it)) },
                    onChoose = { id ->
                        scope.launch { withContext(NonCancellable) { app.sessionStore.setReduceMotion(reduceMotionFromId(id)) } }
                        openChoice = null
                        refocus("motion")
                    },
                )
            }

            SettingsColumn {
                SectionLabel("Server and account")
                ValueRow(
                    "Server",
                    value = selectedServer?.name ?: "No server selected",
                    onClick = { if (onSwitchServer != null) onSwitchServer() else onBack() },
                    modifier = tracked("server", serverHelp(serverInfo, selectedServer?.connectionKind))
                        .focusProperties { up = rows["motion"] },
                )
                InfoRow("Account", accountName)
                SectionLabel("Updates and about", top = 8.dp)
                if (updates.enabled) {
                    ValueRow(
                        "Check for updates",
                        value = updateRowValue(updateState, BuildConfig.VERSION_NAME),
                        onClick = {
                            val canInstall = updateState.release != null && !updateState.installInProgress()
                            if (canInstall) updates.start() else updates.check(manual = true)
                        },
                        modifier = tracked("updates", updateHelp(updateState, BuildConfig.VERSION_NAME)),
                    )
                }
                ValueRow(
                    "About and licences",
                    value = "",
                    onClick = { showAbout = true },
                    modifier = tracked("about", SettingsHelpText.about),
                )
                Box(Modifier.padding(horizontal = 18.dp, vertical = 8.dp).fillMaxWidth().height(1.dp).background(PlexColors.Line))
                ValueRow(
                    AccountCopy.SIGN_OUT,
                    value = "",
                    danger = true,
                    open = openChoice == "signout",
                    onClick = { openChoice = if (openChoice == "signout") null else "signout" },
                    modifier = tracked("signout", SettingsHelpText.signOut),
                )
                InlineChoices(
                    open = openChoice == "signout",
                    options = SignOutChoiceOptions,
                    selectedId = "cancel",
                    showCheck = false,
                    onFocus = {},
                    onChoose = { id ->
                        openChoice = null
                        if (id == "signout") performSignOut() else refocus("signout")
                    },
                )
            }
        }

        HelpBar(helpFlow, Modifier.align(Alignment.BottomStart))

        AboutPanel(
            open = showAbout,
            onDismiss = {
                showAbout = false
                refocus("about")
            },
        )
    }
}

/** Stable focus requesters per settings row id. */
@Stable
private class SettingsRowFocus {
    private val map = HashMap<String, FocusRequester>()
    operator fun get(id: String): FocusRequester = map.getOrPut(id) { FocusRequester() }
}

@Composable
private fun SettingsColumn(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .width(ColumnWidth)
            .fillMaxHeight()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        content = content,
    )
}

@Composable
private fun SectionLabel(text: String, top: Dp = 0.dp) {
    Text(
        text = text.uppercase(),
        fontSize = 14.sp,
        lineHeight = 18.sp,
        letterSpacing = 1.7.sp,
        fontWeight = FontWeight.SemiBold,
        color = PlexColors.TextMutedAA,
        modifier = Modifier.padding(start = 18.dp, top = top, bottom = 4.dp),
    )
}

@Composable
private fun SettingsRowSurface(
    onClick: () -> Unit,
    modifier: Modifier,
    open: Boolean = false,
    content: @Composable RowScope.(focused: Boolean) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        shape = ClickableSurfaceDefaults.shape(RowShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (open) PlexColors.RaisedSurface else Color.Transparent,
            contentColor = PlexColors.TextPrimary,
            focusedContainerColor = PlexColors.FocusFill,
            focusedContentColor = PlexColors.FocusInk,
            pressedContainerColor = PlexColors.FocusFill,
            pressedContentColor = PlexColors.FocusInk,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        val focused = LocalContentColor.current == PlexColors.FocusInk
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) { content(focused) }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onToggle: () -> Unit, modifier: Modifier) {
    SettingsRowSurface(
        onClick = onToggle,
        modifier = modifier.semantics {
            role = Role.Switch
            stateDescription = if (checked) "On" else "Off"
        },
    ) { focused ->
        Text(label, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = LocalContentColor.current, modifier = Modifier.weight(1f))
        Toggle(checked, focused)
    }
}

@Composable
private fun ValueRow(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier,
    open: Boolean = false,
    danger: Boolean = false,
) {
    SettingsRowSurface(onClick = onClick, modifier = modifier, open = open) { focused ->
        val ink = LocalContentColor.current
        Text(
            label,
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
            color = if (danger && !focused) PlexColors.StatusFailed else ink,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        if (value.isNotEmpty()) {
            Text(
                value,
                fontSize = 18.sp,
                color = if (focused) ink else PlexColors.TextSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (!danger) {
            Icon(
                if (open) KitIcons.ChevronDown else KitIcons.ChevronRight,
                contentDescription = null,
                tint = if (focused) ink else PlexColors.TextSoft,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Read-only row (no focus stop): label and value. */
@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 18.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(label, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = PlexColors.TextPrimary, modifier = Modifier.weight(1f))
        Text(value, fontSize = 18.sp, color = PlexColors.TextSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Toggle(checked: Boolean, focused: Boolean) {
    val reduced = rememberReducedMotion()
    val thumb = remember { Animatable(if (checked) 1f else 0f) }
    val travelPx = with(LocalDensity.current) { 20.dp.toPx() }
    LaunchedEffect(checked, reduced) {
        val target = if (checked) 1f else 0f
        if (reduced) {
            thumb.snapTo(target)
        } else {
            thumb.animateTo(target, tween(PlexMotion.Menu, easing = PlexMotion.EnterEasing))
        }
    }
    val track = when {
        checked -> PlexColors.Accent
        focused -> ToggleTrackFocused
        else -> ToggleTrackRest
    }
    Box(
        Modifier
            .width(46.dp)
            .height(26.dp)
            .then(if (focused && checked) Modifier.border(2.dp, PlexColors.FocusInk, CircleShape) else Modifier)
            .background(track, CircleShape)
            .padding(3.dp),
    ) {
        Box(
            Modifier
                .graphicsLayer { translationX = thumb.value * travelPx }
                .size(20.dp)
                .background(if (checked) ToggleThumbChecked else PlexColors.TextPrimary, CircleShape),
        )
    }
}

@Immutable
internal data class ChoiceOption(val id: String, val label: String, val detail: String?, val danger: Boolean = false)

/** A2 f3: a short choice list opening in place under its row. Focus stays inside until OK or Back. */
@Composable
private fun InlineChoices(
    open: Boolean,
    options: List<ChoiceOption>,
    selectedId: String,
    onFocus: (String) -> Unit,
    onChoose: (String) -> Unit,
    showCheck: Boolean = true,
) {
    val reduced = rememberReducedMotion()
    val selectedFocus = remember { FocusRequester() }
    AnimatedVisibility(
        visible = open,
        enter = if (reduced) {
            fadeIn(tween(0))
        } else {
            fadeIn(tween(PlexMotion.Menu, easing = PlexMotion.EnterEasing)) +
                expandVertically(tween(PlexMotion.Slide, easing = PlexMotion.EnterEasing))
        },
        exit = if (reduced) {
            fadeOut(tween(0))
        } else {
            fadeOut(tween(PlexMotion.Menu, easing = PlexMotion.ExitEasing)) +
                shrinkVertically(tween(PlexMotion.Slide, easing = PlexMotion.ExitEasing))
        },
    ) {
        LaunchedEffect(Unit) { selectedFocus.requestFocusReliably() }
        Column(
            Modifier
                .padding(start = 18.dp, top = 2.dp, bottom = 6.dp)
                .drawLeftRule()
                .padding(start = 14.dp)
                .focusGroup()
                .focusProperties { onExit = { cancelFocusChange() } },
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { opt ->
                val selected = opt.id == selectedId
                MenuChoice(
                    label = opt.label,
                    detail = opt.detail,
                    selected = selected && showCheck,
                    danger = opt.danger,
                    onClick = { onChoose(opt.id) },
                    modifier = (if (selected) Modifier.focusRequester(selectedFocus) else Modifier)
                        .onFocusChanged { if (it.isFocused) onFocus(opt.id) },
                )
            }
        }
    }
}

private fun Modifier.drawLeftRule(): Modifier = drawBehind {
    drawRect(PlexColors.Line, size = Size(2.dp.toPx(), size.height))
}

@Composable
private fun MenuChoice(label: String, detail: String?, selected: Boolean, danger: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().heightIn(min = 40.dp),
        shape = ClickableSurfaceDefaults.shape(ChoiceShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = if (danger) PlexColors.StatusFailed else PlexColors.TextPrimary,
            focusedContainerColor = PlexColors.FocusFill,
            focusedContentColor = PlexColors.FocusInk,
            pressedContainerColor = PlexColors.FocusFill,
            pressedContentColor = PlexColors.FocusInk,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val ink = LocalContentColor.current
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                if (selected) {
                    Icon(
                        KitIcons.Check,
                        contentDescription = "Selected",
                        tint = if (ink == PlexColors.FocusInk) ink else PlexColors.Accent,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(label, fontSize = 18.sp, color = ink, modifier = Modifier.weight(1f))
            if (detail != null) Text(detail, fontSize = 16.sp, color = ink.copy(alpha = 0.75f))
        }
    }
}

@Composable
private fun HelpBar(helpFlow: StateFlow<SettingsHelp>, modifier: Modifier) {
    var shown by remember(helpFlow) { mutableStateOf(helpFlow.value) }
    LaunchedEffect(helpFlow) {
        helpFlow.collectLatest { target ->
            if (target != shown) {
                delay(PlexMotion.Settle.toLong())
                shown = target
            }
        }
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(HelpBarHeight)
            .background(PlexColors.Surface)
            .padding(horizontal = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        val reduced = rememberReducedMotion()
        AnimatedContent(
            targetState = shown,
            transitionSpec = {
                if (reduced) {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                } else {
                    fadeIn(tween(PlexMotion.SwapIn, delayMillis = PlexMotion.SwapOut)) togetherWith fadeOut(tween(PlexMotion.SwapOut))
                }
            },
            label = "a2_help",
        ) { h ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(h.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = PlexColors.TextPrimary, maxLines = 1)
                Text(h.body, fontSize = 17.sp, color = PlexColors.TextSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** About and licences: a short read-only page. Rows take focus only so the list scrolls with the remote. */
@Composable
private fun AboutPanel(open: Boolean, onDismiss: () -> Unit) {
    val first = remember { FocusRequester() }
    SidePanel(open = open, title = "About and licences", onDismiss = onDismiss, width = 460.dp, initialFocus = first) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ReadRow("Reelhouse ${BuildConfig.VERSION_NAME}", ABOUT_NON_AFFILIATION, Modifier.focusRequester(first))
            ReadRow("Library", ABOUT_LIBRARY_SCOPE)
            ReadRow("TMDB", Vocabulary.TMDB_ATTRIBUTION)
            ReadRow("Privacy policy", ABOUT_PRIVACY_SUMMARY)
            Spacer(Modifier.height(8.dp))
            TV_LICENCES.forEach { (lib, licence) -> ReadRow(lib, licence) }
        }
    }
}

@Composable
private fun ReadRow(title: String, body: String, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    Column(
        modifier
            .fillMaxWidth()
            .background(if (focused) PlexColors.RaisedSurface else Color.Transparent, RowShape)
            .focusable(interactionSource = interaction)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Medium, color = PlexColors.TextPrimary)
        Text(body, fontSize = 16.sp, lineHeight = 21.sp, color = PlexColors.TextMutedAA)
    }
}

internal fun updateRowValue(state: UpdateState, version: String): String = when (state) {
    UpdateState.Idle, UpdateState.UpToDate -> "$version is current"
    else -> state.status() ?: version
}

internal fun updateHelp(state: UpdateState, version: String): SettingsHelp = when {
    state.release != null && !state.installInProgress() && state !is UpdateState.Error ->
        SettingsHelp("Version ${state.release?.versionName}", "OK downloads and installs it. Android asks once for permission.")
    state is UpdateState.Error -> SettingsHelp("Update", "${state.message} OK tries again.")
    else -> SettingsHelp("App version $version", "OK checks for a new version. Updates come from Reelhouse, not the Play Store.")
}
