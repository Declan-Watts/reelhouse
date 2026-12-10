package dev.wattz.plexui.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.PlexIdentity
import dev.wattz.plexui.data.SelectedServer
import dev.wattz.plexui.data.sha256Hex
import dev.wattz.plexui.ui.browse.BrowseGenre
import dev.wattz.plexui.ui.browse.BrowseNavigation
import dev.wattz.plexui.ui.browse.BrowseScreen
import dev.wattz.plexui.ui.browse.LocalBrowseNavigation
import dev.wattz.plexui.ui.components.MainTab
import dev.wattz.plexui.ui.components.TopTabs
import dev.wattz.plexui.ui.components.trackDpadHold
import dev.wattz.plexui.ui.downloads.DownloadsScreen
import dev.wattz.plexui.ui.downloads.LocalOpenDownloads
import dev.wattz.plexui.ui.home.HomeHeaderChrome
import dev.wattz.plexui.ui.home.HomeScreen
import dev.wattz.plexui.ui.home.HomeStartupSnapshot
import dev.wattz.plexui.ui.home.HomeViewModel
import dev.wattz.plexui.ui.home.areHomeTopTabsReachable
import dev.wattz.plexui.ui.home.homeHeaderSlideProgress
import dev.wattz.plexui.ui.home.homeHeaderTranslationYPx
import dev.wattz.plexui.ui.kit.LocalShellOverlayLayer
import dev.wattz.plexui.ui.kit.ShellOverlayLayer
import dev.wattz.plexui.ui.search.SearchScreen
import dev.wattz.plexui.ui.search.SearchViewModel
import dev.wattz.plexui.ui.settings.AccountMenu
import dev.wattz.plexui.ui.watchlist.WatchlistScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** True while focus is inside the top tab bar, so newly shown tabs do not steal focus away. */
internal val LocalTopTabsHaveFocus = compositionLocalOf { false }

/**
 * Describes whether focus is inside TopTabs, whether the user deliberately moved it there
 * (as opposed to Android's automatic initial window focus on cold start), and whether the shell
 * is actively restoring tab/account focus.
 */
internal data class TopTabFocusState(
    val hasFocus: Boolean = false,
    val userFocused: Boolean = false,
    val restoring: Boolean = false,
)

internal val LocalTopTabFocusState = compositionLocalOf { TopTabFocusState() }

private val TopTabsReservedHeight = 84.dp

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun MainShell(
    app: PlexUiApp,
    server: SelectedServer,
    authToken: String,
    onPlay: (PlayRequest) -> Unit,
    onOpen: (MediaItem) -> Unit,
    onSwitchServer: () -> Unit,
    onOpenSettings: () -> Unit,
    onSignOut: () -> Unit,
    initialTab: MainTab = MainTab.Home,
    initialSearchQuery: String? = null,
    startupSnapshot: HomeStartupSnapshot? = null,
) {
    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    var tabsHaveFocus by remember { mutableStateOf(false) }
    var userInteracted by rememberSaveable { mutableStateOf(false) }
    var userFocusedTabs by rememberSaveable { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }
    var pendingFocusSelectedTab by remember { mutableStateOf(false) }
    var pendingBrowseGenre by remember { mutableStateOf<BrowseGenre?>(null) }
    val scope = rememberCoroutineScope()
    val shellState = remember { ShellState() }
    val overlayLayer = remember { ShellOverlayLayer() }

    val selectedTabFocus = remember { FocusRequester() }
    val accountFocus = remember { FocusRequester() }
    var restoreAccountFocus by rememberSaveable { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(restoreAccountFocus, showAccountMenu, lifecycle) {
        if (!restoreAccountFocus || showAccountMenu) return@LaunchedEffect
        lifecycle.currentStateFlow.first { it == Lifecycle.State.RESUMED }
        repeat(4) {
            withFrameNanos { }
            if (runCatching { accountFocus.requestFocus() }.getOrDefault(false)) {
                restoreAccountFocus = false
                return@LaunchedEffect
            }
        }
    }
    val homeScope = remember(authToken, server.id) { sha256Hex("$authToken\u0000${server.id}") }
    val homeListState = key(homeScope) {
        rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    }
    val homeHeaderChrome = remember(homeScope) { HomeHeaderChrome() }
    var identity by remember(authToken) { mutableStateOf<PlexIdentity?>(null) }
    val accountName = identity?.title?.takeIf { it.isNotBlank() }
        ?: identity?.username?.takeIf { it.isNotBlank() }
    val avatarUrl = identity?.thumb

    LaunchedEffect(app, authToken) {
        identity = try {
            app.plexAuthApi.fetchIdentity(app.sessionStore.getOrCreateClientId(), authToken)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    LaunchedEffect(selectedTab) {
        if (selectedTab == MainTab.Home) {
            shellState.headerScrolled = false
        }
    }

    val homeViewModel: HomeViewModel = viewModel(
        key = "home_$homeScope",
        factory = HomeViewModel.factory(
            initialServer = server,
            authToken = authToken,
            serverApi = app.plexServerApi,
            authApi = app.plexAuthApi,
            discovery = app.serverDiscovery,
            sessionStore = app.sessionStore,
            catalogRepository = app.catalogRepository,
            homeSnapshotStore = app.homeSnapshotStore,
            connectionManager = app.serverConnectionManager,
            onlineState = app.networkMonitor.isOnline,
            startupSnapshot = startupSnapshot,
        ),
    )

    if (selectedTab == MainTab.Search && initialSearchQuery != null) {
        // Seed the same ViewModel SearchScreen will read before its field begins observing edits.
        viewModel<SearchViewModel>(key = "search_${server.id}") {
            SearchViewModel(app.catalogRepository, app.sessionStore).also { it.onQueryChanged(initialSearchQuery) }
        }
    }

    val browseNavigation = remember {
        BrowseNavigation(
            open = { genre ->
                pendingBrowseGenre = genre
                selectedTab = MainTab.Browse
                // The old page's focused button disappears; park focus on the Browse tab.
                // A genre's poster grid takes focus itself once it loads.
                userInteracted = true
                userFocusedTabs = true
                pendingFocusSelectedTab = true
            },
            takeGenre = {
                val current = pendingBrowseGenre
                pendingBrowseGenre = null
                current
            },
        )
    }

    // Home's "See all" card: switch to the Downloads tab and park focus on it, like opening a genre.
    val openDownloads = remember {
        {
            selectedTab = MainTab.Downloads
            userInteracted = true
            userFocusedTabs = true
            pendingFocusSelectedTab = true
        }
    }

    LaunchedEffect(selectedTab, pendingFocusSelectedTab) {
        if (pendingFocusSelectedTab) {
            pendingFocusSelectedTab = false
            runCatching { selectedTabFocus.requestFocus() }
        }
    }

    // Registered before tab content so nested screen BackHandlers (e.g. Home rows, Browse genre grid) run first.
    BackHandler(enabled = !tabsHaveFocus && !showAccountMenu) {
        userInteracted = true
        userFocusedTabs = true
        if (selectedTab == MainTab.Home) {
            homeHeaderChrome.inRows = false
            scope.launch { homeListState.scrollToItem(0, 0) }
        }
        runCatching { selectedTabFocus.requestFocus() }
    }

    BackHandler(enabled = tabsHaveFocus && !showAccountMenu && selectedTab != MainTab.Home) {
        userInteracted = true
        userFocusedTabs = true
        selectedTab = MainTab.Home
        pendingFocusSelectedTab = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .trackDpadHold()
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyDown) {
                    userInteracted = true
                }
                false
            },
    ) {
        CompositionLocalProvider(
            LocalTopTabsHaveFocus provides tabsHaveFocus,
            LocalTopTabFocusState provides TopTabFocusState(
                hasFocus = tabsHaveFocus,
                userFocused = userFocusedTabs,
                restoring = restoreAccountFocus || pendingFocusSelectedTab,
            ),
            LocalBrowseNavigation provides browseNavigation,
            LocalOpenDownloads provides openDownloads,
            LocalShellState provides shellState,
            LocalShellOverlayLayer provides overlayLayer,
        ) {
            when (selectedTab) {
                MainTab.Home -> HomeScreen(
                    app = app,
                    viewModel = homeViewModel,
                    accountMenuOpen = showAccountMenu,
                    onPlay = onPlay,
                    onOpen = onOpen,
                    onExploreGenre = remember(browseNavigation) {
                        { genre -> browseNavigation.open(BrowseGenre(genre.sectionId, genre.genreId)) }
                    },
                    onSwitchServer = onSwitchServer,
                    listState = homeListState,
                    headerChrome = homeHeaderChrome,
                    modifier = Modifier.fillMaxSize(),
                )

                MainTab.Browse -> BrowseScreen(
                    app = app,
                    server = server,
                    onOpen = onOpen,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = TopTabsReservedHeight),
                )

                MainTab.Search -> SearchScreen(
                    app = app,
                    server = server,
                    onOpen = onOpen,
                    onPlay = onPlay,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = TopTabsReservedHeight),
                )

                MainTab.Watchlist -> WatchlistScreen(
                    app = app,
                    server = server,
                    onOpen = onOpen,
                    onPlay = onPlay,
                    onBrowse = { browseNavigation.open(null) },
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = TopTabsReservedHeight),
                )

                MainTab.Downloads -> DownloadsScreen(
                    app = app,
                    server = server,
                    onOpen = onOpen,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = TopTabsReservedHeight),
                )
            }
        }

        val allowTopTabsFocus = areHomeTopTabsReachable(
            isHomeTab = selectedTab == MainTab.Home,
            inRows = homeHeaderChrome.inRows,
            tabsHaveFocus = tabsHaveFocus,
        )
        val topTabsScrolled = remember(selectedTab, shellState) {
            { selectedTab != MainTab.Home && shellState.headerScrolled }
        }
        // Short-circuit before reading firstVisibleItemScrollOffset so TopTabs never invalidates
        // while scrolling Home rows 1..N.
        val homeHeaderProgress = remember(homeListState, homeHeaderChrome) {
            derivedStateOf {
                val firstIndex = homeListState.firstVisibleItemIndex
                if (firstIndex > 0) {
                    if (homeHeaderChrome.row0ScrollPx > 0f) 1f else 0f
                } else {
                    homeHeaderSlideProgress(
                        firstVisibleItemIndex = firstIndex,
                        firstVisibleItemScrollOffset = homeListState.firstVisibleItemScrollOffset,
                        row0ScrollDistancePx = homeHeaderChrome.row0ScrollPx,
                    )
                }
            }
        }

        // Kept in one stable slot so switching tabs never unmounts TopTabs or drops tab focus.
        TopTabs(
            selected = selectedTab,
            serverName = server.name,
            onSelect = { tab ->
                userInteracted = true
                userFocusedTabs = true
                selectedTab = tab
            },
            onAccount = {
                userInteracted = true
                userFocusedTabs = true
                showAccountMenu = true
            },
            scrolled = topTabsScrolled,
            selectedTabFocus = selectedTabFocus,
            accountName = accountName,
            avatarUrl = avatarUrl,
            accountFocus = accountFocus,
            focusable = allowTopTabsFocus,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .graphicsLayer {
                    if (selectedTab == MainTab.Home && !tabsHaveFocus) {
                        val progress = homeHeaderProgress.value
                        translationY = homeHeaderTranslationYPx(progress, homeHeaderChrome.slideHeightPx)
                        alpha = if (progress >= 1f) 0f else 1f
                    }
                }
                .onPreviewKeyEvent { event ->
                    selectedTab == MainTab.Home && event.type == KeyEventType.KeyDown &&
                        event.key == Key.DirectionDown && homeHeaderChrome.enterFromTabs?.invoke() == true
                }
                .onFocusChanged { focusState ->
                    val hasFocus = focusState.hasFocus
                    tabsHaveFocus = hasFocus
                    if (hasFocus) {
                        if (userInteracted || pendingFocusSelectedTab || restoreAccountFocus) {
                            userFocusedTabs = true
                        }
                    } else if (!showAccountMenu && !restoreAccountFocus && lifecycle.currentState == Lifecycle.State.RESUMED) {
                        userFocusedTabs = false
                    }
                }
                .focusGroup()
                .focusProperties {
                    canFocus = allowTopTabsFocus
                    onEnter = {
                        if (allowTopTabsFocus) selectedTabFocus.requestFocus()
                        else cancelFocusChange()
                    }
                },
        )

        overlayLayer.Content()
    }

    if (showAccountMenu) {
        val soundsEnabled by app.sessionStore.soundsEnabled.collectAsStateWithLifecycle(initialValue = true)
        val trailersEnabled by app.sessionStore.trailerPreviewsEnabled.collectAsStateWithLifecycle(initialValue = app.sessionStore.trailerPreviewsDefault)
        AccountMenu(
            serverName = server.name,
            accountName = accountName,
            avatarUrl = avatarUrl,
            serverId = server.id,
            soundsEnabled = soundsEnabled,
            trailersEnabled = trailersEnabled,
            onToggleSounds = { scope.launch { app.sessionStore.toggleSounds() } },
            onToggleTrailers = { scope.launch { app.sessionStore.toggleTrailerPreviews() } },
            onSwitchServer = {
                showAccountMenu = false
                // A cancelled server switch returns here: Back lands on the account pill (A2, PARITY [114]).
                restoreAccountFocus = true
                onSwitchServer()
            },
            onOpenSettings = {
                showAccountMenu = false
                restoreAccountFocus = true
                onOpenSettings()
            },
            onSignOut = {
                showAccountMenu = false
                onSignOut()
            },
            onDismiss = {
                showAccountMenu = false
                restoreAccountFocus = true
            },
        )
    }
}
