package dev.omalauncher.graphics

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.lang.ref.WeakReference

internal class ScreenRasterCache<R : Any, T : Any>(
    private val probe: (File) -> R?,
    private val decode: (File, R, Int) -> T?,
    private val usable: (T) -> Boolean,
    private val discard: (T) -> Unit,
    private val maxEntries: Int = 32,
    maxDecodes: Int = 2,
) {
    private data class Key(val path: String, val side: Int)
    private class Entry<R, T : Any>(val revision: R, val raster: WeakReference<T>)
    private class Slot(val mutex: Mutex = Mutex(), var users: Int = 0)

    private val lock = Any()
    private val entries = LinkedHashMap<Key, Entry<R, T>>(16, 0.75f, true)
    private val slots = HashMap<Key, Slot>()
    private val permits = Semaphore(maxDecodes)

    init {
        require(maxEntries > 0 && maxDecodes > 0)
    }

    suspend fun get(file: File, side: Int): T? {
        if (side <= 0) return null
        val key = Key(file.absolutePath, side)
        val path = File(key.path)
        val slot = synchronized(lock) { slots.getOrPut(key) { Slot() }.also { it.users++ } }
        return try {
            slot.mutex.withLock {
                currentCoroutineContext().ensureActive()
                val revision = probe(path) ?: run {
                    synchronized(lock) { entries.remove(key) }
                    return@withLock null
                }
                synchronized(lock) {
                    val old = entries[key]
                    val raster = old?.takeIf { it.revision == revision }?.raster?.get()
                    if (raster != null && usable(raster)) return@withLock raster
                    entries.remove(key)
                }
                val made = permits.withPermit {
                    currentCoroutineContext().ensureActive()
                    if (probe(path) == revision) decode(path, revision, side) else null
                } ?: return@withLock null
                var delivered = false
                try {
                    currentCoroutineContext().ensureActive()
                    if (!usable(made) || probe(path) != revision) return@withLock null
                    synchronized(lock) {
                        entries[key] = Entry(revision, WeakReference(made))
                        while (entries.size > maxEntries) entries.remove(entries.keys.first())
                    }
                    delivered = true
                    made
                } finally {
                    if (!delivered) discard(made)
                }
            }
        } finally {
            synchronized(lock) { if (--slot.users == 0) slots.remove(key) }
        }
    }

    fun trackedEntries(): Int = synchronized(lock) { entries.size }

    fun trackedSlots(): Int = synchronized(lock) { slots.size }
}
