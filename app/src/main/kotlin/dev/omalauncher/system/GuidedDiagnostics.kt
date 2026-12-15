package dev.omalauncher.system

import dev.omalauncher.BuildConfig
import dev.omalauncher.Runtime
import dev.omalauncher.linux.JobState
import dev.omalauncher.linux.LinuxState
import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.upgrade.strings
import dev.omalauncher.widgets.WidgetHealth
import dev.omalauncher.widgets.lang.Compiler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class DiagnosticStatus(
    val severity: Int,
) {
    OK(0),
    STOPPED(1),
    UNAVAILABLE(1),
    WARNING(2),
    ERROR(3),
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
    val label: String,
    val consequence: String,
    val requiresConfirmation: Boolean,
)

data class DiagnosticFinding(
    val id: String,
    val area: DiagnosticArea,
    val status: DiagnosticStatus,
    val timestampMs: Long,
    val summary: String,
    val evidence: List<String>,
    val impact: String,
    val nextAction: String? = null,
    val recovery: List<RecoveryOption> = emptyList(),
    val dismissible: Boolean = false,
)

data class DeepProbeResult(
    val status: DiagnosticStatus,
    val summary: String,
    val evidence: List<String> = emptyList(),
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

fun captureDiagnosticInput(
    runtime: Runtime,
    clockMs: () -> Long = System::currentTimeMillis,
): DiagnosticInput {
    val now = clockMs()
    val bootstrapState = runtime.bootstrap.state.value
    val installed = bootstrapState == LinuxState.Installed
    val failedState = bootstrapState as? LinuxState.Failed
    val updateJob = runtime.bootstrap.updates.value
    val updateFailed = updateJob as? JobState.Failed
    val resources = runtime.resources.snapshot()
    val memory = runtime.memory.snapshot()
    val widgetStats = runtime.widgets.diagnostics()
    val startupSnap = runtime.recovery.startup.snapshot()
    val taskList = runtime.taskCenter.tasks.value
    val widgetItems =
        runtime.widgets.specs.mapNotNull { spec ->
            val health = runtime.widgets.health(spec)
            if (health == WidgetHealth.RUNNING) {
                null
            } else {
                WidgetDiagnosticItem(
                    fileName = spec.file.name,
                    health = health,
                    errorSummary = spec.error?.lineSequence()?.firstOrNull(),
                    canRestoreRevision = runtime.recovery.revisions.latestUsable(spec.id) != null,
                )
            }
        }
    val archDir = runtime.proot.rootfs
    val pacmanLocalDir = File(archDir, "var/lib/pacman/local")
    val pacmanLock = File(archDir, "var/lib/pacman/db.lck")
    val deniedCaps =
        runtime.capabilities
            .readAll()
            .filterValues { it.state == CapabilityState.BLOCKED && it.reason == CapabilityReason.PERMISSION }
            .keys
            .map { it.wire }
            .sorted()

    return DiagnosticInput(
        capturedAtMs = now,
        appVersionName = BuildConfig.VERSION_NAME,
        appVersionCode = BuildConfig.VERSION_CODE,
        owlLevel = Compiler.LEVEL,
        androidSdk = android.os.Build.VERSION.SDK_INT,
        linuxInstalled = installed,
        linuxStopped = runtime.linuxStopped,
        linuxStarting = runtime.linuxStarting,
        linuxRunning = installed && !runtime.linuxStopped && runtime.proot.procShim.isActive,
        linuxFailedMessage = failedState?.message,
        linuxFailedStage = failedState?.stage?.name,
        setupComplete = runtime.bootstrap.wanted && failedState == null && bootstrapState != LinuxState.NotInstalled,
        setupBacklogFailed = updateFailed != null,
        setupBacklogError = updateFailed?.log?.lastOrNull(),
        packageMetadataPresent = !installed || (pacmanLocalDir.isDirectory && !pacmanLocalDir.list().isNullOrEmpty()),
        pacmanLockPresent = installed && pacmanLock.exists(),
        pacmanJobActive = updateJob is JobState.Working || runtime.updates.job is JobState.Working,
        freeSpaceBytes = runtime.proot.filesDir.usableSpace,
        serviceActive = !runtime.linuxStopped && installed,
        bridgeFailed = false,
        staleWindowCount = 0,
        failedTaskCount = taskList.count { it.state == TaskState.FAILED },
        interruptedTaskCount = taskList.count { it.state == TaskState.INTERRUPTED },
        loadedWidgets = widgetStats.loadedWidgets,
        widgets = widgetItems,
        startupFailures = startupSnap.failures,
        overdueResources = resources.overdueCount,
        heldRuns = widgetStats.widgets.sumOf { it.heldRuns },
        memoryUsedBytes = memory.accountedBytes,
        memoryBudgetBytes = memory.totalLimitBytes,
        gpuSupported = runtime.gpu.supported,
        gpuWanted = runtime.gpu.wanted,
        gpuActive = runtime.gpu.active,
        deniedCapabilities = deniedCaps,
    )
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
                    summary = "Linux setup failed",
                    evidence = listOfNotNull(input.linuxFailedStage?.let { "Stage: $it" }, input.linuxFailedMessage),
                    impact = "Linux apps and guest widgets cannot run.",
                    nextAction = "Retry Linux setup or open Linux settings.",
                    recovery =
                        listOf(
                            RecoveryOption(
                                id = "retry-linux-setup",
                                kind = RecoveryActionKind.RETRY_SETUP_STEP,
                                label = "Retry setup",
                                consequence = "Retries incomplete Linux setup steps without deleting existing files.",
                                requiresConfirmation = true,
                            ),
                            RecoveryOption(
                                id = "open-linux-settings",
                                kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                label = "Open Linux settings",
                                consequence = "Opens Linux settings.",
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
                    summary = "Linux is not installed",
                    evidence = listOf("Rootfs not present"),
                    impact = "Linux apps and guest-backed widgets stay unavailable.",
                    nextAction = "Install Linux in settings if needed.",
                    recovery =
                        listOf(
                            RecoveryOption(
                                id = "open-linux-settings",
                                kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                label = "Open Linux settings",
                                consequence = "Opens Linux settings.",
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
                    summary = "Linux is intentionally stopped",
                    evidence = listOf("Stopped by user"),
                    impact = "Guest apps and guest widgets stay paused until started.",
                    nextAction = "Start Linux in settings when needed.",
                    recovery =
                        listOf(
                            RecoveryOption(
                                id = "open-linux-settings",
                                kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                label = "Open Linux settings",
                                consequence = "Opens Linux settings.",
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
                    summary = "Linux rootfs is ready",
                    evidence = listOf(if (input.linuxRunning) "Guest active" else "On-demand ready"),
                    impact = "None.",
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
                summary = "Setup step failed",
                evidence = listOfNotNull(input.setupBacklogError),
                impact = "Pending Linux configuration steps did not finish.",
                nextAction = "Retry incomplete setup steps.",
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "retry-setup-backlog",
                            kind = RecoveryActionKind.RETRY_SETUP_STEP,
                            label = "Retry setup step",
                            consequence = "Runs pending setup steps without resetting the rootfs.",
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
                summary = "Setup is incomplete",
                evidence = listOf("Setup journal incomplete"),
                impact = "Some packages or configurations may be missing.",
                nextAction = "Retry incomplete setup steps.",
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "retry-setup-incomplete",
                            kind = RecoveryActionKind.RETRY_SETUP_STEP,
                            label = "Retry setup step",
                            consequence = "Runs pending setup steps without resetting the rootfs.",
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
                        summary = "Package metadata is missing",
                        evidence = listOf("Local pacman database directory is missing or empty"),
                        impact = "Package updates and integrity checks cannot verify installed packages.",
                        nextAction = "Open Linux settings to inspect or repair installation.",
                        recovery =
                            listOf(
                                RecoveryOption(
                                    id = "open-linux-settings-pkg",
                                    kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                    label = "Open Linux settings",
                                    consequence = "Opens Linux settings.",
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
                        summary = "Package manager lock file is present",
                        evidence = listOf("Pacman db.lck exists while no update job is running"),
                        impact = "Future package updates may be blocked until the lock is cleared manually.",
                        nextAction = "Verify no package command is running before removing the lock manually.",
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
                    summary = "Insufficient free storage",
                    evidence = listOf("${freeMb} MB free"),
                    impact = "Updates, backups, and Linux installs may fail.",
                    nextAction = "Free storage space on the device.",
                )
        input.freeSpaceBytes < LOW_SPACE_WARN_BYTES ->
            findings +=
                DiagnosticFinding(
                    id = "storage-low",
                    area = DiagnosticArea.STORAGE,
                    status = DiagnosticStatus.WARNING,
                    timestampMs = ts,
                    summary = "Low free storage",
                    evidence = listOf("${freeMb} MB free"),
                    impact = "Large system updates may run out of space.",
                    nextAction = "Free storage space before running updates.",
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
                summary = "Guest bridge failed",
                evidence = listOf("Bridge unavailable while Linux is active"),
                impact = "Notifications, clipboard, or device sync with Linux may not work.",
                nextAction = "Restart Linux from settings.",
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "open-linux-settings-bridge",
                            kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                            label = "Open Linux settings",
                            consequence = "Opens Linux settings.",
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
                summary = "Stale Linux window tasks detected",
                evidence = listOf("${input.staleWindowCount} stale window(s)"),
                impact = "Recents may show closed Linux windows.",
                nextAction = "Return to Home to sweep stale window tasks.",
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
                summary = "Tasks failed or were interrupted",
                evidence = listOf("${input.failedTaskCount} failed, ${input.interruptedTaskCount} interrupted"),
                impact = "Background operations did not complete.",
                nextAction = "Review failed or interrupted tasks in Activity.",
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "open-activity",
                            kind = RecoveryActionKind.OPEN_ACTIVITY,
                            label = "Open Activity",
                            consequence = "Opens the Activity task center.",
                            requiresConfirmation = false,
                        ),
                    ),
                dismissible = true,
            )
    }

    for (widget in input.widgets) {
        val status =
            when (widget.health) {
                WidgetHealth.BROKEN, WidgetHealth.QUARANTINED -> DiagnosticStatus.ERROR
                WidgetHealth.STALE -> DiagnosticStatus.WARNING
                WidgetHealth.RUNNING -> continue
            }
        val options = mutableListOf<RecoveryOption>()
        if (widget.health != WidgetHealth.QUARANTINED) {
            options +=
                RecoveryOption(
                    id = "isolate-${widget.fileName}",
                    kind = RecoveryActionKind.ISOLATE_WIDGET,
                    target = widget.fileName,
                    label = "Isolate widget",
                    consequence = "Quarantines ${widget.fileName} and stops it from running until released.",
                    requiresConfirmation = true,
                )
        }
        if (widget.canRestoreRevision) {
            options +=
                RecoveryOption(
                    id = "restore-${widget.fileName}",
                    kind = RecoveryActionKind.RESTORE_WIDGET_REVISION,
                    target = widget.fileName,
                    label = "Restore last working version",
                    consequence = "Replaces ${widget.fileName} with its previous verified revision.",
                    requiresConfirmation = true,
                )
        }
        findings +=
            DiagnosticFinding(
                id = "widget-${widget.fileName}",
                area = DiagnosticArea.WIDGETS,
                status = status,
                timestampMs = ts,
                summary = "Widget issue: ${widget.fileName} (${widget.health.name.lowercase()})",
                evidence = listOfNotNull(widget.errorSummary),
                impact =
                    if (widget.health == WidgetHealth.QUARANTINED) {
                        "Widget is quarantined and frozen."
                    } else {
                        "Widget failed to compile or run properly."
                    },
                nextAction = "Isolate the widget or restore a verified revision.",
                recovery = options,
            )
    }

    if (input.overdueResources > 0 || input.heldRuns > 0 || (input.memoryBudgetBytes > 0 && input.memoryUsedBytes > input.memoryBudgetBytes)) {
        val evidence = mutableListOf<String>()
        if (input.overdueResources > 0) evidence += "${input.overdueResources} overdue resource lease(s)"
        if (input.heldRuns > 0) evidence += "${input.heldRuns} held widget run(s)"
        if (input.memoryBudgetBytes > 0 && input.memoryUsedBytes > input.memoryBudgetBytes) {
            evidence += "Memory over budget (${input.memoryUsedBytes / BYTES_PER_MB} / ${input.memoryBudgetBytes / BYTES_PER_MB} MB)"
        }
        findings +=
            DiagnosticFinding(
                id = "budgets-pressure",
                area = DiagnosticArea.BUDGETS,
                status = DiagnosticStatus.WARNING,
                timestampMs = ts,
                summary = "Resource or memory budget pressure",
                evidence = evidence,
                impact = "Background widget refreshes may be deferred or trimmed.",
                nextAction = "Reduce active widgets or pause heavy widgets.",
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
                    summary = "Hardware GPU driver unavailable",
                    evidence = listOf("No supported GPU device node"),
                    impact = "Linux apps render in software.",
                )
            !input.gpuWanted ->
                DiagnosticFinding(
                    id = "gpu-off",
                    area = DiagnosticArea.GPU,
                    status = DiagnosticStatus.STOPPED,
                    timestampMs = ts,
                    summary = "GPU acceleration is turned off",
                    evidence = listOf("Software rendering selected"),
                    impact = "None.",
                )
            !input.gpuActive ->
                DiagnosticFinding(
                    id = "gpu-fallback",
                    area = DiagnosticArea.GPU,
                    status = DiagnosticStatus.WARNING,
                    timestampMs = ts,
                    summary = "GPU probe failed; using software rendering",
                    evidence = listOf("GPU wanted but inactive"),
                    impact = "Linux graphical apps use llvmpipe.",
                    nextAction = "Retry GPU check in Linux settings.",
                    recovery =
                        listOf(
                            RecoveryOption(
                                id = "open-linux-settings-gpu",
                                kind = RecoveryActionKind.OPEN_LINUX_SETTINGS,
                                label = "Open Linux settings",
                                consequence = "Opens Linux settings.",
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
                    summary = "GPU acceleration is active",
                    evidence = listOf("Hardware Vulkan/Zink active"),
                    impact = "None.",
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
                summary = "Some permissions are denied",
                evidence = input.deniedCapabilities.map { "Denied: $it" },
                impact = "Features or widgets needing those permissions stay unavailable.",
                nextAction = "Open permission settings to grant access if desired.",
                recovery =
                    listOf(
                        RecoveryOption(
                            id = "open-permissions",
                            kind = RecoveryActionKind.OPEN_PERMISSIONS,
                            label = "Open permissions",
                            consequence = "Opens launcher permission settings.",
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
            summary = "Deep check skipped: Linux is not installed",
        )
    }
    if (stopped) {
        return DeepProbeResult(
            status = DiagnosticStatus.STOPPED,
            summary = "Deep check skipped: Linux is stopped",
        )
    }
    val start = clockMs()
    return try {
        val res = withTimeout(timeoutMs) { probe() }
        res.copy(durationMs = (clockMs() - start).coerceAtLeast(0L))
    } catch (_: TimeoutCancellationException) {
        DeepProbeResult(
            status = DiagnosticStatus.UNAVAILABLE,
            summary = "Deep check timed out",
            evidence = listOf("Exceeded ${timeoutMs} ms limit"),
            durationMs = (clockMs() - start).coerceAtLeast(0L),
            timedOut = true,
        )
    } catch (_: CancellationException) {
        DeepProbeResult(
            status = DiagnosticStatus.UNAVAILABLE,
            summary = "Deep check cancelled",
            durationMs = (clockMs() - start).coerceAtLeast(0L),
            cancelled = true,
        )
    }
}

interface RecoveryOps {
    suspend fun retrySetupStep(): Boolean

    fun isolateWidget(fileName: String): Boolean

    fun restoreWidgetRevision(fileName: String): Boolean

    fun openPermissions(): Boolean

    fun openLinuxSettings(): Boolean

    fun openActivity(): Boolean
}

data class RecoveryOutcome(
    val optionId: String,
    val succeeded: Boolean,
    val verified: Boolean,
    val stoppedAfterFailure: Boolean,
    val message: String,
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
                message = "Stopped after previous failed retry.",
            )
        }
        val ok =
            when (option.kind) {
                RecoveryActionKind.RETRY_SETUP_STEP -> ops.retrySetupStep()
                RecoveryActionKind.ISOLATE_WIDGET -> option.target?.let(ops::isolateWidget) ?: false
                RecoveryActionKind.RESTORE_WIDGET_REVISION -> option.target?.let(ops::restoreWidgetRevision) ?: false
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
                message = "${option.label} failed.",
            )
        }
        return RecoveryOutcome(
            optionId = option.id,
            succeeded = true,
            verified = true,
            stoppedAfterFailure = false,
            message = "${option.label} verified.",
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
