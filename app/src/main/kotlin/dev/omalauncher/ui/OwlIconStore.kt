package dev.omalauncher.ui

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.Snapshot

internal data class OwlIconLook<S : Any>(
    val source: S,
    val accent: Int,
    val size: Int,
)

internal class OwlIconStore<S : Any, V : Any>(
    private val slots: Int = 3,
    private val optionalSlots: Int = 1,
    private val maxPending: Int = 64,
    private val maxOptional: Int = 24,
    private val maxEntries: Int = 96,
    private val maxBytes: Long = 8L * 1024 * 1024,
    private val maxKnown: Int = 1024,
    private val retryMs: Long = 1_000,
    private val cooldownMs: Long = 15_000,
    private val suppressedMs: Long = 30_000,
    private val sizeOf: (V) -> Long,
) {
    class Ticket<S : Any> internal constructor(
        val name: String,
        val look: OwlIconLook<S>,
        var demand: Boolean,
        internal val attempt: Int,
        internal val readyAt: Long,
    )

    private data class Entry<S : Any, V : Any>(val look: OwlIconLook<S>, val value: V)

    private data class Kept<S : Any>(val look: OwlIconLook<S>, val bytes: Long, val demand: Boolean)

    private data class Known<S : Any>(val look: OwlIconLook<S>, val valid: Boolean)

    private data class Failure<S : Any>(val look: OwlIconLook<S>, val until: Long)

    private val cached = mutableStateMapOf<String, Entry<S, V>>()
    private val known = mutableStateMapOf<String, Known<S>>()
    private val recent = LinkedHashMap<String, Kept<S>>()
    private val knownOrder = LinkedHashMap<String, Known<S>>()
    private val cooldown = LinkedHashMap<String, Failure<S>>()
    private val current = HashMap<String, Ticket<S>>()
    private val pending = LinkedHashMap<String, Ticket<S>>()
    private val running = HashSet<Ticket<S>>()
    private var recentPicks = 0
    private var suppressedUntil = 0L
    private val optionalEpoch = mutableIntStateOf(0)
    private var activeSources: Map<String, S>? = null

    @Volatile
    var bytes: Long = 0
        private set

    @Volatile
    var entries: Int = 0
        private set

    fun peek(
        name: String,
        look: OwlIconLook<S>,
    ): V? = cached[name]?.takeIf { it.look.source == look.source }?.value

    fun available(
        name: String,
        look: OwlIconLook<S>,
    ): Boolean {
        optionalEpoch.intValue
        return peek(name, look) != null || known[name]?.let { it.look == look && it.valid } == true
    }

    @Synchronized
    fun offer(
        name: String,
        look: OwlIconLook<S>,
        demand: Boolean,
        now: Long,
    ): Boolean {
        if (activeSources?.let { it[name] != look.source } == true) return false
        val ready = recent[name]
        if (demand && ready != null && ready.look.source == look.source) {
            recent.remove(name)
            recent[name] = ready.copy(demand = true)
        }
        if (ready?.look == look) return false
        if (!demand && (now < suppressedUntil || knownOrder[name]?.let { it.look == look && it.valid } == true)) return false
        val old = current[name]
        if (old?.look == look) {
            if (demand && !old.demand) {
                old.demand = true
                pending.remove(name)?.let { pending[name] = it }
                return true
            }
            return false
        }
        if (!demand && old?.demand == true) return false
        val blocked = cooldown[name]
        if (blocked != null) {
            if (blocked.look == look && now < blocked.until) return false
            cooldown.remove(name)
        }
        if (old != null) forgetPending(name)
        return enqueue(Ticket(name, look, demand, 0, now))
    }

    private fun enqueue(ticket: Ticket<S>): Boolean {
        if (!ticket.demand && pending.values.count { !it.demand } >= maxOptional) return false
        if (pending.size >= maxPending) {
            if (!ticket.demand) return false
            val victim = pending.values.firstOrNull { !it.demand } ?: pending.values.firstOrNull() ?: return false
            forgetPending(victim.name)
        }
        pending[ticket.name] = ticket
        current[ticket.name] = ticket
        return true
    }

    private fun forgetPending(name: String) {
        pending.remove(name)
        current.remove(name)
    }

    @Synchronized
    fun take(now: Long): Ticket<S>? {
        if (running.size >= slots) return null
        val demand =
            if (recentPicks == 7) pending.values.firstOrNull { it.demand && it.readyAt <= now }
            else pending.values.lastOrNull { it.demand && it.readyAt <= now }
        val ticket = demand ?: pending.values.firstOrNull { !it.demand && it.readyAt <= now && now >= suppressedUntil }
            ?.takeIf { running.count { !it.demand } < optionalSlots } ?: return null
        if (demand != null) recentPicks = (recentPicks + 1) % 8
        pending.remove(ticket.name)
        running += ticket
        return ticket
    }

    @Synchronized
    fun nextWake(now: Long): Long? {
        val resume = suppressedUntil.takeIf { it > 0 }?.let { (it - now).coerceAtLeast(1) }
        if (running.size >= slots) return resume
        val optional = running.count { !it.demand } < optionalSlots
        val ticket =
            pending.values
                .filter { it.demand || (optional && now >= suppressedUntil) }
                .minOfOrNull { it.readyAt }
                ?.let { (it - now).coerceAtLeast(1) }
        return if (resume == null) ticket else minOf(resume, ticket ?: resume)
    }

    @Synchronized
    fun resumeOptional(now: Long): Boolean {
        if (suppressedUntil == 0L || now < suppressedUntil) return false
        suppressedUntil = 0L
        optionalEpoch.intValue++
        return true
    }

    @Synchronized
    fun isCurrent(ticket: Ticket<S>): Boolean = current[ticket.name] === ticket

    @Synchronized
    fun finish(
        ticket: Ticket<S>,
        value: V?,
        valid: Boolean,
        now: Long,
    ): Boolean {
        if (!running.remove(ticket) || current[ticket.name] !== ticket) return false
        current.remove(ticket.name)
        if (!valid) return false
        val amount = value?.let(sizeOf)?.coerceAtLeast(0L) ?: 0L
        if (value != null && amount <= maxBytes) {
            cooldown.remove(ticket.name)
            Snapshot.withMutableSnapshot {
                val replaced = recent.remove(ticket.name)
                bytes -= replaced?.bytes ?: 0
                cached[ticket.name] = Entry(ticket.look, value)
                recent[ticket.name] = Kept(ticket.look, amount, ticket.demand || replaced?.demand == true)
                bytes += amount
                remember(ticket.name, Known(ticket.look, true))
                evict(maxBytes)
            }
            return true
        }
        Snapshot.withMutableSnapshot { remember(ticket.name, Known(ticket.look, false)) }
        val retry = ticket.attempt == 0 && (ticket.demand || now >= suppressedUntil)
        if (retry && enqueue(Ticket(ticket.name, ticket.look, ticket.demand, 1, now + retryMs))) return true
        cooldown[ticket.name] = Failure(ticket.look, now + cooldownMs)
        while (cooldown.size > maxKnown) cooldown.remove(cooldown.keys.first())
        return true
    }

    private fun remember(
        name: String,
        status: Known<S>,
    ) {
        known[name] = status
        knownOrder.remove(name)
        knownOrder[name] = status
        while (knownOrder.size > maxKnown) {
            val oldest = knownOrder.keys.first()
            knownOrder.remove(oldest)
            known.remove(oldest)
        }
    }

    private fun evict(limit: Long) {
        while ((bytes > limit || recent.size > maxEntries) && recent.isNotEmpty()) {
            val oldest = recent.entries.firstOrNull { !it.value.demand }?.key ?: recent.keys.first()
            bytes -= recent.remove(oldest)?.bytes ?: 0
            cached.remove(oldest)
        }
        entries = recent.size
    }

    @Synchronized
    fun pauseOptional(now: Long) {
        suppressedUntil = maxOf(suppressedUntil, now + suppressedMs)
        val names = current.values.filterNot { it.demand }.map { it.name }
        names.forEach(::forgetPending)
    }

    @Synchronized
    fun trim(
        limit: Long,
        now: Long,
    ): Long {
        pauseOptional(now)
        val before = bytes
        Snapshot.withMutableSnapshot { evict(limit.coerceIn(0, maxBytes)) }
        return (before - bytes).coerceAtLeast(0L)
    }

    @Synchronized
    fun retain(sources: Map<String, S>) {
        activeSources = sources.toMap()
        val stale = current.values.filter { sources[it.name] != it.look.source }.map { it.name }
        stale.forEach(::forgetPending)
        cooldown.entries.removeAll { (name, value) -> sources[name] != value.look.source }
        Snapshot.withMutableSnapshot {
            val staleCache = recent.entries.filter { (name, value) -> sources[name] != value.look.source }.map { it.key }
            for (name in staleCache) {
                bytes -= recent.remove(name)?.bytes ?: 0
                cached.remove(name)
            }
            entries = recent.size
            val staleKnown = knownOrder.entries.filter { (name, status) -> sources[name] != status.look.source }.map { it.key }
            for (name in staleKnown) {
                known.remove(name)
                knownOrder.remove(name)
            }
        }
    }

    @Synchronized
    fun pendingCount(): Int = pending.size

    @Synchronized
    fun runningCount(): Int = running.size
}
