package dev.omalauncher.apps

import java.util.concurrent.CancellationException

internal data class ArchiveSubject(
    val packageName: String,
    val personal: Boolean,
    val system: Boolean,
    val archived: Boolean,
) {
    fun eligible(supported: Boolean) = supported && personal && !system && !archived
}

internal class ArchiveEligibility {
    class Plan internal constructor(val generation: Long, val packages: Set<String>) {
        fun read(
            checkActive: () -> Unit = {},
            lookup: (String) -> Boolean,
        ): Map<String, Boolean> =
            packages.associateWith { name ->
                checkActive()
                try {
                    lookup(name)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    false
                }
            }.also { checkActive() }
    }

    class Permit internal constructor(internal val packageName: String, internal val identity: Any)

    private class Known(val allowed: Boolean, val identity: Any = Any())

    private var generation = 0L
    private val known = HashMap<String, Known>()
    private val blocked = HashSet<String>()

    fun packageChanged(packageName: String) {
        generation++
        blocked += packageName
        known.remove(packageName)
    }

    fun listing(full: Boolean) {
        generation++
        if (full) known.clear()
    }

    fun listedFull(pending: Set<String>) {
        blocked.retainAll(pending)
    }

    fun listedPartial(
        fresh: Set<String>,
        pending: Set<String>,
    ) {
        blocked.removeAll(fresh - pending)
    }

    fun plan(
        subjects: Iterable<ArchiveSubject>,
        supported: Boolean,
    ): Plan {
        val eligible = subjects.filter { it.eligible(supported) && it.packageName !in blocked }.mapTo(LinkedHashSet()) { it.packageName }
        known.keys.retainAll(eligible)
        return Plan(++generation, eligible - known.keys)
    }

    fun complete(plan: Plan, results: Map<String, Boolean>): Boolean {
        if (plan.generation != generation || results.keys != plan.packages) return false
        for ((name, allowed) in results) known[name] = Known(allowed)
        generation++
        return true
    }

    fun allowed(subject: ArchiveSubject, supported: Boolean) =
        subject.eligible(supported) && subject.packageName !in blocked && known[subject.packageName]?.allowed == true

    fun permit(subject: ArchiveSubject, supported: Boolean): Permit? =
        known[subject.packageName]?.takeIf { allowed(subject, supported) }?.let { Permit(subject.packageName, it.identity) }

    fun current(permit: Permit, subject: ArchiveSubject, supported: Boolean): Boolean =
        permit.packageName == subject.packageName && known[permit.packageName]?.identity === permit.identity && allowed(subject, supported)

    fun withdraw(permit: Permit): Boolean {
        if (known[permit.packageName]?.identity !== permit.identity) return false
        known[permit.packageName] = Known(false)
        return true
    }

    fun <T> updateRows(
        rows: MutableList<T>,
        supported: Boolean,
        packageName: String? = null,
        subjectOf: (T) -> ArchiveSubject,
        isAllowed: (T) -> Boolean,
        withAllowed: (T, Boolean) -> T,
    ) {
        for (i in rows.indices) {
            val row = rows[i]
            val subject = subjectOf(row)
            if (packageName != null && subject.packageName != packageName) continue
            val allowed = allowed(subject, supported)
            if (isAllowed(row) != allowed) rows[i] = withAllowed(row, allowed)
        }
    }
}
