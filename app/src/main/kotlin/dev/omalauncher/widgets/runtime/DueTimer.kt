package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.PriorityQueue

class DueTimer(
    scope: CoroutineScope,
    private val now: () -> Long = System::nanoTime,
    private val slackNanos: Long = SLACK_NANOS,
) {
    private class Wait(val dueNanos: Long) {
        val released = CompletableDeferred<Long>()
    }

    private val lock = Any()
    private val waits = PriorityQueue<Wait>(compareBy { it.dueNanos })
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private var wakeCount = 0L

    init {
        scope.launch { run() }
    }

    val waiting: Int get() = synchronized(lock) { waits.size }

    val wakeups: Long get() = synchronized(lock) { wakeCount }

    suspend fun until(dueNanos: Long): Long {
        val wait = Wait(dueNanos)
        synchronized(lock) { waits.add(wait) }
        kick.trySend(Unit)
        try {
            return wait.released.await()
        } finally {
            synchronized(lock) { waits.remove(wait) }
            kick.trySend(Unit)
        }
    }

    private suspend fun run() {
        while (true) {
            val next = synchronized(lock) { waits.peek()?.dueNanos }
            if (next == null) {
                kick.receive()
                continue
            }
            val left = next - now()
            if (left > 0 && withTimeoutOrNull(millisRoundedUp(left)) { kick.receive() } != null) continue
            release()
        }
    }

    private fun release() {
        val reachedBy = now() + slackNanos
        synchronized(lock) {
            val batch = wakeCount + 1
            var completed = 0
            while (true) {
                val head = waits.peek() ?: break
                if (head.dueNanos > reachedBy) break
                waits.poll().released.complete(batch)
                completed++
            }
            if (completed > 0) wakeCount = batch
        }
    }

    private fun millisRoundedUp(nanos: Long) = (nanos + 999_999) / 1_000_000

    companion object {
        const val SLACK_NANOS = 100_000_000L
    }
}
