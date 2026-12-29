package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class DueWait(val dueNanos: Long) {
    val released = CompletableDeferred<Long>()
    var heapIndex = -1
}

internal class DueWaitHeap {
    private val waits = ArrayList<DueWait>()

    val size get() = waits.size

    fun peek(): DueWait? = waits.firstOrNull()

    fun add(wait: DueWait) {
        check(wait.heapIndex == -1)
        wait.heapIndex = waits.size
        waits += wait
        up(wait.heapIndex)
    }

    fun remove(wait: DueWait): Boolean {
        val index = wait.heapIndex
        if (index < 0) return false
        check(waits[index] === wait)
        val last = waits.removeAt(waits.lastIndex)
        wait.heapIndex = -1
        if (index < waits.size) {
            waits[index] = last
            last.heapIndex = index
            if (index > 0 && waits[index].dueNanos < waits[(index - 1) / 2].dueNanos) up(index) else down(index)
        }
        return true
    }

    fun poll(): DueWait? = peek()?.also { remove(it) }

    private fun up(start: Int) {
        var index = start
        while (index > 0) {
            val parent = (index - 1) / 2
            if (waits[parent].dueNanos <= waits[index].dueNanos) return
            swap(parent, index)
            index = parent
        }
    }

    private fun down(start: Int) {
        var index = start
        while (index < waits.size / 2) {
            val left = index * 2 + 1
            val right = left + 1
            val earlier = if (right < waits.size && waits[right].dueNanos < waits[left].dueNanos) right else left
            if (waits[index].dueNanos <= waits[earlier].dueNanos) return
            swap(index, earlier)
            index = earlier
        }
    }

    private fun swap(first: Int, second: Int) {
        val a = waits[first]
        val b = waits[second]
        waits[first] = b
        b.heapIndex = first
        waits[second] = a
        a.heapIndex = second
    }
}

class DueTimer(
    scope: CoroutineScope,
    private val now: () -> Long = System::nanoTime,
    private val slackNanos: Long = SLACK_NANOS,
) {
    private val lock = Any()
    private val waits = DueWaitHeap()
    private val kick = Channel<Unit>(Channel.CONFLATED)
    private var wakeCount = 0L
    private var signalCount = 0L

    init {
        scope.launch { run() }
    }

    val waiting: Int get() = synchronized(lock) { waits.size }

    val wakeups: Long get() = synchronized(lock) { wakeCount }

    internal val signals: Long get() = synchronized(lock) { signalCount }

    private fun headChanged(before: Long?): Boolean {
        if (before == waits.peek()?.dueNanos) return false
        signalCount++
        return true
    }

    suspend fun until(dueNanos: Long): Long {
        val wait = DueWait(dueNanos)
        val added = synchronized(lock) {
            val before = waits.peek()?.dueNanos
            waits.add(wait)
            headChanged(before)
        }
        if (added) kick.trySend(Unit)
        try {
            return wait.released.await()
        } finally {
            val removed = synchronized(lock) {
                val before = waits.peek()?.dueNanos
                waits.remove(wait) && headChanged(before)
            }
            if (removed) kick.trySend(Unit)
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
        val batch = synchronized(lock) {
            if (waits.peek()?.dueNanos?.let { it <= reachedBy } != true) return
            val ready = ArrayList<DueWait>()
            while (true) {
                val head = waits.peek() ?: break
                if (head.dueNanos > reachedBy) break
                ready += checkNotNull(waits.poll())
            }
            if (ready.isEmpty()) return
            ++wakeCount to ready
        }
        for (wait in batch.second) wait.released.complete(batch.first)
    }

    private fun millisRoundedUp(nanos: Long) = nanos / 1_000_000 + if (nanos % 1_000_000 == 0L) 0 else 1

    companion object {
        const val SLACK_NANOS = 100_000_000L
    }
}
