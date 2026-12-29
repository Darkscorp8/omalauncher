package dev.omalauncher.widgets

import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.upgrade.Versioned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

class WidgetStorage(
    filesDir: File,
    private val isGranted: (String) -> Boolean = { true },
    private val clock: () -> Long = System::currentTimeMillis,
    private val durableLimits: QuotaLimits = DEFAULT_DURABLE_LIMITS,
    private val cacheLimits: QuotaLimits = DEFAULT_CACHE_LIMITS,
) {
    enum class Scope {
        DURABLE,
        CACHE,
    }

    data class QuotaLimits(
        val maxRecords: Int,
        val maxItemBytes: Long,
        val maxTotalBytes: Long,
    )

    data class Result(
        val ok: Boolean,
        val status: String,
        val text: String? = null,
        val isJson: Boolean = false,
        val bytes: Long = 0L,
        val version: Long = 0L,
        val keys: List<String> = emptyList(),
    )

    data class Summary(
        val widgetId: String,
        val durableCount: Int,
        val durableBytes: Long,
        val durableLimitBytes: Long,
        val durableCountLimit: Int,
        val cacheCount: Int,
        val cacheBytes: Long,
        val cacheLimitBytes: Long,
        val cacheCountLimit: Int,
        val durableKeys: List<String>,
        val cacheKeys: List<String>,
    )

    private data class EntryMeta(
        val key: String,
        val file: String,
        val isJson: Boolean,
        val bytes: Long,
        val version: Long,
        val updatedAt: Long,
    )

    private data class NamespaceMeta(
        val widgetId: String,
        val entries: LinkedHashMap<String, EntryMeta>,
    )

    private val durableRoot = File(filesDir, DURABLE_DIR)
    private val cacheRoot = File(filesDir, CACHE_DIR)
    private val locks = ConcurrentHashMap<String, ReentrantLock>()
    private val changes = MutableSharedFlow<String>(extraBufferCapacity = 64)
    private val metadata = ExactMetaCache<NamespaceMeta>()

    fun updates(widgetId: String): Flow<Unit> = changes.filter { it == widgetId }.map { Unit }

    suspend fun read(
        widgetId: String,
        key: String,
        scope: Scope = Scope.DURABLE,
    ): Result =
        withContext(Dispatchers.IO) {
            if (!validWidgetId(widgetId)) return@withContext Result(false, STATUS_INVALID_KEY)
            if (!isGranted(widgetId)) return@withContext Result(false, STATUS_DENIED)
            val normalized = validateKey(key) ?: return@withContext Result(false, STATUS_INVALID_KEY)
            val limits = limitsFor(scope)
            lockFor(widgetId).withLock {
                val nsDir = namespaceDir(widgetId, scope) ?: return@withLock Result(false, STATUS_INVALID_KEY)
                if (!nsDir.exists()) return@withLock Result(false, STATUS_MISSING)
                val meta = loadMeta(nsDir, widgetId) ?: return@withLock Result(false, STATUS_CORRUPT)
                val entry = meta.entries[normalized] ?: return@withLock Result(false, STATUS_MISSING)
                val dataFile = resolveDataFile(nsDir, entry.file) ?: return@withLock Result(false, STATUS_CORRUPT)
                if (!dataFile.exists() || !dataFile.isFile) return@withLock Result(false, STATUS_MISSING)
                val len = dataFile.length()
                if (len > limits.maxItemBytes) return@withLock Result(false, STATUS_CORRUPT)
                val bytes =
                    try {
                        dataFile.readBytes()
                    } catch (_: IOException) {
                        return@withLock Result(false, STATUS_CORRUPT)
                    }
                if (bytes.size.toLong() != entry.bytes) return@withLock Result(false, STATUS_CORRUPT)
                Result(
                    ok = true,
                    status = STATUS_OK,
                    text = bytes.toString(Charsets.UTF_8),
                    isJson = entry.isJson,
                    bytes = entry.bytes,
                    version = entry.version,
                )
            }
        }

    suspend fun write(
        widgetId: String,
        key: String,
        payload: String,
        isJson: Boolean,
        scope: Scope = Scope.DURABLE,
        expectedVersion: Long? = null,
    ): Result =
        withContext(Dispatchers.IO) {
            if (!validWidgetId(widgetId)) return@withContext Result(false, STATUS_INVALID_KEY)
            if (!isGranted(widgetId)) return@withContext Result(false, STATUS_DENIED)
            val normalized = validateKey(key) ?: return@withContext Result(false, STATUS_INVALID_KEY)
            val bytes = payload.toByteArray(Charsets.UTF_8)
            val limits = limitsFor(scope)
            if (bytes.size.toLong() > limits.maxItemBytes) return@withContext Result(false, STATUS_FULL)

            var tempFile: File? = null
            lockFor(widgetId).withLock {
                val nsDir = namespaceDir(widgetId, scope) ?: return@withLock Result(false, STATUS_INVALID_KEY)
                val meta =
                    if (nsDir.exists()) {
                        loadMeta(nsDir, widgetId) ?: return@withLock Result(false, STATUS_CORRUPT)
                    } else {
                        NamespaceMeta(widgetId, linkedMapOf())
                    }
                val existing = meta.entries[normalized]
                if (expectedVersion != null && (existing?.version ?: 0L) != expectedVersion) {
                    return@withLock Result(
                        ok = false,
                        status = STATUS_CONFLICT,
                        version = existing?.version ?: 0L,
                    )
                }
                val currentCount = meta.entries.size
                if (existing == null && currentCount + 1 > limits.maxRecords) {
                    return@withLock Result(false, STATUS_FULL)
                }
                val currentBytes = meta.entries.values.sumOf { it.bytes }
                val delta = bytes.size.toLong() - (existing?.bytes ?: 0L)
                if (currentBytes + delta > limits.maxTotalBytes) {
                    return@withLock Result(false, STATUS_FULL)
                }
                if (!nsDir.exists() && !nsDir.mkdirs()) {
                    return@withLock Result(false, STATUS_IO_ERROR)
                }
                if (Files.isSymbolicLink(nsDir.toPath())) {
                    return@withLock Result(false, STATUS_INVALID_KEY)
                }
                val dataDir = File(nsDir, DATA_DIR)
                if (!dataDir.exists() && !dataDir.mkdirs()) {
                    return@withLock Result(false, STATUS_IO_ERROR)
                }
                if (Files.isSymbolicLink(dataDir.toPath())) {
                    return@withLock Result(false, STATUS_INVALID_KEY)
                }
                val tmpDir = File(nsDir, TMP_DIR)
                if (!tmpDir.exists() && !tmpDir.mkdirs()) {
                    return@withLock Result(false, STATUS_IO_ERROR)
                }
                val fileName = entryFileName(normalized, (existing?.version ?: 0L) + 1L)
                val targetFile = resolveDataFile(nsDir, fileName) ?: return@withLock Result(false, STATUS_INVALID_KEY)
                val usable = nsDir.usableSpace
                if (usable > 0L && bytes.size.toLong() > usable) {
                    return@withLock Result(false, STATUS_FULL)
                }

                try {
                    if (kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.isActive == false) {
                        throw CancellationException()
                    }
                    AtomicFiles.write(targetFile, bytes)
                    tempFile = targetFile
                    if (kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.isActive == false) {
                        throw CancellationException()
                    }
                    val nextVersion = (existing?.version ?: 0L) + 1L
                    val nextEntry =
                        EntryMeta(
                            key = normalized,
                            file = fileName,
                            isJson = isJson,
                            bytes = bytes.size.toLong(),
                            version = nextVersion,
                            updatedAt = clock(),
                        )
                    val updatedMeta = NamespaceMeta(widgetId, LinkedHashMap(meta.entries).apply { put(normalized, nextEntry) })
                    saveMeta(nsDir, updatedMeta)
                    tempFile = null
                    if (existing != null && existing.file != fileName) {
                        resolveDataFile(nsDir, existing.file)?.delete()
                    }
                    changes.tryEmit(widgetId)
                    Result(
                        ok = true,
                        status = STATUS_OK,
                        text = payload,
                        isJson = isJson,
                        bytes = nextEntry.bytes,
                        version = nextVersion,
                    )
                } catch (e: CancellationException) {
                    tempFile?.delete()
                    throw e
                } catch (_: IOException) {
                    tempFile?.delete()
                    Result(false, STATUS_FULL)
                }
            }
        }

    suspend fun delete(
        widgetId: String,
        key: String,
        scope: Scope = Scope.DURABLE,
    ): Result =
        withContext(Dispatchers.IO) {
            if (!validWidgetId(widgetId)) return@withContext Result(false, STATUS_INVALID_KEY)
            if (!isGranted(widgetId)) return@withContext Result(false, STATUS_DENIED)
            val normalized = validateKey(key) ?: return@withContext Result(false, STATUS_INVALID_KEY)
            lockFor(widgetId).withLock {
                val nsDir = namespaceDir(widgetId, scope) ?: return@withLock Result(false, STATUS_INVALID_KEY)
                if (!nsDir.exists()) return@withLock Result(false, STATUS_MISSING)
                val meta = loadMeta(nsDir, widgetId) ?: return@withLock Result(false, STATUS_CORRUPT)
                val removed = meta.entries[normalized] ?: return@withLock Result(false, STATUS_MISSING)
                val dataFile = resolveDataFile(nsDir, removed.file)
                dataFile?.delete()
                val updated = NamespaceMeta(widgetId, LinkedHashMap(meta.entries).apply { remove(normalized) })
                saveMeta(nsDir, updated)
                changes.tryEmit(widgetId)
                Result(ok = true, status = STATUS_OK, version = removed.version)
            }
        }

    suspend fun listKeys(
        widgetId: String,
        prefix: String = "",
        scope: Scope = Scope.DURABLE,
    ): Result =
        withContext(Dispatchers.IO) {
            if (!validWidgetId(widgetId)) return@withContext Result(false, STATUS_INVALID_KEY)
            if (!isGranted(widgetId)) return@withContext Result(false, STATUS_DENIED)
            val cleanPrefix =
                if (prefix.isEmpty()) {
                    ""
                } else {
                    validateKey(prefix.trimEnd('/')) ?: return@withContext Result(false, STATUS_INVALID_KEY)
                }
            lockFor(widgetId).withLock {
                val nsDir = namespaceDir(widgetId, scope) ?: return@withLock Result(false, STATUS_INVALID_KEY)
                if (!nsDir.exists()) return@withLock Result(true, STATUS_OK, keys = emptyList())
                val meta = loadMeta(nsDir, widgetId) ?: return@withLock Result(false, STATUS_CORRUPT)
                val matched =
                    meta.entries.keys
                        .filter { cleanPrefix.isEmpty() || it == cleanPrefix || it.startsWith("$cleanPrefix/") }
                        .sorted()
                Result(ok = true, status = STATUS_OK, keys = matched)
            }
        }

    suspend fun clearScope(
        widgetId: String,
        scope: Scope,
    ): Result =
        withContext(Dispatchers.IO) {
            if (!validWidgetId(widgetId)) return@withContext Result(false, STATUS_INVALID_KEY)
            if (!isGranted(widgetId)) return@withContext Result(false, STATUS_DENIED)
            eraseScope(widgetId, scope)
            Result(ok = true, status = STATUS_OK)
        }

    fun clearCache(widgetId: String) {
        if (!validWidgetId(widgetId)) return
        eraseScope(widgetId, Scope.CACHE)
    }

    fun clearDurable(widgetId: String) {
        if (!validWidgetId(widgetId)) return
        eraseScope(widgetId, Scope.DURABLE)
    }

    fun removeNamespace(widgetId: String) {
        if (!validWidgetId(widgetId)) return
        eraseScope(widgetId, Scope.DURABLE)
        eraseScope(widgetId, Scope.CACHE)
    }

    fun inspect(widgetId: String): Summary {
        if (!validWidgetId(widgetId)) {
            return Summary(
                widgetId = widgetId,
                durableCount = 0,
                durableBytes = 0L,
                durableLimitBytes = durableLimits.maxTotalBytes,
                durableCountLimit = durableLimits.maxRecords,
                cacheCount = 0,
                cacheBytes = 0L,
                cacheLimitBytes = cacheLimits.maxTotalBytes,
                cacheCountLimit = cacheLimits.maxRecords,
                durableKeys = emptyList(),
                cacheKeys = emptyList(),
            )
        }
        return lockFor(widgetId).withLock {
            val durable = inspectScope(widgetId, Scope.DURABLE)
            val cache = inspectScope(widgetId, Scope.CACHE)
            Summary(
                widgetId = widgetId,
                durableCount = durable.size,
                durableBytes = durable.values.sumOf { it.bytes },
                durableLimitBytes = durableLimits.maxTotalBytes,
                durableCountLimit = durableLimits.maxRecords,
                cacheCount = cache.size,
                cacheBytes = cache.values.sumOf { it.bytes },
                cacheLimitBytes = cacheLimits.maxTotalBytes,
                cacheCountLimit = cacheLimits.maxRecords,
                durableKeys = durable.keys.sorted(),
                cacheKeys = cache.keys.sorted(),
            )
        }
    }

    fun exportDurable(widgetId: String): String? {
        if (!validWidgetId(widgetId)) return null
        return lockFor(widgetId).withLock {
            val nsDir = namespaceDir(widgetId, Scope.DURABLE) ?: return@withLock null
            if (!nsDir.exists()) return@withLock null
            val meta = loadMeta(nsDir, widgetId) ?: return@withLock null
            val arr = JSONArray()
            for (key in meta.entries.keys.sorted()) {
                val entry = meta.entries[key] ?: continue
                val file = resolveDataFile(nsDir, entry.file) ?: continue
                if (!file.exists() || !file.isFile) continue
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: continue
                arr.put(
                    JSONObject()
                        .put("key", entry.key)
                        .put("isJson", entry.isJson)
                        .put("version", entry.version)
                        .put("updatedAt", entry.updatedAt)
                        .put("value", text),
                )
            }
            Versioned.write(
                EXPORT_VERSION,
                JSONObject()
                    .put("widgetId", widgetId)
                    .put("entries", arr),
            )
        }
    }

    private fun eraseScope(
        widgetId: String,
        scope: Scope,
    ) {
        lockFor(widgetId).withLock {
            val nsDir = namespaceDir(widgetId, scope) ?: return@withLock
            if (nsDir.exists()) nsDir.deleteRecursively()
            metadata.forget(File(nsDir, META_FILE))
            changes.tryEmit(widgetId)
        }
    }

    private fun inspectScope(
        widgetId: String,
        scope: Scope,
    ): Map<String, EntryMeta> {
        val nsDir = namespaceDir(widgetId, scope) ?: return emptyMap()
        if (!nsDir.exists()) return emptyMap()
        return loadMeta(nsDir, widgetId)?.entries ?: emptyMap()
    }

    private fun limitsFor(scope: Scope) = if (scope == Scope.DURABLE) durableLimits else cacheLimits

    private fun lockFor(widgetId: String) = locks.computeIfAbsent(widgetId) { ReentrantLock() }

    private fun rootFor(scope: Scope) = if (scope == Scope.DURABLE) durableRoot else cacheRoot

    private fun namespaceDir(
        widgetId: String,
        scope: Scope,
    ): File? {
        if (!validWidgetId(widgetId)) return null
        val root = rootFor(scope)
        val dir = File(root, widgetId)
        if (Files.isSymbolicLink(root.toPath()) || Files.isSymbolicLink(dir.toPath())) return null
        val rootCanon = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val dirCanon = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        if (dirCanon.parentFile != rootCanon) return null
        return dir
    }

    private fun resolveDataFile(
        nsDir: File,
        fileName: String,
    ): File? {
        if (fileName.isEmpty() || '/' in fileName || '\\' in fileName || fileName == "." || fileName == "..") return null
        val dataDir = File(nsDir, DATA_DIR)
        if (Files.isSymbolicLink(dataDir.toPath())) return null
        val file = File(dataDir, fileName)
        if (Files.isSymbolicLink(file.toPath())) return null
        val dataCanon = runCatching { dataDir.canonicalFile }.getOrNull() ?: return null
        val fileCanon = runCatching { file.canonicalFile }.getOrNull() ?: return null
        if (fileCanon.parentFile != dataCanon) return null
        return file
    }

    private fun loadMeta(
        nsDir: File,
        widgetId: String,
    ): NamespaceMeta? {
        val file = File(nsDir, META_FILE)
        if (Files.isSymbolicLink(file.toPath())) {
            metadata.forget(file)
            return null
        }
        if (!file.exists()) {
            metadata.forget(file)
            return NamespaceMeta(widgetId, linkedMapOf())
        }
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        if (raw == null) {
            metadata.forget(file)
            return null
        }
        return metadata.get(file, raw) { parseMeta(raw, widgetId) }
    }

    private fun parseMeta(raw: String, widgetId: String): NamespaceMeta? {
        val data =
            runCatching {
                Versioned.read(raw, META_VERSION) { _, obj -> obj } as? JSONObject
            }.getOrNull() ?: return null
        val storedId = data.optString("widgetId", "")
        if (storedId.isNotEmpty() && storedId != widgetId) return null
        val arr = data.optJSONArray("entries") ?: return null
        val entries = linkedMapOf<String, EntryMeta>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: return null
            val key = validateKey(o.optString("key", "")) ?: return null
            val entryFile = o.optString("file", "")
            if (entryFile.isEmpty() || '/' in entryFile || '\\' in entryFile) return null
            val bytes = o.optLong("bytes", -1L)
            val version = o.optLong("version", -1L)
            if (bytes < 0L || version < 1L) return null
            entries[key] =
                EntryMeta(
                    key = key,
                    file = entryFile,
                    isJson = o.optBoolean("isJson", false),
                    bytes = bytes,
                    version = version,
                    updatedAt = o.optLong("updatedAt", 0L),
                )
        }
        return NamespaceMeta(widgetId, entries)
    }

    private fun saveMeta(
        nsDir: File,
        meta: NamespaceMeta,
    ) {
        val arr = JSONArray()
        for (entry in meta.entries.values) {
            arr.put(
                JSONObject()
                    .put("key", entry.key)
                    .put("file", entry.file)
                    .put("isJson", entry.isJson)
                    .put("bytes", entry.bytes)
                    .put("version", entry.version)
                    .put("updatedAt", entry.updatedAt),
            )
        }
        val body =
            JSONObject()
                .put("widgetId", meta.widgetId)
                .put("entries", arr)
        val file = File(nsDir, META_FILE)
        AtomicFiles.write(file, Versioned.write(META_VERSION, body).toByteArray(Charsets.UTF_8))
        metadata.forget(file)
    }

    companion object {
        const val DURABLE_DIR = "widget-storage"
        const val CACHE_DIR = "widget-storage-cache"
        private const val DATA_DIR = "data"
        private const val TMP_DIR = "tmp"
        private const val META_FILE = "meta.json"
        private const val META_VERSION = 1
        private const val EXPORT_VERSION = 1
        private const val MAX_KEY_LENGTH = 256

        const val STATUS_OK = "ok"
        const val STATUS_MISSING = "missing"
        const val STATUS_FULL = "full"
        const val STATUS_CONFLICT = "conflict"
        const val STATUS_DENIED = "denied"
        const val STATUS_INVALID_KEY = "invalid_key"
        const val STATUS_CORRUPT = "corrupt"
        const val STATUS_IO_ERROR = "io_error"

        val DEFAULT_DURABLE_LIMITS =
            QuotaLimits(
                maxRecords = 128,
                maxItemBytes = 256 * 1024L,
                maxTotalBytes = 2 * 1024 * 1024L,
            )

        val DEFAULT_CACHE_LIMITS =
            QuotaLimits(
                maxRecords = 256,
                maxItemBytes = 512 * 1024L,
                maxTotalBytes = 4 * 1024 * 1024L,
            )

        fun validWidgetId(widgetId: String): Boolean =
            widgetId.isNotEmpty() && widgetId.length <= 128 && widgetId.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '_' }

        fun validateKey(raw: String): String? {
            if (raw.isEmpty() || raw.length > MAX_KEY_LENGTH) return null
            if (raw.startsWith('/') || raw.endsWith('/')) return null
            if ('\\' in raw || '\u0000' in raw) return null
            if (raw.any { it.code < 0x20 }) return null
            val segments = raw.split('/')
            if (segments.size > 16) return null
            for (seg in segments) {
                if (seg.isEmpty() || seg == "." || seg == ".." || seg.startsWith(".")) return null
            }
            return raw
        }

        private fun entryFileName(
            key: String,
            version: Long,
        ): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) } + "-v$version.dat"
        }
    }
}
