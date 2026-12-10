package dev.wattz.plexui.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.security.MessageDigest

@Serializable
data class PersistedSectionIndex(
    val changeStamp: String? = null,
    val entries: Map<String, LibraryIndexEntry> = emptyMap(),
    val complete: Boolean = false,
)

@Serializable
data class PersistedLibraryIndex(
    val serverId: String,
    val savedAtMs: Long,
    val sections: Map<String, PersistedSectionIndex> = emptyMap(),
    val accountScope: String? = null,
)

interface LibraryIndexCache {
    suspend fun load(serverId: String): PersistedLibraryIndex?
    suspend fun save(index: PersistedLibraryIndex)
    suspend fun clear(serverId: String? = null)
}

@OptIn(ExperimentalSerializationApi::class)
class DiskLibraryIndexCache(private val cacheDir: File) : LibraryIndexCache {
    private val mutex = Mutex()

    override suspend fun load(serverId: String): PersistedLibraryIndex? = withContext(Dispatchers.IO) {
        val file = fileFor(serverId)
        if (!file.isFile) return@withContext null
        runCatching {
            file.inputStream().buffered().use { stream ->
                PlexJson.decodeFromStream(PersistedLibraryIndex.serializer(), stream)
                    .takeIf { it.serverId == serverId }
            }
        }.getOrNull()
    }

    override suspend fun save(index: PersistedLibraryIndex) = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                if (!cacheDir.exists()) cacheDir.mkdirs()
                val target = fileFor(index.serverId)
                val tmp = File(cacheDir, "${target.name}.tmp")
                tmp.outputStream().buffered().use { stream ->
                    PlexJson.encodeToStream(PersistedLibraryIndex.serializer(), index, stream)
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            }
        }
        Unit
    }

    override suspend fun clear(serverId: String?) = withContext(Dispatchers.IO) {
        mutex.withLock {
            runCatching {
                if (serverId != null) {
                    fileFor(serverId).delete()
                } else {
                    cacheDir.listFiles { _, name -> name.startsWith(FILE_PREFIX) && name.endsWith(FILE_SUFFIX) }
                        ?.forEach { it.delete() }
                }
            }
        }
        Unit
    }

    private fun fileFor(serverId: String): File =
        File(cacheDir, "$FILE_PREFIX${sha256Hex(serverId)}$FILE_SUFFIX")

    private companion object {
        const val FILE_PREFIX = "library-index-"
        const val FILE_SUFFIX = ".json"
    }
}

private val SHA256_DIGEST = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
private const val HEX_CHARS = "0123456789abcdef"

internal fun sha256Hex(input: String): String {
    val digest = SHA256_DIGEST.get()!!
    digest.reset()
    val bytes = digest.digest(input.toByteArray(Charsets.UTF_8))
    return buildString(24) {
        for (i in 0 until 12) {
            val b = bytes[i].toInt()
            append(HEX_CHARS[(b ushr 4) and 0xF])
            append(HEX_CHARS[b and 0xF])
        }
    }
}
