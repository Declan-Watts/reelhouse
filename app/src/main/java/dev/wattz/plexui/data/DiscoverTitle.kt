package dev.wattz.plexui.data

import dev.wattz.plexui.data.PlexClientHeaders.addPlexHeaders
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.io.IOException

internal suspend fun fetchDiscoverTitle(
    httpClient: OkHttpClient,
    accountToken: String,
    clientId: String,
    deviceName: String,
    discoverKey: String,
    authRecovery: AuthRecoveryCoordinator? = null,
): PlexMetadataDto {
    val url = PlexDiscoverApi.DISCOVER_BASE_URL.toHttpUrl().newBuilder()
        .addPathSegments("library/metadata")
        .addPathSegment(discoverKey)
        .build()
    val request = Request.Builder()
        .url(url)
        .addPlexHeaders(clientId = clientId, deviceName = deviceName, token = accountToken)
        .build()
    return try {
        executeIdempotentGetWithRetry {
            httpClient.executeCancellable(request, callTimeoutMs = 12_000L) { response ->
                if (!response.isSuccessful) {
                    throw PlexHttpException(
                        statusCode = response.code,
                        target = ApiTarget.DISCOVER,
                        message = "Title details returned HTTP ${response.code}",
                        path = url.encodedPath,
                        retryAfterSeconds = response.retryAfterSeconds(),
                    )
                }
                val stream = response.body?.byteStream() ?: ByteArrayInputStream("{}".toByteArray())
                parseMetadataContainer(stream)
                    .firstOrNull { it.title.isNotBlank() && (it.type == "movie" || it.type == "show") }
                    ?: throw IOException("Title details were missing")
            }
        }
    } catch (e: PlexHttpException) {
        if (e.statusCode == 401) {
            authRecovery?.handleAccountUnauthorized(clientId, accountToken)
        }
        throw e
    }
}

internal inline fun <T> catalogResult(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}
