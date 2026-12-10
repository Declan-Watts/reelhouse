package dev.wattz.plexui.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File

@Immutable
@Serializable
data class SavedHomeGenre(
    val sectionId: String,
    val genreId: String,
    val title: String,
)

@Immutable
@Serializable
data class HomeArt(val path: String, val width: Int, val height: Int)

internal fun homeArtDescriptor(path: String?, width: Int, height: Int): HomeArt? =
    path?.takeIf { it.startsWith('/') && !it.startsWith("//") && '?' !in it && '#' !in it }
        ?.let { HomeArt(it, width, height) }

private fun safeArt(path: String?): String? {
    if (homeArtDescriptor(path, 1, 1) != null) return path
    val url = path?.toHttpUrlOrNull() ?: return null
    return path.takeIf { url.isHttps && url.username.isEmpty() && url.password.isEmpty() &&
        url.query == null && url.fragment == null }
}

private fun MediaItem.snapshotItem(): MediaItem = copy(
    artPath = safeArt(artPath),
    landscapePath = safeArt(landscapePath),
    posterPath = safeArt(posterPath),
    clearLogoPath = safeArt(clearLogoPath),
)

@Immutable
@Serializable
data class HomeSnapshot(
    val serverId: String,
    val savedAtMs: Long,
    val libraryRows: List<MediaRow>,
    val readyFromWatchlist: List<MediaItem> = emptyList(),
    val discoverRows: List<MediaRow> = emptyList(),
    val becauseYouWatchedTitle: String? = null,
    val relatedItems: List<MediaItem> = emptyList(),
    val genres: List<SavedHomeGenre> = emptyList(),
    val watchlist: List<MediaItem> = emptyList(),
    val topPickSeeds: List<MediaRow> = emptyList(),
    val genreRows: List<MediaRow> = emptyList(),
    val topGenreSlugs: List<String> = emptyList(),
    val heroArt: HomeArt? = null,
    val heroLogo: HomeArt? = null,
    val continueArt: List<HomeArt> = emptyList(),
)

/**
 * Persists a token-free Home snapshot per account and server on disk so cold start renders
 * real rows and artwork immediately while fresh data loads in the background.
 */
@OptIn(ExperimentalSerializationApi::class)
class HomeSnapshotStore(private val cacheDir: File) {
    private val mutex = Mutex()

    suspend fun load(
        serverId: String,
        authToken: String = "",
        onRead: (() -> Unit)? = null,
    ): HomeSnapshot? = withContext(Dispatchers.IO) {
        val file = fileFor(serverId, authToken)
        if (!file.isFile) return@withContext null
        runCatching {
            file.inputStream().buffered().use { stream ->
                onRead?.invoke()
                PlexJson.decodeFromStream(HomeSnapshot.serializer(), stream)
                    .takeIf { it.serverId == serverId && it.libraryRows.isNotEmpty() }
            }
        }.getOrNull()
    }

    suspend fun save(snapshot: HomeSnapshot, authToken: String = "") = withContext(Dispatchers.IO) {
        if (snapshot.libraryRows.isEmpty()) return@withContext
        val trimmed = snapshot.copy(
            libraryRows = snapshot.libraryRows.map { it.copy(items = it.items.take(MAX_ITEMS_PER_ROW).map(MediaItem::snapshotItem)) },
            readyFromWatchlist = snapshot.readyFromWatchlist.take(MAX_ITEMS_PER_ROW).map(MediaItem::snapshotItem),
            discoverRows = snapshot.discoverRows.map { it.copy(items = it.items.take(MAX_ITEMS_PER_ROW).map(MediaItem::snapshotItem)) },
            relatedItems = snapshot.relatedItems.take(MAX_ITEMS_PER_ROW).map(MediaItem::snapshotItem),
            genres = snapshot.genres.take(MAX_GENRES),
            watchlist = snapshot.watchlist.take(HOME_WATCHLIST_SIZE).map(MediaItem::snapshotItem),
            topPickSeeds = snapshot.topPickSeeds.map { it.copy(items = it.items.take(MAX_SAVED_CANDIDATES).map(MediaItem::snapshotItem)) },
            genreRows = snapshot.genreRows.map { it.copy(items = it.items.take(MAX_SAVED_CANDIDATES).map(MediaItem::snapshotItem)) },
        )
        mutex.withLock {
            runCatching {
                if (!cacheDir.exists()) cacheDir.mkdirs()
                val target = fileFor(trimmed.serverId, authToken)
                val tmp = File(cacheDir, "${target.name}.tmp")
                tmp.outputStream().buffered().use { stream ->
                    PlexJson.encodeToStream(HomeSnapshot.serializer(), trimmed, stream)
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
        }
        Unit
    }

    suspend fun clear(serverId: String? = null) = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                val scopedSuffix = serverId?.let { "-${sha256Hex(it)}$FILE_SUFFIX" } ?: FILE_SUFFIX
                cacheDir.listFiles { _, name -> name.startsWith(FILE_PREFIX) && name.endsWith(scopedSuffix) }
                    ?.forEach { it.delete() }
            }
        }
        Unit
    }

    private fun fileFor(serverId: String, authToken: String): File =
        File(cacheDir, "$FILE_PREFIX${sha256Hex(authToken)}-${sha256Hex(serverId)}$FILE_SUFFIX")

    companion object {
        const val MAX_ITEMS_PER_ROW = 20
        const val MAX_GENRES = 24
        // Cap saved candidate items to display size to keep cold-start snapshot decode fast on slow eMMC.
        const val MAX_SAVED_CANDIDATES = 20
        private const val FILE_PREFIX = "home-snapshot-"
        private const val FILE_SUFFIX = ".json"
    }
}
