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
import dev.omalauncher.system.DiagText
import dev.omalauncher.system.DiagnosticDismissals
import dev.omalauncher.system.DiagnosticInput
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
import dev.omalauncher.system.diagText
import dev.omalauncher.system.resolve
import dev.omalauncher.system.runDeepProbe
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.BadgeTone
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.Divider
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.LabelRow
import dev.omalauncher.ui.kit.SegmentedRow
import dev.omalauncher.ui.kit.StatusBadge
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import dev.omalauncher.widgets.WidgetEngine
import dev.omalauncher.widgets.runtime.OwlProfiler
import dev.omalauncher.widgets.runtime.ProfileEntry
import dev.omalauncher.widgets.runtime.RevisionProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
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
    var diagnosticInput by remember(runtime) { mutableStateOf<DiagnosticInput?>(null) }
    var refreshGeneration by remember(runtime) { mutableStateOf(0L) }
    var refreshing by remember(runtime) { mutableStateOf(true) }
    fun refreshHealth() {
        diagnosticInput = null
        refreshing = true
        refreshGeneration++
    }
    var deepProbe by remember { mutableStateOf<DeepProbeResult?>(null) }
    var deepProbeJob by remember { mutableStateOf<Job?>(null) }
    var pendingConfirm by remember { mutableStateOf<RecoveryOption?>(null) }
    var recoveryMessage by remember { mutableStateOf<DiagText?>(null) }
    var recoveryBusy by remember { mutableStateOf(false) }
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

                    override suspend fun restoreWidgetRevision(fileName: String): Boolean {
                        val spec = runtime.widgets.specs.firstOrNull { it.file.name == fileName } ?: return false
                        return runtime.widgets.restoreAndVerify(spec)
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

    fun executeRecovery(option: RecoveryOption) {
        if (recoveryBusy) return
        recoveryBusy = true
        uiScope.launch {
            try {
                val outcome = recoveryExecutor.execute(option)
                recoveryMessage = outcome.message
                refreshHealth()
            } finally {
                recoveryBusy = false
            }
        }
    }

    LaunchedEffect(runtime, interval, scope, refreshGeneration) {
        do {
            if (scope == DiagnosticsScope.ALL) {
                refreshing = true
                diagnosticInput = null
                try {
                    val captured = captureDiagnosticInput(runtime)
                    if (captured != null) {
                        current = captured.metrics
                        diagnosticInput = captured.input
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("diagnostics", "can't capture local diagnostic report", e)
                }
                refreshing = false
            } else {
                current = captureDiagnostics(runtime)
                diagnosticInput = null
                refreshing = false
            }
            if (BuildConfig.DEBUG) profile = OwlProfiler.snapshot()
            val ms = interval.refreshMs ?: break
            delay(ms)
        } while (true)
    }

    val delta = remember(current, baseline) { current.since(baseline) }
    val input = diagnosticInput
    val report =
        remember(input, dismissedIds, deepProbe) {
            input?.let { buildLocalReport(it, dismissedIds, deepProbe) }
        }

    OverlayPanel(stringResource(R.string.diagnostics_title), onDismiss, contentWidth = ReadingWidth) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                stringResource(R.string.diagnostics_note),
                tone = TextTone.Muted,
                size = TextSize.Small,
            )

            Group(card = true) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LabelRow(
                        Modifier.fillMaxWidth(),
                        label = {
                            Text(
                                if (delta.isReset) {
                                    stringResource(R.string.diagnostics_window_reset, delta.elapsedMs / MS_PER_SEC)
                                } else {
                                    stringResource(R.string.diagnostics_window_start)
                                },
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                            )
                        },
                        control = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(stringResource(R.string.diagnostics_refresh), {
                                    refreshHealth()
                                })
                                Button(stringResource(R.string.diagnostics_reset), {
                                    val snap = captureDiagnostics(runtime)
                                    baseline = snap
                                    current = snap
                                })
                            }
                        },
                    )
                    SegmentedRow(
                        label = stringResource(R.string.diagnostics_interval),
                        options = DiagnosticsInterval.entries.map { stringResource(it.labelRes()) },
                        selected = interval.ordinal,
                        onSelect = {
                            interval = DiagnosticsInterval.entries[it]
                            current = captureDiagnostics(runtime)
                        },
                    )
                    SegmentedRow(
                        label = stringResource(R.string.diagnostics_scope),
                        options = DiagnosticsScope.entries.map { stringResource(it.labelRes()) },
                        selected = scope.ordinal,
                        onSelect = { scope = DiagnosticsScope.entries[it] },
                    )
                }
            }

            if (scope == DiagnosticsScope.ALL) {
                if (recoveryBusy) Text(stringResource(R.string.pages_loading), tone = TextTone.Muted, size = TextSize.Small)
                recoveryMessage?.let { msg ->
                    BasicText(msg.resolve(context), style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
                }
            }
            if (scope == DiagnosticsScope.ALL && input == null) {
                Text(
                    stringResource(if (refreshing) R.string.pages_loading else R.string.diagnostics_status_unavailable),
                    tone = TextTone.Muted,
                    size = TextSize.Small,
                )
            }
            if (scope == DiagnosticsScope.ALL && input != null && report != null) {
                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LabelRow(
                            Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.diagnostics_section_health), size = TextSize.Item) },
                            control = { StatusBadge(stringResource(report.overallStatus.label), tone = report.overallStatus.tone()) },
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (deepProbeJob?.isActive == true) {
                                Text(stringResource(R.string.diagnostics_deep_check_running), tone = TextTone.Muted, size = TextSize.Small)
                                Button(stringResource(R.string.diagnostics_deep_check_cancel), {
                                    deepProbeJob?.cancel()
                                    deepProbeJob = null
                                }, variant = ButtonVariant.Danger)
                            } else {
                                Button(stringResource(R.string.diagnostics_deep_check), {
                                    deepProbeJob =
                                        uiScope.launch {
                                            val res =
                                                runDeepProbe(
                                                    installed = input.linuxInstalled,
                                                    stopped = input.linuxStopped,
                                                ) {
                                                    withContext(Dispatchers.IO) {
                                                        val proc = runtime.proot.process("pacman -Qk --quiet 2>&1 | head -n 20", GuestOwner.System(Subsystem.DIAGNOSTICS)).start()
                                                        val lines = proc.inputStream.bufferedReader().readLines()
                                                        val code = proc.waitFor()
                                                        if (code == 0) {
                                                            DeepProbeResult(DiagnosticStatus.OK, diagText(R.string.diagnostics_probe_packages_passed))
                                                        } else {
                                                            DeepProbeResult(
                                                                DiagnosticStatus.WARNING,
                                                                diagText(R.string.diagnostics_probe_packages_returned, code),
                                                                lines.filter { it.isNotBlank() }.take(3).map { DiagText.Raw(it) },
                                                            )
                                                        }
                                                    }
                                                }
                                            deepProbe = res
                                            deepProbeJob = null
                                        }
                                })
                            }
                            Button(
                                stringResource(if (showExportPreview) R.string.diagnostics_export_hide else R.string.diagnostics_export_preview),
                                { showExportPreview = !showExportPreview },
                            )
                        }
                        deepProbe?.let { probe ->
                            BasicText(
                                stringResource(R.string.diagnostics_probe_line, stringResource(probe.status.label), probe.summary.resolve(context), probe.durationMs),
                                style = Mono.copy(color = statusColor(probe.status), fontSize = TextSize.Small),
                            )
                        }
                        for (finding in report.findings) {
                            Divider()
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                StatusBadge(stringResource(finding.status.label), tone = finding.status.tone())
                                Text(finding.summary.resolve(context), size = TextSize.Body, verbatim = true)
                                if (finding.evidence.isNotEmpty()) {
                                    Text(
                                        finding.evidence.joinToString("; ") { it.resolve(context) },
                                        tone = TextTone.Muted,
                                        size = TextSize.Small,
                                        verbatim = true,
                                    )
                                }
                                if (finding.status != DiagnosticStatus.OK) {
                                    Text(
                                        stringResource(R.string.diagnostics_impact_label, finding.impact.resolve(context)),
                                        tone = TextTone.Muted,
                                        size = TextSize.Small,
                                    )
                                    finding.nextAction?.let { next ->
                                        Text(
                                            stringResource(R.string.diagnostics_next_label, next.resolve(context)),
                                            tone = TextTone.Muted,
                                            size = TextSize.Small,
                                        )
                                    }
                                }
                                if (!recoveryBusy && (finding.recovery.isNotEmpty() || finding.dismissible)) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        for (option in finding.recovery) {
                                            Button(option.label.resolve(context), {
                                                if (option.requiresConfirmation) {
                                                    pendingConfirm = option
                                                } else {
                                                    executeRecovery(option)
                                                }
                                            })
                                        }
                                        if (finding.dismissible) {
                                            Button(stringResource(R.string.diagnostics_dismiss), {
                                                dismissals.dismiss(finding.id)
                                                dismissedIds = dismissals.all()
                                            }, variant = ButtonVariant.Text)
                                        }
                                    }
                                }
                            }
                        }
                        if (showExportPreview) {
                            val preview = remember(report, input, exportSections) {
                                ShareableDiagnosticsReport.buildExport(report, input, exportSections)
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (section in ShareableDiagnosticsReport.ExportSection.entries) {
                                    val included = section in exportSections
                                    val name = stringResource(section.labelRes())
                                    Chip(
                                        label = name,
                                        selected = included,
                                        onClick = {
                                            exportSections =
                                                if (included && exportSections.size > 1) {
                                                    exportSections - section
                                                } else {
                                                    exportSections + section
                                                }
                                        },
                                    )
                                }
                            }
                            Text(preview.text, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
                            Button(stringResource(R.string.diagnostics_export_share), {
                                val file = ShareableDiagnosticsReport.writeTempExport(File(context.cacheDir, "share"), preview.text)
                                pendingShareFile = file
                                val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
                                val send =
                                    Intent(Intent.ACTION_SEND)
                                        .setType("text/plain")
                                        .putExtra(Intent.EXTRA_STREAM, uri)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                shareLauncher.launch(Intent.createChooser(send, null))
                            }, variant = ButtonVariant.Primary)
                        }
                    }
                }

                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.diagnostics_section_power), size = TextSize.Item)
                        Text(
                            stringResource(
                                R.string.diagnostics_power_state,
                                yesNo(delta.power.powerSave),
                                yesNo(delta.power.charging),
                                yesNo(delta.power.batteryLow),
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                        Text(
                            stringResource(
                                R.string.diagnostics_thermal_state,
                                thermalLabel(delta.power.thermal),
                                yesNo(delta.power.savingFrames),
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                        Text(
                            stringResource(
                                R.string.diagnostics_policy_ceilings,
                                delta.powerChoice.word,
                                delta.ceilings.maxFps.toInt(),
                                delta.ceilings.refreshStretch,
                                delta.windowCapFps,
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                            verbatim = true,
                        )
                    }
                }
                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.diagnostics_section_memory), size = TextSize.Item)
                        val mem = delta.memory
                        Text(
                            stringResource(
                                R.string.diagnostics_memory_summary,
                                mem.exactBytes / BYTES_PER_KB,
                                mem.estimatedBytes / BYTES_PER_KB,
                                mem.totalLimitBytes / BYTES_PER_KB,
                                mem.headroomBytes / BYTES_PER_KB,
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                        Text(
                            stringResource(
                                R.string.diagnostics_memory_activity,
                                mem.peakBytes / BYTES_PER_KB,
                                mem.reclaimedBytes / BYTES_PER_KB,
                                mem.reclaimCount,
                                mem.throttledAllocations,
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                        for (pool in mem.pools) {
                            Text(
                                stringResource(
                                    R.string.diagnostics_memory_pool_row,
                                    pool.id,
                                    pool.role.name.lowercase(),
                                    pool.accuracy.name.lowercase(),
                                    pool.bytes / BYTES_PER_KB,
                                    pool.entries,
                                ),
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                                verbatim = true,
                            )
                        }
                    }
                }
            }

            if (scope == DiagnosticsScope.ALL || scope == DiagnosticsScope.WIDGETS) {
                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.diagnostics_section_widgets), size = TextSize.Item)
                        Text(
                            stringResource(
                                R.string.diagnostics_scheduler_line,
                                delta.schedulerWakeups,
                                delta.schedulerWaiting,
                                delta.loadedWidgets,
                                delta.animatedWidgets,
                                delta.pausedWidgets,
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                        Text(
                            stringResource(
                                R.string.diagnostics_widget_work_line,
                                delta.refreshes,
                                delta.refreshNanos / NANOS_PER_MS,
                                delta.triggerRuns,
                                delta.triggerNanos / NANOS_PER_MS,
                                delta.frameRuns,
                                delta.frameNanos / NANOS_PER_MS,
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                        Text(
                            stringResource(
                                R.string.diagnostics_widget_extra_line,
                                delta.guestRuns,
                                delta.heldRuns,
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                        Text(
                            if (delta.evaluationsEnabled) {
                                stringResource(R.string.diagnostics_eval_line, delta.evaluations)
                            } else {
                                stringResource(R.string.diagnostics_eval_disabled)
                            },
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                        Text(
                            stringResource(
                                R.string.diagnostics_shared_line,
                                delta.sharedSources.requestsMade,
                                delta.sharedSources.duplicatesAvoided,
                                delta.sharedSources.deliveries,
                                delta.sharedSources.sharedBytes,
                            ),
                            tone = TextTone.Muted,
                            size = TextSize.Small,
                        )
                    }
                }

                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.diagnostics_section_top_widgets), size = TextSize.Item)
                        val top = delta.topWidgets()
                        if (top.isEmpty()) {
                            Text(
                                stringResource(R.string.diagnostics_top_widgets_none),
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                            )
                        } else {
                            for (w in top) {
                                Text(
                                    stringResource(
                                        R.string.diagnostics_top_widget_row,
                                        w.name,
                                        w.totalCallbacks,
                                        w.totalNanos / NANOS_PER_MS,
                                        w.refreshes,
                                        w.triggerRuns,
                                        w.frameRuns,
                                    ),
                                    tone = TextTone.Muted,
                                    size = TextSize.Small,
                                    verbatim = true,
                                )
                            }
                        }
                    }
                }

                if (BuildConfig.DEBUG) {
                    Group(card = true) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            LabelRow(
                                Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.diagnostics_section_profiler), size = TextSize.Item) },
                                control = {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(stringResource(if (profile.active) R.string.diagnostics_profiler_stop else R.string.diagnostics_profiler_start), {
                                            if (profile.active) OwlProfiler.stop() else OwlProfiler.start()
                                            profile = OwlProfiler.snapshot()
                                        })
                                        Button(stringResource(R.string.diagnostics_profiler_clear), {
                                            OwlProfiler.clear()
                                            profile = OwlProfiler.snapshot()
                                        })
                                    }
                                },
                            )
                            val statusText =
                                if (profile.active) {
                                    val leftSec = ((profile.expiresAtMs - System.currentTimeMillis()) / MS_PER_SEC).coerceAtLeast(0L)
                                    stringResource(R.string.diagnostics_profiler_active, leftSec)
                                } else {
                                    stringResource(R.string.diagnostics_profiler_off)
                                }
                            Text(statusText, tone = TextTone.Muted, size = TextSize.Small)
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
                                Text(stringResource(R.string.diagnostics_profiler_none), tone = TextTone.Muted, size = TextSize.Small)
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
                                            Text(stringResource(R.string.diagnostics_profiler_stale), tone = TextTone.Muted, size = TextSize.Small)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (scope == DiagnosticsScope.ALL || scope == DiagnosticsScope.LINUX) {
                Group(card = true) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.diagnostics_section_linux), size = TextSize.Item)
                        if (!delta.linux.installed) {
                            Text(
                                stringResource(R.string.diagnostics_linux_not_installed),
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                            )
                        } else {
                            Text(
                                stringResource(
                                    R.string.diagnostics_linux_loops,
                                    loopState(delta.linux.procShimActive),
                                    delta.procShimWakes,
                                    loopState(delta.linux.deviceSyncActive),
                                    yesNo(delta.linux.updatesChecking),
                                ),
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                            )
                            Text(
                                stringResource(
                                    R.string.diagnostics_linux_windows,
                                    delta.linux.openWindows,
                                    delta.windowFrames,
                                    delta.windowDrawNanos / NANOS_PER_MS,
                                ),
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                            )
                            Text(
                                stringResource(
                                    R.string.diagnostics_linux_resources,
                                    delta.linux.openSources,
                                    delta.linux.openStreams,
                                    delta.linux.openTerminals,
                                    delta.linux.overdueResources,
                                ),
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                            )
                            val gp = delta.linux.guestPriority
                            val requested = stringResource(gp.requestedPolicy.labelRes())
                            val support =
                                gp.fallbackReason?.let { reason -> priorityFallbackLabelRes(reason)?.let { stringResource(it) } ?: reason }
                                    ?: stringResource(gp.osPrioritySupport.labelRes())
                            Text(
                                stringResource(
                                    R.string.diagnostics_linux_priority,
                                    requested,
                                    gp.appliedJobCap,
                                    gp.configuredJobMax,
                                    gp.appliedShellDeferrableCap,
                                    support,
                                    gp.adjustedProcessCount,
                                ),
                                tone = TextTone.Muted,
                                size = TextSize.Small,
                                verbatim = true,
                            )
                        }
                    }
                }
            }
        }
        pendingConfirm?.let { option ->
            Confirm(
                title = stringResource(R.string.diagnostics_confirm_title),
                message = option.consequence.resolve(context),
                confirm = stringResource(R.string.diagnostics_confirm_apply),
                onDismiss = { pendingConfirm = null },
                onConfirm = {
                    val chosen = option
                    pendingConfirm = null
                    executeRecovery(chosen)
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

private fun DiagnosticStatus.tone(): BadgeTone =
    when (this) {
        DiagnosticStatus.OK -> BadgeTone.Success
        DiagnosticStatus.WARNING -> BadgeTone.Warning
        DiagnosticStatus.ERROR -> BadgeTone.Danger
        DiagnosticStatus.STOPPED, DiagnosticStatus.UNAVAILABLE -> BadgeTone.Neutral
    }

private fun DiagnosticsInterval.labelRes(): Int =
    when (this) {
        DiagnosticsInterval.MANUAL -> R.string.diagnostics_interval_manual
        DiagnosticsInterval.TWO_SECONDS -> R.string.diagnostics_interval_2s
        DiagnosticsInterval.FIVE_SECONDS -> R.string.diagnostics_interval_5s
    }

private fun DiagnosticsScope.labelRes(): Int =
    when (this) {
        DiagnosticsScope.ALL -> R.string.diagnostics_scope_all
        DiagnosticsScope.WIDGETS -> R.string.diagnostics_scope_widgets
        DiagnosticsScope.LINUX -> R.string.diagnostics_scope_linux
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
