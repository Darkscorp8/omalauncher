package dev.omalauncher.widgets.runtime

import dev.omalauncher.apps.IconBudget
import dev.omalauncher.system.Admission
import dev.omalauncher.system.AdmissionRefused
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.system.traced
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

internal const val IMAGE_BUDGET_BYTES = 48L * 1024 * 1024

private const val AGING_NANOS = 5_000_000_000L

internal class Decoded<T : Any>(
    val value: T,
    val bytes: Long,
)

internal class Cached<T : Any>(
    val value: T?,
    val bytes: Long,
)

internal data class DecodedStats(
    val decodes: Long,
    val joins: Long,
    val hits: Long,
    val refused: Long,
    val entries: Int,
    val retainedBytes: Long,
    val peakBytes: Long,
)

internal class DecodedImages<T : Any>(
    private val budgetBytes: Long = IMAGE_BUDGET_BYTES,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val admission: Admission =
        Admission(name = "image-decodes", slots = 2, reserved = 1, maxDeferred = 16, agingNanos = AGING_NANOS),
) {
    private val lock = Any()
    private val entries = HashMap<String, Cached<T>>()
    private val pending = HashMap<String, Deferred<Cached<T>>>()
    private val holds = HashMap<String, Int>()
    private val stale = HashSet<String>()
    private val budget = IconBudget()
    private var decodes = 0L
    private var joins = 0L
    private var hits = 0L
    private var refused = 0L
    private var peakBytes = 0L

    suspend fun load(
        key: String,
        priority: WorkPriority,
        make: suspend () -> Decoded<T>?,
    ): T? {
        val job =
            synchronized(lock) {
                entries[key]?.let {
                    hits++
                    touch(key, it)
                    return it.value
                }
                pending[key]?.also { joins++ } ?: start(key, priority, make).also {
                    pending[key] = it
                    decodes++
                }
            }
        return job.await().value
    }

    fun peek(key: String): Cached<T>? =
        synchronized(lock) {
            entries[key]?.also { touch(key, it) }
        }

    fun hold(key: String) {
        synchronized(lock) {
            holds[key] = (holds[key] ?: 0) + 1
            entries[key]?.let { touch(key, it) }
        }
    }

    fun release(
        key: String,
        obsolete: Boolean,
    ) {
        synchronized(lock) {
            val left = (holds[key] ?: return) - 1
            if (left > 0) {
                holds[key] = left
                if (obsolete) stale += key
                return
            }
            holds.remove(key)
            if (obsolete || key in stale) {
                stale -= key
                drop(key)
            } else {
                trim(budgetBytes)
            }
        }
    }

    fun discard(key: String) {
        synchronized(lock) {
            if (key in holds) stale += key else drop(key)
        }
    }

    fun trimMemory() {
        synchronized(lock) { trim(0L) }
    }

    fun stats(): DecodedStats =
        synchronized(lock) {
            DecodedStats(decodes, joins, hits, refused, entries.size, budget.total, peakBytes)
        }

    private fun start(
        key: String,
        priority: WorkPriority,
        make: suspend () -> Decoded<T>?,
    ): Deferred<Cached<T>> =
        scope.async {
            val cached =
                try {
                    admission.run(priority) { traced("image.decode") { make() } }.let { Cached(it?.value, it?.bytes ?: 0L) }
                } catch (failure: Throwable) {
                    synchronized(lock) {
                        pending.remove(key)
                        if (failure is AdmissionRefused) refused++
                    }
                    throw failure
                }
            synchronized(lock) {
                pending.remove(key)
                entries[key] = cached
                if (cached.value != null) {
                    budget.touch(key, cached.bytes)
                    peakBytes = maxOf(peakBytes, budget.total)
                }
                trim(budgetBytes)
            }
            cached
        }

    private fun touch(
        key: String,
        cached: Cached<T>,
    ) {
        if (cached.value != null) budget.touch(key, cached.bytes)
    }

    private fun drop(key: String) {
        entries.remove(key)
        budget.remove(key)
    }

    private fun trim(limit: Long) {
        for (key in budget.evictions(limit, holds.keys)) drop(key)
    }
}
