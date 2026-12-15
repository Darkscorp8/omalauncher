package dev.omalauncher.net

import android.util.Log
import dev.omalauncher.system.Admission
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.widgets.runtime.ConnectivitySnapshot
import dev.omalauncher.widgets.runtime.ConnectivityState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

enum class TrafficCategory(
    val wire: String,
) {
    WIDGETS("widgets"),
    AGENTS("agents"),
    UPDATES("updates"),
    ;

    companion object {
        fun of(wire: String?): TrafficCategory? = entries.firstOrNull { it.wire == wire }
    }
}

enum class TrafficMode(
    val wire: String,
) {
    UNRESTRICTED("unrestricted"),
    UNMETERED_ONLY("unmetered"),
    WIFI_ONLY("wifi"),
    ;

    companion object {
        fun of(wire: String?): TrafficMode = entries.firstOrNull { it.wire == wire } ?: UNRESTRICTED
    }
}

enum class BudgetResetPeriod(
    val wire: String,
) {
    DAILY("daily"),
    WEEKLY("weekly"),
    MONTHLY("monthly"),
    ;

    companion object {
        fun of(wire: String?): BudgetResetPeriod = entries.firstOrNull { it.wire == wire } ?: MONTHLY
    }
}

data class CategoryPolicy(
    val mode: TrafficMode = TrafficMode.UNRESTRICTED,
    val warnBytes: Long? = null,
    val capBytes: Long? = null,
    val resetPeriod: BudgetResetPeriod = BudgetResetPeriod.MONTHLY,
)

data class TrafficPolicyConfig(
    val categories: Map<TrafficCategory, CategoryPolicy> = TrafficCategory.entries.associateWith { CategoryPolicy() },
    val sourceOverrides: Map<String, TrafficMode> = emptyMap(),
    val allowUnknownOnRestricted: Boolean = false,
) {
    fun policyFor(category: TrafficCategory): CategoryPolicy = categories[category] ?: CategoryPolicy()

    fun effectiveMode(
        category: TrafficCategory,
        sourceKey: String? = null,
    ): TrafficMode = sourceKey?.let { sourceOverrides[it] } ?: policyFor(category).mode
}

enum class DeferReason(
    val wire: String,
) {
    OFFLINE("offline"),
    UNKNOWN_NETWORK("unknown_network"),
    METERED_NETWORK("metered_network"),
    NOT_WIFI("not_wifi"),
    CAP_REACHED("cap_reached"),
}

enum class NextOpportunity(
    val wire: String,
) {
    WHEN_ONLINE("when_online"),
    WHEN_UNMETERED("when_unmetered"),
    WHEN_WIFI("when_wifi"),
    NEXT_BUDGET_RESET("next_budget_reset"),
    MANUAL_OVERRIDE("manual_override"),
}

sealed interface TrafficDecision {
    data class Allowed(
        val warningExceeded: Boolean = false,
    ) : TrafficDecision

    data class Deferred(
        val reason: DeferReason,
        val nextOpportunity: NextOpportunity,
    ) : TrafficDecision
}

data class CategoryUsage(
    val usedBytes: Long = 0L,
    val periodStartMs: Long = 0L,
    val requests: Long = 0L,
    val sharedAvoidedRequests: Long = 0L,
    val sharedAvoidedBytes: Long = 0L,
)

data class DeferredTransfer(
    val id: String,
    val category: TrafficCategory,
    val label: String,
    val sourceKey: String?,
    val reason: DeferReason,
    val nextOpportunity: NextOpportunity,
    val createdAtMs: Long,
)

object TrafficUnits {
    const val KIB = 1_024L
    const val MIB = 1_048_576L
    const val GIB = 1_073_741_824L
    const val WIDGET_HTTP_OVERSHOOT_BOUND_BYTES = 2L * MIB

    fun formatBytes(bytes: Long): String {
        val safe = maxOf(0L, bytes)
        return when {
            safe >= GIB -> String.format(java.util.Locale.US, "%.2f GiB", safe.toDouble() / GIB)
            safe >= MIB -> String.format(java.util.Locale.US, "%.1f MiB", safe.toDouble() / MIB)
            safe >= KIB -> String.format(java.util.Locale.US, "%.1f KiB", safe.toDouble() / KIB)
            else -> "$safe B"
        }
    }
}

class TrafficPolicyStore(
    private val file: File,
) {
    private val lock = Any()
    private val state = MutableStateFlow(read())
    val config: StateFlow<TrafficPolicyConfig> = state.asStateFlow()

    fun snapshot(): TrafficPolicyConfig = state.value

    fun update(transform: (TrafficPolicyConfig) -> TrafficPolicyConfig) {
        val next =
            synchronized(lock) {
                val updated = transform(state.value)
                state.value = updated
                save(updated)
                updated
            }
        state.value = next
    }

    fun setCategoryPolicy(
        category: TrafficCategory,
        policy: CategoryPolicy,
    ) {
        update { cur ->
            val sanitized =
                policy.copy(
                    warnBytes = policy.warnBytes?.takeIf { it > 0L },
                    capBytes = policy.capBytes?.takeIf { it > 0L },
                )
            cur.copy(categories = cur.categories + (category to sanitized))
        }
    }

    fun setSourceOverride(
        sourceKey: String,
        mode: TrafficMode?,
    ) {
        val key = sourceKey.trim()
        if (key.isEmpty()) return
        update { cur ->
            val next = if (mode == null) cur.sourceOverrides - key else cur.sourceOverrides + (key to mode)
            cur.copy(sourceOverrides = next)
        }
    }

    fun clearSourceOverrides() {
        update { it.copy(sourceOverrides = emptyMap()) }
    }

    fun setAllowUnknownOnRestricted(allow: Boolean) {
        update { it.copy(allowUnknownOnRestricted = allow) }
    }

    fun reload() {
        synchronized(lock) {
            state.value = read()
        }
    }

    private fun read(): TrafficPolicyConfig {
        val data = runCatching { Versioned.readFile(file, VERSION) }.getOrNull() ?: return TrafficPolicyConfig()
        val catsObj = data.optJSONObject(CATEGORIES)
        val categories =
            TrafficCategory.entries.associateWith { cat ->
                val o = catsObj?.optJSONObject(cat.wire)
                if (o == null) {
                    CategoryPolicy()
                } else {
                    CategoryPolicy(
                        mode = TrafficMode.of(o.optString(MODE, null)),
                        warnBytes = if (o.has(WARN_BYTES) && !o.isNull(WARN_BYTES)) o.optLong(WARN_BYTES).takeIf { it > 0L } else null,
                        capBytes = if (o.has(CAP_BYTES) && !o.isNull(CAP_BYTES)) o.optLong(CAP_BYTES).takeIf { it > 0L } else null,
                        resetPeriod = BudgetResetPeriod.of(o.optString(RESET_PERIOD, null)),
                    )
                }
            }
        val overridesObj = data.optJSONObject(OVERRIDES)
        val overrides = LinkedHashMap<String, TrafficMode>()
        if (overridesObj != null) {
            for (k in overridesObj.keys()) {
                val mode = overridesObj.optString(k, null) ?: continue
                overrides[k] = TrafficMode.of(mode)
            }
        }
        return TrafficPolicyConfig(
            categories = categories,
            sourceOverrides = overrides,
            allowUnknownOnRestricted = data.optBoolean(ALLOW_UNKNOWN, false),
        )
    }

    private fun save(cfg: TrafficPolicyConfig) {
        val catsObj = JSONObject()
        for (cat in TrafficCategory.entries) {
            val p = cfg.policyFor(cat)
            catsObj.put(
                cat.wire,
                JSONObject()
                    .put(MODE, p.mode.wire)
                    .put(WARN_BYTES, p.warnBytes ?: JSONObject.NULL)
                    .put(CAP_BYTES, p.capBytes ?: JSONObject.NULL)
                    .put(RESET_PERIOD, p.resetPeriod.wire),
            )
        }
        val overridesObj = JSONObject()
        for ((k, v) in cfg.sourceOverrides.toSortedMap()) {
            overridesObj.put(k, v.wire)
        }
        val data =
            JSONObject()
                .put(CATEGORIES, catsObj)
                .put(OVERRIDES, overridesObj)
                .put(ALLOW_UNKNOWN, cfg.allowUnknownOnRestricted)
        runCatching { Versioned.writeFile(file, VERSION, data) }
            .onFailure { Log.w(TAG, "cannot save traffic policy", it) }
    }

    companion object {
        const val VERSION = 1
        const val FILE_NAME = "traffic-policy.json"
        private const val CATEGORIES = "categories"
        private const val MODE = "mode"
        private const val WARN_BYTES = "warnBytes"
        private const val CAP_BYTES = "capBytes"
        private const val RESET_PERIOD = "resetPeriod"
        private const val OVERRIDES = "sourceOverrides"
        private const val ALLOW_UNKNOWN = "allowUnknownOnRestricted"
        private const val TAG = "traffic-policy"
    }
}

class TrafficUsageStore(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) {
    private val lock = Any()
    private val usage = HashMap<TrafficCategory, CategoryUsage>(read())
    private val state = MutableStateFlow(usage.toMap())
    val usageFlow: StateFlow<Map<TrafficCategory, CategoryUsage>> = state.asStateFlow()

    fun snapshot(
        category: TrafficCategory,
        period: BudgetResetPeriod,
    ): CategoryUsage =
        synchronized(lock) {
            ensureCurrentPeriodLocked(category, period, clock())
        }

    fun snapshotAll(policies: TrafficPolicyConfig): Map<TrafficCategory, CategoryUsage> =
        synchronized(lock) {
            val now = clock()
            var changed = false
            for (cat in TrafficCategory.entries) {
                val period = policies.policyFor(cat).resetPeriod
                val prev = usage[cat]
                val cur = ensureCurrentPeriodLocked(cat, period, now)
                if (prev != cur) changed = true
            }
            if (changed) {
                saveLocked()
                state.value = usage.toMap()
            }
            usage.toMap()
        }

    fun recordBytes(
        category: TrafficCategory,
        bytes: Long,
        period: BudgetResetPeriod,
    ) {
        if (bytes < 0L) return
        synchronized(lock) {
            val cur = ensureCurrentPeriodLocked(category, period, clock())
            usage[category] =
                cur.copy(
                    usedBytes = cur.usedBytes + bytes,
                    requests = cur.requests + 1L,
                )
            saveLocked()
            state.value = usage.toMap()
        }
    }

    fun recordSharedAvoided(
        category: TrafficCategory,
        bytes: Long,
        period: BudgetResetPeriod,
    ) {
        synchronized(lock) {
            val cur = ensureCurrentPeriodLocked(category, period, clock())
            usage[category] =
                cur.copy(
                    sharedAvoidedRequests = cur.sharedAvoidedRequests + 1L,
                    sharedAvoidedBytes = cur.sharedAvoidedBytes + maxOf(0L, bytes),
                )
            saveLocked()
            state.value = usage.toMap()
        }
    }

    fun resetCategory(
        category: TrafficCategory,
        period: BudgetResetPeriod,
    ) {
        synchronized(lock) {
            val (start, _) = periodBounds(clock(), period)
            usage[category] = CategoryUsage(periodStartMs = start)
            saveLocked()
            state.value = usage.toMap()
        }
    }

    fun nextResetAtMs(period: BudgetResetPeriod): Long = periodBounds(clock(), period).second

    private fun ensureCurrentPeriodLocked(
        category: TrafficCategory,
        period: BudgetResetPeriod,
        nowMs: Long,
    ): CategoryUsage {
        val (start, end) = periodBounds(nowMs, period)
        val cur = usage[category]
        if (cur == null || cur.periodStartMs <= 0L || nowMs < cur.periodStartMs || cur.periodStartMs < start || cur.periodStartMs >= end) {
            val fresh = CategoryUsage(periodStartMs = start)
            usage[category] = fresh
            return fresh
        }
        return cur
    }

    private fun periodBounds(
        nowMs: Long,
        period: BudgetResetPeriod,
    ): Pair<Long, Long> {
        val zoned = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val startDate =
            when (period) {
                BudgetResetPeriod.DAILY -> zoned.toLocalDate()
                BudgetResetPeriod.WEEKLY -> zoned.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                BudgetResetPeriod.MONTHLY -> zoned.toLocalDate().withDayOfMonth(1)
            }
        val nextDate =
            when (period) {
                BudgetResetPeriod.DAILY -> startDate.plusDays(1)
                BudgetResetPeriod.WEEKLY -> startDate.plusWeeks(1)
                BudgetResetPeriod.MONTHLY -> startDate.plusMonths(1)
            }
        return startDate.atStartOfDay(zoneId).toInstant().toEpochMilli() to
            nextDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
    }

    private fun read(): Map<TrafficCategory, CategoryUsage> {
        val data = runCatching { Versioned.readFile(file, VERSION) }.getOrNull() ?: return emptyMap()
        val out = HashMap<TrafficCategory, CategoryUsage>()
        for (cat in TrafficCategory.entries) {
            val o = data.optJSONObject(cat.wire) ?: continue
            out[cat] =
                CategoryUsage(
                    usedBytes = maxOf(0L, o.optLong(USED_BYTES, 0L)),
                    periodStartMs = maxOf(0L, o.optLong(PERIOD_START_MS, 0L)),
                    requests = maxOf(0L, o.optLong(REQUESTS, 0L)),
                    sharedAvoidedRequests = maxOf(0L, o.optLong(SHARED_AVOIDED_REQUESTS, 0L)),
                    sharedAvoidedBytes = maxOf(0L, o.optLong(SHARED_AVOIDED_BYTES, 0L)),
                )
        }
        return out
    }

    private fun saveLocked() {
        val data = JSONObject()
        for ((cat, u) in usage) {
            data.put(
                cat.wire,
                JSONObject()
                    .put(USED_BYTES, u.usedBytes)
                    .put(PERIOD_START_MS, u.periodStartMs)
                    .put(REQUESTS, u.requests)
                    .put(SHARED_AVOIDED_REQUESTS, u.sharedAvoidedRequests)
                    .put(SHARED_AVOIDED_BYTES, u.sharedAvoidedBytes),
            )
        }
        runCatching { Versioned.writeFile(file, VERSION, data) }
            .onFailure { Log.w(TAG, "cannot save traffic usage", it) }
    }

    companion object {
        const val VERSION = 1
        const val FILE_NAME = "traffic-usage.json"
        private const val USED_BYTES = "usedBytes"
        private const val PERIOD_START_MS = "periodStartMs"
        private const val REQUESTS = "requests"
        private const val SHARED_AVOIDED_REQUESTS = "sharedAvoidedRequests"
        private const val SHARED_AVOIDED_BYTES = "sharedAvoidedBytes"
        private const val TAG = "traffic-usage"
    }
}

class DeferredTransferQueue(
    private val admission: Admission? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry(
        val item: DeferredTransfer,
        val onRun: suspend (overrideOnce: Boolean) -> Unit,
        val onCancel: () -> Unit,
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val state = MutableStateFlow<List<DeferredTransfer>>(emptyList())
    val items: StateFlow<List<DeferredTransfer>> = state.asStateFlow()

    fun enqueue(
        id: String,
        category: TrafficCategory,
        label: String,
        sourceKey: String?,
        decision: TrafficDecision.Deferred,
        isWrite: Boolean,
        onRun: suspend (overrideOnce: Boolean) -> Unit,
        onCancel: () -> Unit = {},
    ): Boolean {
        if (isWrite) return false
        synchronized(lock) {
            val item =
                DeferredTransfer(
                    id = id,
                    category = category,
                    label = label,
                    sourceKey = sourceKey,
                    reason = decision.reason,
                    nextOpportunity = decision.nextOpportunity,
                    createdAtMs = entries[id]?.item?.createdAtMs ?: clock(),
                )
            entries[id] = Entry(item, onRun, onCancel)
            state.value = entries.values.map { it.item }
        }
        return true
    }

    fun list(): List<DeferredTransfer> = state.value

    fun cancel(id: String): Boolean {
        val removed =
            synchronized(lock) {
                entries.remove(id)?.also {
                    state.value = entries.values.map { entry -> entry.item }
                }
            } ?: return false
        removed.onCancel()
        return true
    }

    fun overrideOnce(id: String): Boolean {
        val removed =
            synchronized(lock) {
                entries.remove(id)?.also {
                    state.value = entries.values.map { entry -> entry.item }
                }
            } ?: return false
        dispatch(removed, overrideOnce = true)
        return true
    }

    fun retryEligible(evaluate: (TrafficCategory, String?) -> TrafficDecision): Int {
        val eligible =
            synchronized(lock) {
                val ready =
                    entries.values.filter { entry ->
                        evaluate(entry.item.category, entry.item.sourceKey) is TrafficDecision.Allowed
                    }
                for (entry in ready) {
                    entries.remove(entry.item.id)
                }
                if (ready.isNotEmpty()) {
                    state.value = entries.values.map { it.item }
                }
                ready
            }
        for (entry in eligible) {
            dispatch(entry, overrideOnce = false)
        }
        return eligible.size
    }

    fun clear() {
        val old =
            synchronized(lock) {
                val list = entries.values.toList()
                entries.clear()
                state.value = emptyList()
                list
            }
        old.forEach { it.onCancel() }
    }

    private fun dispatch(
        entry: Entry,
        overrideOnce: Boolean,
    ) {
        scope.launch {
            if (admission != null) {
                runCatching {
                    admission.run(WorkPriority.DEFERRABLE) {
                        entry.onRun(overrideOnce)
                    }
                }
            } else {
                runCatching { entry.onRun(overrideOnce) }
            }
        }
    }
}

class TrafficPolicyEngine(
    val policyStore: TrafficPolicyStore,
    val usageStore: TrafficUsageStore,
    val deferredQueue: DeferredTransferQueue = DeferredTransferQueue(),
    private val snapshotProvider: () -> ConnectivitySnapshot = { ConnectivitySnapshot.UNKNOWN },
) {
    fun currentConnectivity(): ConnectivitySnapshot = snapshotProvider()

    fun evaluate(
        category: TrafficCategory,
        snapshot: ConnectivitySnapshot = snapshotProvider(),
        sourceKey: String? = null,
        overrideOnce: Boolean = false,
    ): TrafficDecision {
        if (snapshot.state == ConnectivityState.NONE) {
            return TrafficDecision.Deferred(DeferReason.OFFLINE, NextOpportunity.WHEN_ONLINE)
        }
        val config = policyStore.snapshot()
        val catPolicy = config.policyFor(category)
        val usage = usageStore.snapshot(category, catPolicy.resetPeriod)
        val warningExceeded = catPolicy.warnBytes != null && usage.usedBytes >= catPolicy.warnBytes
        if (overrideOnce) {
            return TrafficDecision.Allowed(warningExceeded = warningExceeded)
        }
        val mode = config.effectiveMode(category, sourceKey)
        when (mode) {
            TrafficMode.UNRESTRICTED -> {}
            TrafficMode.UNMETERED_ONLY -> {
                if (snapshot.state == ConnectivityState.UNKNOWN || snapshot.metered == null) {
                    if (!config.allowUnknownOnRestricted) {
                        return TrafficDecision.Deferred(DeferReason.UNKNOWN_NETWORK, NextOpportunity.WHEN_UNMETERED)
                    }
                } else if (snapshot.metered) {
                    return TrafficDecision.Deferred(DeferReason.METERED_NETWORK, NextOpportunity.WHEN_UNMETERED)
                }
            }
            TrafficMode.WIFI_ONLY -> {
                if (snapshot.state == ConnectivityState.UNKNOWN || snapshot.transport == null) {
                    if (!config.allowUnknownOnRestricted) {
                        return TrafficDecision.Deferred(DeferReason.UNKNOWN_NETWORK, NextOpportunity.WHEN_WIFI)
                    }
                } else if (snapshot.transport != "wifi") {
                    return TrafficDecision.Deferred(DeferReason.NOT_WIFI, NextOpportunity.WHEN_WIFI)
                }
            }
        }
        if (catPolicy.capBytes != null && usage.usedBytes >= catPolicy.capBytes) {
            return TrafficDecision.Deferred(DeferReason.CAP_REACHED, NextOpportunity.NEXT_BUDGET_RESET)
        }
        return TrafficDecision.Allowed(warningExceeded = warningExceeded)
    }

    fun recordBytes(
        category: TrafficCategory,
        bytes: Long,
    ) {
        val period = policyStore.snapshot().policyFor(category).resetPeriod
        usageStore.recordBytes(category, bytes, period)
    }

    fun recordSharedAvoided(
        category: TrafficCategory,
        bytes: Long,
    ) {
        val period = policyStore.snapshot().policyFor(category).resetPeriod
        usageStore.recordSharedAvoided(category, bytes, period)
    }

    fun onConnectivityChanged(snapshot: ConnectivitySnapshot): Int =
        deferredQueue.retryEligible { category, sourceKey ->
            evaluate(category, snapshot = snapshot, sourceKey = sourceKey)
        }

    fun deferReasonText(reason: DeferReason): String =
        when (reason) {
            DeferReason.OFFLINE -> "offline"
            DeferReason.UNKNOWN_NETWORK -> "unknown network"
            DeferReason.METERED_NETWORK -> "metered network"
            DeferReason.NOT_WIFI -> "not on Wi-Fi"
            DeferReason.CAP_REACHED -> "traffic cap reached"
        }
}
