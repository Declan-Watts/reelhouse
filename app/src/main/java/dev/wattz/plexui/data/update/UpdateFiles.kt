package dev.wattz.plexui.data.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.ByteString.Companion.toByteString
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

private const val MAX_FEED_BYTES = 16 * 1024L
private const val MAX_APK_BYTES = 512 * 1024 * 1024L
private const val MAX_REDIRECTS = 5

internal class UpdateFiles(
    private val context: Context,
    private val feed: UpdateFeed,
    private val httpClientProvider: (() -> OkHttpClient?)? = null,
) {
    private val directory get() = File(context.cacheDir, "updates")
    private val client by lazy {
        val base = httpClientProvider?.invoke()
        (base?.newBuilder() ?: OkHttpClient.Builder())
            .followRedirects(false)
            .followSslRedirects(false)
            // The APK must not stream through the app's small HTTP cache and push out Plex data.
            .cache(null)
            .build()
    }

    fun cleanCache() {
        directory.listFiles()?.forEach { it.delete() }
    }

    fun fetchFeed(): String = request(feed.url, apk = false) { response ->
        val source = response.body?.source() ?: throw IOException()
        if (source.request(MAX_FEED_BYTES + 1)) throw IOException()
        source.readUtf8()
    }

    fun download(release: UpdateRelease, file: File, onProgress: (Int?) -> Unit) {
        if (!feed.allowsApk(release.apkUrl)) throw VerificationFailure()
        val digest = MessageDigest.getInstance("SHA-256")
        request(release.apkUrl, apk = true) { response ->
            val body = response.body ?: throw IOException()
            val total = body.contentLength()
            if (total > MAX_APK_BYTES) throw IOException()
            var downloaded = 0L
            var lastProgress: Int? = null
            body.byteStream().use { input ->
                file.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val size = input.read(buffer)
                        if (size == -1) break
                        downloaded += size
                        if (downloaded > MAX_APK_BYTES) throw IOException()
                        digest.update(buffer, 0, size)
                        output.write(buffer, 0, size)
                        if (total > 0) {
                            val percent = (downloaded * 100 / total).coerceAtMost(100).toInt()
                            if (percent != lastProgress) onProgress(percent)
                            lastProgress = percent
                        }
                    }
                }
            }
        }
        if (digest.digest().toByteString().hex() != release.sha256 || !matchesInstalledApp(file, release)) {
            throw VerificationFailure()
        }
        onProgress(100)
    }

    fun newDownload(): File {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException()
        return File.createTempFile("reelhouse-", ".apk", directory)
    }

    private fun <T> request(initial: HttpUrl, apk: Boolean, consume: (Response) -> T): T {
        var url = initial
        repeat(MAX_REDIRECTS + 1) {
            val request = Request.Builder()
                .url(url)
                .apply { if (!apk) header("Cache-Control", "no-cache") }
                .build()
            val call = client.newCall(request)
            call.timeout().timeout(if (apk) 600L else 15L, TimeUnit.SECONDS)
            call.execute().use { response ->
                if (response.isSuccessful) return consume(response)
                if (response.code !in listOf(301, 302, 303, 307, 308)) throw IOException()
                val next = response.header("Location")?.let(url::resolve) ?: throw IOException()
                if (!feed.allowsRedirect(url, next, apk)) throw IOException()
                url = next
            }
        }
        throw IOException()
    }

    @Suppress("DEPRECATION")
    private fun matchesInstalledApp(file: File, release: UpdateRelease): Boolean {
        val manager = context.packageManager
        val flag = PackageManager.GET_SIGNING_CERTIFICATES
        val archive: PackageInfo?
        val installed: PackageInfo
        if (Build.VERSION.SDK_INT >= 33) {
            val flags = PackageManager.PackageInfoFlags.of(flag.toLong())
            archive = manager.getPackageArchiveInfo(file.absolutePath, flags)
            installed = manager.getPackageInfo(context.packageName, flags)
        } else {
            archive = manager.getPackageArchiveInfo(file.absolutePath, flag)
            installed = manager.getPackageInfo(context.packageName, flag)
        }
        if (archive == null || archive.packageName != context.packageName ||
            archive.longVersionCode != release.versionCode ||
            !isNewer(installed.longVersionCode, archive.longVersionCode)
        ) return false

        val currentSigners = installed.signerCertificates()
        return currentSigners.isNotEmpty() && currentSigners == archive.signerCertificates()
    }

    private fun PackageInfo.signerCertificates(): Set<String> =
        signingInfo?.apkContentsSigners.orEmpty().map { it.toByteArray().toByteString().sha256().hex() }.toSet()
}

internal class VerificationFailure : IOException()
