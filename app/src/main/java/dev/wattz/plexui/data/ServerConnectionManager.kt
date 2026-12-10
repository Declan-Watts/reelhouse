package dev.wattz.plexui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Shared single-flight server connection manager:
 * - Resolves stale server URLs across every screen (not just Home) with a cooldown.
 * - Retries server 401 via [AuthRecoveryCoordinator] when a shared server token rotates.
 * - Periodically re-probes direct connections when stuck on a Plex Relay.
 */
class ServerConnectionManager(
    private val authApi: PlexAuthApi,
    private val discovery: ServerDiscovery,
    private val sessionActions: AuthSessionActions,
    private val authRecovery: AuthRecoveryCoordinator? = null,
    private val failoverCooldownMs: Long = DEFAULT_FAILOVER_COOLDOWN_MS,
    private val relayReprobeIntervalMs: Long = DEFAULT_RELAY_REPROBE_INTERVAL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val failoverMutex = Mutex()
    private val relayMutex = Mutex()

    private var lastFailoverKey: String? = null
    private var lastFailoverAtMs: Long = 0L
    private var lastRelayAttemptAtMs: Long = 0L

    suspend fun currentServerFor(server: SelectedServer): SelectedServer {
        val stored = sessionActions.currentSelectedServer()
        return if (stored != null && stored.id == server.id) stored else server
    }

    suspend fun <T> executeWithFailover(
        server: SelectedServer,
        clientId: String,
        block: suspend (SelectedServer) -> T,
    ): T {
        val initial = currentServerFor(server)
        try {
            return block(initial)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlexHttpException) {
            if (e.statusCode == 401 && e.target == ApiTarget.SERVER && authRecovery != null) {
                val refreshed = authRecovery.handleServerUnauthorized(initial, clientId)
                if (refreshed != null) {
                    return block(refreshed)
                }
            }
            if (isConnectivityError(e)) {
                val refreshed = refreshConnectionIfNeeded(initial, clientId, initial.baseUrl)
                if (refreshed != null && refreshed.baseUrl != initial.baseUrl) {
                    return block(refreshed)
                }
            }
            throw e
        } catch (e: Throwable) {
            if (!isConnectivityError(e)) throw e
            val refreshed = refreshConnectionIfNeeded(initial, clientId, initial.baseUrl)
            if (refreshed != null) {
                return block(refreshed)
            }
            throw e
        }
    }

    suspend fun refreshConnectionIfNeeded(
        current: SelectedServer,
        clientId: String,
        failedBaseUrl: String = current.baseUrl,
    ): SelectedServer? = failoverMutex.withLock {
        val latest = sessionActions.currentSelectedServer()
        if (latest != null && latest.id == current.id && latest.baseUrl != failedBaseUrl) {
            return@withLock latest
        }

        val now = clock()
        val key = "${current.id}|$failedBaseUrl"
        if (lastFailoverKey == key && (now - lastFailoverAtMs) < failoverCooldownMs) {
            return@withLock null
        }
        lastFailoverKey = key
        lastFailoverAtMs = now

        val token = sessionActions.currentAuthToken()?.takeIf { it.isNotBlank() } ?: return@withLock null
        val servers = try {
            authApi.fetchServers(clientId, token)
        } catch (e: CancellationException) {
            throw e
        } catch (e: PlexHttpException) {
            if (e.statusCode == 401) {
                authRecovery?.handleAccountUnauthorized(clientId, token)
            }
            return@withLock null
        } catch (_: Throwable) {
            return@withLock null
        }

        val match = servers.firstOrNull { it.id == current.id } ?: return@withLock null
        val resolved = discovery.resolveConnection(match, clientId) ?: return@withLock null
        sessionActions.saveSelectedServer(resolved)
        resolved
    }

    /**
     * If the active server is connected via a Plex Relay and enough time has passed,
     * silently probes direct (local/remote) connections to upgrade off the relay.
     */
    suspend fun reprobeIfRelay(
        current: SelectedServer,
        clientId: String,
    ): SelectedServer? = relayMutex.withLock {
        val latest = currentServerFor(current)
        if (latest.connectionKind != ConnectionKind.RELAY) return@withLock null
        val now = clock()
        val lastResolved = latest.resolvedAtMs ?: 0L
        if (now - lastResolved < relayReprobeIntervalMs) return@withLock null
        if (now - lastRelayAttemptAtMs < relayReprobeIntervalMs) return@withLock null
        lastRelayAttemptAtMs = now

        val token = sessionActions.currentAuthToken()?.takeIf { it.isNotBlank() } ?: return@withLock null
        val servers = try {
            authApi.fetchServers(clientId, token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            return@withLock null
        }
        val match = servers.firstOrNull { it.id == latest.id } ?: return@withLock null
        val direct = discovery.resolveConnection(match, clientId, allowRelay = false) ?: return@withLock null
        sessionActions.saveSelectedServer(direct)
        direct
    }

    companion object {
        const val DEFAULT_FAILOVER_COOLDOWN_MS = 15_000L
        const val DEFAULT_RELAY_REPROBE_INTERVAL_MS = 10 * 60 * 1_000L
    }
}
