package dev.wattz.plexui

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Stable
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.bitmapFactoryMaxParallelism
import coil3.disk.DiskCache
import coil3.fetch.Fetcher
import coil3.key.Keyer
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.allowHardware
import coil3.request.allowRgb565
import coil3.request.crossfade
import dev.wattz.plexui.data.AuthRecoveryCoordinator
import dev.wattz.plexui.data.CatalogRepository
import dev.wattz.plexui.data.DiskLibraryIndexCache
import dev.wattz.plexui.data.DownloadArtwork
import dev.wattz.plexui.data.HomeSnapshotStore
import dev.wattz.plexui.data.LibraryIndexCache
import dev.wattz.plexui.data.NetworkMonitor
import dev.wattz.plexui.data.PlexAuthApi
import dev.wattz.plexui.data.PlexDiscoverApi
import dev.wattz.plexui.data.PlexServerApi
import dev.wattz.plexui.data.ServerConnectionManager
import dev.wattz.plexui.data.ServerDiscovery
import dev.wattz.plexui.data.SessionStore
import dev.wattz.plexui.data.crash.CrashReporter
import dev.wattz.plexui.data.plexArtworkCacheKey
import dev.wattz.plexui.data.tmdb.TmdbApi
import dev.wattz.plexui.ui.SoundEffects
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.TimeUnit

@Stable
class PlexUiApp : Application(), SingletonImageLoader.Factory {
    internal val startupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val appScope get() = startupScope

    @Volatile var dryRunWrites = false
    @Volatile private var imageLoaderCreated = false

    private fun guardWrite(method: String, path: String, key: String): Boolean {
        if (!BuildConfig.DEBUG || !dryRunWrites) return false
        Log.i("ReelhouseWrite", "$method $path key=$key")
        return true
    }

    val soundEffects: SoundEffects by lazy { SoundEffects(this) }

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(filesDir, startupScope)
        CrashReporter.startUpload(BuildConfig.RELAY_URL, client = { httpClient }) {
            sessionStore.sessionFlow.mapNotNull { it.authToken }.first()
        }
        // Pre-warm SoundPool & ConnectivityManager off the Main Thread so first D-pad press
        // and MainShell first composition never block on audio loading or Binder IPC.
        startupScope.launch(Dispatchers.IO) {
            delay(150)
            runCatching { soundEffects }
            runCatching { networkMonitor }
        }
    }

    private val sharedConnectionPool: ConnectionPool by lazy {
        ConnectionPool(16, 5, TimeUnit.MINUTES)
    }

    val httpClient: OkHttpClient by lazy {
        val apiDispatcher = Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 12
        }
        OkHttpClient.Builder()
            .dispatcher(apiDispatcher)
            .connectionPool(sharedConnectionPool)
            .cache(Cache(File(cacheDir, "http_cache"), 16L * 1024L * 1024L))
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** Dedicated OkHttp client/dispatcher for Coil so poster grids never starve API or playback calls. */
    val imageHttpClient: OkHttpClient by lazy {
        val imageDispatcher = Dispatcher().apply {
            maxRequests = if (lowMemoryDevice) 16 else 32
            maxRequestsPerHost = if (lowMemoryDevice) 4 else 8
        }
        OkHttpClient.Builder()
            .dispatcher(imageDispatcher)
            .connectionPool(sharedConnectionPool)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** Older and low-RAM TVs: Android flags them, or the app heap is 192 MB or less. */
    val lowMemoryDevice: Boolean by lazy {
        val activity = getSystemService(ActivityManager::class.java)
        activity == null || isLowMemoryTv(activity.isLowRamDevice, activity.memoryClass)
    }

    val deviceName: String by lazy {
        Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android TV"
    }

    val networkMonitor: NetworkMonitor by lazy {
        NetworkMonitor(this, startupScope)
    }

    val sessionStore: SessionStore by lazy {
        SessionStore(this, trailerPreviewsDefault = !lowMemoryDevice)
    }

    val libraryIndexCache: LibraryIndexCache by lazy {
        DiskLibraryIndexCache(File(cacheDir, "plex_index"))
    }

    val homeSnapshotStore: HomeSnapshotStore by lazy {
        HomeSnapshotStore(File(cacheDir, "home_snapshots"))
    }

    val plexAuthApi: PlexAuthApi by lazy {
        PlexAuthApi(httpClient = httpClient, deviceName = deviceName)
    }

    val serverDiscovery: ServerDiscovery by lazy {
        ServerDiscovery(httpClient = httpClient, deviceName = deviceName)
    }

    val authRecoveryCoordinator: AuthRecoveryCoordinator by lazy {
        AuthRecoveryCoordinator(
            authApi = plexAuthApi,
            sessionActions = sessionStore,
            onInvalidateCaches = {
                // Recovery can run inside a cached request that still owns a repository lock.
                appScope.launch {
                    catalogRepository.invalidateCache(clearDisk = true)
                    homeSnapshotStore.clear()
                }
            },
        )
    }

    val serverConnectionManager: ServerConnectionManager by lazy {
        ServerConnectionManager(
            authApi = plexAuthApi,
            discovery = serverDiscovery,
            sessionActions = sessionStore,
            authRecovery = authRecoveryCoordinator,
        )
    }

    val plexServerApi: PlexServerApi by lazy {
        PlexServerApi(
            httpClient = httpClient,
            deviceName = deviceName,
            connectionManager = serverConnectionManager,
            authRecovery = authRecoveryCoordinator,
            dryRunWrite = ::guardWrite,
        )
    }

    private val plexDiscoverApiLazy = lazy {
        PlexDiscoverApi(
            httpClient = httpClient,
            deviceName = deviceName,
            authRecovery = authRecoveryCoordinator,
            dryRunWrite = ::guardWrite,
        )
    }
    val plexDiscoverApi: PlexDiscoverApi by plexDiscoverApiLazy

    /** TMDB rows on genre pages. No disk cache: responses stay in a small in-memory cache. */
    private val tmdbApiLazy = lazy {
        TmdbApi(httpClient.newBuilder().cache(null).build(), BuildConfig.TMDB_READ_TOKEN)
    }
    val tmdbApi: TmdbApi by tmdbApiLazy

    private val catalogRepositoryLazy = lazy {
        CatalogRepository(
            serverApi = plexServerApi,
            discoverApi = plexDiscoverApi,
            sessionStore = sessionStore,
            indexCache = libraryIndexCache,
        )
    }
    val catalogRepository: CatalogRepository by catalogRepositoryLazy

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        imageLoaderCreated = true
        val networkFetcher = OkHttpNetworkFetcherFactory(callFactory = { imageHttpClient })
        val cores = Runtime.getRuntime().availableProcessors()
        return ImageLoader.Builder(context)
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizePercent(context, if (lowMemoryDevice) 0.14 else 0.20)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "image_cache").toOkioPath())
                    .maxSizeBytes(if (lowMemoryDevice) 64L * 1024L * 1024L else 128L * 1024L * 1024L)
                    .build()
            }
            .allowRgb565(true)
            .allowHardware(true)
            .bitmapFactoryMaxParallelism(imageDecodeParallelism(cores, lowMemoryDevice))
            .crossfade(false)
            .components {
                add(Keyer<Uri> { data, _ -> plexArtworkCacheKey(data.toString()) })
                add(Fetcher.Factory<Uri> { data, options, loader ->
                    val key = plexArtworkCacheKey(data.toString())
                    val requestOptions = if (key == null || options.diskCacheKey != null) options
                        else options.copy(diskCacheKey = key)
                    networkFetcher.create(data, requestOptions, loader)
                })
            }
            .build()
    }

    /** Trims Coil bitmap RAM before ExoPlayer allocates playback buffers. */
    internal fun trimImageCacheForPlayback() {
        if (!imageLoaderCreated) return
        val cache = SingletonImageLoader.get(this).memoryCache ?: return
        // Trim, never clear: clearing made every poster and logo on the page you return to decode again.
        cache.trimToSize(cache.maxSize / 3)
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val shouldTrim = level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        if (!shouldTrim) return

        if (imageLoaderCreated) {
            SingletonImageLoader.get(this).memoryCache?.let { cache ->
                // UI_HIDDEN (voice search, installer prompt) only trims, so the page is still there on return.
                if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
                ) {
                    cache.clear()
                } else {
                    cache.trimToSize(cache.maxSize / 3)
                }
            }
        }
        if (catalogRepositoryLazy.isInitialized()) {
            catalogRepository.trimMemory()
            DownloadArtwork.shared(catalogRepository).trimMemory()
        }
        if (plexDiscoverApiLazy.isInitialized()) {
            plexDiscoverApi.trimMemory()
        }
        if (tmdbApiLazy.isInitialized()) {
            tmdbApi.trimMemory()
        }
    }
}

/** Image decodes that may run at once: leave Main and RenderThread dedicated cores on low-end 4-core TVs. */
internal fun imageDecodeParallelism(cores: Int, lowMemory: Boolean = false): Int =
    if (lowMemory) 1 else (cores - 2).coerceIn(1, 2)

internal fun isLowMemoryTv(lowRamDevice: Boolean, memoryClassMb: Int): Boolean = lowRamDevice || memoryClassMb <= 192
