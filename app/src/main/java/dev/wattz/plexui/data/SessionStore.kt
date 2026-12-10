package dev.wattz.plexui.data

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.wattz.plexui.BuildConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "plex_ui_session",
)

@Immutable
data class SessionState(
    val authToken: String?,
    val selectedServer: SelectedServer?,
)

class SessionStore private constructor(
    context: Context,
    private val previewClientId: String?,
    /** Trailer previews start off on low-memory TVs until the user turns them on. */
    val trailerPreviewsDefault: Boolean = true,
) : AuthSessionActions {
    constructor(context: Context, trailerPreviewsDefault: Boolean = true) : this(context, null, trailerPreviewsDefault)

    private val dataStore = context.applicationContext.sessionDataStore

    @Volatile private var cachedClientId: String? = previewClientId
    @Volatile private var cachedPrefsAndSession: Pair<Preferences, SessionState>? = null
    @Volatile private var cachedRecentKey: Triple<String, String, Preferences.Key<String>>? = null

    val soundsEnabled: Flow<Boolean> = dataStore.data
        .map { it[KEY_SOUNDS_ENABLED] ?: true }
        .distinctUntilChanged()

    suspend fun toggleSounds() {
        dataStore.edit { prefs ->
            prefs[KEY_SOUNDS_ENABLED] = !(prefs[KEY_SOUNDS_ENABLED] ?: true)
        }
    }

    val trailerPreviewsEnabled: Flow<Boolean> = dataStore.data
        .map { it[KEY_TRAILER_PREVIEWS_ENABLED] ?: trailerPreviewsDefault }
        .distinctUntilChanged()

    suspend fun toggleTrailerPreviews() {
        dataStore.edit { prefs ->
            prefs[KEY_TRAILER_PREVIEWS_ENABLED] = !(prefs[KEY_TRAILER_PREVIEWS_ENABLED] ?: trailerPreviewsDefault)
        }
    }

    internal val playbackQuality: Flow<PlaybackQuality> = dataStore.data
        .map { prefs -> PlaybackQuality.entries.firstOrNull { it.name == prefs[KEY_PLAYBACK_QUALITY] } ?: PlaybackQuality.ORIGINAL }
        .distinctUntilChanged()

    internal suspend fun savePlaybackQuality(quality: PlaybackQuality) {
        dataStore.edit { it[KEY_PLAYBACK_QUALITY] = quality.name }
    }

    val autoplayNext: Flow<Boolean> = dataStore.data
        .map { it[KEY_AUTOPLAY_NEXT] ?: true }.distinctUntilChanged()

    val reduceMotion: Flow<ReduceMotion> = dataStore.data
        .map { prefs -> ReduceMotion.entries.firstOrNull { it.name == prefs[KEY_REDUCE_MOTION] } ?: ReduceMotion.System }
        .distinctUntilChanged()

    val recentSearches: Flow<List<String>> = dataStore.data
        .map { prefs ->
            val key = recentSearchKey(prefs)
            if (key == null) null else prefs[key]
        }
        .distinctUntilChanged()
        .map(::decodeRecentSearches)
        .distinctUntilChanged()

    val browseState: Flow<SavedBrowseState?> = dataStore.data
        .map { it[KEY_BROWSE_STATE] }
        .distinctUntilChanged()
        .map { text ->
            text?.let { runCatching { PlexJson.decodeFromString<SavedBrowseState>(it) }.getOrNull() }
        }
        .distinctUntilChanged()

    suspend fun setAutoplayNext(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTOPLAY_NEXT] = enabled }
    }

    suspend fun setReduceMotion(mode: ReduceMotion) {
        dataStore.edit { it[KEY_REDUCE_MOTION] = mode.name }
    }

    suspend fun recordRecentSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return
        dataStore.edit { prefs ->
            val key = recentSearchKey(prefs) ?: return@edit
            val previous = decodeRecentSearches(prefs[key]).filterNot { it.equals(trimmed, ignoreCase = true) }
            prefs[key] = PlexJson.encodeToString((listOf(trimmed) + previous).take(8))
        }
    }

    suspend fun clearRecentSearches() {
        dataStore.edit { prefs -> recentSearchKey(prefs)?.let { prefs.remove(it) } }
    }

    suspend fun saveBrowseState(state: SavedBrowseState?) {
        dataStore.edit { prefs ->
            if (state == null || prefs[KEY_AUTH_TOKEN].isNullOrBlank() || prefs[KEY_SERVER_ID].isNullOrBlank()) {
                prefs.remove(KEY_BROWSE_STATE)
            } else {
                prefs[KEY_BROWSE_STATE] = PlexJson.encodeToString(state.copy(offset = 0, focusedKey = null))
            }
        }
    }

    private fun recentSearchKey(prefs: Preferences): Preferences.Key<String>? {
        val account = prefs[KEY_AUTH_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
        val server = prefs[KEY_SERVER_ID]?.takeIf { it.isNotBlank() } ?: return null
        val cached = cachedRecentKey
        if (cached != null && cached.first == account && cached.second == server) return cached.third
        val computed = stringPreferencesKey("recent_searches_${sha256Hex("$account\u0000$server")}")
        cachedRecentKey = Triple(account, server, computed)
        return computed
    }

    private fun decodeRecentSearches(raw: String?): List<String> =
        raw?.let { runCatching { PlexJson.decodeFromString<List<String>>(it) }.getOrNull() }.orEmpty()

    private fun decodeSessionState(prefs: Preferences): SessionState {
        val cached = cachedPrefsAndSession
        if (cached != null && cached.first === prefs) return cached.second

        val token = prefs[KEY_AUTH_TOKEN]?.takeIf { it.isNotBlank() }
        val serverId = prefs[KEY_SERVER_ID]?.takeIf { it.isNotBlank() }
        val serverName = prefs[KEY_SERVER_NAME]?.takeIf { it.isNotBlank() }
        val serverUrl = prefs[KEY_SERVER_BASE_URL]?.takeIf { it.isNotBlank() }
        val serverToken = prefs[KEY_SERVER_ACCESS_TOKEN]?.takeIf { it.isNotBlank() }
        val connectionKind = prefs[KEY_SERVER_CONNECTION_KIND]
            ?.let { raw -> ConnectionKind.entries.firstOrNull { it.name == raw } }
        val resolvedAtMs = prefs[KEY_SERVER_RESOLVED_AT_MS]

        val server = if (serverId != null && serverName != null && serverUrl != null && serverToken != null) {
            SelectedServer(
                id = serverId,
                name = serverName,
                baseUrl = serverUrl,
                accessToken = serverToken,
                connectionKind = connectionKind,
                resolvedAtMs = resolvedAtMs,
            )
        } else {
            null
        }
        return SessionState(authToken = token, selectedServer = server).also {
            cachedPrefsAndSession = prefs to it
        }
    }

    val sessionFlow: Flow<SessionState> = dataStore.data
        .map(::decodeSessionState)
        .distinctUntilChanged()

    override suspend fun currentAuthToken(): String? = sessionFlow.first().authToken

    override suspend fun currentSelectedServer(): SelectedServer? = sessionFlow.first().selectedServer

    suspend fun getOrCreateClientId(): String {
        cachedClientId?.let { return it }
        val existing = dataStore.data.first()[KEY_CLIENT_ID]
        if (!existing.isNullOrBlank()) {
            cachedClientId = existing
            return existing
        }
        val generated = UUID.randomUUID().toString()
        dataStore.edit { prefs ->
            if (prefs[KEY_CLIENT_ID].isNullOrBlank()) {
                prefs[KEY_CLIENT_ID] = generated
            }
        }
        return (dataStore.data.first()[KEY_CLIENT_ID] ?: generated).also { cachedClientId = it }
    }

    suspend fun saveAuthToken(token: String) {
        if (previewClientId != null) return
        dataStore.edit { prefs ->
            if (prefs[KEY_AUTH_TOKEN] != token) prefs.remove(KEY_BROWSE_STATE)
            prefs[KEY_AUTH_TOKEN] = token
        }
    }

    override suspend fun saveSelectedServer(server: SelectedServer) {
        dataStore.edit { prefs ->
            if (prefs[KEY_SERVER_ID] != server.id) prefs.remove(KEY_BROWSE_STATE)
            prefs[KEY_SERVER_ID] = server.id
            prefs[KEY_SERVER_NAME] = server.name
            prefs[KEY_SERVER_BASE_URL] = server.baseUrl
            prefs[KEY_SERVER_ACCESS_TOKEN] = server.accessToken
            if (server.connectionKind != null) {
                prefs[KEY_SERVER_CONNECTION_KIND] = server.connectionKind.name
            } else {
                prefs.remove(KEY_SERVER_CONNECTION_KIND)
            }
            if (server.resolvedAtMs != null) {
                prefs[KEY_SERVER_RESOLVED_AT_MS] = server.resolvedAtMs
            } else {
                prefs.remove(KEY_SERVER_RESOLVED_AT_MS)
            }
        }
    }

    override suspend fun clearSelectedServer() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_BROWSE_STATE)
            prefs.remove(KEY_SERVER_ID)
            prefs.remove(KEY_SERVER_NAME)
            prefs.remove(KEY_SERVER_BASE_URL)
            prefs.remove(KEY_SERVER_ACCESS_TOKEN)
            prefs.remove(KEY_SERVER_CONNECTION_KIND)
            prefs.remove(KEY_SERVER_RESOLVED_AT_MS)
        }
    }

    override suspend fun signOut() {
        dataStore.edit { prefs ->
            prefs.remove(KEY_AUTH_TOKEN)
            prefs.remove(KEY_BROWSE_STATE)
            prefs.remove(KEY_SERVER_ID)
            prefs.remove(KEY_SERVER_NAME)
            prefs.remove(KEY_SERVER_BASE_URL)
            prefs.remove(KEY_SERVER_ACCESS_TOKEN)
            prefs.remove(KEY_SERVER_CONNECTION_KIND)
            prefs.remove(KEY_SERVER_RESOLVED_AT_MS)
        }
    }

    companion object {
        // The debug sign-in screen can link a real PIN without replacing the saved account.
        internal fun signInPreview(context: Context): SessionStore {
            check(BuildConfig.DEBUG)
            return SessionStore(context, UUID.randomUUID().toString())
        }

        private val KEY_AUTOPLAY_NEXT = booleanPreferencesKey("autoplay_next")
        private val KEY_REDUCE_MOTION = stringPreferencesKey("reduce_motion")
        private val KEY_BROWSE_STATE = stringPreferencesKey("browse_state")
        private val KEY_TRAILER_PREVIEWS_ENABLED = booleanPreferencesKey("trailer_previews_enabled")
        private val KEY_PLAYBACK_QUALITY = stringPreferencesKey("playback_quality")
        private val KEY_SOUNDS_ENABLED = booleanPreferencesKey("sounds_enabled")
        private val KEY_CLIENT_ID = stringPreferencesKey("client_id")
        private val KEY_AUTH_TOKEN = stringPreferencesKey("auth_token")
        private val KEY_SERVER_ID = stringPreferencesKey("server_id")
        private val KEY_SERVER_NAME = stringPreferencesKey("server_name")
        private val KEY_SERVER_BASE_URL = stringPreferencesKey("server_base_url")
        private val KEY_SERVER_ACCESS_TOKEN = stringPreferencesKey("server_access_token")
        private val KEY_SERVER_CONNECTION_KIND = stringPreferencesKey("server_connection_kind")
        private val KEY_SERVER_RESOLVED_AT_MS = longPreferencesKey("server_resolved_at_ms")
    }
}
