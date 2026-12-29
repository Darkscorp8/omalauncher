package dev.omalauncher.graphics

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File

internal data class ThumbnailPayload<T : Any>(val value: T, val bytes: Long)

internal class ThumbnailCache<R : Any, T : Any>(
    private val probe: (File) -> R?,
    private val decode: (File, R, Int) -> ThumbnailPayload<T>?,
    private val discard: (T) -> Unit = {},
    private val maxBytes: Long = 24L * 1024 * 1024,
    private val maxEntries: Int = 256,
    private val maxAliases: Int = 512,
    maxDecodes: Int = 2,
) {
    private data class Key(val path: String, val width: Int)
    private data class Alias(val name: String, val width: Int)
    private class Request(val key: Key)
    private class Entry<R, T>(val revision: R, val value: T, val bytes: Long)
    private class Slot(val mutex: Mutex = Mutex(), var users: Int = 0)

    private val lock = Any()
    private val entries = LinkedHashMap<Key, Entry<R, T>>(16, 0.75f, true)
    private val aliases = LinkedHashMap<Alias, Request>(16, 0.75f, true)
    private val slots = HashMap<Key, Slot>()
    private val permits = Semaphore(maxDecodes)
    private var usedBytes = 0L

    init {
        require(maxBytes > 0 && maxEntries > 0 && maxAliases > 0)
    }

    fun cached(name: String, width: Int): T? =
        synchronized(lock) {
            val alias = Alias(name, width)
            val request = aliases[alias] ?: return null
            entries[request.key]?.value
        }

    fun forget(name: String, width: Int) {
        synchronized(lock) { aliases.remove(Alias(name, width)) }
    }

    suspend fun load(name: String, file: File, width: Int): T? {
        require(width > 0)
        val alias = Alias(name, width)
        val key = Key(file.absolutePath, width)
        val request = Request(key)
        val slot = synchronized(lock) {
            aliases[alias] = request
            while (aliases.size > maxAliases) {
                val it = aliases.entries.iterator()
                it.next()
                it.remove()
            }
            slots.getOrPut(key) { Slot() }.also { it.users++ }
        }
        val revisionFile = File(key.path)
        return try {
            slot.mutex.withLock {
                val revision = probe(revisionFile) ?: run {
                    synchronized(lock) { drop(key) }
                    return@withLock null
                }
                synchronized(lock) {
                    entries[key]?.takeIf { it.revision == revision }?.let { return@withLock it.value }
                    drop(key)
                }
                val result = permits.withPermit {
                    currentCoroutineContext().ensureActive()
                    if (probe(revisionFile) != revision) null else decode(revisionFile, revision, width)
                } ?: return@withLock null
                var delivered = false
                try {
                    currentCoroutineContext().ensureActive()
                    if (probe(revisionFile) != revision || result.bytes <= 0L || result.bytes > maxBytes) return@withLock null
                    synchronized(lock) {
                        entries[key] = Entry(revision, result.value, result.bytes)
                        usedBytes += result.bytes
                        while (entries.size > maxEntries || usedBytes > maxBytes) drop(entries.keys.first())
                    }
                    delivered = true
                    result.value
                } finally {
                    if (!delivered) discard(result.value)
                }
            }
        } finally {
            synchronized(lock) {
                if (--slot.users == 0) slots.remove(key)
                if (aliases[alias] === request && key !in entries) aliases.remove(alias)
            }
        }
    }

    fun retainedBytes(): Long = synchronized(lock) { usedBytes }

    fun retainedEntries(): Int = synchronized(lock) { entries.size }

    fun trackedSlots(): Int = synchronized(lock) { slots.size }

    private fun drop(key: Key) {
        entries.remove(key)?.let { usedBytes -= it.bytes }
    }
}

internal fun thumbnailSample(size: Dimensions, width: Int, maxBytes: Long): Int? {
    if (size.width <= 0 || size.height <= 0 || width <= 0 || maxBytes < 4L) return null
    var sample = 1L
    while (sample * 2 <= Int.MAX_VALUE && size.width.toLong() / (sample * 2) >= width) sample *= 2
    fun side(value: Int) = (value.toLong() + sample - 1) / sample
    val maxPixels = maxBytes / 4
    while (side(size.width) > maxPixels / side(size.height)) {
        if (sample * 2 > Int.MAX_VALUE) return null
        sample *= 2
    }
    return sample.toInt()
}
