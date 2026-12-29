package dev.omalauncher.linux

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

internal class CatalogRefreshGate {
    private val requested = AtomicLong()
    private val refreshing = Mutex()
    private var completed = 0L

    suspend fun refresh(scan: suspend () -> Unit) {
        val ticket = requested.incrementAndGet()
        refreshing.withLock {
            if (ticket > completed) {
                val included = requested.get()
                scan()
                completed = included
            }
        }
    }

    suspend fun clear(action: () -> Unit) = refreshing.withLock {
        val included = requested.get()
        action()
        completed = included
    }
}
