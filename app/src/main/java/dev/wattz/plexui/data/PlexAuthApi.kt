package dev.wattz.plexui.data

import dev.wattz.plexui.data.PlexClientHeaders.addPlexHeaders
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.decodeFromStream
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream

class PlexAuthApi(
    private val httpClient: OkHttpClient,
    private val deviceName: String,
    private val baseUrl: String = PLEX_TV_BASE_URL,
    private val clock: () -> Long = System::currentTimeMillis,
    private val identityCacheTtlMs: Long = IDENTITY_CACHE_TTL_MS,
) {
    private data class CachedIdentity(
        val tokenHash: String,
        val identity: PlexIdentity,
        val fetchedAtMs: Long,
    )

    private val identityMutex = Mutex()
    @Volatile private var cachedIdentity: CachedIdentity? = null

    fun clearIdentityCache() {
        cachedIdentity = null
    }

    suspend fun createPin(clientId: String): PlexPinResponse {
        val request = Request.Builder()
            .url("$baseUrl/api/v2/pins?strong=false")
            .post(ByteArray(0).toRequestBody(null))
            .addPlexHeaders(clientId = clientId, deviceName = deviceName)
            .build()

        return httpClient.executeCancellable(request) { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw PlexHttpException(
                    statusCode = response.code,
                    target = ApiTarget.PLEX_TV,
                    message = "Failed to create Plex PIN (HTTP ${response.code})",
                    path = "/api/v2/pins",
                    retryAfterSeconds = response.retryAfterSeconds(),
                )
            }
            parsePinResponse(body)
        }
    }

    /**
     * Polls an existing PIN. Returns null if the PIN has expired on plex.tv (HTTP 404).
     */
    suspend fun pollPin(clientId: String, pinId: Long): PlexPinResponse? {
        val request = Request.Builder()
            .url("$baseUrl/api/v2/pins/$pinId")
            .get()
            .addPlexHeaders(clientId = clientId, deviceName = deviceName)
            .build()

        return httpClient.executeCancellable(request) { response ->
            if (response.code == 404) return@executeCancellable null
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw PlexHttpException(
                    statusCode = response.code,
                    target = ApiTarget.PLEX_TV,
                    message = "Failed to check Plex PIN (HTTP ${response.code})",
                    path = "/api/v2/pins/$pinId",
                    retryAfterSeconds = response.retryAfterSeconds(),
                )
            }
            parsePinResponse(body)
        }
    }

    suspend fun fetchServers(clientId: String, userToken: String): List<PlexServer> =
        executeIdempotentGetWithRetry {
            val request = Request.Builder()
                .url("$baseUrl/api/v2/resources?includeHttps=1&includeRelay=1")
                .get()
                .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = userToken)
                .build()

            httpClient.executeCancellable(request) { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw PlexHttpException(
                        statusCode = response.code,
                        target = ApiTarget.PLEX_TV,
                        message = "Failed to load Plex servers (HTTP ${response.code})",
                        path = "/api/v2/resources",
                        retryAfterSeconds = response.retryAfterSeconds(),
                    )
                }
                parseServerResources(body, fallbackToken = userToken)
            }
        }

    /**
     * Fetches the signed-in Plex account identity, deduplicated single-flight and cached per token
     * so MainShell, DownloadsUi, AccountMenu, and Settings share one plex.tv call.
     */
    @OptIn(ExperimentalSerializationApi::class)
    suspend fun fetchIdentity(clientId: String, userToken: String): PlexIdentity {
        val tokenHash = sha256Hex(userToken)
        cachedIdentity?.takeIf { it.tokenHash == tokenHash && clock() - it.fetchedAtMs < identityCacheTtlMs }
            ?.let { return it.identity }
        return identityMutex.withLock {
            cachedIdentity?.takeIf { it.tokenHash == tokenHash && clock() - it.fetchedAtMs < identityCacheTtlMs }
                ?.let { return@withLock it.identity }
            val identity = executeIdempotentGetWithRetry {
                val request = Request.Builder()
                    .url("$baseUrl/api/v2/user")
                    .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = userToken)
                    .build()
                httpClient.executeCancellable(request, callTimeoutMs = 10_000L) { response ->
                    if (!response.isSuccessful) {
                        throw PlexHttpException(
                            statusCode = response.code,
                            target = ApiTarget.PLEX_TV,
                            message = "Failed to load Plex identity (HTTP ${response.code})",
                            path = "/api/v2/user",
                        )
                    }
                    val stream = response.body?.byteStream() ?: ByteArrayInputStream("{}".toByteArray())
                    PlexJson.decodeFromStream(PlexIdentity.serializer(), stream)
                }
            }
            cachedIdentity = CachedIdentity(tokenHash, identity, clock())
            identity
        }
    }

    /**
     * Verifies whether [userToken] is still valid against plex.tv/api/v2/user.
     * Returns false only on HTTP 401; throws on network or 5xx errors so transient outages
     * do not falsely sign the user out.
     */
    suspend fun verifyToken(clientId: String, userToken: String): Boolean {
        val request = Request.Builder()
            .url("$baseUrl/api/v2/user")
            .get()
            .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = userToken)
            .build()

        return httpClient.executeCancellable(request, callTimeoutMs = 10_000L) { response ->
            if (response.code == 401) {
                if (cachedIdentity?.tokenHash == sha256Hex(userToken)) {
                    cachedIdentity = null
                }
                return@executeCancellable false
            }
            if (!response.isSuccessful) {
                throw PlexHttpException(
                    statusCode = response.code,
                    target = ApiTarget.PLEX_TV,
                    message = "Failed to verify Plex session (HTTP ${response.code})",
                    path = "/api/v2/user",
                    retryAfterSeconds = response.retryAfterSeconds(),
                )
            }
            true
        }
    }

    companion object {
        const val PLEX_TV_BASE_URL = "https://plex.tv"
        const val IDENTITY_CACHE_TTL_MS = 5 * 60 * 1_000L
    }
}
