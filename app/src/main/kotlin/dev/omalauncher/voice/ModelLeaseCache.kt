package dev.omalauncher.voice

import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.LockSupport

internal class ModelLease<V : Any>(
    val value: V,
    release: () -> Unit,
) : AutoCloseable {
    private val onClose = AtomicReference<(() -> Unit)?>(release)

    override fun close() {
        onClose.getAndSet(null)?.invoke()
    }
}

internal class ModelLoadRequest {
    @Volatile private var cancelled = false
    private val waiter = AtomicReference<Thread?>()

    fun cancel() {
        cancelled = true
        waiter.get()?.let(LockSupport::unpark)
    }

    fun register(thread: Thread) {
        check(waiter.compareAndSet(null, thread))
    }

    fun unregister(thread: Thread) {
        check(waiter.compareAndSet(thread, null))
    }

    fun checkCancellation() {
        if (cancelled) throw CancellationException()
    }
}

internal class ModelLeaseCache<K : Any, V : Any>(
    private val scheduleIdle: (Runnable) -> AutoCloseable,
    private val dispose: (V) -> Unit,
) {
    private class Entry<K, V>(
        val key: K,
        val value: V,
    ) {
        var users = 0
        var warmers = 0
        var idleToken: Any? = null
        var idle: AutoCloseable? = null
    }

    private val lock = Any()
    private var current: Entry<K, V>? = null
    private val waiting = HashSet<Thread>()

    fun acquire(
        key: K,
        request: ModelLoadRequest = ModelLoadRequest(),
        load: () -> V,
    ): ModelLease<V> {
        val thread = Thread.currentThread()
        request.register(thread)
        try {
            while (true) {
                synchronized(lock) {
                    request.checkCancellation()
                    if (!conflicting(key)) {
                        waiting.remove(thread)
                        val entry = select(key, load)
                        entry.users++
                        return ModelLease(entry.value) { release(entry, warming = false) }
                    }
                    waiting.add(thread)
                }
                request.checkCancellation()
                LockSupport.park(this)
                if (Thread.interrupted()) throw InterruptedException()
            }
        } finally {
            synchronized(lock) { waiting.remove(thread) }
            request.unregister(thread)
        }
    }

    fun warm(
        key: K,
        load: () -> V,
    ): AutoCloseable? =
        synchronized(lock) {
            if (conflicting(key) || waiting.isNotEmpty()) return@synchronized null
            val entry = select(key, load)
            entry.warmers++
            ModelLease(Unit) { release(entry, warming = true) }
        }

    private fun conflicting(key: K) = current?.let { it.key != key && it.users > 0 } == true

    private fun select(key: K, load: () -> V): Entry<K, V> {
        current?.takeIf { it.key != key }?.let(::evict)
        val entry = current ?: Entry(key, load()).also { current = it }
        cancelIdle(entry)
        return entry
    }

    private fun release(entry: Entry<K, V>, warming: Boolean) =
        synchronized(lock) {
            if (warming) {
                check(entry.warmers > 0)
                entry.warmers--
            } else {
                check(entry.users > 0)
                entry.users--
            }
            if (current !== entry || entry.users != 0) return@synchronized
            waiting.forEach(LockSupport::unpark)
            if (entry.warmers == 0) {
                val token = Any()
                entry.idleToken = token
                val task =
                    Runnable {
                        synchronized(lock) {
                            if (entry.idleToken === token && entry.users == 0 && entry.warmers == 0 && current === entry) evict(entry)
                        }
                    }
                try {
                    entry.idle = scheduleIdle(task)
                } catch (e: Exception) {
                    evict(entry)
                    throw e
                }
            }
        }

    private fun cancelIdle(entry: Entry<K, V>) {
        entry.idleToken = null
        entry.idle?.close()
        entry.idle = null
    }

    private fun evict(entry: Entry<K, V>) {
        check(entry.users == 0)
        cancelIdle(entry)
        check(current === entry)
        current = null
        dispose(entry.value)
    }
}

internal fun <V : Any> Future<ModelLease<V>>.closeResult() {
    var interrupted = false
    try {
        while (true) {
            try {
                get().close()
                return
            } catch (_: InterruptedException) {
                interrupted = true
            } catch (_: ExecutionException) {
                return
            } catch (_: CancellationException) {
                return
            }
        }
    } finally {
        if (interrupted) Thread.currentThread().interrupt()
    }
}
