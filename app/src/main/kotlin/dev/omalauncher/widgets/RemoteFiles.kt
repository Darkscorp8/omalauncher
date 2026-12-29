package dev.omalauncher.widgets

import dev.omalauncher.widgets.lang.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

interface ScopedRemoteFileAccess {
    suspend fun remoteFileScoped(url: String, scopeKey: String, allowed: () -> Boolean): File?
}

class RemoteFiles(
    private val dir: File,
    private val wallMillis: () -> Long,
    private val monotonicMillis: () -> Long,
    private val cacheBytes: Long = CACHE_BYTES,
    private val cacheEntries: Int = CACHE_ENTRIES,
    private val failureEntries: Int = FAILURE_ENTRIES,
    private val fetch: suspend (String) -> ByteArray?,
) {
    init {
        require(cacheBytes > 0 && cacheEntries > 0 && failureEntries > 0)
    }

    private data class Key(val scope: String, val url: String)

    private class Epoch {
        var valid = true
        var users = 0
    }

    private data class RequestKey(val key: Key, val epoch: Epoch)
    private class Request {
        val mutex = Mutex()
        var users = 0
    }

    private class Lease(val key: RequestKey, val request: Request)

    internal data class Stats(val scans: Long, val inspectedFiles: Long, val entries: Int, val bytes: Long, val locks: Int, val failures: Int, val scopes: Int)

    private data class DiskEntry(val bytes: Long, val modified: Long)
    private data class PendingWrite(val file: File, val stream: FileOutputStream)

    private val requestsGate = Any()
    private val diskGate = Any()
    private val epochs = HashMap<String, Epoch>()
    private val locks = HashMap<RequestKey, Request>()
    private val failedAt = LinkedHashMap<Key, Long>(16, 0.75f, true)
    private val pending = HashSet<File>()
    private var entries: MutableMap<File, DiskEntry>? = null
    private var indexedBytes = 0L
    private var scans = 0L
    private var inspectedFiles = 0L

    private fun acquire(key: Key): Lease = synchronized(requestsGate) {
        val epoch = epochs.getOrPut(key.scope, ::Epoch)
        epoch.users++
        val requestKey = RequestKey(key, epoch)
        val request = locks.getOrPut(requestKey, ::Request)
        request.users++
        Lease(requestKey, request)
    }

    private fun release(lease: Lease) = synchronized(requestsGate) {
        if (--lease.request.users == 0) locks.remove(lease.key)
        val epoch = lease.key.epoch
        if (--epoch.users == 0 && epochs[lease.key.key.scope] === epoch) epochs.remove(lease.key.key.scope)
    }

    suspend fun get(
        url: String,
        scopeKey: String = "shared",
        allowed: () -> Boolean = { true },
    ): File? {
        val key = Key(scopeKey, url)
        val lease = acquire(key)
        val permitted = { lease.key.epoch.valid && allowed() }
        try {
            return lease.request.mutex.withLock {
                withContext(Dispatchers.IO) {
                    val scopedDir = File(dir, scopeKey)
                    val file = File(scopedDir, sha256Hex(url.toByteArray()))
                    synchronized(diskGate) {
                        if (!permitted()) return@withContext null
                        val kept = file.takeIf { it.isFile }
                        if (kept != null && wallMillis() - kept.lastModified() < FRESH_MS) return@withContext kept
                        val failed = synchronized(requestsGate) { failedAt[key] }
                        if (failed != null && monotonicMillis() - failed < RETRY_MS) return@withContext kept
                    }
                    val bytes = fetch(url)
                    coroutineContext.ensureActive()
                    if (bytes == null) {
                        return@withContext synchronized(diskGate) {
                            if (!permitted()) return@synchronized null
                            synchronized(requestsGate) {
                                failedAt[key] = monotonicMillis()
                                while (failedAt.size > failureEntries) failedAt.remove(failedAt.entries.first().key)
                            }
                            file.takeIf { it.isFile }
                        }
                    }
                    try {
                        val temp = synchronized(diskGate) {
                            if (!permitted()) return@withContext null
                            synchronized(requestsGate) { failedAt.remove(key) }
                            scopedDir.mkdirs()
                            val staged = File.createTempFile(".${file.name}.", ".tmp", scopedDir)
                            try {
                                PendingWrite(staged, FileOutputStream(staged)).also { pending.add(staged) }
                            } catch (e: Exception) {
                                staged.delete()
                                throw e
                            }
                        }
                        try {
                            temp.stream.use { stream ->
                                stream.write(bytes)
                                stream.fd.sync()
                            }
                            coroutineContext.ensureActive()
                            synchronized(diskGate) {
                                if (!permitted()) return@withContext null
                                try {
                                    Files.move(temp.file.toPath(), file.toPath(), ATOMIC_MOVE)
                                } catch (_: AtomicMoveNotSupportedException) {
                                    Files.move(temp.file.toPath(), file.toPath(), REPLACE_EXISTING)
                                }
                                notePublished(file)
                                file.takeIf { it.isFile }
                            }
                        } finally {
                            synchronized(diskGate) {
                                temp.file.delete()
                                pending.remove(temp.file)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                }
            }
        } finally {
            release(lease)
        }
    }

    fun invalidate(scopeKey: String) {
        synchronized(diskGate) {
            synchronized(requestsGate) {
                epochs.remove(scopeKey)?.valid = false
                failedAt.keys.removeIf { it.scope == scopeKey }
            }
            val scopedDir = File(dir, scopeKey)
            scopedDir.deleteRecursively()
            val index = entries
            if (index != null) {
                val removed = index.keys.filter { it.toPath().startsWith(scopedDir.toPath()) && !it.isFile }
                for (file in removed) indexedBytes -= index.remove(file)?.bytes ?: 0
            }
        }
    }

    internal fun stats(): Stats = synchronized(diskGate) {
        synchronized(requestsGate) {
            Stats(scans, inspectedFiles, entries?.size ?: 0, indexedBytes, locks.size, failedAt.size, epochs.size)
        }
    }

    private fun reconcile(): MutableMap<File, DiskEntry> {
        scans++
        val index = HashMap<File, DiskEntry>()
        var total = 0L
        for (file in dir.walkTopDown()) {
            if (file in pending || !file.isFile) continue
            inspectedFiles++
            val entry = DiskEntry(file.length(), file.lastModified())
            index[file] = entry
            total += entry.bytes
        }
        entries = index
        indexedBytes = total
        return index
    }

    private fun overBudget(index: Map<File, DiskEntry>) = indexedBytes > cacheBytes || index.size > cacheEntries

    private fun notePublished(file: File) {
        val known = entries
        val index =
            if (known == null) {
                reconcile()
            } else {
                val entry = DiskEntry(file.length(), file.lastModified())
                indexedBytes += entry.bytes - (known.put(file, entry)?.bytes ?: 0)
                if (overBudget(known)) reconcile() else known
            }
        if (!overBudget(index)) return
        for ((old, entry) in index.entries.sortedWith(compareBy({ it.value.modified }, { it.key.path }))) {
            if (!overBudget(index)) break
            if (old.delete() || !old.isFile) {
                index.remove(old)
                indexedBytes -= entry.bytes
            }
        }
    }

    private companion object {
        const val FRESH_MS = 24 * 3600_000L
        const val RETRY_MS = 60_000L
        const val CACHE_BYTES = 64L shl 20
        const val CACHE_ENTRIES = 4096
        const val FAILURE_ENTRIES = 256
    }
}
