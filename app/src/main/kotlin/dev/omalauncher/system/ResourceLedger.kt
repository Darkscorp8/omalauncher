package dev.omalauncher.system

import kotlinx.coroutines.CancellationException
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class Owner(
    val id: String,
    val generation: Long,
) {
    companion object {
        val SHARED = Owner("shared", 0)
    }
}

class RetiredOwnerException(
    owner: Owner,
) : CancellationException("${owner.id} was stopped; its resources are not opened again")

enum class ResourceKind(
    val grace: Duration,
) {
    SOURCE(5.seconds),
    STREAM_PROCESS(10.seconds),
    TERMINAL(30.seconds),
}

data class Producer(
    val kind: ResourceKind,
    val owner: Owner,
    val claimants: Int,
)

data class Overdue(
    val kind: ResourceKind,
    val owner: Owner,
    val unclaimedNanos: Long,
)

data class ResourceSnapshot(
    val open: Map<ResourceKind, Int>,
    val owners: Map<Owner, Int>,
    val shared: List<Producer>,
    val acquired: Long,
    val released: Long,
    val overdueCount: Int,
    val overdue: List<Overdue>,
)

class ResourceLedger(
    private val clock: () -> Long = System::nanoTime,
) {
    private class Record(
        val kind: ResourceKind,
        var owner: Owner,
    ) {
        var claimants = 1
        var counted = false
        var unclaimedAt: Long? = null
    }

    private val records = HashMap<Long, Record>()
    private val retired = HashMap<String, Long>()
    private val generations = AtomicLong()
    private var nextId = 0L
    private var acquired = 0L
    private var released = 0L

    fun owner(id: String): Owner = Owner(id, generations.incrementAndGet())

    fun open(
        kind: ResourceKind,
        owner: Owner,
    ): Lease {
        val id =
            synchronized(this) {
                if (retiredAt(owner)) throw RetiredOwnerException(owner)
                val id = nextId++
                records[id] = Record(kind, owner)
                acquired++
                id
            }
        return Lease(this, id)
    }

    fun retire(owner: Owner) {
        synchronized(this) {
            retired.merge(owner.id, owner.generation) { a, b -> maxOf(a, b) }
            val now = clock()
            records.values.filter { it.owner == owner }.forEach { it.unclaim(now) }
        }
    }

    fun snapshot(): ResourceSnapshot =
        synchronized(this) {
            val now = clock()
            val overdue =
                records.values.mapNotNull { r ->
                    val since = r.unclaimedAt ?: return@mapNotNull null
                    (now - since).takeIf { it > r.kind.grace.inWholeNanoseconds }?.let { Overdue(r.kind, r.owner, it) }
                }
            ResourceSnapshot(
                open = ResourceKind.entries.associateWith { kind -> records.values.count { it.kind == kind } },
                owners = records.values.groupingBy { it.owner }.eachCount(),
                shared = records.values.filter { it.counted }.take(MAX_EXAMPLES).map { Producer(it.kind, it.owner, it.claimants) },
                acquired = acquired,
                released = released,
                overdueCount = overdue.size,
                overdue = overdue.sortedByDescending { it.unclaimedNanos }.take(MAX_EXAMPLES),
            )
        }

    internal fun release(id: Long) {
        synchronized(this) {
            if (records.remove(id) != null) released++
        }
    }

    internal fun claimants(
        id: Long,
        count: Int,
    ) {
        synchronized(this) {
            val r = records[id] ?: return
            r.counted = true
            if (count == 0) {
                r.unclaim(clock())
            } else {
                r.claimants = count
                r.unclaimedAt = null
            }
        }
    }

    internal fun transfer(
        id: Long,
        to: Owner,
    ) {
        synchronized(this) {
            records[id]?.owner = to
        }
    }

    private fun retiredAt(owner: Owner) = retired[owner.id]?.let { owner.generation <= it } == true

    private fun Record.unclaim(now: Long) {
        claimants = 0
        unclaimedAt = unclaimedAt ?: now
    }

    companion object {
        const val MAX_EXAMPLES = 8
    }
}

class Lease internal constructor(
    private val ledger: ResourceLedger,
    private val id: Long,
) : AutoCloseable {
    override fun close() = ledger.release(id)

    fun claimants(count: Int) = ledger.claimants(id, count)

    fun transfer(to: Owner) = ledger.transfer(id, to)
}
