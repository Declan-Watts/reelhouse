package dev.wattz.plexui.data.crash

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant

/** The report the relay takes at POST /v1/crash (relay/src/crash.ts). */
@Serializable
internal data class CrashReport(
    val appVersion: String,
    val versionCode: Int,
    val device: CrashDevice,
    val android: Int,
    val at: String,
    val thread: String,
    val exception: CrashException,
    val stack: String,
    val screen: String?,
    val fatal: Boolean,
)

@Serializable
internal data class CrashDevice(val manufacturer: String, val model: String)

@Serializable
internal data class CrashException(
    @SerialName("class") val className: String,
    val message: String,
)

/** What stays the same for every report from this install. */
internal data class CrashAppInfo(
    val appVersion: String,
    val versionCode: Int,
    val manufacturer: String,
    val model: String,
    val android: Int,
)

internal val CrashJson = Json { ignoreUnknownKeys = true }

internal const val MAX_STACK_CHARS = 16_000
private const val MAX_MESSAGE_CHARS = 2_000

// Same patterns as the relay: `X-Plex-Token=...`, `token=...`, `authToken: "..."`,
// and a long hex or base64 run shortly after the word "token".
private val TOKEN_VALUE = Regex("(token[\"']?\\s*[=:]\\s*[\"']?)[^\\s&\"',;)}\\]]+", RegexOption.IGNORE_CASE)
private val TOKEN_RUN = Regex("(token\\W{1,20})[A-Za-z0-9+/_-]{16,}={0,2}", RegexOption.IGNORE_CASE)

/** Removes anything that looks like a token. */
internal fun scrubSecrets(text: String): String =
    text.replace(TOKEN_VALUE, "$1[redacted]").replace(TOKEN_RUN, "$1[redacted]")

private fun clean(text: String?, max: Int): String = scrubSecrets(text.orEmpty().take(max * 2)).take(max)

internal fun buildCrashReport(
    info: CrashAppInfo,
    threadName: String,
    error: Throwable,
    atMs: Long,
    screen: String?,
    fatal: Boolean,
    tag: String? = null,
): CrashReport {
    val message = listOfNotNull(tag, error.message).joinToString(": ")
    return CrashReport(
        appVersion = info.appVersion,
        versionCode = info.versionCode,
        device = CrashDevice(clean(info.manufacturer, 64), clean(info.model, 64)),
        android = info.android,
        at = Instant.ofEpochMilli(atMs).toString(),
        thread = clean(threadName, 128),
        exception = CrashException(clean(error.javaClass.name, 256), clean(message, MAX_MESSAGE_CHARS)),
        stack = clean(error.stackTraceToString(), MAX_STACK_CHARS),
        screen = screen?.let { clean(it, 128) },
        fatal = fatal,
    )
}

/** What to do with a pending file after an upload try. `status` is null on a network error. */
internal enum class CrashUploadOutcome { DELETE, KEEP }

internal fun crashUploadOutcome(status: Int?): CrashUploadOutcome = when {
    status == null -> CrashUploadOutcome.KEEP
    status in 200..299 -> CrashUploadOutcome.DELETE
    status == 429 -> CrashUploadOutcome.KEEP
    status in 400..499 -> CrashUploadOutcome.DELETE
    else -> CrashUploadOutcome.KEEP
}
