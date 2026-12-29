package dev.omalauncher.apps

internal class IconWorkQueue<T>(
    private val slots: Int = 4,
    private val prefetchSlots: Int = 2,
    private val maxPrefetch: Int = 48,
) {
    class Ticket<T>(val key: String, val value: T, var demand: Boolean)

    private val current = LinkedHashMap<String, Ticket<T>>()
    private val waiting = LinkedHashMap<String, Ticket<T>>()
    private val running = HashSet<Ticket<T>>()
    private var recentPicks = 0

    fun promote(key: String): Boolean {
        val ticket = current[key] ?: return false
        ticket.demand = true
        waiting.remove(key)?.let { waiting[key] = it }
        return true
    }

    fun offer(key: String, value: T, demand: Boolean): Boolean {
        if (key in current) {
            if (demand) promote(key)
            return true
        }
        if (!demand && current.values.count { !it.demand } >= maxPrefetch) return false
        val ticket = Ticket(key, value, demand)
        current[key] = ticket
        waiting[key] = ticket
        return true
    }

    fun take(): Ticket<T>? {
        if (running.size >= slots) return null
        val demand = if (recentPicks == 7) waiting.values.firstOrNull { it.demand } else waiting.values.lastOrNull { it.demand }
        val ticket = demand ?: if (running.size < prefetchSlots) waiting.values.firstOrNull() else null
        ticket ?: return null
        if (demand != null) recentPicks = (recentPicks + 1) % 8
        waiting.remove(ticket.key)
        running.add(ticket)
        return ticket
    }

    fun rendered(ticket: Ticket<T>): Boolean {
        running.remove(ticket)
        return current[ticket.key] === ticket
    }

    fun isCurrent(ticket: Ticket<T>) = current[ticket.key] === ticket

    fun publish(ticket: Ticket<T>): Boolean {
        if (current[ticket.key] !== ticket) return false
        current.remove(ticket.key)
        return true
    }

    fun invalidate(keys: Set<String>? = null): Set<String> {
        val demands = LinkedHashSet<String>()
        val iterator = current.iterator()
        while (iterator.hasNext()) {
            val (key, ticket) = iterator.next()
            if (keys != null && key !in keys) continue
            if (ticket.demand) demands += key
            waiting.remove(key)
            iterator.remove()
        }
        return demands
    }

    fun cancelPrefetch() {
        invalidate(current.values.filterNot { it.demand }.mapTo(HashSet()) { it.key })
    }
}
