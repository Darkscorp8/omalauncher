package dev.omalauncher.system

import android.content.Context
import androidx.annotation.StringRes
import androidx.annotation.MainThread
import dev.omalauncher.BuildConfig
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.strings
import dev.omalauncher.widgets.WidgetHealth
import dev.omalauncher.widgets.lang.Compiler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

sealed interface DiagText {
    data class Raw(
        val text: String,
    ) : DiagText

    data class Res(
        @StringRes val id: Int,
        val args: List<Any>,
    ) : DiagText
}

fun diagText(
    @StringRes id: Int,
    vararg args: Any,
): DiagText = DiagText.Res(id, args.toList())

fun DiagText.resolve(context: Context): String =
    when (this) {
        is DiagText.Raw -> text
        is DiagText.Res ->
            if (args.isEmpty()) {
                context.getString(id)
            } else {
                context.getString(id, *args.map { if (it is DiagText) it.resolve(context) else it }.toTypedArray())
            }
    }

enum class DiagnosticStatus(
    val severity: Int,
    @StringRes val label: Int,
) {
    OK(0, R.string.diagnostics_status_ok),
    STOPPED(1, R.string.diagnostics_status_stopped),
    UNAVAILABLE(1, R.string.diagnostics_status_unavailable),
    WARNING(2, R.string.diagnostics_status_warning),
    ERROR(3, R.string.diagnostics_status_error),
}

enum class DiagnosticArea(
    val wire: String,
) {
    ROOTFS("rootfs"),
    SETUP("setup"),
    PACKAGES("packages"),
    STORAGE("storage"),
    SERVICES("services"),
    TASKS("tasks"),
    WIDGETS("widgets"),
    BUDGETS("budgets"),
    GPU("gpu"),
    PERMISSIONS("permissions"),
}

enum class RecoveryActionKind {
    RETRY_SETUP_STEP,
    OPEN_PERMISSIONS,
    ISOLATE_WIDGET,
    RESTORE_WIDGET_REVISION,
    OPEN_LINUX_SETTINGS,
    OPEN_ACTIVITY,
}

data class RecoveryOption(
    val id: String,
    val kind: RecoveryActionKind,
    val target: String? = null,
    val label: DiagText,
    val consequence: DiagText,
    val requiresConfirmation: Boolean,
)

data class DiagnosticFinding(
    val id: String,
    val area: DiagnosticArea,
    val status: DiagnosticStatus,
    val timestampMs: Long,
    val summary: DiagText,
    val evidence: List<DiagText>,
    val impact: DiagText,
    val nextAction: DiagText? = null,
    val recovery: List<RecoveryOption> = emptyList(),
    val dismissible: Boolean = false,
)

data class DeepProbeResult(
    val status: DiagnosticStatus,
    val summary: DiagText,
    val evidence: List<DiagText> = emptyList(),
    val durationMs: Long = 0L,
    val timedOut: Boolean = false,
    val cancelled: Boolean = false,
)

data class WidgetDiagnosticItem(
    val fileName: String,
    val health: WidgetHealth,
    val errorSummary: String?,
    val canRestoreRevision: Boolean,
)

data class DiagnosticInput(
    val capturedAtMs: Long,
    val appVersionName: String,
    val appVersionCode: Int,
    val owlLevel: Int,
    val androidSdk: Int,
    val linuxInstalled: Boolean,
    val linuxStopped: Boolean,
    val linuxStarting: Boolean,
    val linuxRunning: Boolean,
    val linuxFailedMessage: String? = null,
    val linuxFailedStage: String? = null,
    val setupComplete: Boolean,
    val setupFailureCount: Int = 0,
    val setupBacklogFailed: Boolean = false,
    val setupBacklogError: String? = null,
    val packageMetadataPresent: Boolean = true,
    val pacmanLockPresent: Boolean = false,
    val pacmanJobActive: Boolean = false,
    val freeSpaceBytes: Long,
    val serviceActive: Boolean,
    val bridgeFailed: Boolean = false,
    val staleWindowCount: Int = 0,
    val failedTaskCount: Int = 0,
    val interruptedTaskCount: Int = 0,
    val loadedWidgets: Int = 0,
    val widgets: List<WidgetDiagnosticItem> = emptyList(),
    val startupFailures: Int = 0,
    val overdueResources: Int = 0,
    val heldRuns: Long = 0L,
    val memoryUsedBytes: Long = 0L,
    val memoryBudgetBytes: Long = 0L,
    val gpuSupported: Boolean = false,
    val gpuWanted: Boolean = false,
    val gpuActive: Boolean = false,
    val deniedCapabilities: List<String> = emptyList(),
)

data class DiagnosticReport(
    val generatedAtMs: Long,
    val findings: List<DiagnosticFinding>,
    val deepProbe: DeepProbeResult? = null,
) {
    val overallStatus: DiagnosticStatus
        get() =
            findings.maxByOrNull { it.status.severity }?.status
                ?: deepProbe?.status
                ?: DiagnosticStatus.OK
}

data class DiagnosticCapture(
    val metrics: DiagnosticsSnapshot,
    val input: DiagnosticInput,
)

private data class WidgetDiagnosticSeed(
    val id: String,
    val stamp: Long,
    val programDigest: String?,
    val item: WidgetDiagnosticItem,
)

private data class DiagnosticSeed(
    val metrics: DiagnosticsSnapshot,
    val input: DiagnosticInput,
    val widgets: List<WidgetDiagnosticSeed>,
)

private fun widgetDiagnosticSeeds(runtime: Runtime): List<WidgetDiagnosticSeed> =
    runtime.widgets.specs.mapNotNull { spec ->
        val health = runtime.widgets.health(spec)
        if (health == WidgetHealth.RUNNING) null
        else WidgetDiagnosticSeed(
            id = spec.id,
            stamp = spec.stamp,
            programDigest = spec.program?.rootSourceSha256,
            item = WidgetDiagnosticItem(
                fileName = spec.file.name,
                health = health,
                errorSummary = spec.error?.lineSequence()?.firstOrNull(),
                canRestoreRevision = false,
            ),
        )
    }

@MainThread
suspend fun captureDiagnosticInput(
    runtime: Runtime,
    clockMs: () -> Long = System::currentTimeMillis,
): DiagnosticCapture? {
    val archDir = runtime.proot.rootfs
    val filesDir = runtime.proot.filesDir
    val capabilities = runtime.capabilities
    val revisions = runtime.recovery.revisions
    val captured = captureStableDiagnostic(
        snapshot = {
            val metrics = captureDiagnostics(runtime, clockMs)
            val bootstrapState = runtime.bootstrap.state.value
            val installed = bootstrapState == LinuxState.Installed
            val failedState = bootstrapState as? LinuxState.Failed
            val updateJob = runtime.bootstrap.updates.value
            val updateFailed = updateJob as? JobState.Failed
            val startupSnap = runtime.recovery.startup.snapshot()
            val taskList = runtime.taskCenter.tasks.value
            val widgetSeeds = widgetDiagnosticSeeds(runtime)
            DiagnosticSeed(
                metrics,
                DiagnosticInput(
                    capturedAtMs = metrics.capturedAtMs,
                    appVersionName = BuildConfig.VERSION_NAME,
                    appVersionCode = BuildConfig.VERSION_CODE,
                    owlLevel = Compiler.LEVEL,
                    androidSdk = android.os.Build.VERSION.SDK_INT,
                    linuxInstalled = installed,
                    linuxStopped = runtime.linuxStopped,
                    linuxStarting = runtime.linuxStarting,
                    linuxRunning = installed && !runtime.linuxStopped && runtime.linuxRunning,
                    linuxFailedMessage = failedState?.message,
                    linuxFailedStage = failedState?.stage?.name,
                    setupComplete = runtime.bootstrap.wanted && failedState == null && bootstrapState != LinuxState.NotInstalled,
                    setupBacklogFailed = updateFailed != null,
                    setupBacklogError = updateFailed?.log?.lastOrNull(),
                    pacmanJobActive = updateJob is JobState.Working || runtime.updates.job is JobState.Working,
                    freeSpaceBytes = 0L,
                    serviceActive = !runtime.linuxStopped && installed,
                    bridgeFailed = false,
                    staleWindowCount = 0,
                    failedTaskCount = taskList.count { it.state == TaskState.FAILED },
                    interruptedTaskCount = taskList.count { it.state == TaskState.INTERRUPTED },
                    loadedWidgets = metrics.widgets.loadedWidgets,
                    startupFailures = startupSnap.failures,
                    overdueResources = metrics.linux.overdueResources,
                    heldRuns = metrics.widgets.widgets.sumOf { it.heldRuns },
                    memoryUsedBytes = metrics.memory.accountedBytes,
                    memoryBudgetBytes = metrics.memory.totalLimitBytes,
                    gpuSupported = runtime.gpu.supported,
                    gpuWanted = runtime.gpu.wanted,
                    gpuActive = runtime.gpu.active,
                ),
                widgetSeeds,
            )
        },
        probe = { seed ->
            val installed = seed.input.linuxInstalled
            val pacmanLocalDir = File(archDir, "var/lib/pacman/local")
            val pacmanLock = File(archDir, "var/lib/pacman/db.lck")
            val deniedCaps = Capability.entries.filter { it.permission != null }.mapNotNull { capability ->
                capabilities.read(capability).takeIf { it.state == CapabilityState.BLOCKED && it.reason == CapabilityReason.PERMISSION }?.let { capability.wire }
            }.sorted()
            seed.input.copy(
                packageMetadataPresent = !installed || (pacmanLocalDir.isDirectory && !pacmanLocalDir.list().isNullOrEmpty()),
                pacmanLockPresent = installed && pacmanLock.exists(),
                freeSpaceBytes = filesDir.usableSpace,
                widgets = seed.widgets.map { widget ->
                    coroutineContext.ensureActive()
                    widget.item.copy(canRestoreRevision = revisions.latestUsable(widget.id) != null)
                },
                deniedCapabilities = deniedCaps,
            )
        },
        stillCurrent = { seed ->
            val bootstrapState = runtime.bootstrap.state.value
            val installed = bootstrapState == LinuxState.Installed
            val failed = bootstrapState as? LinuxState.Failed
            val updateJob = runtime.bootstrap.updates.value
            seed.widgets == widgetDiagnosticSeeds(runtime) &&
                seed.input.linuxInstalled == installed &&
                seed.input.linuxStopped == runtime.linuxStopped &&
                seed.input.linuxStarting == runtime.linuxStarting &&
                seed.input.linuxRunning == (installed && !runtime.linuxStopped && runtime.linuxRunning) &&
                seed.input.linuxFailedMessage == failed?.message &&
                seed.input.linuxFailedStage == failed?.stage?.name &&
                seed.input.setupComplete == (runtime.bootstrap.wanted && failed == null && bootstrapState != LinuxState.NotInstalled) &&
                seed.input.setupBacklogFailed == (updateJob is JobState.Failed) &&
                seed.input.pacmanJobActive == (updateJob is JobState.Working || runtime.updates.job is JobState.Working)
        },
    ) ?: return null
    return DiagnosticCapture(captured.first.metrics, captured.second)
}

fun buildLocalReport(
    input: DiagnosticInput,
    dismissals: Set<String> = emptySet(),
    deepProbe: DeepProbeResult? = null,
): DiagnosticReport {
    val findings = mutableListOf<DiagnosticFinding>()
    val ts = input.capturedAtMs

    val rootfsFinding =
        when {
            input.linuxFailedMessage != null ->
                DiagnosticFinding(
                    id = "rootfs-failed",
                    area = DiagnosticArea.ROOTFS,
                    status = DiagnosticStatus.ERROR,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_linux_setup_failed),
                    evidence = listOfNotNull(input.linuxFailedStage?.let { diagText(R.string.diagnostics_linux_setup_stage, it) }, input.linuxFailedMessage?.let { DiagText.Raw(it) }),
                    impact = diagText(R.string.diagnostics_linux_setup_failed_impact),
                    nextAction = diagText(R.string.diagnostics_linux_setup_failed_next),
                    recovery =
                        listOf(
                            RecoveryOption(
                                id = "retry-linux-setup",
                                kind = RecoveryActionKind.RETRY_SETUP_STEP,
                                label = diagText(R.string.diagnostics_retry_setup),
                                consequence = diagText(R.string.diagnostics_retry_setup_consequence),
                                requiresConfirmation = true,
                            ),
                            RecoveryOption(
                                id = "open-linux-settings",
                                kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                label = diagText(R.string.diagnostics_open_linux_settings),
                                consequence = diagText(R.string.diagnostics_open_linux_settings_consequence),
                                requiresConfirmation = false,
                            ),
                        ),
                )
            !input.linuxInstalled ->
                DiagnosticFinding(
                    id = "rootfs-not-installed",
                    area = DiagnosticArea.ROOTFS,
                    status = DiagnosticStatus.UNAVAILABLE,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_rootfs_not_installed),
                    evidence = listOf(diagText(R.string.diagnostics_rootfs_not_present)),
                    impact = diagText(R.string.diagnostics_rootfs_not_installed_impact),
                    nextAction = diagText(R.string.diagnostics_rootfs_not_installed_next),
                    recovery =
                        listOf(
                            RecoveryOption(
                                id = "open-linux-settings",
                                kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                label = diagText(R.string.diagnostics_open_linux_settings),
                                consequence = diagText(R.string.diagnostics_open_linux_settings_consequence),
                                requiresConfirmation = false,
                            ),
                        ),
                )
            input.linuxStopped ->
                DiagnosticFinding(
                    id = "rootfs-stopped",
                    area = DiagnosticArea.ROOTFS,
                    status = DiagnosticStatus.STOPPED,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_linux_stopped),
                    evidence = listOf(diagText(R.string.diagnostics_stopped_by_user)),
                    impact = diagText(R.string.diagnostics_linux_stopped_impact),
                    nextAction = diagText(R.string.diagnostics_linux_stopped_next),
                    recovery =
                        listOf(
                            RecoveryOption(
                                id = "open-linux-settings",
                                kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                label = diagText(R.string.diagnostics_open_linux_settings),
                                consequence = diagText(R.string.diagnostics_open_linux_settings_consequence),
                                requiresConfirmation = false,
                            ),
                        ),
                )
            else ->
                DiagnosticFinding(
                    id = "rootfs-ok",
                    area = DiagnosticArea.ROOTFS,
                    status = DiagnosticStatus.OK,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_rootfs_ready),
                    evidence = listOf(if (input.linuxRunning) diagText(R.string.diagnostics_guest_active) else diagText(R.string.diagnostics_on_demand_ready)),
                    impact = diagText(R.string.diagnostics_none),
                )
        }
    findings += rootfsFinding

    if (input.setupBacklogFailed) {
        findings +=
            DiagnosticFinding(
                id = "setup-backlog-failed",
                area = DiagnosticArea.SETUP,
                status = DiagnosticStatus.ERROR,
                timestampMs = ts,
                summary = diagText(R.string.diagnostics_setup_step_failed),
                evidence = listOfNotNull(input.setupBacklogError?.let { DiagText.Raw(it) }),
                impact = diagText(R.string.diagnostics_setup_step_failed_impact),
                nextAction = diagText(R.string.diagnostics_retry_incomplete_next),
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "retry-setup-backlog",
                            kind = RecoveryActionKind.RETRY_SETUP_STEP,
                            label = diagText(R.string.diagnostics_retry_setup_step),
                            consequence = diagText(R.string.diagnostics_retry_setup_step_consequence),
                            requiresConfirmation = true,
                        ),
                    ),
            )
    } else if (input.linuxInstalled && !input.setupComplete) {
        findings +=
            DiagnosticFinding(
                id = "setup-incomplete",
                area = DiagnosticArea.SETUP,
                status = DiagnosticStatus.WARNING,
                timestampMs = ts,
                summary = diagText(R.string.diagnostics_setup_incomplete),
                evidence = listOf(diagText(R.string.diagnostics_setup_journal_incomplete)),
                impact = diagText(R.string.diagnostics_setup_incomplete_impact),
                nextAction = diagText(R.string.diagnostics_retry_incomplete_next),
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "retry-setup-incomplete",
                            kind = RecoveryActionKind.RETRY_SETUP_STEP,
                            label = diagText(R.string.diagnostics_retry_setup_step),
                            consequence = diagText(R.string.diagnostics_retry_setup_step_consequence),
                            requiresConfirmation = true,
                        ),
                    ),
            )
    }

    if (input.linuxInstalled) {
        when {
            !input.packageMetadataPresent ->
                findings +=
                    DiagnosticFinding(
                        id = "packages-missing-metadata",
                        area = DiagnosticArea.PACKAGES,
                        status = DiagnosticStatus.ERROR,
                        timestampMs = ts,
                        summary = diagText(R.string.diagnostics_package_metadata_missing),
                        evidence = listOf(diagText(R.string.diagnostics_pacman_database_missing)),
                        impact = diagText(R.string.diagnostics_package_metadata_impact),
                        nextAction = diagText(R.string.diagnostics_package_metadata_next),
                        recovery =
                            listOf(
                                RecoveryOption(
                                    id = "open-linux-settings-pkg",
                                    kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                    label = diagText(R.string.diagnostics_open_linux_settings),
                                    consequence = diagText(R.string.diagnostics_open_linux_settings_consequence),
                                    requiresConfirmation = false,
                                ),
                            ),
                    )
            input.pacmanLockPresent && !input.pacmanJobActive ->
                findings +=
                    DiagnosticFinding(
                        id = "packages-lock-present",
                        area = DiagnosticArea.PACKAGES,
                        status = DiagnosticStatus.WARNING,
                        timestampMs = ts,
                        summary = diagText(R.string.diagnostics_package_lock_present),
                        evidence = listOf(diagText(R.string.diagnostics_pacman_lock_evidence)),
                        impact = diagText(R.string.diagnostics_package_lock_impact),
                        nextAction = diagText(R.string.diagnostics_package_lock_next),
                        dismissible = true,
                    )
        }
    }

    val freeMb = input.freeSpaceBytes / BYTES_PER_MB
    when {
        input.freeSpaceBytes < LOW_SPACE_ERROR_BYTES ->
            findings +=
                DiagnosticFinding(
                    id = "storage-critical",
                    area = DiagnosticArea.STORAGE,
                    status = DiagnosticStatus.ERROR,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_storage_insufficient),
                    evidence = listOf(diagText(R.string.diagnostics_free_mb, freeMb)),
                    impact = diagText(R.string.diagnostics_storage_insufficient_impact),
                    nextAction = diagText(R.string.diagnostics_storage_insufficient_next),
                )
        input.freeSpaceBytes < LOW_SPACE_WARN_BYTES ->
            findings +=
                DiagnosticFinding(
                    id = "storage-low",
                    area = DiagnosticArea.STORAGE,
                    status = DiagnosticStatus.WARNING,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_storage_low),
                    evidence = listOf(diagText(R.string.diagnostics_free_mb, freeMb)),
                    impact = diagText(R.string.diagnostics_storage_low_impact),
                    nextAction = diagText(R.string.diagnostics_storage_low_next),
                    dismissible = true,
                )
    }

    if (input.bridgeFailed) {
        findings +=
            DiagnosticFinding(
                id = "services-bridge-failed",
                area = DiagnosticArea.SERVICES,
                status = DiagnosticStatus.ERROR,
                timestampMs = ts,
                summary = diagText(R.string.diagnostics_bridge_failed),
                evidence = listOf(diagText(R.string.diagnostics_bridge_unavailable)),
                impact = diagText(R.string.diagnostics_bridge_failed_impact),
                nextAction = diagText(R.string.diagnostics_bridge_failed_next),
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "open-linux-settings-bridge",
                            kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                            label = diagText(R.string.diagnostics_open_linux_settings),
                            consequence = diagText(R.string.diagnostics_open_linux_settings_consequence),
                            requiresConfirmation = false,
                        ),
                    ),
            )
    }
    if (input.staleWindowCount > 0) {
        findings +=
            DiagnosticFinding(
                id = "services-stale-windows",
                area = DiagnosticArea.SERVICES,
                status = DiagnosticStatus.WARNING,
                timestampMs = ts,
                summary = diagText(R.string.diagnostics_stale_windows),
                evidence = listOf(diagText(R.string.diagnostics_stale_windows_evidence, input.staleWindowCount)),
                impact = diagText(R.string.diagnostics_stale_windows_impact),
                nextAction = diagText(R.string.diagnostics_stale_windows_next),
                dismissible = true,
            )
    }

    if (input.failedTaskCount > 0 || input.interruptedTaskCount > 0) {
        findings +=
            DiagnosticFinding(
                id = "tasks-interrupted",
                area = DiagnosticArea.TASKS,
                status = if (input.failedTaskCount > 0) DiagnosticStatus.ERROR else DiagnosticStatus.WARNING,
                timestampMs = ts,
                summary = diagText(R.string.diagnostics_tasks_interrupted),
                evidence = listOf(diagText(R.string.diagnostics_tasks_counts, input.failedTaskCount, input.interruptedTaskCount)),
                impact = diagText(R.string.diagnostics_tasks_impact),
                nextAction = diagText(R.string.diagnostics_tasks_next),
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "open-activity",
                            kind = RecoveryActionKind.OPEN_ACTIVITY,
                            label = diagText(R.string.diagnostics_open_activity),
                            consequence = diagText(R.string.diagnostics_open_activity_consequence),
                            requiresConfirmation = false,
                        ),
                    ),
                dismissible = true,
            )
    }

    for (widget in input.widgets) {
        val (status, healthLabel) =
            when (widget.health) {
                WidgetHealth.BROKEN -> DiagnosticStatus.ERROR to R.string.diagnostics_widget_health_broken
                WidgetHealth.QUARANTINED -> DiagnosticStatus.ERROR to R.string.diagnostics_widget_health_quarantined
                WidgetHealth.STALE -> DiagnosticStatus.WARNING to R.string.diagnostics_widget_health_stale
                WidgetHealth.RUNNING -> continue
            }
        val options = mutableListOf<RecoveryOption>()
        if (widget.health != WidgetHealth.QUARANTINED) {
            options +=
                RecoveryOption(
                    id = "isolate-${widget.fileName}",
                    kind = RecoveryActionKind.ISOLATE_WIDGET,
                    target = widget.fileName,
                    label = diagText(R.string.diagnostics_isolate_widget),
                    consequence = diagText(R.string.diagnostics_isolate_widget_consequence, widget.fileName),
                    requiresConfirmation = true,
                )
        }
        if (widget.canRestoreRevision) {
            options +=
                RecoveryOption(
                    id = "restore-${widget.fileName}",
                    kind = RecoveryActionKind.RESTORE_WIDGET_REVISION,
                    target = widget.fileName,
                    label = diagText(R.string.diagnostics_restore_widget),
                    consequence = diagText(R.string.diagnostics_restore_widget_consequence, widget.fileName),
                    requiresConfirmation = true,
                )
        }
        findings +=
            DiagnosticFinding(
                id = "widget-${widget.fileName}",
                area = DiagnosticArea.WIDGETS,
                status = status,
                timestampMs = ts,
                summary = diagText(R.string.diagnostics_widget_issue, widget.fileName, diagText(healthLabel)),
                evidence = listOfNotNull(widget.errorSummary?.let { DiagText.Raw(it) }),
                impact =
                    if (widget.health == WidgetHealth.QUARANTINED) {
                        diagText(R.string.diagnostics_widget_quarantined_impact)
                    } else {
                        diagText(R.string.diagnostics_widget_failed_impact)
                    },
                nextAction = diagText(R.string.diagnostics_widget_next),
                recovery = options,
            )
    }

    if (input.overdueResources > 0 || input.heldRuns > 0 || (input.memoryBudgetBytes > 0 && input.memoryUsedBytes > input.memoryBudgetBytes)) {
        val evidence = mutableListOf<DiagText>()
        if (input.overdueResources > 0) evidence += diagText(R.string.diagnostics_overdue_leases, input.overdueResources)
        if (input.heldRuns > 0) evidence += diagText(R.string.diagnostics_held_runs, input.heldRuns)
        if (input.memoryBudgetBytes > 0 && input.memoryUsedBytes > input.memoryBudgetBytes) {
            evidence += diagText(R.string.diagnostics_memory_over_budget, input.memoryUsedBytes / BYTES_PER_MB, input.memoryBudgetBytes / BYTES_PER_MB)
        }
        findings +=
            DiagnosticFinding(
                id = "budgets-pressure",
                area = DiagnosticArea.BUDGETS,
                status = DiagnosticStatus.WARNING,
                timestampMs = ts,
                summary = diagText(R.string.diagnostics_budget_pressure),
                evidence = evidence,
                impact = diagText(R.string.diagnostics_budget_impact),
                nextAction = diagText(R.string.diagnostics_budget_next),
                dismissible = true,
            )
    }

    val gpuFinding =
        when {
            !input.gpuSupported ->
                DiagnosticFinding(
                    id = "gpu-unsupported",
                    area = DiagnosticArea.GPU,
                    status = DiagnosticStatus.UNAVAILABLE,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_gpu_unsupported),
                    evidence = listOf(diagText(R.string.diagnostics_gpu_no_device)),
                    impact = diagText(R.string.diagnostics_gpu_software_impact),
                )
            !input.gpuWanted ->
                DiagnosticFinding(
                    id = "gpu-off",
                    area = DiagnosticArea.GPU,
                    status = DiagnosticStatus.STOPPED,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_gpu_off),
                    evidence = listOf(diagText(R.string.diagnostics_software_rendering_selected)),
                    impact = diagText(R.string.diagnostics_none),
                )
            !input.gpuActive ->
                DiagnosticFinding(
                    id = "gpu-fallback",
                    area = DiagnosticArea.GPU,
                    status = DiagnosticStatus.WARNING,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_gpu_fallback),
                    evidence = listOf(diagText(R.string.diagnostics_gpu_wanted_inactive)),
                    impact = diagText(R.string.diagnostics_gpu_fallback_impact),
                    nextAction = diagText(R.string.diagnostics_gpu_fallback_next),
                    recovery =
                        listOf(
                            RecoveryOption(
                                id = "open-linux-settings-gpu",
                                kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                label = diagText(R.string.diagnostics_open_linux_settings),
                                consequence = diagText(R.string.diagnostics_open_linux_settings_consequence),
                                requiresConfirmation = false,
                            ),
                        ),
                    dismissible = true,
                )
            else ->
                DiagnosticFinding(
                    id = "gpu-active",
                    area = DiagnosticArea.GPU,
                    status = DiagnosticStatus.OK,
                    timestampMs = ts,
                    summary = diagText(R.string.diagnostics_gpu_active),
                    evidence = listOf(diagText(R.string.diagnostics_gpu_active_evidence)),
                    impact = diagText(R.string.diagnostics_none),
                )
        }
    findings += gpuFinding

    if (input.deniedCapabilities.isNotEmpty()) {
        findings +=
            DiagnosticFinding(
                id = "permissions-denied",
                area = DiagnosticArea.PERMISSIONS,
                status = DiagnosticStatus.WARNING,
                timestampMs = ts,
                summary = diagText(R.string.diagnostics_permissions_denied),
                evidence = input.deniedCapabilities.map { diagText(R.string.diagnostics_permission_denied_item, it) },
                impact = diagText(R.string.diagnostics_permissions_impact),
                nextAction = diagText(R.string.diagnostics_permissions_next),
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "open-permissions",
                            kind = RecoveryActionKind.OPEN_PERMISSIONS,
                            label = diagText(R.string.diagnostics_open_permissions),
                            consequence = diagText(R.string.diagnostics_open_permissions_consequence),
                            requiresConfirmation = false,
                        ),
                    ),
                dismissible = true,
            )
    }

    val visibleFindings = findings.filterNot { it.dismissible && it.id in dismissals }
    return DiagnosticReport(generatedAtMs = ts, findings = visibleFindings, deepProbe = deepProbe)
}

suspend fun runDeepProbe(
    installed: Boolean,
    stopped: Boolean,
    timeoutMs: Long = DEFAULT_DEEP_PROBE_TIMEOUT_MS,
    clockMs: () -> Long = System::currentTimeMillis,
    probe: suspend () -> DeepProbeResult,
): DeepProbeResult {
    if (!installed) {
        return DeepProbeResult(
            status = DiagnosticStatus.UNAVAILABLE,
            summary = diagText(R.string.diagnostics_probe_skipped_not_installed),
        )
    }
    if (stopped) {
        return DeepProbeResult(
            status = DiagnosticStatus.STOPPED,
            summary = diagText(R.string.diagnostics_probe_skipped_stopped),
        )
    }
    val start = clockMs()
    return try {
        val res = withTimeout(timeoutMs) { probe() }
        res.copy(durationMs = (clockMs() - start).coerceAtLeast(0L))
    } catch (_: TimeoutCancellationException) {
        DeepProbeResult(
            status = DiagnosticStatus.UNAVAILABLE,
            summary = diagText(R.string.diagnostics_probe_timed_out),
            evidence = listOf(diagText(R.string.diagnostics_probe_timeout_evidence, timeoutMs)),
            durationMs = (clockMs() - start).coerceAtLeast(0L),
            timedOut = true,
        )
    } catch (_: CancellationException) {
        DeepProbeResult(
            status = DiagnosticStatus.UNAVAILABLE,
            summary = diagText(R.string.diagnostics_probe_cancelled),
            durationMs = (clockMs() - start).coerceAtLeast(0L),
            cancelled = true,
        )
    }
}

interface RecoveryOps {
    suspend fun retrySetupStep(): Boolean

    fun isolateWidget(fileName: String): Boolean

    suspend fun restoreWidgetRevision(fileName: String): Boolean

    fun openPermissions(): Boolean

    fun openLinuxSettings(): Boolean

    fun openActivity(): Boolean
}

data class RecoveryOutcome(
    val optionId: String,
    val succeeded: Boolean,
    val verified: Boolean,
    val stoppedAfterFailure: Boolean,
    val message: DiagText,
)

class RecoveryExecutor(
    private val ops: RecoveryOps,
) {
    private val failedTargets = HashSet<String>()

    fun hasFailed(optionId: String): Boolean = optionId in failedTargets

    suspend fun execute(option: RecoveryOption): RecoveryOutcome {
        if (option.id in failedTargets) {
            return RecoveryOutcome(
                optionId = option.id,
                succeeded = false,
                verified = false,
                stoppedAfterFailure = true,
                message = diagText(R.string.diagnostics_recovery_stopped),
            )
        }
        val ok =
            when (option.kind) {
                RecoveryActionKind.RETRY_SETUP_STEP -> ops.retrySetupStep()
                RecoveryActionKind.ISOLATE_WIDGET -> option.target?.let(ops::isolateWidget) ?: false
                RecoveryActionKind.RESTORE_WIDGET_REVISION -> option.target?.let { ops.restoreWidgetRevision(it) } ?: false
                RecoveryActionKind.OPEN_PERMISSIONS -> ops.openPermissions()
                RecoveryActionKind.OPEN_LINUX_SETTINGS -> ops.openLinuxSettings()
                RecoveryActionKind.OPEN_ACTIVITY -> ops.openActivity()
            }
        if (!ok) {
            if (option.requiresConfirmation) failedTargets += option.id
            return RecoveryOutcome(
                optionId = option.id,
                succeeded = false,
                verified = false,
                stoppedAfterFailure = option.requiresConfirmation,
                message = diagText(R.string.diagnostics_recovery_failed, option.label),
            )
        }
        return RecoveryOutcome(
            optionId = option.id,
            succeeded = true,
            verified = true,
            stoppedAfterFailure = false,
            message = diagText(R.string.diagnostics_recovery_verified, option.label),
        )
    }
}

class DiagnosticDismissals(
    private val file: File,
) {
    private val lock = Any()
    private var dismissed: Set<String> = read()

    fun all(): Set<String> = synchronized(lock) { dismissed }

    fun dismiss(id: String) {
        synchronized(lock) {
            if (id in dismissed) return
            dismissed = dismissed + id
            write(dismissed)
        }
    }

    fun clear() {
        synchronized(lock) {
            if (dismissed.isEmpty()) return
            dismissed = emptySet()
            write(dismissed)
        }
    }

    private fun read(): Set<String> {
        val json = runCatching { Versioned.readFile(file, VERSION) }.getOrNull() ?: return emptySet()
        return json.optJSONArray("dismissed")?.strings()?.toSet().orEmpty()
    }

    private fun write(ids: Set<String>) {
        Versioned.writeFile(file, VERSION, JSONObject().put("dismissed", JSONArray(ids.sorted())))
    }

    companion object {
        const val VERSION = 1
        const val FILE_NAME = "diagnostics-dismissals.json"
    }
}

object ShareableDiagnosticsReport {
    enum class ExportSection(
        val wire: String,
    ) {
        VERSIONS("versions"),
        STATUS_SUMMARY("status_summary"),
        COUNTS("counts"),
        TIMINGS("timings"),
    }

    data class ExportPreview(
        val includedSections: Set<ExportSection>,
        val text: String,
    )

    fun buildExport(
        report: DiagnosticReport,
        input: DiagnosticInput,
        sections: Set<ExportSection> = ExportSection.entries.toSet(),
        nowMs: Long = report.generatedAtMs,
    ): ExportPreview {
        val sb = StringBuilder()
        sb.appendLine("Omalauncher Diagnostics Report")
        if (ExportSection.VERSIONS in sections) {
            sb.appendLine("[versions]")
            sb.appendLine("app_version=${sanitizeToken(input.appVersionName)}")
            sb.appendLine("app_code=${input.appVersionCode}")
            sb.appendLine("owl_level=${input.owlLevel}")
            sb.appendLine("android_sdk=${input.androidSdk}")
        }
        if (ExportSection.STATUS_SUMMARY in sections) {
            sb.appendLine("[status_summary]")
            sb.appendLine("overall=${report.overallStatus.name}")
            val byArea =
                report.findings
                    .groupBy { it.area }
                    .mapValues { (_, list) -> list.maxBy { it.status.severity }.status }
            for (area in DiagnosticArea.entries) {
                val status = byArea[area] ?: DiagnosticStatus.OK
                sb.appendLine("${area.wire}=${status.name}")
            }
            report.deepProbe?.let {
                sb.appendLine("deep_probe=${it.status.name}")
                sb.appendLine("deep_probe_timed_out=${it.timedOut}")
                sb.appendLine("deep_probe_cancelled=${it.cancelled}")
            }
        }
        if (ExportSection.COUNTS in sections) {
            sb.appendLine("[counts]")
            sb.appendLine("loaded_widgets=${input.loadedWidgets}")
            sb.appendLine("broken_widgets=${input.widgets.count { it.health == WidgetHealth.BROKEN }}")
            sb.appendLine("stale_widgets=${input.widgets.count { it.health == WidgetHealth.STALE }}")
            sb.appendLine("quarantined_widgets=${input.widgets.count { it.health == WidgetHealth.QUARANTINED }}")
            sb.appendLine("startup_failures=${input.startupFailures}")
            sb.appendLine("failed_tasks=${input.failedTaskCount}")
            sb.appendLine("interrupted_tasks=${input.interruptedTaskCount}")
            sb.appendLine("overdue_resources=${input.overdueResources}")
            sb.appendLine("held_runs=${input.heldRuns}")
            sb.appendLine("stale_windows=${input.staleWindowCount}")
            sb.appendLine("denied_capabilities=${input.deniedCapabilities.size}")
            sb.appendLine("free_space_bucket=${spaceBucket(input.freeSpaceBytes)}")
            sb.appendLine("memory_used_bucket=${memoryBucket(input.memoryUsedBytes)}")
        }
        if (ExportSection.TIMINGS in sections) {
            sb.appendLine("[timings]")
            sb.appendLine("report_age=${ageBucket(nowMs - report.generatedAtMs)}")
            sb.appendLine("deep_probe_duration=${durationBucket(report.deepProbe?.durationMs)}")
        }
        return ExportPreview(includedSections = sections, text = sb.toString().trimEnd())
    }

    fun writeTempExport(
        shareDir: File,
        text: String,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = EXPORT_TTL_MS,
    ): File {
        shareDir.mkdirs()
        expireOldExports(shareDir, nowMs, maxAgeMs)
        val out = File(shareDir, "$EXPORT_PREFIX$nowMs$EXPORT_SUFFIX")
        out.writeText(text)
        return out
    }

    fun expireOldExports(
        shareDir: File,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = EXPORT_TTL_MS,
    ) {
        if (!shareDir.isDirectory) return
        shareDir.listFiles()?.forEach { file ->
            if (file.name.startsWith(EXPORT_PREFIX) && file.name.endsWith(EXPORT_SUFFIX)) {
                if (nowMs - file.lastModified() >= maxAgeMs) {
                    file.delete()
                }
            }
        }
    }

    fun deleteExportFile(file: File?) {
        file?.delete()
    }

    private fun sanitizeToken(raw: String): String =
        raw.filter { it.isLetterOrDigit() || it in setOf('.', '-', '_') }.ifEmpty { "unknown" }

    private fun spaceBucket(bytes: Long): String =
        when {
            bytes < 500L * BYTES_PER_MB -> "<500MB"
            bytes < 2_000L * BYTES_PER_MB -> "500MB-2GB"
            bytes < 10_000L * BYTES_PER_MB -> "2GB-10GB"
            else -> ">10GB"
        }

    private fun memoryBucket(bytes: Long): String =
        when {
            bytes <= 0L -> "0MB"
            bytes < 32L * BYTES_PER_MB -> "<32MB"
            bytes < 128L * BYTES_PER_MB -> "32-128MB"
            else -> ">128MB"
        }

    private fun ageBucket(ageMs: Long): String =
        when {
            ageMs < 60_000L -> "<1m"
            ageMs < 300_000L -> "1-5m"
            else -> ">5m"
        }

    private fun durationBucket(durationMs: Long?): String =
        when {
            durationMs == null -> "none"
            durationMs < 100L -> "<100ms"
            durationMs < 500L -> "100-500ms"
            durationMs < 2_000L -> "500-2000ms"
            else -> ">2000ms"
        }

    private const val EXPORT_PREFIX = "diagnostics-report-"
    private const val EXPORT_SUFFIX = ".txt"
    const val EXPORT_TTL_MS = 60L * 60L * 1000L
}

private const val BYTES_PER_MB = 1_048_576L
private const val LOW_SPACE_ERROR_BYTES = 500L * BYTES_PER_MB
private const val LOW_SPACE_WARN_BYTES = 2_000L * BYTES_PER_MB
const val DEFAULT_DEEP_PROBE_TIMEOUT_MS = 5_000L
