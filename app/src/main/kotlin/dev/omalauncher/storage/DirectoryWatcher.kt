package dev.omalauncher.storage

import android.os.FileObserver
import android.util.Log
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes

class DirectoryWatcher(
    private val observe: (dir: File, mask: Int, deliver: (event: Int, name: String?) -> Unit) -> Observation,
) {
    fun interface Observation {
        fun stop()
    }

    fun interface Listener {
        fun onEvent(
            event: Int,
            name: String?,
        )
    }

    internal class Subscriber(
        val mask: Int,
        val listener: Listener,
    )

    private class Watched(
        val dir: File,
    ) {
        val subscribers = ArrayList<Subscriber>()
        var mask = 0
        var id: Any? = null
        var generation = 0
        var observation: Observation? = null
    }

    private val watched = HashMap<String, Watched>()

    inner class Watch internal constructor(
        private val key: String,
        private val subscriber: Subscriber,
    ) : AutoCloseable {
        fun covers(dir: File): Boolean =
            synchronized(watched) {
                val w = watched[key] ?: return false
                keyOf(dir) == key && subscriber in w.subscribers && w.observation != null && w.id != null && w.id == identity(dir)
            }

        internal fun renewIfExclusive() {
            synchronized(watched) {
                val w = watched[key] ?: return
                if (w.subscribers.singleOrNull() === subscriber) restart(w, w.mask)
            }
        }

        override fun close() = release(key, subscriber)
    }

    fun watch(
        dir: File,
        mask: Int,
        listener: Listener,
    ): Watch {
        val key = keyOf(dir)
        val subscriber = Subscriber(mask, listener)
        synchronized(watched) {
            val w = watched.getOrPut(key) { Watched(File(key)) }
            val previousMask = w.mask
            w.subscribers += subscriber
            try {
                if (w.observation == null || w.id != identity(w.dir) || w.mask or mask != w.mask) restart(w, w.mask or mask)
            } catch (failure: Exception) {
                w.subscribers.remove(subscriber)
                if (w.subscribers.isEmpty()) {
                    try {
                        stop(w)
                    } catch (cleanup: Exception) {
                        failure.addSuppressed(cleanup)
                    } finally {
                        watched.remove(key)
                    }
                } else if (w.observation == null) {
                    try {
                        restart(w, previousMask)
                    } catch (restore: Exception) {
                        failure.addSuppressed(restore)
                    }
                }
                throw failure
            }
        }
        return Watch(key, subscriber)
    }

    fun renew(dir: File) {
        synchronized(watched) { watched[keyOf(dir)]?.let { restart(it, it.mask) } }
    }

    private fun keyOf(dir: File) = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)

    private fun identity(dir: File): Any? =
        runCatching { Files.readAttributes(dir.toPath(), BasicFileAttributes::class.java).takeIf { it.isDirectory }?.fileKey() }.getOrNull()

    private fun release(
        key: String,
        subscriber: Subscriber,
    ) {
        synchronized(watched) {
            val w = watched[key] ?: return
            if (!w.subscribers.remove(subscriber) || w.subscribers.isNotEmpty()) return
            stop(w)
            watched.remove(key)
        }
    }

    private fun restart(
        w: Watched,
        mask: Int,
    ) {
        stop(w)
        w.mask = mask
        w.id = identity(w.dir)
        val generation = w.generation
        w.observation = observe(w.dir, mask or SELF) { event, name -> dispatch(w, generation, event, name) }
    }

    private fun stop(w: Watched) {
        w.observation?.stop()
        w.observation = null
        w.generation++
    }

    private fun dispatch(
        w: Watched,
        generation: Int,
        event: Int,
        name: String?,
    ) {
        val targets =
            synchronized(watched) {
                if (w.generation != generation) return
                if (event and SELF != 0) stop(w)
                w.subscribers.filter { it.mask and event != 0 }
            }
        for (s in targets) {
            runCatching { s.listener.onEvent(event, name) }.onFailure { Log.e(TAG, "a watcher of ${w.dir.name} failed", it) }
        }
    }

    companion object {
        val shared = DirectoryWatcher(::fileObserver)

        private const val TAG = "DirectoryWatcher"

        private const val SELF = FileObserver.DELETE_SELF or FileObserver.MOVE_SELF
    }
}

fun DirectoryWatcher.changes(
    dir: File,
    mask: Int,
): Flow<Unit> =
    callbackFlow {
        val watching = watch(dir, mask) { _, _ -> trySend(Unit) }
        awaitClose { watching.close() }
    }

private fun fileObserver(
    dir: File,
    mask: Int,
    deliver: (event: Int, name: String?) -> Unit,
): DirectoryWatcher.Observation {
    val observer =
        object : FileObserver(dir, mask) {
            override fun onEvent(
                event: Int,
                path: String?,
            ) = deliver(event, path)
        }
    observer.startWatching()
    return DirectoryWatcher.Observation(observer::stopWatching)
}
