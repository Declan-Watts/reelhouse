package dev.wattz.plexui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface AuthSessionActions {
    suspend fun currentAuthToken(): String?
    suspend fun currentSelectedServer(): SelectedServer?
    suspend fun saveSelectedServer(server: SelectedServer)
    suspend fun clearSelectedServer()
    suspend fun signOut()
}

/**
 * Single-flight coordinator for HTTP 401 responses:
 * - Account / Discover 401: verifies against plex.tv/api/v2/user before signing out.
 * - Server 401: refreshes server tokens via plex.tv/api/v2/resources; updates token if present,
 *   or clears the selected server if access was revoked.
 */
class AuthRecoveryCoordinator(
    private val authApi: PlexAuthApi,
    private val sessionActions: AuthSessionActions,
    private val onInvalidateCaches: suspend () -> Unit = {},
) {
    private val accountMutex = Mutex()
    private val serverMutex = Mutex()

    private val _authNotice = MutableStateFlow<String?>(null)
    val authNotice: StateFlow<String?> = _authNotice.asStateFlow()

    fun consumeAuthNotice(): String? {
        val current = _authNotice.value
        _authNotice.value = null
        return current
    }

    fun clearAuthNotice() {
        _authNotice.value = null
    }

    /**
     * Verifies whether [failedToken] is truly expired on plex.tv before signing the user out.
     * Returns true if the account was signed out.
     */
    suspend fun handleAccountUnauthorized(clientId: String, failedToken: String): Boolean =
        accountMutex.withLock {
            val currentToken = sessionActions.currentAuthToken()
            if (currentToken.isNullOrBlank() || currentToken != failedToken) {
                return@withLock false
            }
            val valid = try {
                authApi.verifyToken(clientId, failedToken)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Transient outage verifying the token: do not falsely sign the user out.
                return@withLock false
            }
            if (!valid) {
                sessionActions.signOut()
                _authNotice.value = "Your Plex sign-in expired. Please sign in again."
                onInvalidateCaches()
                true
            } else {
                false
            }
        }

    /**
     * Handles HTTP 401 from a Plex Media Server.
     * Returns an updated [SelectedServer] with a refreshed access token if the caller should retry once,
     * or null if access was revoked or the account token itself expired.
     */
    suspend fun handleServerUnauthorized(
        failedServer: SelectedServer,
        clientId: String,
    ): SelectedServer? = serverMutex.withLock {
        val latest = sessionActions.currentSelectedServer()
        if (latest != null && latest.id == failedServer.id && latest.accessToken != failedServer.accessToken) {
            return@withLock latest
        }
        val authToken = sessionActions.currentAuthToken()?.takeIf { it.isNotBlank() } ?: return@withLock null
        val servers = try {
            authApi.fetchServers(clientId, authToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlexHttpException) {
            if (e.statusCode == 401) {
                handleAccountUnauthorized(clientId, authToken)
            }
            return@withLock null
        } catch (_: Throwable) {
            return@withLock null
        }

        val match = servers.firstOrNull { it.id == failedServer.id }
        if (match == null) {
            sessionActions.clearSelectedServer()
            _authNotice.value = "Access to ${failedServer.name} is no longer available."
            onInvalidateCaches()
            return@withLock null
        }

        if (match.accessToken != failedServer.accessToken) {
            val updated = failedServer.copy(
                name = match.name,
                accessToken = match.accessToken,
            )
            sessionActions.saveSelectedServer(updated)
            return@withLock updated
        }

        // Token did not change and access is still shared: the 401 was likely transient, so let
        // the caller retry once with the same server.
        failedServer
    }
}
