package dev.wattz.plexui.data

import dev.wattz.plexui.data.PlexClientHeaders.addPlexHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

object ConnectionOrdering {
    /**
     * Orders server connections strictly as local -> remote -> relay.
     * Within each tier, prefers HTTPS over HTTP and IPv4 over IPv6.
     */
    fun sort(connections: List<PlexConnectionDto>): List<PlexConnectionDto> {
        return connections
            .filter { it.uri.isNotBlank() }
            .sortedWith(
                compareBy<PlexConnectionDto>(
                    { tierRank(it) },
                    { if (it.protocol.equals("https", ignoreCase = true)) 0 else 1 },
                    { if (it.ipv6) 1 else 0 },
                ),
            )
    }

    internal fun connectionKind(connection: PlexConnectionDto): ConnectionKind = when {
        connection.relay -> ConnectionKind.RELAY
        connection.local -> ConnectionKind.LOCAL
        else -> ConnectionKind.REMOTE
    }

    private fun tierRank(connection: PlexConnectionDto): Int = when {
        connection.relay -> 2
        connection.local -> 0
        else -> 1
    }
}

class ServerDiscovery(
    httpClient: OkHttpClient,
    private val deviceName: String,
    private val localGraceWindowMs: Long = DEFAULT_LOCAL_GRACE_WINDOW_MS,
    private val probeTimeoutMs: Long = PROBE_CALL_TIMEOUT_SECONDS * 1_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val probeClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(PROBE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(probeTimeoutMs, TimeUnit.MILLISECONDS)
        .build()

    private data class ProbeOutcome(
        val rank: Int,
        val baseUri: String,
        val kind: ConnectionKind,
        val ok: Boolean,
    )

    suspend fun resolveConnection(
        server: PlexServer,
        clientId: String,
        allowRelay: Boolean = true,
    ): SelectedServer? = coroutineScope {
        val ordered = ConnectionOrdering.sort(server.connections)
            .filter { allowRelay || !it.relay }
        if (ordered.isEmpty()) return@coroutineScope null

        val outcomes = Channel<ProbeOutcome>(capacity = ordered.size)
        var pendingLocal = ordered.count { ConnectionOrdering.connectionKind(it) == ConnectionKind.LOCAL }
        var pendingRemote = ordered.count { ConnectionOrdering.connectionKind(it) == ConnectionKind.REMOTE }
        var pendingRelay = ordered.count { ConnectionOrdering.connectionKind(it) == ConnectionKind.RELAY }

        val jobs = ordered.mapIndexed { rank, connection ->
            val kind = ConnectionOrdering.connectionKind(connection)
            val baseUri = connection.uri.trimEnd('/')
            launch {
                val ok = try {
                    probeIdentity(baseUri, server.accessToken, clientId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
                outcomes.trySend(ProbeOutcome(rank, baseUri, kind, ok))
            }
        }

        fun pick(winner: ProbeOutcome): SelectedServer {
            jobs.forEach { it.cancel() }
            outcomes.close()
            return SelectedServer(
                id = server.id,
                name = server.name,
                baseUrl = winner.baseUri,
                accessToken = server.accessToken,
                connectionKind = winner.kind,
                resolvedAtMs = clock(),
            )
        }

        try {
            var bestRemote: ProbeOutcome? = null
            var bestRelay: ProbeOutcome? = null
            var graceDeadlineMs: Long? = null

            while (pendingLocal + pendingRemote + pendingRelay > 0) {
                val outcome = if (graceDeadlineMs != null && pendingLocal > 0) {
                    val remainingMs = (graceDeadlineMs - clock()).coerceAtLeast(0L)
                    if (remainingMs == 0L) {
                        return@coroutineScope pick(bestRemote!!)
                    }
                    withTimeoutOrNull(remainingMs) { outcomes.receive() }
                        ?: return@coroutineScope pick(bestRemote!!)
                } else {
                    outcomes.receive()
                }

                when (outcome.kind) {
                    ConnectionKind.LOCAL -> pendingLocal--
                    ConnectionKind.REMOTE -> pendingRemote--
                    ConnectionKind.RELAY -> pendingRelay--
                }

                if (outcome.ok) {
                    when (outcome.kind) {
                        ConnectionKind.LOCAL -> return@coroutineScope pick(outcome)
                        ConnectionKind.REMOTE -> {
                            if (bestRemote == null || outcome.rank < bestRemote.rank) {
                                bestRemote = outcome
                            }
                            if (pendingLocal == 0) {
                                return@coroutineScope pick(bestRemote)
                            }
                            if (graceDeadlineMs == null) {
                                graceDeadlineMs = clock() + localGraceWindowMs
                            }
                        }
                        ConnectionKind.RELAY -> {
                            if (bestRelay == null || outcome.rank < bestRelay.rank) {
                                bestRelay = outcome
                            }
                        }
                    }
                }

                if (bestRemote != null && pendingLocal == 0) {
                    return@coroutineScope pick(bestRemote)
                }
                if (bestRelay != null && pendingLocal == 0 && pendingRemote == 0) {
                    return@coroutineScope pick(bestRelay)
                }
            }

            bestRemote?.let { return@coroutineScope pick(it) }
            bestRelay?.let { return@coroutineScope pick(it) }
            null
        } finally {
            jobs.forEach { it.cancel() }
            outcomes.close()
        }
    }

    private suspend fun probeIdentity(
        baseUri: String,
        accessToken: String,
        clientId: String,
    ): Boolean {
        val request = runCatching {
            Request.Builder()
                .url("$baseUri/identity")
                .get()
                .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = accessToken)
                .build()
        }.getOrNull() ?: return false

        return try {
            probeClient.executeCancellable(request, callTimeoutMs = probeTimeoutMs) { response ->
                response.isSuccessful
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            false
        }
    }

    companion object {
        const val DEFAULT_LOCAL_GRACE_WINDOW_MS = 600L
        const val PROBE_TIMEOUT_SECONDS = 3L
        const val PROBE_CALL_TIMEOUT_SECONDS = 4L
    }
}
