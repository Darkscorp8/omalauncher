package dev.omalauncher.widgets

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class RemoteFiles(
    private val dir: File,
    private val wallMillis: () -> Long,
    private val monotonicMillis: () -> Long,
    private val fetch: suspend (String) -> ByteArray?,
) {
    private val locks = ConcurrentHashMap<String, Mutex>()

    private val failedAt = ConcurrentHashMap<String, Long>()

    suspend fun get(url: String): File? =
        locks.getOrPut(url) { Mutex() }.withLock {
            withContext(Dispatchers.IO) {
                val file = File(dir, sha256Hex(url.toByteArray()))
                val kept = file.takeIf { it.isFile }
                if (kept != null && wallMillis() - kept.lastModified() < FRESH_MS) return@withContext kept
                val failed = failedAt[url]
                if (failed != null && monotonicMillis() - failed < RETRY_MS) return@withContext kept
                val bytes = fetch(url)
                coroutineContext.ensureActive()
                if (bytes == null) {
                    failedAt[url] = monotonicMillis()
                    return@withContext kept
                }
                failedAt.remove(url)
                runCatching {
                    AtomicFiles.write(file, bytes)
                    prune()
                    file
                }.getOrNull()
            }
        }

    private fun prune() {
        val files = dir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() } ?: return
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= CACHE_BYTES) break
            total -= f.length()
            f.delete()
        }
    }

    private companion object {
        const val FRESH_MS = 24 * 3600_000L
        const val RETRY_MS = 60_000L
        const val CACHE_BYTES = 64L shl 20
    }
}
