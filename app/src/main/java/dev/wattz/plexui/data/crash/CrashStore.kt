package dev.wattz.plexui.data.crash

import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pending crash reports as small JSON files in [dir], newest [MAX_PENDING] kept. Saving is
 * synchronous and does no network, so it is safe inside an uncaught exception handler.
 */
internal class CrashStore(private val dir: File) {
    private val seq = AtomicInteger()

    @Synchronized
    fun save(report: CrashReport) {
        dir.mkdirs()
        val name = "crash-${System.currentTimeMillis()}-${(seq.incrementAndGet() % 10_000).toString().padStart(4, '0')}"
        val tmp = File(dir, "$name.tmp")
        tmp.writeText(CrashJson.encodeToString(CrashReport.serializer(), report))
        tmp.renameTo(File(dir, "$name.json"))
        pending().dropLast(MAX_PENDING).forEach { it.delete() }
    }

    /** Oldest first. */
    fun pending(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.startsWith("crash-") && f.name.endsWith(".json") }
            .orEmpty()
            .sortedBy { it.name }

    /**
     * Sends each pending report, oldest first. [send] returns the HTTP status, or null on a
     * network error. Stops at the first report that must be kept (relay down, limited, offline).
     */
    suspend fun uploadPending(send: suspend (String) -> Int?): Int {
        var sent = 0
        for (file in pending()) {
            val body = runCatching { file.readText() }.getOrNull()
            if (body == null) {
                file.delete()
                continue
            }
            if (crashUploadOutcome(send(body)) == CrashUploadOutcome.KEEP) break
            file.delete()
            sent++
        }
        return sent
    }

    companion object {
        const val MAX_PENDING = 5
    }
}
