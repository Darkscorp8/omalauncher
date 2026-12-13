package dev.omalauncher.system

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

class SharedRequests<K, T>(
    private val scope: CoroutineScope,
    private val windowMillis: Long,
    private val now: () -> Long,
    private val context: CoroutineContext = EmptyCoroutineContext,
) {
    private class Entry<T>(
        val startedAt: Long,
        val work: Deferred<T>,
    ) {
        var holders = 0
    }

    private val entries = HashMap<K, Entry<T>>()

    suspend fun run(
        key: K,
        work: suspend () -> T,
    ): T {
        val entry =
            synchronized(entries) {
                val at = now()
                entries.values.removeAll { it.holders == 0 && at - it.startedAt >= windowMillis }
                val live = entries[key]?.takeIf { !it.work.isCancelled && at - it.startedAt < windowMillis }
                (live ?: Entry(at, scope.async(context) { work() }).also { entries[key] = it }).also { it.holders++ }
            }
        try {
            return entry.work.await()
        } finally {
            if (release(key, entry)) entry.work.cancel()
        }
    }

    private fun release(
        key: K,
        entry: Entry<T>,
    ): Boolean =
        synchronized(entries) {
            entry.holders--
            val abandoned = entry.holders == 0 && entry.work.isActive
            if (abandoned && entries[key] === entry) entries.remove(key)
            abandoned
        }
}
