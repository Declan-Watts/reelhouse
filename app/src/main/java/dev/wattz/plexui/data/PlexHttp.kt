package dev.wattz.plexui.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.random.Random

enum class ApiTarget {
    PLEX_TV,
    DISCOVER,
    SERVER,
}

open class PlexHttpException(
    val statusCode: Int,
    val target: ApiTarget,
    message: String,
    val path: String? = null,
    val retryAfterSeconds: Long? = null,
) : IOException(message)

enum class PlexErrorKind {
    OFFLINE,
    SERVER_UNREACHABLE,
    AUTH_EXPIRED,
    SERVER_ACCESS_REVOKED,
    UNKNOWN,
}

fun classifyPlexError(error: Throwable?, isOnline: Boolean): PlexErrorKind {
    if (!isOnline) return PlexErrorKind.OFFLINE
    return when (error) {
        is PlexHttpException -> when {
            error.statusCode == 401 && error.target == ApiTarget.SERVER -> PlexErrorKind.SERVER_ACCESS_REVOKED
            error.statusCode == 401 -> PlexErrorKind.AUTH_EXPIRED
            error.statusCode == 403 && error.target == ApiTarget.SERVER -> PlexErrorKind.SERVER_ACCESS_REVOKED
            error.statusCode in 502..504 && error.target == ApiTarget.SERVER -> PlexErrorKind.SERVER_UNREACHABLE
            else -> PlexErrorKind.UNKNOWN
        }
        is IOException -> PlexErrorKind.SERVER_UNREACHABLE
        else -> PlexErrorKind.UNKNOWN
    }
}

fun userMessageForError(kind: PlexErrorKind, serverName: String? = null): String = when (kind) {
    PlexErrorKind.OFFLINE -> "No internet connection. Check your network and try again."
    PlexErrorKind.SERVER_UNREACHABLE -> if (!serverName.isNullOrBlank()) {
        "Could not reach $serverName. Make sure the server is online."
    } else {
        "Could not reach your Plex server."
    }
    PlexErrorKind.AUTH_EXPIRED -> "Your Plex sign-in expired. Please sign in again."
    PlexErrorKind.SERVER_ACCESS_REVOKED -> if (!serverName.isNullOrBlank()) {
        "Access to $serverName is no longer available."
    } else {
        "Access to this server is no longer available."
    }
    PlexErrorKind.UNKNOWN -> if (!serverName.isNullOrBlank()) {
        "Could not load your library from $serverName."
    } else {
        "Something went wrong. Please try again."
    }
}

internal fun isConnectivityError(error: Throwable): Boolean = when (error) {
    is CancellationException -> false
    is PlexHttpException -> error.statusCode in listOf(502, 503, 504)
    is IOException -> true
    else -> false
}

internal fun isRetryableGetError(error: Throwable): Boolean = when (error) {
    is CancellationException -> false
    is PlexHttpException -> error.statusCode in RETRYABLE_HTTP_STATUSES
    else -> false
}

private val RETRYABLE_HTTP_STATUSES = setOf(429, 502, 503, 504)
private const val MAX_RETRY_AFTER_MS = 3_000L

/**
 * Executes an OkHttp request asynchronously with coroutine cancellation support.
 * [parse] runs on OkHttp's background dispatcher thread inside [Response.use],
 * keeping both socket I/O and JSON decoding completely off the main thread.
 */
internal suspend fun <T> OkHttpClient.executeCancellable(
    request: Request,
    callTimeoutMs: Long? = null,
    parse: (Response) -> T,
): T = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    if (callTimeoutMs != null && callTimeoutMs > 0L) {
        call.timeout().timeout(callTimeoutMs, TimeUnit.MILLISECONDS)
    }
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) {
                continuation.resumeWithException(e)
            }
        }

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use { Result.success(parse(it)) }
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (continuation.isActive) {
                result.fold(
                    onSuccess = { continuation.resume(it) },
                    onFailure = { continuation.resumeWithException(it) },
                )
            }
        }
    })
}

internal suspend fun <T> executeIdempotentGetWithRetry(
    maxAttempts: Int = 2,
    block: suspend () -> T,
): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            attempt++
            if (attempt >= maxAttempts || !isRetryableGetError(e)) {
                throw e
            }
            val retryAfterMs = (e as? PlexHttpException)?.retryAfterSeconds
                ?.let { (it * 1_000L).coerceIn(0L, MAX_RETRY_AFTER_MS) }
            val backoffMs = retryAfterMs ?: (250L + Random.nextLong(0L, 150L))
            delay(backoffMs)
        }
    }
}

internal fun Response.retryAfterSeconds(): Long? =
    header("Retry-After")?.trim()?.toLongOrNull()
