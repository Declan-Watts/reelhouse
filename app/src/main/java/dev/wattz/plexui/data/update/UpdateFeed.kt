package dev.wattz.plexui.data.update

import androidx.compose.runtime.Immutable
import dev.wattz.plexui.BuildConfig
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val CHECK_INTERVAL_MS = 6 * 60 * 60 * 1_000L
private val versionNamePattern = Regex("[A-Za-z0-9][A-Za-z0-9.+_-]{0,63}")
private val sha256Pattern = Regex("[A-Fa-f0-9]{64}")

@Immutable
internal data class UpdateRelease(
    val versionCode: Long,
    val versionName: String,
    val apkUrl: HttpUrl,
    val sha256: String,
)

/**
 * Where updates come from. [url] is the version.json feed; the APK must come from the feed's own
 * HTTPS origin or from release assets of [githubRepo] ("owner/repo", empty for none).
 */
internal class UpdateFeed private constructor(
    val url: HttpUrl,
    private val debugOrigin: HttpUrl?,
    private val githubRepo: List<String>,
) {
    fun allowsApk(url: HttpUrl): Boolean =
        url.hasSafeParts() && (url.isReleaseUrl() || sameDebugOrigin(url))

    fun allowsRedirect(from: HttpUrl, to: HttpUrl, apk: Boolean): Boolean {
        if (!to.hasSafeParts()) return false
        if (!apk) {
            return if (debugOrigin == null) to.isFeedOrigin() else sameDebugOrigin(to)
        }
        return allowsApk(to) ||
            (to.isGitHubAsset() && (from.isGitHubRepository() || from.isGitHubAsset()))
    }

    private fun sameDebugOrigin(other: HttpUrl): Boolean = debugOrigin?.let {
        other.scheme == it.scheme && other.host == it.host && other.port == it.port
    } ?: false

    private fun HttpUrl.isReleaseUrl(): Boolean = isFeedOrigin() || isGitHubRepository()

    private fun HttpUrl.isFeedOrigin(): Boolean =
        isHttps && host == url.host && port == url.port

    private fun HttpUrl.isGitHubRepository(): Boolean =
        githubRepo.size == 2 && isHttps && port == 443 && host == "github.com" &&
            pathSegments.getOrNull(0).equals(githubRepo[0], ignoreCase = true) &&
            pathSegments.getOrNull(1).equals(githubRepo[1], ignoreCase = true) &&
            pathSegments.drop(2).none { it.any { char -> char == '/' || char == '\\' || char == '%' } }

    companion object {
        /**
         * The release feed from the build ([releaseFeed], HTTPS only) or, in debug builds, a local or
         * HTTPS [override] for testing. Null when the build has updates turned off.
         */
        fun resolve(
            override: String?,
            debug: Boolean,
            releaseFeed: String = BuildConfig.UPDATE_FEED_URL,
            githubRepo: String = BuildConfig.UPDATE_GITHUB_REPO,
        ): UpdateFeed? {
            val repo = githubRepo.split('/').takeIf { it.size == 2 && it.none(String::isBlank) }.orEmpty()
            val testUrl = if (debug) override?.toHttpUrlOrNull()?.takeIf { it.hasSafeParts() } else null
            val local = testUrl?.host in setOf("10.0.2.2", "127.0.0.1", "localhost", "::1")
            if (testUrl != null && (testUrl.isHttps || local)) return UpdateFeed(testUrl, testUrl, repo)
            val release = releaseFeed.toHttpUrlOrNull()?.takeIf { it.isHttps && it.hasSafeParts() } ?: return null
            return UpdateFeed(release, null, repo)
        }
    }
}

internal fun parseUpdateFeed(raw: String, feed: UpdateFeed): UpdateRelease? {
    val json = try {
        Json.parseToJsonElement(raw) as? JsonObject ?: return null
    } catch (_: SerializationException) {
        return null
    }
    val code = (json["versionCode"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
        ?.takeIf { it > 0 } ?: return null
    val name = json.string("versionName")?.takeIf(versionNamePattern::matches) ?: return null
    val url = json.string("url")?.toHttpUrlOrNull()?.takeIf(feed::allowsApk) ?: return null
    val sha256 = json.string("sha256")?.takeIf(sha256Pattern::matches) ?: return null
    if (json.containsKey("notes") && json.string("notes") == null) return null
    return UpdateRelease(code, name, url, sha256.lowercase())
}

internal fun isNewer(installed: Long, offered: Long): Boolean = offered > installed

internal fun shouldCheckForUpdate(lastAttempt: Long, now: Long, manual: Boolean): Boolean =
    manual || lastAttempt <= 0 || lastAttempt > now || now - lastAttempt >= CHECK_INTERVAL_MS

internal fun shouldShowUpdateNotice(version: Long, lastShown: Long): Boolean = version > lastShown

private fun JsonObject.string(name: String): String? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun HttpUrl.hasSafeParts(): Boolean =
    username.isEmpty() && password.isEmpty() && fragment == null

private fun HttpUrl.isGitHubAsset(): Boolean =
    isHttps && port == 443 && host in setOf("objects.githubusercontent.com", "release-assets.githubusercontent.com")
