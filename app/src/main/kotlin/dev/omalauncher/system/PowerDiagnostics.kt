package dev.omalauncher.system

import dev.omalauncher.Runtime
import dev.omalauncher.linux.GuestPrioritySnapshot
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.widgets.runtime.Ceilings
import dev.omalauncher.widgets.runtime.PowerChoice
import dev.omalauncher.widgets.runtime.SharedSourceStats
import kotlin.math.max

enum class DiagnosticsScope {
    ALL,
    WIDGETS,
    LINUX,
}

enum class DiagnosticsInterval(
    val refreshMs: Long?,
) {
    MANUAL(null),
    TWO_SECONDS(2_000L),
    FIVE_SECONDS(5_000L),
}

data class WidgetWorkEntry(
    val name: String,
    val refreshes: Long,
    val refreshNanos: Long,
    val triggerRuns: Long,
    val triggerNanos: Long,
    val frameRuns: Long,
    val frameNanos: Long,
    val guestRuns: Long,
    val heldRuns: Long,
    val evaluations: Long,
    val animated: Boolean,
) {
    val totalCallbacks: Long get() = refreshes + triggerRuns + frameRuns
    val totalNanos: Long get() = refreshNanos + triggerNanos + frameNanos

    fun since(base: WidgetWorkEntry?): WidgetWorkEntry =
        if (base == null) {
            this
        } else {
            WidgetWorkEntry(
                name = name,
                refreshes = max(0L, refreshes - base.refreshes),
                refreshNanos = max(0L, refreshNanos - base.refreshNanos),
                triggerRuns = max(0L, triggerRuns - base.triggerRuns),
                triggerNanos = max(0L, triggerNanos - base.triggerNanos),
                frameRuns = max(0L, frameRuns - base.frameRuns),
                frameNanos = max(0L, frameNanos - base.frameNanos),
                guestRuns = max(0L, guestRuns - base.guestRuns),
                heldRuns = max(0L, heldRuns - base.heldRuns),
                evaluations = max(0L, evaluations - base.evaluations),
                animated = animated,
            )
        }
}

data class WidgetDiagnosticsSnapshot(
    val schedulerWakeups: Long,
    val schedulerWaiting: Int,
    val loadedWidgets: Int,
    val pausedWidgets: Int,
    val animatedWidgets: Int,
    val evaluationsEnabled: Boolean,
    val powerChoice: PowerChoice,
    val sharedSources: SharedSourceStats.Snapshot,
    val widgets: List<WidgetWorkEntry>,
    val sourceDigests: Map<String, String> = emptyMap(),
)

data class LinuxDiagnosticsSnapshot(
    val installed: Boolean,
    val running: Boolean,
    val procShimActive: Boolean,
    val procShimWakes: Long,
    val deviceSyncActive: Boolean,
    val updatesChecking: Boolean,
    val lastUpdateCheckMs: Long,
    val openWindows: Int,
    val windowFrames: Long,
    val windowDrawNanos: Long,
    val openSources: Int,
    val openStreams: Int,
    val openTerminals: Int,
    val overdueResources: Int,
    val guestPriority: GuestPrioritySnapshot = GuestPrioritySnapshot(),
)

data class DiagnosticsSnapshot(
    val capturedAtMs: Long,
    val power: PowerReading,
    val widgets: WidgetDiagnosticsSnapshot,
    val linux: LinuxDiagnosticsSnapshot,
    val memory: MemoryBudgetSnapshot = MemoryBudgetSnapshot.EMPTY,
) {
    fun since(baseline: DiagnosticsSnapshot?): DiagnosticsDelta {
        if (baseline == null) {
            return DiagnosticsDelta(
                isReset = false,
                elapsedMs = 0L,
                power = power,
                ceilings = Ceilings.of(widgets.powerChoice, power.savingFrames),
                windowCapFps = if (power.savingFrames) 30 else 60,
                schedulerWakeups = widgets.schedulerWakeups,
                schedulerWaiting = widgets.schedulerWaiting,
                loadedWidgets = widgets.loadedWidgets,
                pausedWidgets = widgets.pausedWidgets,
                animatedWidgets = widgets.animatedWidgets,
                evaluationsEnabled = widgets.evaluationsEnabled,
                powerChoice = widgets.powerChoice,
                refreshes = widgets.widgets.sumOf { it.refreshes },
                refreshNanos = widgets.widgets.sumOf { it.refreshNanos },
                triggerRuns = widgets.widgets.sumOf { it.triggerRuns },
                triggerNanos = widgets.widgets.sumOf { it.triggerNanos },
                frameRuns = widgets.widgets.sumOf { it.frameRuns },
                frameNanos = widgets.widgets.sumOf { it.frameNanos },
                guestRuns = widgets.widgets.sumOf { it.guestRuns },
                heldRuns = widgets.widgets.sumOf { it.heldRuns },
                evaluations = widgets.widgets.sumOf { it.evaluations },
                sharedSources = widgets.sharedSources,
                widgetEntries = widgets.widgets,
                sourceDigests = widgets.sourceDigests,
                linux = linux,
                procShimWakes = linux.procShimWakes,
                windowFrames = linux.windowFrames,
                windowDrawNanos = linux.windowDrawNanos,
                memory = memory,
            )
        }
        val baseWidgets = baseline.widgets.widgets.associateBy { it.name }
        val deltaEntries = widgets.widgets.map { it.since(baseWidgets[it.name]) }
        return DiagnosticsDelta(
            isReset = true,
            elapsedMs = max(0L, capturedAtMs - baseline.capturedAtMs),
            power = power,
            ceilings = Ceilings.of(widgets.powerChoice, power.savingFrames),
            windowCapFps = if (power.savingFrames) 30 else 60,
            schedulerWakeups = max(0L, widgets.schedulerWakeups - baseline.widgets.schedulerWakeups),
            schedulerWaiting = widgets.schedulerWaiting,
            loadedWidgets = widgets.loadedWidgets,
            pausedWidgets = widgets.pausedWidgets,
            animatedWidgets = widgets.animatedWidgets,
            evaluationsEnabled = widgets.evaluationsEnabled,
            powerChoice = widgets.powerChoice,
            refreshes = deltaEntries.sumOf { it.refreshes },
            refreshNanos = deltaEntries.sumOf { it.refreshNanos },
            triggerRuns = deltaEntries.sumOf { it.triggerRuns },
            triggerNanos = deltaEntries.sumOf { it.triggerNanos },
            frameRuns = deltaEntries.sumOf { it.frameRuns },
            frameNanos = deltaEntries.sumOf { it.frameNanos },
            guestRuns = deltaEntries.sumOf { it.guestRuns },
            heldRuns = deltaEntries.sumOf { it.heldRuns },
            evaluations = deltaEntries.sumOf { it.evaluations },
            sharedSources =
                SharedSourceStats.Snapshot(
                    requestsMade = max(0L, widgets.sharedSources.requestsMade - baseline.widgets.sharedSources.requestsMade),
                    duplicatesAvoided = max(0L, widgets.sharedSources.duplicatesAvoided - baseline.widgets.sharedSources.duplicatesAvoided),
                    deliveries = max(0L, widgets.sharedSources.deliveries - baseline.widgets.sharedSources.deliveries),
                    sharedBytes = max(0L, widgets.sharedSources.sharedBytes - baseline.widgets.sharedSources.sharedBytes),
                ),
            widgetEntries = deltaEntries,
            sourceDigests = widgets.sourceDigests,
            linux = linux,
            procShimWakes = max(0L, linux.procShimWakes - baseline.linux.procShimWakes),
            windowFrames = max(0L, linux.windowFrames - baseline.linux.windowFrames),
            windowDrawNanos = max(0L, linux.windowDrawNanos - baseline.linux.windowDrawNanos),
            memory = memory,
        )
    }
}

data class DiagnosticsDelta(
    val isReset: Boolean,
    val elapsedMs: Long,
    val power: PowerReading,
    val ceilings: Ceilings,
    val windowCapFps: Int,
    val schedulerWakeups: Long,
    val schedulerWaiting: Int,
    val loadedWidgets: Int,
    val pausedWidgets: Int,
    val animatedWidgets: Int,
    val evaluationsEnabled: Boolean,
    val powerChoice: PowerChoice,
    val refreshes: Long,
    val refreshNanos: Long,
    val triggerRuns: Long,
    val triggerNanos: Long,
    val frameRuns: Long,
    val frameNanos: Long,
    val guestRuns: Long,
    val heldRuns: Long,
    val evaluations: Long,
    val sharedSources: SharedSourceStats.Snapshot,
    val widgetEntries: List<WidgetWorkEntry>,
    val sourceDigests: Map<String, String> = emptyMap(),
    val linux: LinuxDiagnosticsSnapshot,
    val procShimWakes: Long,
    val windowFrames: Long,
    val windowDrawNanos: Long,
    val memory: MemoryBudgetSnapshot = MemoryBudgetSnapshot.EMPTY,
) {
    fun topWidgets(limit: Int = MAX_TOP_WIDGETS): List<WidgetWorkEntry> =
        widgetEntries
            .sortedWith(
                compareByDescending<WidgetWorkEntry> { it.totalCallbacks }
                    .thenByDescending { it.totalNanos }
                    .thenBy { it.name },
            ).take(limit)

    companion object {
        const val MAX_TOP_WIDGETS = 8
    }
}

fun captureDiagnostics(
    runtime: Runtime,
    clockMs: () -> Long = System::currentTimeMillis,
): DiagnosticsSnapshot {
    val resources = runtime.resources.snapshot()
    val installed = runtime.bootstrap.state.value == LinuxState.Installed
    return DiagnosticsSnapshot(
        capturedAtMs = clockMs(),
        power = runtime.powerState.state.value,
        widgets = runtime.widgets.diagnostics(),
        linux =
            LinuxDiagnosticsSnapshot(
                installed = installed,
                running = installed && !runtime.linuxStopped,
                procShimActive = runtime.proot.procShim.isStarted && runtime.proot.procShim.isActive,
                procShimWakes = runtime.proot.procShim.wakes,
                deviceSyncActive = runtime.deviceSyncActive(),
                updatesChecking = runtime.updates.checking,
                lastUpdateCheckMs = runtime.updates.pending?.checkedAt ?: 0L,
                openWindows = runtime.wm.appWindows.size,
                windowFrames = runtime.server.renderedFrames,
                windowDrawNanos = runtime.server.renderedNanos,
                openSources = resources.open[ResourceKind.SOURCE] ?: 0,
                openStreams = resources.open[ResourceKind.STREAM_PROCESS] ?: 0,
                openTerminals = resources.open[ResourceKind.TERMINAL] ?: 0,
                overdueResources = resources.overdueCount,
                guestPriority = runtime.guestPriority.snapshot(configuredJobMax = runtime.jobStore.settings().maxConcurrentRuns),
            ),
        memory = runtime.memory.snapshot(),
    )
}
