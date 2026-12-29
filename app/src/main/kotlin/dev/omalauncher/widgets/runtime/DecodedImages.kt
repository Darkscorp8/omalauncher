package dev.omalauncher.widgets.runtime

import dev.omalauncher.apps.IconBudget
import dev.omalauncher.system.AccountingAccuracy
import dev.omalauncher.system.Admission
import dev.omalauncher.system.AdmissionRefused
import dev.omalauncher.system.MemoryBudget
import dev.omalauncher.system.MemoryPool
import dev.omalauncher.system.PoolRole
import dev.omalauncher.system.ReclaimStage
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.system.traced
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

internal const val IMAGE_BUDGET_BYTES = 48L * 1024 * 1024

private const val AGING_NANOS = 5_000_000_000L
private const val FAILED_DECODE_LIMIT = 256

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
    private val memoryBudget: MemoryBudget? = null,
    private val failedLimit: Int = FAILED_DECODE_LIMIT,
) {
    private val lock = Any()
    private val entries = HashMap<String, Cached<T>>()
    private val failed = LinkedHashMap<String, Cached<T>>(16, 0.75f, true)
    private val pending = HashMap<String, Deferred<Cached<T>>>()
    private val holds = HashMap<String, Int>()
    private val stale = HashSet<String>()
    private val budget = IconBudget()
    private var decodes = 0L
    private var joins = 0L
    private var hits = 0L
    private var refused = 0L
    private var peakBytes = 0L

    init {
        require(failedLimit >= 0)
        memoryBudget?.registerPool(
            object : MemoryPool {
                override val id = "widget-images"
                override val role = PoolRole.CACHE
                override val accuracy = AccountingAccuracy.EXACT
                override val stage = ReclaimStage.STAGE_1_OBSOLETE_AND_UNUSED

                override fun bytes(): Long = synchronized(lock) { budget.total }

                override fun entries(): Int = synchronized(lock) { entries.size + failed.size }

                override fun reclaim(
                    targetBytes: Long,
                    aggressive: Boolean,
                ): Long =
                    synchronized(lock) {
                        val before = budget.total
                        trim(if (aggressive) 0L else targetBytes)
                        failed.clear()
                        (before - budget.total).coerceAtLeast(0L)
                    }
            },
        )
    }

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
                failed[key]?.let {
                    hits++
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
            entries[key]?.also { touch(key, it) } ?: failed[key]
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
        synchronized(lock) {
            trim(0L)
            failed.clear()
        }
    }

    fun stats(): DecodedStats =
        synchronized(lock) {
            DecodedStats(decodes, joins, hits, refused, entries.size + failed.size, budget.total, peakBytes)
        }

    private fun start(
        key: String,
        priority: WorkPriority,
        make: suspend () -> Decoded<T>?,
    ): Deferred<Cached<T>> =
        scope.async {
            val reservation =
                if (memoryBudget != null && priority != WorkPriority.INTERACTIVE) {
                    memoryBudget.tryReserve("widget-images", 0L, priority, optional = true)
                        ?: run {
                            synchronized(lock) {
                                pending.remove(key)
                                refused++
                            }
                            throw AdmissionRefused("widget-images")
                        }
                } else {
                    null
                }
            val cached =
                try {
                    admission.run(priority) { traced("image.decode") { make() } }.let { Cached(it?.value, it?.bytes ?: 0L) }
                } catch (failure: Throwable) {
                    synchronized(lock) {
                        pending.remove(key)
                        if (failure is AdmissionRefused) refused++
                    }
                    throw failure
                } finally {
                    reservation?.close()
                }
            synchronized(lock) {
                pending.remove(key)
                if (cached.value != null) {
                    entries[key] = cached
                    budget.touch(key, cached.bytes)
                    peakBytes = maxOf(peakBytes, budget.total)
                } else if (failedLimit > 0) {
                    failed[key] = cached
                    while (failed.size > failedLimit) {
                        val oldest = failed.keys.iterator()
                        oldest.next()
                        oldest.remove()
                    }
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
        failed.remove(key)
        budget.remove(key)
    }

    private fun trim(limit: Long) {
        for (key in budget.evictions(limit, holds.keys)) drop(key)
    }
}
