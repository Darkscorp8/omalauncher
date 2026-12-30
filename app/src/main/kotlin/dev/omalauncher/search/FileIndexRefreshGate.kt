package dev.omalauncher.search

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.lang.ref.WeakReference

internal class FileIndexRefreshGate<T : Any> {
    private val mutex = Mutex()
    private var completed = WeakReference<T>(null)

    suspend fun <R> locked(action: suspend () -> R): R =
        mutex.withLock {
            currentCoroutineContext().ensureActive()
            action()
        }

    suspend fun refresh(
        initial: T,
        current: () -> T?,
        fresh: (T) -> Boolean,
        rebuild: suspend () -> T?,
    ) = locked {
        val latest = current()
        if (latest != null && latest !== initial && completed.get() === latest && fresh(latest)) return@locked
        complete(rebuild())
    }

    suspend fun force(rebuild: suspend () -> T?) = locked { complete(rebuild()) }

    private fun complete(next: T?) {
        if (next != null) completed = WeakReference(next)
    }
}
