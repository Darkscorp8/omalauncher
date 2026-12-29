package dev.omalauncher.system

import android.content.ComponentCallbacks2
import kotlin.math.max
import kotlin.math.roundToLong

enum class AccountingAccuracy {
    EXACT,
    ESTIMATED,
    UNKNOWN,
}

enum class PoolRole {
    CACHE,
    LIVE,
    PERSISTENT,
}

enum class ReclaimStage(
    val order: Int,
) {
    STAGE_1_OBSOLETE_AND_UNUSED(1),
    STAGE_2_COLD_ARTIFACTS(2),
    NONE(Int.MAX_VALUE),
}

interface MemoryPool {
    val id: String
    val role: PoolRole
    val accuracy: AccountingAccuracy
    val stage: ReclaimStage

    fun bytes(): Long

    fun entries(): Int

    fun reclaim(
        targetBytes: Long,
        aggressive: Boolean,
    ): Long
}

data class MemoryPoolSnapshot(
    val id: String,
    val role: PoolRole,
    val accuracy: AccountingAccuracy,
    val stage: ReclaimStage,
    val bytes: Long,
    val entries: Int,
    val sharedEntries: Int,
    val borrowers: Int,
)

data class MemoryBudgetSnapshot(
    val totalLimitBytes: Long,
    val headroomBytes: Long,
    val pressureLevel: Int,
    val exactBytes: Long,
    val estimatedBytes: Long,
    val unknownPools: Int,
    val reservedBytes: Long,
    val peakBytes: Long,
    val reclaimCount: Long,
    val reclaimedBytes: Long,
    val throttledAllocations: Long,
    val pools: List<MemoryPoolSnapshot>,
) {
    val accountedBytes: Long get() = exactBytes + estimatedBytes

    companion object {
        val EMPTY =
            MemoryBudgetSnapshot(
                totalLimitBytes = MemoryBudget.DEFAULT_TOTAL_LIMIT_BYTES,
                headroomBytes = MemoryBudget.DEFAULT_HEADROOM_BYTES,
                pressureLevel = 0,
                exactBytes = 0L,
                estimatedBytes = 0L,
                unknownPools = 0,
                reservedBytes = 0L,
                peakBytes = 0L,
                reclaimCount = 0L,
                reclaimedBytes = 0L,
                throttledAllocations = 0L,
                pools = emptyList(),
            )
    }
}

class MemoryBudget(
    val totalLimitBytes: Long = DEFAULT_TOTAL_LIMIT_BYTES,
    val headroomBytes: Long = DEFAULT_HEADROOM_BYTES,
    private val throttleRatio: Double = DEFAULT_THROTTLE_RATIO,
) {
    private class SharedRecord(
        val poolId: String,
        val key: String,
        var bytes: Long,
        val accuracy: AccountingAccuracy,
    ) {
        val borrowers = HashSet<String>()
    }

    private class PendingReservation(
        val id: Long,
        val poolId: String,
        var bytes: Long,
        val priority: WorkPriority,
        val optional: Boolean,
    )

    inner class Reservation internal constructor(
        private val id: Long,
    ) : AutoCloseable {
        fun commit(actualBytes: Long) {
            updateReservation(id, actualBytes)
        }

        override fun close() {
            releaseReservation(id)
        }
    }

    private val lock = Any()
    private val pools = LinkedHashMap<String, MemoryPool>()
    private val shared = LinkedHashMap<Pair<String, String>, SharedRecord>()
    private val reservations = HashMap<Long, PendingReservation>()
    private var nextReservationId = 0L
    private var pressureLevel = 0
    private var peakBytes = 0L
    private var reclaimCount = 0L
    private var reclaimedBytes = 0L
    private var throttledAllocations = 0L

    fun registerPool(pool: MemoryPool) {
        synchronized(lock) {
            pools[pool.id] = pool
            updatePeakLocked()
        }
    }

    fun unregisterPool(id: String) {
        synchronized(lock) {
            pools.remove(id)
        }
    }

    fun acquireShared(
        poolId: String,
        key: String,
        bytes: Long,
        borrower: String,
        accuracy: AccountingAccuracy = AccountingAccuracy.EXACT,
    ) {
        synchronized(lock) {
            val composite = poolId to key
            val record =
                shared.getOrPut(composite) {
                    SharedRecord(poolId, key, max(0L, bytes), accuracy)
                }
            if (bytes > 0L) record.bytes = max(record.bytes, bytes)
            record.borrowers += borrower
            updatePeakLocked()
        }
    }

    fun releaseShared(
        poolId: String,
        key: String,
        borrower: String,
    ): Boolean =
        synchronized(lock) {
            val composite = poolId to key
            val record = shared[composite] ?: return@synchronized false
            record.borrowers.remove(borrower)
            if (record.borrowers.isEmpty()) {
                shared.remove(composite)
                true
            } else {
                false
            }
        }

    fun releaseBorrower(borrower: String): Int =
        synchronized(lock) {
            val removedKeys = ArrayList<Pair<String, String>>()
            for ((composite, record) in shared) {
                record.borrowers.remove(borrower)
                if (record.borrowers.isEmpty()) removedKeys += composite
            }
            for (k in removedKeys) shared.remove(k)
            removedKeys.size
        }

    fun releaseBorrowersWithPrefix(prefix: String): Int =
        synchronized(lock) {
            val removedKeys = ArrayList<Pair<String, String>>()
            for ((composite, record) in shared) {
                record.borrowers.removeAll { it.startsWith(prefix) }
                if (record.borrowers.isEmpty()) removedKeys += composite
            }
            for (k in removedKeys) shared.remove(k)
            removedKeys.size
        }

    fun sharedBytes(poolId: String): Long =
        synchronized(lock) {
            var sum = 0L
            for ((composite, record) in shared) {
                if (composite.first == poolId) sum += record.bytes
            }
            sum
        }

    fun borrowerCount(
        poolId: String,
        key: String,
    ): Int = synchronized(lock) { shared[poolId to key]?.borrowers?.size ?: 0 }

    fun tryReserve(
        poolId: String,
        bytes: Long,
        priority: WorkPriority = WorkPriority.DEFERRABLE,
        optional: Boolean = true,
    ): Reservation? {
        val want = max(0L, bytes)
        synchronized(lock) {
            val effectiveLimit = effectiveLimitLocked(priority, optional)
            if (optional && priority != WorkPriority.INTERACTIVE && pressureLevel >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                throttledAllocations++
                return null
            }
            val currentUsed = totalAccountedLocked()
            val currentReserved = reservations.values.sumOf { it.bytes }
            if (currentUsed + currentReserved + want > effectiveLimit) {
                if (optional) throttledAllocations++
                return null
            }
            val id = ++nextReservationId
            reservations[id] = PendingReservation(id, poolId, want, priority, optional)
            peakBytes = max(peakBytes, currentUsed + currentReserved + want)
            return Reservation(id)
        }
    }

    fun onTrimMemory(level: Int): Long {
        val (target, aggressive) =
            synchronized(lock) {
                pressureLevel = level
                val cacheCap = max(0L, totalLimitBytes - headroomBytes)
                when {
                    level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> 0L to true
                    level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> (cacheCap / 4L) to false
                    level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN -> (cacheCap / 2L) to false
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> 0L to true
                    level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> (cacheCap / 2L) to false
                    else -> cacheCap to false
                }
            }
        return reclaimToTarget(target, aggressive)
    }

    fun onUiVisible() {
        synchronized(lock) {
            if (pressureLevel >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) pressureLevel = 0
        }
    }

    fun resetPressure() {
        synchronized(lock) {
            pressureLevel = 0
        }
    }

    fun reclaimToTarget(
        targetCacheBytes: Long,
        aggressive: Boolean = false,
    ): Long {
        val ordered =
            synchronized(lock) {
                pools.values
                    .filter { it.role == PoolRole.CACHE && it.stage != ReclaimStage.NONE }
                    .sortedBy { it.stage.order }
            }
        var currentCache = cacheBytes()
        if (!aggressive && currentCache <= targetCacheBytes) return 0L
        var freedTotal = 0L
        for (pool in ordered) {
            if (!aggressive && currentCache <= targetCacheBytes) break
            val excess = if (aggressive) pool.bytes() else max(0L, currentCache - targetCacheBytes)
            if (excess <= 0L && !aggressive) continue
            val poolTarget = if (aggressive) 0L else max(0L, pool.bytes() - excess)
            val freed = max(0L, pool.reclaim(poolTarget, aggressive))
            freedTotal += freed
            currentCache = cacheBytes()
        }
        synchronized(lock) {
            if (freedTotal > 0L) {
                reclaimCount++
                reclaimedBytes += freedTotal
            }
            updatePeakLocked()
        }
        return freedTotal
    }

    fun snapshot(): MemoryBudgetSnapshot {
        val poolSnapshots =
            synchronized(lock) {
                val allIds = LinkedHashSet<String>()
                allIds += pools.keys
                for ((composite, _) in shared) allIds += composite.first
                allIds.map { id ->
                    val pool = pools[id]
                    val sharedForPool = shared.entries.filter { it.key.first == id }.map { it.value }
                    val sharedTotal = sharedForPool.sumOf { it.bytes }
                    val poolBytes = pool?.bytes() ?: sharedTotal
                    val poolEntries = pool?.entries() ?: sharedForPool.size
                    val borrowerSet = HashSet<String>()
                    for (r in sharedForPool) borrowerSet += r.borrowers
                    MemoryPoolSnapshot(
                        id = id,
                        role = pool?.role ?: PoolRole.CACHE,
                        accuracy = pool?.accuracy ?: sharedForPool.firstOrNull()?.accuracy ?: AccountingAccuracy.UNKNOWN,
                        stage = pool?.stage ?: ReclaimStage.STAGE_1_OBSOLETE_AND_UNUSED,
                        bytes = poolBytes,
                        entries = poolEntries,
                        sharedEntries = sharedForPool.size,
                        borrowers = borrowerSet.size,
                    )
                }
            }
        return synchronized(lock) {
            var exact = 0L
            var estimated = 0L
            var unknown = 0
            for (p in poolSnapshots) {
                when (p.accuracy) {
                    AccountingAccuracy.EXACT -> exact += p.bytes
                    AccountingAccuracy.ESTIMATED -> estimated += p.bytes
                    AccountingAccuracy.UNKNOWN -> unknown++
                }
            }
            val reserved = reservations.values.sumOf { it.bytes }
            peakBytes = max(peakBytes, exact + estimated + reserved)
            MemoryBudgetSnapshot(
                totalLimitBytes = totalLimitBytes,
                headroomBytes = headroomBytes,
                pressureLevel = pressureLevel,
                exactBytes = exact,
                estimatedBytes = estimated,
                unknownPools = unknown,
                reservedBytes = reserved,
                peakBytes = peakBytes,
                reclaimCount = reclaimCount,
                reclaimedBytes = reclaimedBytes,
                throttledAllocations = throttledAllocations,
                pools = poolSnapshots,
            )
        }
    }

    private fun cacheBytes(): Long {
        val snapshot = synchronized(lock) { pools.values.filter { it.role == PoolRole.CACHE }.toList() }
        return snapshot.sumOf { it.bytes() }
    }

    private fun effectiveLimitLocked(
        priority: WorkPriority,
        optional: Boolean,
    ): Long {
        if (!optional || priority == WorkPriority.INTERACTIVE) return totalLimitBytes
        val nonHeadroom = max(0L, totalLimitBytes - headroomBytes)
        return (nonHeadroom * throttleRatio).roundToLong()
    }

    private fun totalAccountedLocked(): Long {
        var total = 0L
        val poolIds = HashSet<String>()
        for (pool in pools.values) {
            poolIds += pool.id
            if (pool.accuracy != AccountingAccuracy.UNKNOWN) total += pool.bytes()
        }
        for ((composite, record) in shared) {
            if (composite.first !in poolIds && record.accuracy != AccountingAccuracy.UNKNOWN) {
                total += record.bytes
            }
        }
        return total
    }

    private fun updatePeakLocked() {
        val current = totalAccountedLocked() + reservations.values.sumOf { it.bytes }
        peakBytes = max(peakBytes, current)
    }

    private fun updateReservation(
        id: Long,
        actualBytes: Long,
    ) {
        synchronized(lock) {
            val r = reservations[id] ?: return
            r.bytes = max(0L, actualBytes)
            updatePeakLocked()
        }
    }

    private fun releaseReservation(id: Long) {
        synchronized(lock) {
            reservations.remove(id)
        }
    }

    companion object {
        const val DEFAULT_TOTAL_LIMIT_BYTES = 96L * 1024 * 1024
        const val DEFAULT_HEADROOM_BYTES = 16L * 1024 * 1024
        const val DEFAULT_THROTTLE_RATIO = 0.85
    }
}
