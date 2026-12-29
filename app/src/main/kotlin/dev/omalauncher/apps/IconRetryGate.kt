package dev.omalauncher.apps

internal class IconRetryGate(
    private val retryMs: Long = 1_000,
    private val cooldownMs: Long = 15_000,
) {
    private class Failure(val hadDemand: Boolean, val readyAt: Long, var automatic: Boolean)
    private val failures = HashMap<String, Failure>()

    fun allowed(key: String, now: Long): Boolean {
        val failure = failures[key] ?: return true
        return !failure.hadDemand || now >= failure.readyAt
    }

    fun requested(key: String) {
        failures[key]?.automatic = false
    }

    fun failed(key: String, demand: Boolean, now: Long) {
        val hadDemand = failures[key]?.hadDemand == true
        val retry = demand && !hadDemand
        failures[key] = Failure(hadDemand || demand, now + if (retry) retryMs else cooldownMs, retry)
    }

    fun nextAutomatic(): Long? = failures.values.filter { it.automatic }.minOfOrNull { it.readyAt }

    fun due(now: Long): List<String> = buildList {
        for ((key, failure) in failures) {
            if (failure.automatic && now >= failure.readyAt) {
                failure.automatic = false
                add(key)
            }
        }
    }

    fun demanded(keys: Set<String>? = null): Set<String> =
        failures.entries.filter { it.value.hadDemand && (keys == null || it.key in keys) }.mapTo(LinkedHashSet()) { it.key }

    fun clear(key: String) { failures.remove(key) }

    fun clear() = failures.clear()
}
