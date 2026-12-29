package dev.omalauncher.widgets.runtime

internal class ImageDemandGate(
    private val retryMillis: Long = 1_000L,
    private val maxPending: Int = 192,
    private val maxFailures: Int = 192,
) {
    class Ticket internal constructor(val source: String)

    private val active = HashMap<String, Ticket>()
    private val retryAfter = LinkedHashMap<String, Long>(16, 0.75f, true)

    @Synchronized
    fun begin(source: String, now: Long, recheck: Boolean = false): Ticket? {
        if (source in active || active.size >= maxPending || !recheck && now < (retryAfter[source] ?: Long.MIN_VALUE)) return null
        return Ticket(source).also { active[source] = it }
    }

    @Synchronized
    fun pending(source: String) = source in active

    @Synchronized
    fun complete(ticket: Ticket, succeeded: Boolean, needsLarger: Boolean, trackFailure: Boolean, now: Long): Boolean {
        val source = ticket.source
        if (active[source] !== ticket) return false
        active.remove(source)
        if (!succeeded && trackFailure && maxFailures > 0) {
            retryAfter[source] = now + retryMillis
            while (retryAfter.size > maxFailures) {
                val it = retryAfter.entries.iterator()
                it.next()
                it.remove()
            }
        } else {
            retryAfter.remove(source)
        }
        return succeeded && needsLarger
    }

    @Synchronized
    fun finish(ticket: Ticket) {
        val source = ticket.source
        if (active[source] !== ticket) return
        active.remove(source)
        retryAfter.remove(source)
    }

    @Synchronized
    fun forget(source: String) {
        active.remove(source)
        retryAfter.remove(source)
    }

    @Synchronized
    fun clear() {
        active.clear()
        retryAfter.clear()
    }
}
