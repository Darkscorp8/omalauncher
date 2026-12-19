package dev.omalauncher.ui.settings

import android.app.Activity
import android.content.Intent
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import dev.omalauncher.BuildConfig
import dev.omalauncher.EditorActivity
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestPriorityPolicy
import dev.omalauncher.linux.OsPrioritySupport
import dev.omalauncher.linux.Subsystem
import dev.omalauncher.system.DeepProbeResult
import dev.omalauncher.system.DiagnosticDismissals
import dev.omalauncher.system.DiagnosticStatus
import dev.omalauncher.system.DiagnosticsInterval
import dev.omalauncher.system.DiagnosticsScope
import dev.omalauncher.system.DiagnosticsSnapshot
import dev.omalauncher.system.RecoveryExecutor
import dev.omalauncher.system.RecoveryOps
import dev.omalauncher.system.RecoveryOption
import dev.omalauncher.system.ShareableDiagnosticsReport
import dev.omalauncher.system.buildLocalReport
import dev.omalauncher.system.captureDiagnosticInput
import dev.omalauncher.system.captureDiagnostics
import dev.omalauncher.system.runDeepProbe
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.runtime.OwlProfiler
import dev.omalauncher.widgets.runtime.ProfileEntry
import dev.omalauncher.widgets.runtime.RevisionProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun DiagnosticsScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
    onOpenPermissions: () -> Unit = {},
    onOpenLinuxSettings: () -> Unit = {},
    onOpenActivity: () -> Unit = {},
) {
    var interval by remember { mutableStateOf(DiagnosticsInterval.MANUAL) }
    var scope by remember { mutableStateOf(DiagnosticsScope.ALL) }
    var baseline by remember { mutableStateOf<DiagnosticsSnapshot?>(null) }
    var current by remember { mutableStateOf(captureDiagnostics(runtime)) }
    var profile by remember { mutableStateOf(OwlProfiler.snapshot()) }
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val dismissals = remember(context) { DiagnosticDismissals(File(context.filesDir, DiagnosticDismissals.FILE_NAME)) }
    var dismissedIds by remember { mutableStateOf(dismissals.all()) }
    var diagnosticInput by remember { mutableStateOf(captureDiagnosticInput(runtime)) }
    var deepProbe by remember { mutableStateOf<DeepProbeResult?>(null) }
    var deepProbeJob by remember { mutableStateOf<Job?>(null) }
    var pendingConfirm by remember { mutableStateOf<RecoveryOption?>(null) }
    var recoveryMessage by remember { mutableStateOf<String?>(null) }
    var showExportPreview by remember { mutableStateOf(false) }
    var exportSections by remember { mutableStateOf(ShareableDiagnosticsReport.ExportSection.entries.toSet()) }
    var pendingShareFile by remember { mutableStateOf<File?>(null) }

    val shareLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_CANCELED) {
                ShareableDiagnosticsReport.deleteExportFile(pendingShareFile)
                pendingShareFile = null
            }
        }

    DisposableEffect(Unit) {
        ShareableDiagnosticsReport.expireOldExports(File(context.cacheDir, "share"))
        onDispose {
            deepProbeJob?.cancel()
        }
    }

    val recoveryExecutor =
        remember(runtime) {
            RecoveryExecutor(
                object : RecoveryOps {
                    override suspend fun retrySetupStep(): Boolean {
                        if (runtime.linuxStopped) return false
                        runtime.bootstrap.runBacklog()
                        return runtime.bootstrap.updates.value !is dev.omalauncher.linux.JobState.Failed
                    }

                    override fun isolateWidget(fileName: String): Boolean {
                        val spec = runtime.widgets.specs.firstOrNull { it.file.name == fileName } ?: return false
                        runtime.widgets.disable(spec)
                        return runtime.recovery.startup.isQuarantined(fileName)
                    }

                    override fun restoreWidgetRevision(fileName: String): Boolean {
                        val spec = runtime.widgets.specs.firstOrNull { it.file.name == fileName } ?: return false
                        if (runtime.recovery.revisions.latestUsable(spec.id) == null) return false
                        runtime.widgets.restore(spec)
                        return true
                    }

                    override fun openPermissions(): Boolean {
                        onOpenPermissions()
                        return true
                    }

                    override fun openLinuxSettings(): Boolean {
                        onOpenLinuxSettings()
                        return true
                    }

                    override fun openActivity(): Boolean {
                        onOpenActivity()
                        return true
                    }
                },
            )
        }

    LaunchedEffect(interval) {
        val ms = interval.refreshMs ?: return@LaunchedEffect
        while (true) {
            delay(ms)
            current = captureDiagnostics(runtime)
            diagnosticInput = captureDiagnosticInput(runtime)
            if (BuildConfig.DEBUG) profile = OwlProfiler.snapshot()
        }
    }

    val delta = remember(current, baseline) { current.since(baseline) }
    val report =
        remember(diagnosticInput, dismissedIds, deepProbe) {
            buildLocalReport(diagnosticInput, dismissedIds, deepProbe)
        }

    OverlayPanel(stringResource(R.string.diagnostics_title), onDismiss, contentWidth = ReadingWidth) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(
                stringResource(R.string.diagnostics_note),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )

            Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    val windowText =
                        if (delta.isReset) {
                            stringResource(R.string.diagnostics_window_reset, delta.elapsedMs / MS_PER_SEC)
                        } else {
                            stringResource(R.string.diagnostics_window_start)
                        }
                    BasicText(windowText, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BracketAction(stringResource(R.string.diagnostics_refresh), Palette.accent) {
                            current = captureDiagnostics(runtime)
                            diagnosticInput = captureDiagnosticInput(runtime)
                            if (BuildConfig.DEBUG) profile = OwlProfiler.snapshot()
                        }
                        BracketAction(stringResource(R.string.diagnostics_reset), Palette.foreground) {
                            val snap = captureDiagnostics(runtime)
                            baseline = snap
                            current = snap
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(stringResource(R.string.diagnostics_interval) + ":", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    for (option in DiagnosticsInterval.entries) {
                        val label =
                            when (option) {
                                DiagnosticsInterval.MANUAL -> stringResource(R.string.diagnostics_interval_manual)
                                DiagnosticsInterval.TWO_SECONDS -> stringResource(R.string.diagnostics_interval_2s)
                                DiagnosticsInterval.FIVE_SECONDS -> stringResource(R.string.diagnostics_interval_5s)
                            }
                        BracketAction(label, if (interval == option) Palette.accent else Palette.muted) {
                            interval = option
                            current = captureDiagnostics(runtime)
                        }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    BasicText(stringResource(R.string.diagnostics_scope) + ":", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    for (option in DiagnosticsScope.entries) {
                        val label =
                            when (option) {
                                DiagnosticsScope.ALL -> stringResource(R.string.diagnostics_scope_all)
                                DiagnosticsScope.WIDGETS -> stringResource(R.string.diagnostics_scope_widgets)
                                DiagnosticsScope.LINUX -> stringResource(R.string.diagnostics_scope_linux)
                            }
                        BracketAction(label, if (scope == option) Palette.accent else Palette.muted) {
                            scope = option
                        }
                    }
                }
            }

            if (scope == DiagnosticsScope.ALL) {
                Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        BasicText(stringResource(R.string.diagnostics_section_health), style = Mono.copy(fontSize = TextSize.Item))
                        BasicText(
                            stringResource(R.string.diagnostics_overall_status, report.overallStatus.name),
                            style = Mono.copy(color = statusColor(report.overallStatus), fontSize = TextSize.Small),
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (deepProbeJob?.isActive == true) {
                            BasicText(
                                stringResource(R.string.diagnostics_deep_check_running),
                                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                            )
                            BracketAction(stringResource(R.string.diagnostics_deep_check_cancel), Palette.red) {
                                deepProbeJob?.cancel()
                                deepProbeJob = null
                            }
                        } else {
                            BracketAction(stringResource(R.string.diagnostics_deep_check), Palette.accent) {
                                deepProbeJob =
                                    uiScope.launch {
                                        val res =
                                            runDeepProbe(
                                                installed = diagnosticInput.linuxInstalled,
                                                stopped = diagnosticInput.linuxStopped,
                                            ) {
                                                withContext(Dispatchers.IO) {
                                                    val proc = runtime.proot.process("pacman -Qk --quiet 2>&1 | head -n 20", GuestOwner.System(Subsystem.DIAGNOSTICS)).start()
                                                    val lines = proc.inputStream.bufferedReader().readLines()
                                                    val code = proc.waitFor()
                                                    if (code == 0) {
                                                        DeepProbeResult(DiagnosticStatus.OK, "Guest package check passed")
                                                    } else {
                                                        DeepProbeResult(
                                                            DiagnosticStatus.WARNING,
                                                            "Guest package check returned $code",
                                                            lines.filter { it.isNotBlank() }.take(3),
                                                        )
                                                    }
                                                }
                                            }
                                        deepProbe = res
                                        deepProbeJob = null
                                    }
                            }
                        }
                        BracketAction(
                            stringResource(if (showExportPreview) R.string.diagnostics_export_hide else R.string.diagnostics_export_preview),
                            Palette.foreground,
                        ) {
                            showExportPreview = !showExportPreview
                        }
                    }
                    recoveryMessage?.let { msg ->
                        BasicText(msg, style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
                    }
                    deepProbe?.let { probe ->
                        BasicText(
                            "${probe.status.name}: ${probe.summary} (${probe.durationMs} ms)",
                            style = Mono.copy(color = statusColor(probe.status), fontSize = TextSize.Small),
                        )
                    }
                    for (finding in report.findings) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            BasicText(
                                "[${finding.status.name}] ${finding.summary}",
                                style = Mono.copy(color = statusColor(finding.status), fontSize = TextSize.Small),
                            )
                            if (finding.evidence.isNotEmpty()) {
                                BasicText(
                                    finding.evidence.joinToString("; "),
                                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                                )
                            }
                            if (finding.status != DiagnosticStatus.OK) {
                                BasicText(
                                    stringResource(R.string.diagnostics_impact_label, finding.impact),
                                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                                )
                                finding.nextAction?.let { next ->
                                    BasicText(
                                        stringResource(R.string.diagnostics_next_label, next),
                                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                                    )
                                }
                            }
                            if (finding.recovery.isNotEmpty() || finding.dismissible) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (option in finding.recovery) {
                                        BracketAction(option.label, Palette.accent) {
                                            if (option.requiresConfirmation) {
                                                pendingConfirm = option
                                            } else {
                                                uiScope.launch {
                                                    val outcome = recoveryExecutor.execute(option)
                                                    recoveryMessage = outcome.message
                                                    diagnosticInput = captureDiagnosticInput(runtime)
                                                }
                                            }
                                        }
                                    }
                                    if (finding.dismissible) {
                                        BracketAction(stringResource(R.string.diagnostics_dismiss), Palette.muted) {
                                            dismissals.dismiss(finding.id)
                                            dismissedIds = dismissals.all()
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (showExportPreview) {
                        val preview = remember(report, diagnosticInput, exportSections) {
                            ShareableDiagnosticsReport.buildExport(report, diagnosticInput, exportSections)
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (section in ShareableDiagnosticsReport.ExportSection.entries) {
                                val included = section in exportSections
                                val name = stringResource(section.labelRes())
                                BracketAction(
                                    if (included) "+ $name" else "- $name",
                                    if (included) Palette.accent else Palette.muted,
                                ) {
                                    exportSections =
                                        if (included && exportSections.size > 1) {
                                            exportSections - section
                                        } else {
                                            exportSections + section
                                        }
                                }
                            }
                        }
                        BasicText(preview.text, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                        BracketAction(stringResource(R.string.diagnostics_export_share), Palette.accent) {
                            val file = ShareableDiagnosticsReport.writeTempExport(File(context.cacheDir, "share"), preview.text)
                            pendingShareFile = file
                            val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                            val send =
                                Intent(Intent.ACTION_SEND)
                                    .setType("text/plain")
                                    .putExtra(Intent.EXTRA_STREAM, uri)
                                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            shareLauncher.launch(Intent.createChooser(send, null))
                        }
                    }
                }

                Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(stringResource(R.string.diagnostics_section_power), style = Mono.copy(fontSize = TextSize.Item))
                    BasicText(
                        stringResource(
                            R.string.diagnostics_power_state,
                            yesNo(delta.power.powerSave),
                            yesNo(delta.power.charging),
                            yesNo(delta.power.batteryLow),
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    BasicText(
                        stringResource(
                            R.string.diagnostics_thermal_state,
                            thermalLabel(delta.power.thermal),
                            yesNo(delta.power.savingFrames),
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    BasicText(
                        stringResource(
                            R.string.diagnostics_policy_ceilings,
                            delta.powerChoice.word,
                            delta.ceilings.maxFps.toInt(),
                            delta.ceilings.refreshStretch,
                            delta.windowCapFps,
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }
                Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(stringResource(R.string.diagnostics_section_memory), style = Mono.copy(fontSize = TextSize.Item))
                    val mem = delta.memory
                    BasicText(
                        stringResource(
                            R.string.diagnostics_memory_summary,
                            mem.exactBytes / BYTES_PER_KB,
                            mem.estimatedBytes / BYTES_PER_KB,
                            mem.totalLimitBytes / BYTES_PER_KB,
                            mem.headroomBytes / BYTES_PER_KB,
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    BasicText(
                        stringResource(
                            R.string.diagnostics_memory_activity,
                            mem.peakBytes / BYTES_PER_KB,
                            mem.reclaimedBytes / BYTES_PER_KB,
                            mem.reclaimCount,
                            mem.throttledAllocations,
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    for (pool in mem.pools) {
                        BasicText(
                            stringResource(
                                R.string.diagnostics_memory_pool_row,
                                pool.id,
                                pool.role.name.lowercase(),
                                pool.accuracy.name.lowercase(),
                                pool.bytes / BYTES_PER_KB,
                                pool.entries,
                            ),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                    }
                }
            }

            if (scope == DiagnosticsScope.ALL || scope == DiagnosticsScope.WIDGETS) {
                Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(stringResource(R.string.diagnostics_section_widgets), style = Mono.copy(fontSize = TextSize.Item))
                    BasicText(
                        stringResource(
                            R.string.diagnostics_scheduler_line,
                            delta.schedulerWakeups,
                            delta.schedulerWaiting,
                            delta.loadedWidgets,
                            delta.animatedWidgets,
                            delta.pausedWidgets,
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    BasicText(
                        stringResource(
                            R.string.diagnostics_widget_work_line,
                            delta.refreshes,
                            delta.refreshNanos / NANOS_PER_MS,
                            delta.triggerRuns,
                            delta.triggerNanos / NANOS_PER_MS,
                            delta.frameRuns,
                            delta.frameNanos / NANOS_PER_MS,
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    BasicText(
                        stringResource(
                            R.string.diagnostics_widget_extra_line,
                            delta.guestRuns,
                            delta.heldRuns,
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    BasicText(
                        if (delta.evaluationsEnabled) {
                            stringResource(R.string.diagnostics_eval_line, delta.evaluations)
                        } else {
                            stringResource(R.string.diagnostics_eval_disabled)
                        },
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                    BasicText(
                        stringResource(
                            R.string.diagnostics_shared_line,
                            delta.sharedSources.requestsMade,
                            delta.sharedSources.duplicatesAvoided,
                            delta.sharedSources.deliveries,
                            delta.sharedSources.sharedBytes,
                        ),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }

                Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(stringResource(R.string.diagnostics_section_top_widgets), style = Mono.copy(fontSize = TextSize.Item))
                    val top = delta.topWidgets()
                    if (top.isEmpty()) {
                        BasicText(
                            stringResource(R.string.diagnostics_top_widgets_none),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                    } else {
                        for (w in top) {
                            BasicText(
                                stringResource(
                                    R.string.diagnostics_top_widget_row,
                                    w.name,
                                    w.totalCallbacks,
                                    w.totalNanos / NANOS_PER_MS,
                                    w.refreshes,
                                    w.triggerRuns,
                                    w.frameRuns,
                                ),
                                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                            )
                        }
                    }
                }

                if (BuildConfig.DEBUG) {
                    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            BasicText(stringResource(R.string.diagnostics_section_profiler), style = Mono.copy(fontSize = TextSize.Item))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (profile.active) {
                                    BracketAction(stringResource(R.string.diagnostics_profiler_stop), Palette.accent) {
                                        OwlProfiler.stop()
                                        profile = OwlProfiler.snapshot()
                                    }
                                } else {
                                    BracketAction(stringResource(R.string.diagnostics_profiler_start), Palette.accent) {
                                        OwlProfiler.start()
                                        profile = OwlProfiler.snapshot()
                                    }
                                }
                                BracketAction(stringResource(R.string.diagnostics_profiler_clear), Palette.foreground) {
                                    OwlProfiler.clear()
                                    profile = OwlProfiler.snapshot()
                                }
                            }
                        }
                        val statusText =
                            if (profile.active) {
                                val leftSec = ((profile.expiresAtMs - System.currentTimeMillis()) / MS_PER_SEC).coerceAtLeast(0L)
                                stringResource(R.string.diagnostics_profiler_active, leftSec)
                            } else {
                                stringResource(R.string.diagnostics_profiler_off)
                            }
                        BasicText(statusText, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                        val rows =
                            profile.revisions
                                .flatMap { rev ->
                                    val stale = delta.sourceDigests[rev.widgetName] != rev.sourceDigest
                                    rev.entries.map { entry -> Triple(rev, entry, stale) }
                                }.sortedWith(
                                    compareByDescending<Triple<RevisionProfile, ProfileEntry, Boolean>> { it.second.selfNanos }
                                        .thenByDescending { it.second.inclusiveNanos }
                                        .thenByDescending { it.second.count },
                                ).take(MAX_PROFILER_ROWS)
                        if (rows.isEmpty()) {
                            BasicText(stringResource(R.string.diagnostics_profiler_none), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                        } else {
                            for ((rev, entry, stale) in rows) {
                                val k = entry.key
                                val relFile = k.file ?: rev.widgetName
                                val canOpen = !stale && k.line > 0 && runtime.bootstrap.wanted && File(runtime.widgets.dir, relFile).isFile
                                val rowMod =
                                    if (canOpen) {
                                        Modifier.clickable {
                                            val guestPath = "/root/${WidgetEngine.GUEST_DIR}/$relFile"
                                            context.startActivity(EditorActivity.intent(context, guestPath, line = k.line))
                                        }
                                    } else {
                                        Modifier
                                    }
                                Column(rowMod) {
                                    BasicText(
                                        formatProfilerRow(rev, entry),
                                        style = Mono.copy(color = if (canOpen) Palette.accent else Palette.muted, fontSize = TextSize.Small),
                                    )
                                    if (stale) {
                                        BasicText(
                                            stringResource(R.string.diagnostics_profiler_stale),
                                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (scope == DiagnosticsScope.ALL || scope == DiagnosticsScope.LINUX) {
                Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(stringResource(R.string.diagnostics_section_linux), style = Mono.copy(fontSize = TextSize.Item))
                    if (!delta.linux.installed) {
                        BasicText(
                            stringResource(R.string.diagnostics_linux_not_installed),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                    } else {
                        BasicText(
                            stringResource(
                                R.string.diagnostics_linux_loops,
                                loopState(delta.linux.procShimActive),
                                delta.procShimWakes,
                                loopState(delta.linux.deviceSyncActive),
                                yesNo(delta.linux.updatesChecking),
                            ),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                        BasicText(
                            stringResource(
                                R.string.diagnostics_linux_windows,
                                delta.linux.openWindows,
                                delta.windowFrames,
                                delta.windowDrawNanos / NANOS_PER_MS,
                            ),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                        BasicText(
                            stringResource(
                                R.string.diagnostics_linux_resources,
                                delta.linux.openSources,
                                delta.linux.openStreams,
                                delta.linux.openTerminals,
                                delta.linux.overdueResources,
                            ),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                        val gp = delta.linux.guestPriority
                        val requested = stringResource(gp.requestedPolicy.labelRes())
                        val support =
                            gp.fallbackReason?.let { reason -> priorityFallbackLabelRes(reason)?.let { stringResource(it) } ?: reason }
                                ?: stringResource(gp.osPrioritySupport.labelRes())
                        BasicText(
                            stringResource(
                                R.string.diagnostics_linux_priority,
                                requested,
                                gp.appliedJobCap,
                                gp.configuredJobMax,
                                gp.appliedShellDeferrableCap,
                                support,
                                gp.adjustedProcessCount,
                            ),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                    }
                }
            }
        }
        pendingConfirm?.let { option ->
            ConfirmDialog(
                title = stringResource(R.string.diagnostics_confirm_title),
                message = option.consequence,
                confirm = stringResource(R.string.diagnostics_confirm_apply),
                onDismiss = { pendingConfirm = null },
                confirmColor = Palette.accent,
                onConfirm = {
                    val chosen = option
                    pendingConfirm = null
                    uiScope.launch {
                        val outcome = recoveryExecutor.execute(chosen)
                        recoveryMessage = outcome.message
                        diagnosticInput = captureDiagnosticInput(runtime)
                    }
                },
            )
        }
    }
}

@Composable
private fun statusColor(status: DiagnosticStatus) =
    when (status) {
        DiagnosticStatus.OK -> Palette.accent
        DiagnosticStatus.WARNING -> Palette.named("yellow") ?: Palette.foreground
        DiagnosticStatus.ERROR -> Palette.red
        DiagnosticStatus.STOPPED, DiagnosticStatus.UNAVAILABLE -> Palette.muted
    }

@Composable
private fun yesNo(on: Boolean): String = stringResource(if (on) R.string.diagnostics_yes else R.string.diagnostics_no)

@Composable
private fun loopState(active: Boolean): String = stringResource(if (active) R.string.diagnostics_loop_active else R.string.diagnostics_loop_parked)

@Composable
private fun thermalLabel(status: Int): String =
    stringResource(
        when {
            status >= PowerManager.THERMAL_STATUS_CRITICAL -> R.string.diagnostics_thermal_critical
            status == PowerManager.THERMAL_STATUS_SEVERE -> R.string.diagnostics_thermal_severe
            status == PowerManager.THERMAL_STATUS_MODERATE -> R.string.diagnostics_thermal_moderate
            status == PowerManager.THERMAL_STATUS_LIGHT -> R.string.diagnostics_thermal_light
            else -> R.string.diagnostics_thermal_none
        },
    )

private fun formatProfilerRow(
    rev: RevisionProfile,
    entry: ProfileEntry,
): String {
    val k = entry.key
    val loc = "${k.file ?: rev.widgetName}:${k.line}"
    val sym = k.symbol?.let { " [$it]" }.orEmpty()
    val caller = if (k.callLine > 0) " <- ${k.callFile ?: rev.widgetName}:${k.callLine}" else ""
    return "${k.kind.label} $loc$sym$caller  x${entry.count}  self=${entry.selfNanos / 1_000L}us incl=${entry.inclusiveNanos / 1_000L}us"
}

private const val NANOS_PER_MS = 1_000_000L
private const val MS_PER_SEC = 1_000L
private const val BYTES_PER_KB = 1_024L
private const val MAX_PROFILER_ROWS = 10

private fun ShareableDiagnosticsReport.ExportSection.labelRes(): Int =
    when (this) {
        ShareableDiagnosticsReport.ExportSection.VERSIONS -> R.string.diagnostics_export_versions
        ShareableDiagnosticsReport.ExportSection.STATUS_SUMMARY -> R.string.diagnostics_export_status
        ShareableDiagnosticsReport.ExportSection.COUNTS -> R.string.diagnostics_export_counts
        ShareableDiagnosticsReport.ExportSection.TIMINGS -> R.string.diagnostics_export_timings
    }

private fun GuestPriorityPolicy.labelRes(): Int =
    when (this) {
        GuestPriorityPolicy.ADAPTIVE -> R.string.diagnostics_policy_adaptive
        GuestPriorityPolicy.SCHEDULING_ONLY -> R.string.diagnostics_policy_scheduling
        GuestPriorityPolicy.OFF -> R.string.diagnostics_policy_off
    }

private fun OsPrioritySupport.labelRes(): Int =
    when (this) {
        OsPrioritySupport.UNTESTED -> R.string.diagnostics_support_untested
        OsPrioritySupport.VERIFIED -> R.string.diagnostics_support_verified
        OsPrioritySupport.UNSUPPORTED -> R.string.diagnostics_support_unsupported
        OsPrioritySupport.IRREVERSIBLE -> R.string.diagnostics_support_irreversible
        OsPrioritySupport.DISABLED -> R.string.diagnostics_support_disabled
    }

private fun priorityFallbackLabelRes(reason: String): Int? =
    when (reason) {
        "priority_read_unavailable" -> R.string.diagnostics_priority_read_unavailable
        "priority_write_denied" -> R.string.diagnostics_priority_write_denied
        "priority_restore_failed" -> R.string.diagnostics_priority_restore_failed
        else -> null
    }
