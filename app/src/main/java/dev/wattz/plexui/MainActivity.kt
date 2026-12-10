package dev.wattz.plexui

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.wattz.plexui.data.watchnext.WatchNext
import dev.wattz.plexui.ui.PlexUiRoot
import dev.wattz.plexui.ui.appLinkRoute
import dev.wattz.plexui.ui.searchLinkRoute
import dev.wattz.plexui.ui.startStartupPreload
import dev.wattz.plexui.ui.theme.PlexUiTheme
import dev.wattz.plexui.ui.wantsHomeOnStartup

class MainActivity : ComponentActivity() {
    // Debug builds take any `reelhouse.route` extra; every build takes strictly parsed app links
    // (Watch Next titles, search intents). Each new route bumps the nonce so PlexUiRoot acts once.
    private var startRoute by mutableStateOf<String?>(null)
    private var routeNonce by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge to edge on every Android version (15+ already forces it), so Compose receives window
        // insets. Without it WindowInsets.isImeVisible stays at its default of true on older Google TVs.
        // TVs have no system bars, so layout does not move.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as PlexUiApp
        WatchNext.install(app)
        applyIntent(app, intent)
        val startupPreload = startStartupPreload(app, wantsHomeOnStartup(startRoute, isDebug = true))
        setContent {
            PlexUiTheme {
                PlexUiRoot(app, startRoute, routeNonce, startupPreload)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(application as PlexUiApp, intent)
    }

    /** The remote's Search key (when the system lets it reach us) opens the Search tab. */
    override fun onSearchRequested(): Boolean {
        openRoute(searchLinkRoute(null))
        return true
    }

    private fun applyIntent(app: PlexUiApp, intent: Intent?) {
        if (intent == null) return
        if (BuildConfig.DEBUG) {
            if (intent.hasExtra("reelhouse.dryRunWrites")) {
                app.dryRunWrites = intent.getBooleanExtra("reelhouse.dryRunWrites", false)
            }
            if (intent.hasExtra("reelhouse.route")) {
                openRoute(intent.getStringExtra("reelhouse.route"))
                return
            }
        }
        // Any app can start us: a bad extra must not crash, and the parser only accepts known shapes.
        val query = runCatching { intent.getStringExtra(SearchManager.QUERY) }.getOrNull()
        appLinkRoute(intent.action, intent.dataString, query)?.let(::openRoute)
    }

    private fun openRoute(route: String?) {
        startRoute = route
        routeNonce++
    }
}
