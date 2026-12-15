package dev.omalauncher.system

import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

enum class WorkPriority { INTERACTIVE, NEARBY, DEFERRABLE }

class AdmissionRefused(admission: String) : IllegalStateException("$admission has too much deferrable work queued")

data class AdmissionStats(
    val name: String,
    val slots: Int,
    val reserved: Int,
    val active: Int,
    val waiting: Map<WorkPriority, Int>,
    val admitted: Long,
    val refused: Long,
    val cancelled: Long,
    val queuedNanos: Long,
    val longestQueueNanos: Long,
)

class WorkPriorityContext(
    val priority: WorkPriority,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<WorkPriorityContext>
}

suspend fun currentWorkPriority(): WorkPriority = coroutineContext[WorkPriorityContext]?.priority ?: WorkPriority.NEARBY

private class AdmissionHold(
    val admission: String,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AdmissionHold>
}

class Admission(
    val name: String,
    private val slots: Int,
    private val reserved: Int,
    private val maxDeferred: Int,
    private val agingNanos: Long,
    private val clock: () -> Long = System::nanoTime,
    private val deferrableCap: () -> Int = { slots - reserved },
) {
    init {
        require(slots > 0 && reserved in 0 until slots)
        require(maxDeferred >= 0 && agingNanos > 0)
    }

    private class Waiter(
        val priority: WorkPriority,
        val since: Long,
        val cont: CancellableContinuation<Unit>,
    )

    private val lock = Any()
    private val waiting = ArrayList<Waiter>()
    private var active = 0
    private var admitted = 0L
    private var refused = 0L
    private var cancelled = 0L
    private var queuedNanos = 0L
    private var longestQueueNanos = 0L

    suspend fun <T> run(
        priority: WorkPriority,
        block: suspend () -> T,
    ): T {
        coroutineContext[AdmissionHold]?.let { error("$name: work holding ${it.admission} cannot wait for this admission") }
        acquire(priority)
        try {
            return withContext(AdmissionHold(name)) { block() }
        } finally {
            release()
        }
    }

    fun stats(): AdmissionStats =
        synchronized(lock) {
            AdmissionStats(
                name = name,
                slots = slots,
                reserved = reserved,
                active = active,
                waiting = WorkPriority.entries.associateWith { p -> waiting.count { it.priority == p } },
                admitted = admitted,
                refused = refused,
                cancelled = cancelled,
                queuedNanos = queuedNanos,
                longestQueueNanos = longestQueueNanos,
            )
        }

    private suspend fun acquire(priority: WorkPriority) =
        suspendCancellableCoroutine<Unit> { cont ->
            val waiter = Waiter(priority, clock(), cont)
            cont.invokeOnCancellation { cancel(waiter) }
            val granted =
                synchronized(lock) {
                    if (priority == WorkPriority.DEFERRABLE && active >= limitFor(WorkPriority.DEFERRABLE.ordinal) &&
                        waiting.count { it.priority == WorkPriority.DEFERRABLE } >= maxDeferred
                    ) {
                        refused++
                        throw AdmissionRefused(name)
                    }
                    waiting += waiter
                    grantReady(clock())
                }
            granted.forEach(::wake)
        }

    private fun release() {
        val granted =
            synchronized(lock) {
                active--
                grantReady(clock())
            }
        granted.forEach(::wake)
    }

    fun nudge() {
        val granted = synchronized(lock) { grantReady(clock()) }
        granted.forEach(::wake)
    }

    private fun wake(waiter: Waiter) {
        waiter.cont.resume(Unit) { _, _, _ -> release() }
    }

    private fun cancel(waiter: Waiter) {
        synchronized(lock) {
            if (waiting.remove(waiter)) cancelled++
        }
    }

    private fun grantReady(now: Long): List<Waiter> {
        val granted = ArrayList<Waiter>()
        while (true) {
            val next = nextEligible(now) ?: break
            waiting.remove(next)
            active++
            admitted++
            val queued = now - next.since
            queuedNanos += queued
            longestQueueNanos = maxOf(longestQueueNanos, queued)
            granted += next
        }
        return granted
    }

    private fun nextEligible(now: Long): Waiter? {
        var best: Waiter? = null
        var bestRank = Int.MAX_VALUE
        for (waiter in waiting) {
            val rank = rank(waiter, now)
            if (rank < bestRank && active < limitFor(rank)) {
                best = waiter
                bestRank = rank
            }
        }
        return best
    }

    private fun rank(
        waiter: Waiter,
        now: Long,
    ): Int {
        val steps = minOf((now - waiter.since) / agingNanos, WorkPriority.entries.size.toLong()).toInt()
        return maxOf(0, waiter.priority.ordinal - steps)
    }

    private fun limitFor(rank: Int) =
        if (rank == WorkPriority.DEFERRABLE.ordinal) {
            deferrableCap().coerceIn(1, (slots - reserved).coerceAtLeast(1))
        } else {
            slots
        }
}
