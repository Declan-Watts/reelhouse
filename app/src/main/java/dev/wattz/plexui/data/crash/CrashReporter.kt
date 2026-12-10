package dev.wattz.plexui.data.crash

import android.os.Build
import android.os.Process
import dev.wattz.plexui.BuildConfig
import dev.wattz.plexui.data.executeCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.exitProcess

/**
 * TV crash reports to the relay on the Plex box (POST /v1/crash). A crash is written to
 * `filesDir/crash/` inside the uncaught exception handler (no network there) and uploaded on a
 * later launch once a Plex token is known. Reports never hold the token.
 */
object CrashReporter {
    private const val NON_FATAL_PER_LAUNCH = 3
    private const val UPLOAD_DELAY_MS = 5_000L
    private const val CALL_TIMEOUT_MS = 10_000L
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    @Volatile private var store: CrashStore? = null
    @Volatile private var scope: CoroutineScope? = null
    private val nonFatalLeft = AtomicInteger(NON_FATAL_PER_LAUNCH)

    /** Last route name, if something sets it. Read only when a report is built. */
    @Volatile var screen: String? = null

    private val info by lazy {
        CrashAppInfo(
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            android = Build.VERSION.SDK_INT,
        )
    }

    /** Installs the handler. Call once, first thing in Application.onCreate. */
    fun install(filesDir: File, backgroundScope: CoroutineScope) {
        val crashStore = CrashStore(File(filesDir, "crash"))
        store = crashStore
        scope = backgroundScope
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { crashStore.save(report(thread.name, error, fatal = true)) }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
        }
    }

    /** A caught but unexpected error. At most 3 a launch; sent with the crashes on a later launch. */
    fun reportNonFatal(tag: String, throwable: Throwable) {
        val crashStore = store ?: return
        if (nonFatalLeft.getAndDecrement() <= 0) return
        val threadName = Thread.currentThread().name
        val report = report(threadName, throwable, fatal = false, tag = tag)
        val background = scope
        if (background == null) {
            runCatching { crashStore.save(report) }
        } else {
            background.launch(Dispatchers.IO) { runCatching { crashStore.save(report) } }
        }
    }

    /**
     * Sends pending reports in the background once [token] gives a Plex token. [client] and
     * [token] are only called on a background thread, so lazy app objects stay off startup. Never
     * blocks the caller; files stay for the next launch on a network error, a 5xx or a 429.
     */
    fun startUpload(relayUrl: String, client: () -> OkHttpClient, token: suspend () -> String) {
        val crashStore = store ?: return
        val background = scope ?: return
        val url = relayUrl.trim().trimEnd('/').takeIf { it.isNotEmpty() }?.let { "$it/v1/crash" } ?: return
        background.launch(Dispatchers.IO) {
            if (crashStore.pending().isEmpty()) return@launch
            val plexToken = token()
            // Let the first screen load before spending bandwidth on old crashes.
            delay(UPLOAD_DELAY_MS)
            val http = client()
            crashStore.uploadPending { body -> post(http, url, plexToken, body) }
        }
    }

    private suspend fun post(client: OkHttpClient, url: String, token: String, body: String): Int? {
        // Same client (and so the same User-Agent) as the downloads relay calls.
        val request = Request.Builder()
            .url(url)
            .header("X-Plex-Token", token)
            .header("Accept", "application/json")
            .post(body.toRequestBody(JSON_TYPE))
            .build()
        return try {
            client.executeCancellable(request, CALL_TIMEOUT_MS) { it.code }
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun report(threadName: String, error: Throwable, fatal: Boolean, tag: String? = null) =
        buildCrashReport(info, threadName, error, System.currentTimeMillis(), screen, fatal, tag)
}
