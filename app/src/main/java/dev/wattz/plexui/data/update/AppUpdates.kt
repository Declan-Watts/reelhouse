package dev.wattz.plexui.data.update

import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.annotation.MainThread
import androidx.compose.runtime.Immutable
import androidx.core.content.edit
import dev.wattz.plexui.BuildConfig
import dev.wattz.plexui.PlexUiApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8

@Immutable
internal sealed interface UpdateState {
    val release: UpdateRelease? get() = null

    @Immutable data object Idle : UpdateState
    @Immutable data object Checking : UpdateState
    @Immutable data object UpToDate : UpdateState
    @Immutable data class Available(override val release: UpdateRelease) : UpdateState
    @Immutable data object AllowInstalls : UpdateState
    @Immutable data class Downloading(val percent: Int?) : UpdateState
    @Immutable data object Installing : UpdateState
    @Immutable data object Installed : UpdateState
    @Immutable data class Error(val message: String, override val release: UpdateRelease? = null) : UpdateState
}

internal sealed interface UpdatePrompt {
    data object AllowInstalls : UpdatePrompt
    data class ConfirmInstall(val intent: Intent, val launched: CompletableDeferred<Boolean>) : UpdatePrompt
}

@MainThread
internal class AppUpdates private constructor(
    private val context: Application,
    private val scope: CoroutineScope,
    private val feed: UpdateFeed?,
    httpClientProvider: (() -> OkHttpClient?)? = null,
) {
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = _state.asStateFlow()

    private val _prompt = MutableStateFlow<UpdatePrompt?>(null)
    val prompt = _prompt.asStateFlow()

    /** False when the build has no update feed (reelhouse.updateFeedUrl is empty). */
    val enabled: Boolean get() = feed != null

    private val sourceKey by lazy { requireNotNull(feed).url.toString().encodeUtf8().sha256().hex() }
    private val prefs by lazy { context.getSharedPreferences("app_updates", Context.MODE_PRIVATE) }
    private val files by lazy { UpdateFiles(context, requireNotNull(feed), httpClientProvider) }
    private val cleanupMutex = Mutex()
    @Volatile private var cacheCleaned = false
    private var work: Job? = null
    private var permissionRelease: UpdateRelease? = null
    private val notices = UpdateNoticeMemory()

    private suspend fun ensureCacheCleaned() {
        if (cacheCleaned) return
        cleanupMutex.withLock {
            if (cacheCleaned) return
            files.cleanCache()
            cacheCleaned = true
        }
    }

    fun check(manual: Boolean) {
        if (feed == null || work?.isActive == true || permissionRelease != null) return
        val previous = state.value
        if (!manual && previous == UpdateState.Installed) return
        if (manual) _state.value = UpdateState.Checking

        work = scope.launch(Dispatchers.Main.immediate) {
            _state.value = try {
                val result = withContext(Dispatchers.IO) {
                    ensureCacheCleaned()
                    val now = System.currentTimeMillis()
                    val checkKey = "$sourceKey.last_check"
                    val cachedKey = "$sourceKey.feed"
                    val shown = prefs.getLong("$sourceKey.last_notice", 0)
                    val release = if (shouldCheckForUpdate(prefs.getLong(checkKey, 0), now, manual)) {
                        val raw = files.fetchFeed()
                        val parsed = parseUpdateFeed(raw, feed)
                        // Stamp only a good check, so a wake before Wi-Fi is up retries on the next resume.
                        prefs.edit {
                            if (parsed == null) remove(cachedKey) else putString(cachedKey, raw).putLong(checkKey, now)
                        }
                        parsed ?: throw VerificationFailure()
                    } else {
                        if (previous != UpdateState.Idle) return@withContext null
                        val cached = prefs.getString(cachedKey, null) ?: throw VerificationFailure()
                        parseUpdateFeed(cached, feed) ?: throw VerificationFailure()
                    }
                    val installedCode = installedVersionCode()
                    release.takeIf { isNewer(installedCode, it.versionCode) } to shown
                } ?: return@launch
                val (release, shown) = result
                notices.hiddenVersion = maxOf(notices.hiddenVersion, shown)
                release?.let { UpdateState.Available(it) } ?: UpdateState.UpToDate
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (manual) UpdateState.Error("Could not check for updates.") else previous
            }
        }
    }

    /** Claims the launch notice once per launch. Later needs nothing more: the bar returns next launch. */
    fun claimNotice(release: UpdateRelease): Boolean {
        if (state.value != UpdateState.Available(release)) return false
        return notices.claim(release.versionCode)
    }

    /** Hide: never show the notice again for this version (a newer release shows it again). */
    fun hideNotice(release: UpdateRelease) {
        if (notices.hide(release.versionCode)) {
            prefs.edit { putLong("$sourceKey.last_notice", notices.hiddenVersion) }
        }
    }

    fun start() {
        if (work?.isActive == true || permissionRelease != null) return
        val release = state.value.release ?: return
        if (!context.packageManager.canRequestPackageInstalls()) {
            permissionRelease = release
            _state.value = UpdateState.AllowInstalls
            _prompt.value = UpdatePrompt.AllowInstalls
        } else {
            downloadAndInstall(release)
        }
    }

    fun onPermissionsResult() {
        val release = permissionRelease ?: return
        permissionRelease = null
        if (context.packageManager.canRequestPackageInstalls()) {
            downloadAndInstall(release)
        } else {
            _state.value = UpdateState.Error("Allow installs to update Reelhouse.", release)
        }
    }

    /** Leaving Android's install settings with Home returns no activity result. */
    fun onResumed() {
        if (permissionRelease != null && _prompt.value == null) onPermissionsResult()
    }

    fun takePrompt(prompt: UpdatePrompt): Boolean = _prompt.compareAndSet(prompt, null)

    private fun downloadAndInstall(release: UpdateRelease) {
        _state.value = UpdateState.Downloading(null)
        work = scope.launch(Dispatchers.Main.immediate) {
            _state.value = try {
                val result = withContext(Dispatchers.IO) {
                    ensureCacheCleaned()
                    val apk = files.newDownload()
                    try {
                        files.download(release, apk) { _state.value = UpdateState.Downloading(it) }
                        _state.value = UpdateState.Installing
                        installUpdate(context, apk) { intent ->
                            withContext(Dispatchers.Main.immediate) {
                                val prompt = UpdatePrompt.ConfirmInstall(intent, CompletableDeferred())
                                _prompt.value = prompt
                                try {
                                    if (!prompt.launched.await()) throw InstallLaunchFailure()
                                } finally {
                                    _prompt.compareAndSet(prompt, null)
                                }
                            }
                        }
                    } finally {
                        apk.delete()
                    }
                }
                when (result) {
                    InstallResult.Installed -> UpdateState.Installed
                    InstallResult.Canceled -> UpdateState.Error("Update canceled.", release)
                    InstallResult.Failed -> UpdateState.Error("Could not install the update.", release)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: VerificationFailure) {
                UpdateState.Error("The update could not be verified.", release)
            } catch (_: InstallLaunchFailure) {
                UpdateState.Error("Could not open the installer.", release)
            } catch (_: Exception) {
                val message = if (state.value == UpdateState.Installing) {
                    "Could not install the update."
                } else {
                    "Could not download the update."
                }
                UpdateState.Error(message, release)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun installedVersionCode(): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    companion object {
        const val DEBUG_FEED_EXTRA = "reelhouse.updateFeedUrl"
        private var instance: AppUpdates? = null

        fun get(
            context: Application,
            scope: CoroutineScope,
            debugFeed: String?,
            httpClient: OkHttpClient? = null,
        ): AppUpdates = instance ?: AppUpdates(
            context = context,
            scope = scope,
            feed = UpdateFeed.resolve(debugFeed, BuildConfig.DEBUG),
            httpClientProvider = { httpClient ?: (context as? PlexUiApp)?.httpClient },
        ).also { instance = it }
    }
}

private class InstallLaunchFailure : Exception()

/**
 * Update bar memory (A3): Later hides the notice for this launch only; Hide stores the version so the
 * notice stays away until a newer release. [hiddenVersion] is the persisted value.
 */
internal class UpdateNoticeMemory(var hiddenVersion: Long = 0L) {
    private var shownThisLaunch = 0L

    fun claim(version: Long): Boolean {
        if (!shouldShowUpdateNotice(version, maxOf(hiddenVersion, shownThisLaunch))) return false
        shownThisLaunch = version
        return true
    }

    /** Returns true when [hiddenVersion] changed and should be saved. */
    fun hide(version: Long): Boolean {
        if (version <= hiddenVersion) return false
        hiddenVersion = version
        return true
    }
}
