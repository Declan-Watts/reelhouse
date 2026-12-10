package dev.wattz.plexui.data.update

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateFeedTest {
    private val feedUrl = "https://updates.example.com/reelhouse/version.json"
    private val repo = "Example-Owner/reelhouse"
    private val production = feed(null, debug = false)
    private val pagesApk = "https://updates.example.com/reelhouse/tv.apk"
    private val githubApk = "https://github.com/Example-Owner/reelhouse/releases/download/v1.0.3/tv.apk"
    private val digest = "Ab".repeat(32)

    @Test
    fun onlyOffersStrictlyNewerVersions() {
        assertFalse(isNewer(3, 2))
        assertFalse(isNewer(3, 3))
        assertTrue(isNewer(3, 4))
        assertTrue(isNewer(Int.MAX_VALUE.toLong(), Int.MAX_VALUE.toLong() + 1))
    }

    @Test
    fun readsFeedAndNormalizesHex() {
        val release = requireNotNull(parseUpdateFeed(json(), production))
        assertEquals(4L, release.versionCode)
        assertEquals("1.0.3", release.versionName)
        assertEquals(pagesApk.toHttpUrl(), release.apkUrl)
        assertEquals(digest.lowercase(), release.sha256)
        assertNotNull(parseUpdateFeed(json().substringBefore(",\"notes\"") + "}", production))
    }

    @Test
    fun ignoresMalformedFeedFields() {
        val invalid = listOf(
            "{", "[]", "null", "{}",
            json(code = "\"4\""), json(code = "4.0"), json(code = "-1"), json(code = "0"),
            json(code = "999999999999999999999"), json(name = ""), json(name = "1.0.3 " + "\\u202E"),
            json(sha256 = "ff"), json(sha256 = "g".repeat(64)),
            json().replace("\"Some fixes.\"", "[]"),
            json().replace("\"url\":", "\"missingUrl\":"),
        )
        invalid.forEach { assertNull(it, parseUpdateFeed(it, production)) }
    }

    @Test
    fun validatesApkOriginAndRepository() {
        assertNotNull(parseUpdateFeed(json(url = githubApk), production))
        val denied = listOf(
            "http://updates.example.com/reelhouse/tv.apk",
            "https://updates.example.com:8443/reelhouse/tv.apk",
            "https://updates.example.com.example.net/reelhouse/tv.apk",
            "https://updates.example.com@other.example/tv.apk",
            "https://user@updates.example.com/reelhouse/tv.apk",
            "https://github.com/another/reelhouse/releases/download/v1/tv.apk",
            "https://github.com/Example-Owner/reelhouse-copy/releases/download/v1/tv.apk",
            "https://github.com/Example-Owner/reelhouse/../other/tv.apk",
            "https://github.com/Example-Owner/reelhouse/%2e%2E/other/tv.apk",
            "https://github.com/Example-Owner/reelhouse/%252E%252E/other/tv.apk",
            "https://github.com/Example-Owner/reelhouse/%2F..%2Fother/tv.apk",
            "https://objects.githubusercontent.com/tv.apk",
            "https://release-assets.githubusercontent.com/tv.apk",
            "file:///tmp/tv.apk",
        )
        denied.forEach { assertNull(it, parseUpdateFeed(json(url = it), production)) }
    }

    @Test
    fun checksRedirectsAtEveryHop() {
        val pages = pagesApk.toHttpUrl()
        val github = githubApk.toHttpUrl()
        val asset = "https://objects.githubusercontent.com/asset?download=1".toHttpUrl()
        val releaseAsset = "https://release-assets.githubusercontent.com/asset?download=1".toHttpUrl()
        val outside = "https://example.com/tv.apk".toHttpUrl()

        assertTrue(production.allowsRedirect(pages, github, apk = true))
        assertTrue(production.allowsRedirect(github, asset, apk = true))
        assertTrue(production.allowsRedirect(github, releaseAsset, apk = true))
        assertTrue(production.allowsRedirect(asset, releaseAsset, apk = true))
        assertFalse(production.allowsRedirect(pages, asset, apk = true))
        assertFalse(production.allowsRedirect(asset, outside, apk = true))
        assertFalse(production.allowsRedirect(github, github.newBuilder().scheme("http").build(), apk = true))
        assertFalse(production.allowsRedirect(production.url, github, apk = false))
        assertTrue(production.allowsRedirect(production.url, pages, apk = false))
    }

    @Test
    fun allowsDebugOverrideOnlyInDebugBuilds() {
        val local = "http://10.0.2.2:8080/version.json"
        val localApk = "http://10.0.2.2:8080/tv.apk"
        val testFeed = feed(local, debug = true)
        assertEquals(local.toHttpUrl(), testFeed.url)
        assertNotNull(parseUpdateFeed(json(url = localApk), testFeed))
        assertNull(parseUpdateFeed(json(url = "http://10.0.2.2:8081/tv.apk"), testFeed))
        assertFalse(testFeed.allowsRedirect(localApk.toHttpUrl(), "http://example.com/tv.apk".toHttpUrl(), apk = true))
        assertEquals(production.url, feed(local, debug = false).url)
        assertEquals(production.url, feed("http://example.com/version.json", debug = true).url)
        assertNull(parseUpdateFeed(json(url = localApk), production))
    }

    @Test
    fun buildSettingsCanTurnUpdatesOffOrDropGitHub() {
        assertNull(UpdateFeed.resolve(null, debug = false, releaseFeed = "", githubRepo = repo))
        assertNull(UpdateFeed.resolve(null, debug = false, releaseFeed = "http://updates.example.com/v.json", githubRepo = repo))
        val noGitHub = requireNotNull(UpdateFeed.resolve(null, debug = false, releaseFeed = feedUrl, githubRepo = ""))
        assertNull(parseUpdateFeed(json(url = githubApk), noGitHub))
        assertNotNull(parseUpdateFeed(json(), noGitHub))
    }

    @Test
    fun throttlesAutomaticChecksForSixHoursAndAllowsManualChecks() {
        val sixHours = 6 * 60 * 60 * 1_000L
        val first = 1_000L
        assertTrue(shouldCheckForUpdate(0, first, manual = false))
        assertFalse(shouldCheckForUpdate(first, first, manual = false))
        assertFalse(shouldCheckForUpdate(first, first + sixHours - 1, manual = false))
        assertTrue(shouldCheckForUpdate(first, first + sixHours, manual = false))
        assertTrue(shouldCheckForUpdate(first, first, manual = true))
        assertTrue(shouldCheckForUpdate(first, first - 1, manual = false))
    }

    @Test
    fun showsNoticeOncePerNewVersion() {
        assertTrue(shouldShowUpdateNotice(4, 0))
        assertFalse(shouldShowUpdateNotice(4, 4))
        assertFalse(shouldShowUpdateNotice(3, 4))
        assertTrue(shouldShowUpdateNotice(5, 4))
    }

    private fun feed(override: String?, debug: Boolean): UpdateFeed =
        requireNotNull(UpdateFeed.resolve(override, debug, releaseFeed = feedUrl, githubRepo = repo))

    private fun json(
        code: String = "4",
        name: String = "1.0.3",
        url: String = pagesApk,
        sha256: String = digest,
    ): String =
        """{"versionCode":$code,"versionName":"$name","url":"$url","sha256":"$sha256","notes":"Some fixes."}"""
}
