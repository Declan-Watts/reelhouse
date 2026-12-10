package dev.wattz.plexui.ui

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.ViewTreeObserver
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.withStarted
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.wattz.plexui.BuildConfig
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.R
import dev.wattz.plexui.data.MediaItem
import dev.wattz.plexui.data.crash.CrashReporter
import dev.wattz.plexui.data.watchnext.WatchNext
import dev.wattz.plexui.data.ReduceMotion
import dev.wattz.plexui.data.SessionState
import dev.wattz.plexui.data.SessionStore
import dev.wattz.plexui.ui.components.MainTab
import dev.wattz.plexui.ui.detail.DetailScreen
import dev.wattz.plexui.ui.detail.DetailViewModel
import dev.wattz.plexui.ui.browse.LocalOpenTmdbSeeAll
import dev.wattz.plexui.ui.browse.ROUTE_TMDB_SEE_ALL
import dev.wattz.plexui.ui.browse.TmdbSeeAllScreen
import dev.wattz.plexui.ui.browse.TmdbSeeAllTarget
import dev.wattz.plexui.ui.browse.tmdbSeeAllRoute
import dev.wattz.plexui.data.tmdb.TmdbKind
import dev.wattz.plexui.data.tmdb.TmdbSort
import dev.wattz.plexui.ui.home.HomeStartupPaint
import dev.wattz.plexui.ui.home.HomeStartupSnapshot
import dev.wattz.plexui.ui.home.logHomeTiming
import dev.wattz.plexui.ui.home.startupHomeArtwork
import dev.wattz.plexui.ui.home.warmHomeSnapshotArtwork
import dev.wattz.plexui.ui.kit.KitGallery
import dev.wattz.plexui.ui.picker.PickerMode
import dev.wattz.plexui.ui.picker.ServerPickerScreen
import dev.wattz.plexui.ui.picker.ServerPickerViewModel
import dev.wattz.plexui.ui.player.PlayerScreen
import dev.wattz.plexui.ui.settings.AppUpdateSystemPrompts
import dev.wattz.plexui.ui.settings.HomeUpdateNotice
import dev.wattz.plexui.ui.settings.SettingsScreen
import dev.wattz.plexui.ui.settings.rememberAppUpdates
import dev.wattz.plexui.ui.signin.SignInScreen
import dev.wattz.plexui.ui.search.SearchViewModel
import dev.wattz.plexui.ui.signin.SignInViewModel
import dev.wattz.plexui.ui.theme.LocalPerformanceTier
import dev.wattz.plexui.ui.theme.LocalReducedMotion
import dev.wattz.plexui.ui.theme.PerformanceTier
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.player.beginPlaybackLaunch
import dev.wattz.plexui.ui.theme.PlexMotion
import dev.wattz.plexui.ui.theme.isLowSpecTv
import dev.wattz.plexui.ui.theme.rememberReducedMotion
import dev.wattz.plexui.ui.title.TitleScreen
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLDecoder

private const val ROUTE_SIGN_IN = "sign_in"
private const val ROUTE_SIGN_IN_PREVIEW = "sign_in_preview"
private const val SERVER_PICKER = "server_picker"
private const val ROUTE_SERVER_PICKER = "$SERVER_PICKER?mode={mode}"
private const val ROUTE_HOME = "home"
private const val ROUTE_PLAYER = "player/{ratingKey}?fromStart={fromStart}"
private const val STARTUP_SPLASH_LIMIT_MS = 2_000L
private const val STARTUP_SNAPSHOT_LIMIT_MS = 1_000L

internal data class StartupSession(val session: SessionState, val home: HomeStartupSnapshot?)

internal fun wantsHomeOnStartup(raw: String?, isDebug: Boolean = BuildConfig.DEBUG): Boolean {
    val normalized = if (isDebug) raw?.trim()?.removePrefix("/") else null
    return normalized.isNullOrEmpty() || normalized.substringBefore('?') == ROUTE_HOME
}

internal fun startStartupPreload(app: PlexUiApp, wantsHome: Boolean): Deferred<StartupSession> =
    app.startupScope.async(Dispatchers.IO) {
        loadInitialStartupSession(app, wantsHome)
    }

private suspend fun loadInitialStartupSession(app: PlexUiApp, wantsHome: Boolean): StartupSession {
    logHomeTiming("session_read_start")
    val session = app.sessionStore.sessionFlow.first()
    logHomeTiming("session_read_end")
    val token = session.authToken
    val server = session.selectedServer
    val home = if (token.isNullOrBlank() || server == null || !wantsHome) {
        null
    } else {
        logHomeTiming("snapshot_read_start")
        val seed = withTimeoutOrNull(STARTUP_SNAPSHOT_LIMIT_MS) {
            val snapshot = app.homeSnapshotStore.load(server.id, token) {
                logHomeTiming("snapshot_read_end")
            }
            val paint = HomeStartupPaint()
            HomeStartupSnapshot(snapshot, paint)
        }
        val mark = when {
            seed == null -> "snapshot_read_timeout"
            seed.snapshot == null -> "snapshot_unavailable"
            else -> "snapshot_decode_end"
        }
        logHomeTiming(mark)
        if (seed?.snapshot != null) {
            warmHomeSnapshotArtwork(
                app = app,
                server = server,
                artwork = startupHomeArtwork(seed.snapshot),
                paint = seed.paint,
            )
        }
        seed
    }
    return StartupSession(session, home)
}

internal data class ResolvedDebugRoute(
    val tab: MainTab? = null,
    val searchQuery: String? = null,
    val destination: String? = null,
)

internal fun resolveDebugRoute(
    raw: String?,
    isDebug: Boolean,
    signedIn: Boolean,
    hasServer: Boolean,
): ResolvedDebugRoute {
    if (!isDebug) return ResolvedDebugRoute()
    val normalized = raw?.trim()?.removePrefix("/")?.takeIf { it.isNotEmpty() } ?: return ResolvedDebugRoute()
    val path = normalized.substringBefore('?')
    return when {
        path == ROUTE_HOME -> ResolvedDebugRoute()
        path == "browse" -> if (signedIn && hasServer) ResolvedDebugRoute(tab = MainTab.Browse) else ResolvedDebugRoute()
        path == "search" -> if (signedIn && hasServer) {
            ResolvedDebugRoute(tab = MainTab.Search, searchQuery = extractDebugQueryParam(normalized, "q"))
        } else {
            ResolvedDebugRoute()
        }
        path == "watchlist" -> if (signedIn && hasServer) ResolvedDebugRoute(tab = MainTab.Watchlist) else ResolvedDebugRoute()
        path == "downloads" -> if (signedIn && hasServer && MainTab.Downloads in MainTab.shown) ResolvedDebugRoute(tab = MainTab.Downloads) else ResolvedDebugRoute()
        path == ROUTE_SIGN_IN || path == ROUTE_SIGN_IN_PREVIEW -> ResolvedDebugRoute(destination = ROUTE_SIGN_IN_PREVIEW)
        path == "kit" || path == "settings" -> ResolvedDebugRoute(destination = normalized)
        path == SERVER_PICKER -> if (signedIn) ResolvedDebugRoute(destination = normalized) else ResolvedDebugRoute()
        path.startsWith("detail/") || path.startsWith("title/") || path.startsWith("player/") ->
            if (signedIn && hasServer) ResolvedDebugRoute(destination = normalized) else ResolvedDebugRoute()
        else -> ResolvedDebugRoute(destination = normalized)
    }
}

private fun extractDebugQueryParam(route: String, name: String): String? {
    val query = route.substringAfter('?', missingDelimiterValue = "")
    if (query.isEmpty()) return null
    for (part in query.split('&')) {
        val eq = part.indexOf('=')
        val key = if (eq >= 0) part.substring(0, eq) else part
        if (key == name) {
            val rawValue = if (eq >= 0) part.substring(eq + 1) else ""
            return runCatching { URLDecoder.decode(rawValue, Charsets.UTF_8.name()) }.getOrDefault(rawValue)
        }
    }
    return null
}

internal fun isPlayerTransition(initialRoute: String?, targetRoute: String?): Boolean =
    initialRoute == ROUTE_PLAYER || targetRoute == ROUTE_PLAYER

internal fun canNavigateFrom(
    currentEntryId: String?,
    sourceEntryId: String,
    state: Lifecycle.State,
    allowStopped: Boolean = false,
): Boolean = currentEntryId == sourceEntryId &&
    (state.isAtLeast(Lifecycle.State.STARTED) || (allowStopped && state == Lifecycle.State.CREATED))

private inline fun NavHostController.from(
    entry: NavBackStackEntry,
    allowStopped: Boolean = false,
    navigate: NavHostController.() -> Unit,
) {
    if (canNavigateFrom(currentBackStackEntry?.id, entry.id, entry.lifecycle.currentState, allowStopped)) {
        navigate()
    }
}

private fun playerRoute(request: PlayRequest): String =
    "player/${Uri.encode(request.ratingKey)}?fromStart=${request.fromStart}"

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
internal fun PlexUiRoot(
    app: PlexUiApp,
    startRoute: String? = null,
    routeNonce: Int = 0,
    startupPreload: Deferred<StartupSession>? = null,
) {
    val updates = rememberAppUpdates(app)
    val wantsHome = remember(startRoute) { wantsHomeOnStartup(startRoute, isDebug = true) }
    val initialStartup = remember(startupPreload) {
        startupPreload?.takeIf { it.isCompleted && !it.isCancelled }?.let {
            runCatching { it.getCompleted() }.getOrNull()
        }
    }
    val startup by produceState<StartupSession?>(initialValue = initialStartup, app, startupPreload) {
        if (value == null) {
            value = if (startupPreload != null) {
                startupPreload.await()
            } else {
                loadInitialStartupSession(app, wantsHome)
            }
        }
        app.sessionStore.sessionFlow.distinctUntilChanged().collectLatest { session ->
            val previous = value
            val token = session.authToken
            val server = session.selectedServer
            if (previous != null &&
                previous.session.authToken == token &&
                previous.session.selectedServer?.id == server?.id
            ) {
                if (previous.session != session) value = previous.copy(session = session)
                return@collectLatest
            }
            value = StartupSession(session, null)
        }
    }

    if (startup == null) {
        // Keep the system launch surface until the local session and its Home seed are ready.
        // The branded fallback can draw if initialization takes unusually long.
        val view = LocalView.current
        DisposableEffect(view) {
            val observer = view.viewTreeObserver
            val deadline = SystemClock.uptimeMillis() + STARTUP_SPLASH_LIMIT_MS
            val listener = ViewTreeObserver.OnPreDrawListener { SystemClock.uptimeMillis() >= deadline }
            observer.addOnPreDrawListener(listener)
            onDispose {
                if (observer.isAlive) observer.removeOnPreDrawListener(listener)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PlexColors.Background),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_brand_mark),
                    contentDescription = null,
                    tint = Color.Unspecified,
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    text = "Reelhouse",
                    style = MaterialTheme.typography.headlineMedium,
                    color = PlexColors.TextPrimary,
                )
            }
        }
        return
    }

    val initialSession = remember { checkNotNull(startup).session }
    val currentSession = checkNotNull(startup).session
    val startDestination = remember(initialSession) { initialRoute(initialSession) }
    // MainActivity only passes debug routes in debug builds; in release, only strictly parsed app links.
    val resolvedDebug = remember(startRoute, currentSession.authToken, currentSession.selectedServer?.id) {
        resolveDebugRoute(
            raw = startRoute,
            isDebug = true,
            signedIn = !currentSession.authToken.isNullOrBlank(),
            hasServer = currentSession.selectedServer != null,
        )
    }
    var handledDebugNonce by rememberSaveable { mutableIntStateOf(-1) }
    val pendingDebugDestination = resolvedDebug.destination
        ?.takeIf { it != startDestination && handledDebugNonce != routeNonce }
    val navController = rememberNavController()
    AppUpdateSystemPrompts(updates)

    val scope = rememberCoroutineScope()
    // Crash reports carry the route template of the last screen (no arguments) without recomposing PlexUiRoot.
    DisposableEffect(navController) {
        val listener = NavController.OnDestinationChangedListener { _, destination, _ ->
            CrashReporter.screen = destination.route?.substringBefore('?')?.substringBefore('/')
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
    val authRecovery = app.authRecoveryCoordinator
    val authNotice by authRecovery.authNotice.collectAsStateWithLifecycle()
    var signingOut by remember { mutableStateOf(false) }
    fun signOut(entry: NavBackStackEntry) = navController.from(entry) {
        if (signingOut) return@from
        signingOut = true
        scope.launch {
            try {
                authRecovery.clearAuthNotice()
                app.catalogRepository.invalidateCache(clearDisk = true)
                app.homeSnapshotStore.clear()
                EntrySeeds.clear()
                WatchNext.clear()
                app.sessionStore.signOut()
                navController.from(entry) {
                    navigate(ROUTE_SIGN_IN) { popUpTo(0) { inclusive = true } }
                }
            } finally {
                signingOut = false
            }
        }
    }
    val motionPref by app.sessionStore.reduceMotion.collectAsStateWithLifecycle(initialValue = ReduceMotion.System)
    val reducedMotion = rememberReducedMotion(motionPref)
    val performanceTier = remember(app) {
        if (app.lowMemoryDevice) PerformanceTier.LowSpec else PerformanceTier.Standard
    }
    PlexNavHost(
        navController = navController,
        startDestination = startDestination,
        reducedMotion = reducedMotion || pendingDebugDestination != null,
        performanceTier = performanceTier,
    ) {
        plexComposable(ROUTE_SIGN_IN) { entry ->
            val vm: SignInViewModel = viewModel(
                factory = SignInViewModel.factory(
                    authApi = app.plexAuthApi,
                    sessionStore = app.sessionStore,
                ),
            )
            SignInScreen(
                viewModel = vm,
                authNotice = authNotice,
                onSignedIn = {
                    navController.from(entry) {
                        authRecovery.clearAuthNotice()
                        navigate(SERVER_PICKER) {
                            launchSingleTop = true
                            popUpTo(ROUTE_SIGN_IN) { inclusive = true }
                        }
                    }
                },
            )
        }

        plexComposable(
            ROUTE_SERVER_PICKER,
            arguments = listOf(navArgument("mode") {
                type = NavType.StringType
                defaultValue = "onboarding"
            }),
        ) { entry ->
            val mode = if (entry.arguments?.getString("mode") == "switch") PickerMode.Switch else PickerMode.Onboarding
            val token = startup?.session?.authToken
            if (token.isNullOrBlank()) {
                LaunchedEffect(entry) {
                    entry.lifecycle.withStarted {
                        navController.from(entry) {
                            navigate(ROUTE_SIGN_IN) { popUpTo(0) { inclusive = true } }
                        }
                    }
                }
                return@plexComposable
            }
            val vm: ServerPickerViewModel = viewModel(
                key = "picker_$mode",
                factory = ServerPickerViewModel.factory(
                    authToken = token,
                    authApi = app.plexAuthApi,
                    discovery = app.serverDiscovery,
                    sessionStore = app.sessionStore,
                    mode = mode,
                ),
            )
            ServerPickerScreen(
                viewModel = vm,
                mode = mode,
                authNotice = authNotice,
                onCancel = { navController.from(entry) { popBackStack() } },
                onServerSelected = {
                    navController.from(entry) {
                        authRecovery.clearAuthNotice()
                        if (mode == PickerMode.Switch) {
                            scope.launch {
                                app.catalogRepository.invalidateCache()
                                EntrySeeds.clear()
                                navController.from(entry) {
                                    navigate(ROUTE_HOME) { popUpTo(0) { inclusive = true } }
                                }
                            }
                        } else {
                            navigate(ROUTE_HOME) {
                                popUpTo(ROUTE_SERVER_PICKER) { inclusive = true }
                            }
                        }
                    }
                },
                onSignedOut = { signOut(entry) },
            )
        }

        plexComposable(ROUTE_HOME) { entry ->
            val selectedServer = startup?.session?.selectedServer
            val token = startup?.session?.authToken
            if (token.isNullOrBlank()) {
                LaunchedEffect(entry) {
                    entry.lifecycle.withStarted {
                        navController.from(entry) {
                            navigate(ROUTE_SIGN_IN) { popUpTo(0) { inclusive = true } }
                        }
                    }
                }
                return@plexComposable
            }
            if (selectedServer == null) {
                LaunchedEffect(entry) {
                    entry.lifecycle.withStarted {
                        navController.from(entry) {
                            navigate(SERVER_PICKER) {
                                launchSingleTop = true
                                popUpTo(ROUTE_HOME) { inclusive = true }
                            }
                        }
                    }
                }
                return@plexComposable
            }

            if (pendingDebugDestination != null) {
                Box(Modifier.fillMaxSize().background(PlexColors.Background))
                return@plexComposable
            }

            val openTmdbSeeAll = remember(entry) {
                { target: TmdbSeeAllTarget -> navController.from(entry) { navigate(tmdbSeeAllRoute(target)) } }
            }
            // A search link fills the query on the Search ViewModel MainShell and SearchScreen share.
            val linkQuery = resolvedDebug.searchQuery
            if (linkQuery != null) {
                val searchVm: SearchViewModel = viewModel(
                    key = "search_${selectedServer.id}",
                    factory = SearchViewModel.factory(app.catalogRepository, app.sessionStore),
                )
                LaunchedEffect(routeNonce) { searchVm.submitQuery(linkQuery) }
            }
            val onPlay = remember(entry, selectedServer) {
                { request: PlayRequest ->
                    navController.from(entry) {
                        beginPlaybackLaunch(app, selectedServer, request)
                        navController.navigate(playerRoute(request))
                    }
                }
            }
            val onOpen = remember(entry) {
                { item: MediaItem ->
                    navController.from(entry) {
                        EntrySeeds.put(item.toSeed(logoPath = item.clearLogoPath))
                        navController.navigate(item.openRoute())
                    }
                }
            }
            val onSwitchServer = remember(entry) {
                {
                    navController.from(entry) {
                        navigate("$SERVER_PICKER?mode=switch") { launchSingleTop = true }
                    }
                }
            }
            val onOpenSettings = remember(entry) {
                {
                    navController.from(entry) { navigate("settings") { launchSingleTop = true } }
                }
            }
            val onSignOut = remember(entry) { { signOut(entry) } }
            val homeLifecycleState by entry.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
            key(if (resolvedDebug.tab != null) routeNonce else 0) {
                CompositionLocalProvider(LocalOpenTmdbSeeAll provides openTmdbSeeAll) {
                    HomeUpdateNotice(updates, active = homeLifecycleState.isAtLeast(Lifecycle.State.RESUMED)) {
                        MainShell(
                            app = app,
                            server = selectedServer,
                            authToken = token,
                            onPlay = onPlay,
                            onOpen = onOpen,
                            onSwitchServer = onSwitchServer,
                            onOpenSettings = onOpenSettings,
                            onSignOut = onSignOut,
                            initialTab = resolvedDebug.tab ?: MainTab.Home,
                            initialSearchQuery = resolvedDebug.searchQuery,
                            startupSnapshot = startup?.home,
                        )
                    }
                }
            }
        }

        plexComposable(
            ROUTE_TMDB_SEE_ALL,
            arguments = listOf(
                navArgument("kind") { type = NavType.StringType },
                navArgument("slug") { type = NavType.StringType },
                navArgument("genre") {
                    type = NavType.StringType
                    defaultValue = ""
                },
                navArgument("sort") {
                    type = NavType.StringType
                    defaultValue = TmdbSort.Popular.key
                },
            ),
        ) { entry ->
            val args = entry.arguments
            val slug = args?.getString("slug")
            if (slug == null || startup?.session?.selectedServer == null) {
                LaunchedEffect(entry) {
                    entry.lifecycle.withStarted { navController.from(entry) { popBackStack() } }
                }
                return@plexComposable
            }
            val target = remember(entry) {
                TmdbSeeAllTarget(
                    kind = TmdbKind.fromPath(args.getString("kind")),
                    slug = slug,
                    genre = args.getString("genre").orEmpty().ifBlank { slug },
                    sort = TmdbSort.fromKey(args.getString("sort")),
                )
            }
            TmdbSeeAllScreen(
                app = app,
                target = target,
                onBack = { navController.from(entry) { popBackStack() } },
                onOpen = { item ->
                    navController.from(entry) {
                        EntrySeeds.put(item.toSeed(logoPath = item.clearLogoPath))
                        navController.navigate(item.openRoute())
                    }
                },
            )
        }

        plexComposable(
            ROUTE_DETAIL,
            arguments = listOf(
                navArgument("ratingKey") { type = NavType.StringType },
                navArgument("season") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("episode") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("details") {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { entry ->
            val ratingKey = entry.arguments?.getString("ratingKey")
            val server = startup?.session?.selectedServer
            if (ratingKey == null || server == null) {
                LaunchedEffect(entry) {
                    entry.lifecycle.withStarted { navController.from(entry) { popBackStack() } }
                }
                return@plexComposable
            }
            val titleEntry = TitleEntry(
                key = ratingKey,
                seasonKey = entry.arguments?.getString("season"),
                episodeKey = entry.arguments?.getString("episode"),
                openDetails = entry.arguments?.getBoolean("details") == true,
            )
            val seed = EntrySeeds.peek(titleEntry.key)
            val vm: DetailViewModel = viewModel {
                DetailViewModel(app.plexServerApi, app.catalogRepository, app.sessionStore, server, ratingKey, titleEntry, seed)
            }
            DetailScreen(
                app = app,
                viewModel = vm,
                server = server,
                entry = titleEntry,
                seed = seed,
                onPlay = { request ->
                    navController.from(entry) {
                        beginPlaybackLaunch(app, server, request)
                        navController.navigate(playerRoute(request))
                    }
                },
                onOpen = { item ->
                    navController.from(entry) {
                        EntrySeeds.put(item.toSeed(logoPath = item.clearLogoPath))
                        navController.navigate(item.openRoute())
                    }
                },
            )
        }

        plexComposable(ROUTE_TITLE, arguments = listOf(navArgument("discoverKey") { type = NavType.StringType })) { entry ->
            val discoverKey = entry.arguments?.getString("discoverKey")
            val server = startup?.session?.selectedServer
            if (discoverKey == null || server == null) {
                LaunchedEffect(entry) {
                    entry.lifecycle.withStarted { navController.from(entry) { popBackStack() } }
                }
                return@plexComposable
            }
            TitleScreen(
                app = app,
                server = server,
                discoverKey = discoverKey,
                onOpen = { item ->
                    navController.from(entry) {
                        EntrySeeds.put(item.toSeed(logoPath = item.clearLogoPath))
                        navController.navigate(item.openRoute())
                    }
                },
                onOpenLibraryItem = { key ->
                    navController.from(entry) {
                        navigate(detailRoute(key)) { popUpTo(ROUTE_TITLE) { inclusive = true } }
                    }
                },
            )
        }

        plexComposable("settings") { entry ->
            val settingsSession = startup?.session
            if (settingsSession?.authToken.isNullOrBlank() || settingsSession?.selectedServer == null) {
                LaunchedEffect(entry, settingsSession) {
                    entry.lifecycle.withStarted {
                        navController.from(entry) {
                            if (settingsSession?.authToken.isNullOrBlank()) {
                                navigate(ROUTE_SIGN_IN) { popUpTo(0) { inclusive = true } }
                            } else {
                                navigate(SERVER_PICKER) {
                                    launchSingleTop = true
                                    popUpTo(0) { inclusive = true }
                                }
                            }
                        }
                    }
                }
                return@plexComposable
            }
            SettingsScreen(
                app,
                updates = updates,
                onBack = { navController.from(entry) { popBackStack() } },
                onSwitchServer = {
                    navController.from(entry) {
                        navigate("$SERVER_PICKER?mode=switch") { launchSingleTop = true }
                    }
                },
                onSignOut = { signOut(entry) },
            )
        }

        if (BuildConfig.DEBUG) {
            plexComposable("kit") { KitGallery() }
            plexComposable(ROUTE_SIGN_IN_PREVIEW) { entry ->
                val previewSession = remember { SessionStore.signInPreview(app) }
                val vm: SignInViewModel = viewModel(
                    factory = SignInViewModel.factory(
                        authApi = app.plexAuthApi,
                        sessionStore = previewSession,
                    ),
                )
                SignInScreen(viewModel = vm, onSignedIn = { navController.from(entry) { popBackStack() } })
            }
        }

        plexComposable(
            ROUTE_PLAYER,
            arguments = listOf(
                navArgument("ratingKey") { type = NavType.StringType },
                navArgument("fromStart") {
                    type = NavType.BoolType
                    defaultValue = false
                },
            ),
        ) { entry ->
            val ratingKey = entry.arguments?.getString("ratingKey")
            val server = startup?.session?.selectedServer
            if (ratingKey == null || server == null) {
                LaunchedEffect(entry) {
                    entry.lifecycle.withStarted { navController.from(entry) { popBackStack() } }
                }
                return@plexComposable
            }
            PlayerScreen(
                app = app,
                server = server,
                ratingKey = ratingKey,
                fromStart = entry.arguments?.getBoolean("fromStart") == true,
                onExit = { navController.from(entry) { popBackStack() } },
                onStopped = { navController.from(entry, allowStopped = true) { popBackStack() } },
                onNext = { next ->
                    navController.from(entry) {
                        navigate(playerRoute(PlayRequest(next.ratingKey))) {
                            popUpTo(ROUTE_PLAYER) { inclusive = true }
                        }
                    }
                },
                onBackToShow = { episode ->
                    navController.from(entry) {
                        val showKey = episode.grandparentRatingKey?.takeIf { it.isNotBlank() }
                        if (showKey == null) {
                            navController.popBackStack()
                        } else {
                            val previous = navController.previousBackStackEntry
                            val returningToSameShow = previous?.destination?.route == ROUTE_DETAIL &&
                                previous.arguments?.getString("ratingKey") == showKey
                            navController.navigate(detailRoute(showKey)) {
                                popUpTo(if (returningToSameShow) ROUTE_DETAIL else ROUTE_PLAYER) { inclusive = true }
                            }
                        }
                    }
                },
            )
        }
    }

    LaunchedEffect(resolvedDebug, routeNonce) {
        if (handledDebugNonce == routeNonce) return@LaunchedEffect
        val entry = navController.currentBackStackEntryFlow.first()
        entry.lifecycle.withStarted {
            navController.from(entry) {
                val destination = resolvedDebug.destination
                if (destination != null) {
                    handledDebugNonce = routeNonce
                    if (destination != startDestination || currentDestination?.route != startDestination) {
                        try {
                            navigate(destination) { launchSingleTop = true }
                        } catch (e: IllegalArgumentException) {
                            Log.w("ReelhouseNavigation", "Ignoring invalid debug route: $destination", e)
                        }
                    }
                } else if (resolvedDebug.tab != null) {
                    handledDebugNonce = routeNonce
                    if (currentDestination?.route != ROUTE_HOME) {
                        popBackStack(ROUTE_HOME, inclusive = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlexNavHost(
    navController: NavHostController,
    startDestination: String,
    reducedMotion: Boolean,
    performanceTier: PerformanceTier,
    builder: NavGraphBuilder.() -> Unit,
) {
    val lowSpec = performanceTier == PerformanceTier.LowSpec
    val pageRise = with(LocalDensity.current) { PlexMotion.Rise.roundToPx() }
    val pageFade = remember { PageFade() }

    // Page fades are drawn by each page's cover rect (see plexComposable), not by fadeIn/fadeOut,
    // so no page is rendered through a full-screen offscreen alpha layer.
    CompositionLocalProvider(
        LocalReducedMotion provides reducedMotion,
        LocalPerformanceTier provides performanceTier,
        LocalPageFade provides pageFade,
    ) {
        NavHost(
            navController = navController,
            startDestination = startDestination,
            modifier = Modifier.navigationSounds { navController.currentDestination?.route == ROUTE_PLAYER },
            enterTransition = {
                pageFade.set(skip = skipPageTransition(reducedMotion), pop = false)
                if (pageFade.skip || lowSpec) EnterTransition.None
                else slideInVertically(tween(PlexMotion.Page, PlexMotion.PageDelay, PlexMotion.EnterEasing)) { pageRise }
            },
            exitTransition = {
                pageFade.set(skip = skipPageTransition(reducedMotion), pop = false)
                ExitTransition.None
            },
            popEnterTransition = {
                pageFade.set(skip = skipPageTransition(reducedMotion), pop = true)
                EnterTransition.None
            },
            popExitTransition = {
                pageFade.set(skip = skipPageTransition(reducedMotion), pop = true)
                ExitTransition.None
            },
            builder = builder,
        )
    }
}

private fun initialRoute(session: SessionState): String = when {
    session.authToken.isNullOrBlank() -> ROUTE_SIGN_IN
    session.selectedServer == null -> SERVER_PICKER
    else -> ROUTE_HOME
}

/** The page transition the NavHost picked last. Plain fields: the NavHost sets them before pages read them. */
private class PageFade {
    var skip = false
    var pop = false

    fun set(skip: Boolean, pop: Boolean) {
        this.skip = skip
        this.pop = pop
    }
}

private val LocalPageFade = staticCompositionLocalOf { PageFade() }

/**
 * Fast cover-rect page fade timings: push enter 100 ms (75 ms on LowSpec) with 0 ms delay,
 * push exit snaps immediately (no dual-page draw), pop enter 70 ms on Standard and instant cut
 * on LowSpec, pop exit snaps immediately.
 */
internal fun pageFadeSpec(enter: Boolean, pop: Boolean, skip: Boolean): FiniteAnimationSpec<Float> =
    pageFadeSpec(enter = enter, pop = pop, skip = skip, lowSpec = false)

internal fun pageFadeSpec(
    enter: Boolean,
    pop: Boolean,
    skip: Boolean,
    lowSpec: Boolean,
): FiniteAnimationSpec<Float> = when {
    skip -> snap()
    enter && pop -> if (lowSpec) snap() else tween(70)
    enter -> tween(if (lowSpec) 75 else PlexMotion.Page, PlexMotion.PageDelay, PlexMotion.EnterEasing)
    else -> snap()
}

private fun NavGraphBuilder.plexComposable(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) {
    composable(route, arguments) { entry ->
        val pageFade = LocalPageFade.current
        val lowSpec = isLowSpecTv()
        val shown = transition.animateFloat(
            transitionSpec = {
                pageFadeSpec(
                    enter = targetState == EnterExitState.Visible,
                    pop = pageFade.pop,
                    skip = pageFade.skip,
                    lowSpec = lowSpec,
                )
            },
            label = "page",
        ) { if (it == EnterExitState.Visible) 1f else 0f }
        // Page at full opacity, then a Background rect on top: the same pixels as an alpha fade over
        // the solid app background, without an offscreen buffer. Fully faded pages draw nothing.
        Box(
            Modifier
                .fillMaxSize()
                .drawWithContent {
                    val alpha = shown.value
                    if (alpha <= 0f) return@drawWithContent
                    drawContent()
                    if (alpha < 1f) drawRect(PlexColors.Background, alpha = 1f - alpha)
                },
        ) {
            content(entry)
        }
    }
}

private fun AnimatedContentTransitionScope<NavBackStackEntry>.skipPageTransition(reducedMotion: Boolean): Boolean =
    reducedMotion || isPlayerTransition(initialState.destination.route, targetState.destination.route)
