package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.ApplyStagingResult
import dev.omalauncher.jobs.ChangeStaging
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.jobs.RerunResult
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStagingStatus
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.linux.ConsentDecision
import dev.omalauncher.system.TaskProgress
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card

private const val REQUEST_COLLAPSED_LINES = 3

@Composable
fun ActivityScreen(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    val tasks by runtime.taskCenter.tasks.collectAsState()
    val grants by runtime.bridgeConsent.grants.collectAsState()
    val audit by runtime.bridgeConsent.audit.collectAsState()
    val automationEnabled by runtime.automationTokens.enabled.collectAsState()
    var lastToken by remember { mutableStateOf<String?>(null) }
    var mcpResult by remember { mutableStateOf<List<String>?>(null) }

    val waiting = tasks.filter { it.state == TaskState.WAITING_FOR_USER }
    val running = tasks.filter { it.state == TaskState.QUEUED || it.state == TaskState.RUNNING }
    val recent = tasks.filter { it.state.isTerminal }

    OverlayPanel(stringResource(R.string.activity_title), onDismiss, contentWidth = ReadingWidth) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (tasks.isEmpty()) {
                BasicText(
                    stringResource(R.string.activity_empty),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            } else {
                if (waiting.isNotEmpty()) {
                    SectionHeader(stringResource(R.string.activity_section_waiting))
                    waiting.forEach { task -> TaskCard(runtime, task) }
                }
                if (running.isNotEmpty()) {
                    SectionHeader(stringResource(R.string.activity_section_running))
                    running.forEach { task -> TaskCard(runtime, task) }
                }
                if (recent.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        SectionHeader(stringResource(R.string.activity_section_recent))
                        BracketAction(stringResource(R.string.activity_clear_finished), Palette.muted) {
                            runtime.taskCenter.clearFinished()
                        }
                    }
                    recent.forEach { task -> TaskCard(runtime, task) }
                }
            }

            Spacer(Modifier.height(4.dp))
            RunHistorySection(runtime)

            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SectionHeader(stringResource(R.string.activity_section_consent))
                if (grants.isNotEmpty()) {
                    BracketAction(stringResource(R.string.activity_grants_clear), Palette.red) {
                        runtime.bridgeConsent.revokeAll()
                    }
                }
            }
            if (audit.isEmpty() && grants.isEmpty()) {
                BasicText(
                    stringResource(R.string.activity_consent_empty),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            } else {
                Column(Modifier.fillMaxWidth().card().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    grants.forEach { g ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val scope = if (g.scope == "*") "" else " (${g.scope})"
                            BasicText(consentOperation(g.operation) + scope, style = Mono.copy(fontSize = TextSize.Small))
                            BracketAction(stringResource(R.string.tasks_stop), Palette.muted) {
                                runtime.bridgeConsent.revoke(g.id)
                            }
                        }
                    }
                    audit.take(15).forEach { entry ->
                        val color = if (entry.decision == ConsentDecision.ALLOW) Palette.muted else Palette.red
                        val reason = if (entry.reason.isEmpty()) "" else " (${consentReason(entry.reason)})"
                        BasicText(
                            "${consentOperation(entry.operation)} · ${stringResource(entry.decision.label())}$reason",
                            style = Mono.copy(color = color, fontSize = TextSize.Small),
                        )
                    }
                }
            }

            SectionHeader(stringResource(R.string.activity_section_automation))
            Column(Modifier.fillMaxWidth().card().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicText(
                    stringResource(R.string.activity_automation_desc),
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BracketAction(
                        stringResource(if (automationEnabled) R.string.activity_automation_disable else R.string.activity_automation_enable),
                        if (automationEnabled) Palette.red else Palette.accent,
                    ) {
                        runtime.automationTokens.setEnabled(!automationEnabled)
                    }
                    BracketAction(stringResource(R.string.activity_automation_new_token), Palette.accent) {
                        lastToken = runtime.automationTokens.createToken()
                    }
                }
                lastToken?.let { token ->
                    BasicText(
                        stringResource(R.string.activity_automation_token_hint, token),
                        style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                    )
                }
            }

            if (runtime.agents.installed.isNotEmpty()) {
                SectionHeader(stringResource(R.string.activity_mcp_title))
                Column(Modifier.fillMaxWidth().card().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    BracketAction(stringResource(R.string.activity_mcp_connect), Palette.accent) {
                        mcpResult = runtime.mcpConnector.connectInstalled()
                    }
                    mcpResult?.let { list ->
                        BasicText(
                            stringResource(R.string.activity_mcp_connected, list.joinToString()),
                            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun consentOperation(operation: String): String = consentOperationLabel(operation)?.let { stringResource(it) } ?: operation

@Composable
private fun consentReason(reason: String): String = consentReasonLabel(reason)?.let { stringResource(it) } ?: reason

@Composable
private fun SectionHeader(title: String) {
    BasicText(title, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
}

@Composable
internal fun TaskCard(
    runtime: Runtime,
    task: TaskRecord,
) {
    var expanded by remember(task.id) { mutableStateOf(false) }
    var requestExpanded by remember(task.id) { mutableStateOf(false) }
    val waiting = task.state == TaskState.WAITING_FOR_USER
    val stateColor =
        when (task.state) {
            TaskState.WAITING_FOR_USER -> Palette.accent
            TaskState.FAILED, TaskState.INTERRUPTED -> Palette.red
            else -> Palette.muted
        }
    Column(Modifier.fillMaxWidth().card().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            BasicText(task.title, style = Mono)
            BasicText(stringResource(task.state.label()), style = Mono.copy(color = stateColor, fontSize = TextSize.Small))
        }
        if (waiting) {
            listOfNotNull(task.agentLine, task.prompt).filter { it.isNotBlank() }.forEach { line ->
                BasicText(line, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        val request = task.request?.takeIf { waiting }
        if (request != null) {
            val long = request.length > JobRunner.MAX_INLINE_APPROVAL_CHARS
            BasicText(
                request,
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                maxLines = if (long && !requestExpanded) REQUEST_COLLAPSED_LINES else Int.MAX_VALUE,
            )
            if (long) {
                BracketAction(
                    stringResource(if (requestExpanded) R.string.tasks_show_less else R.string.tasks_show_all),
                    Palette.muted,
                ) {
                    requestExpanded = !requestExpanded
                }
            }
        } else {
            val subtitle =
                buildString {
                    val p = task.progress
                    if (p is TaskProgress.Fraction && p.total > 0) {
                        append("${(p.current * 100) / p.total}% · ")
                    }
                    append(task.result ?: task.detail ?: "")
                    if (task.runLate) append(" (${stringResource(R.string.tasks_ran_late)})")
                }.trim().trimEnd('·').trim()
            if (subtitle.isNotEmpty()) {
                BasicText(subtitle, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            task.actions.filter { !it.reply }.forEach { act ->
                BracketAction(act.label, Palette.accent) {
                    runtime.taskCenter.performAction(task.id, act.id)
                }
            }
            task.actions.filter { it.reply }.forEach { act ->
                act.choices.forEach { choice ->
                    BracketAction(choice, Palette.accent) {
                        runtime.taskCenter.reply(task.id, act.id, choice)
                    }
                }
            }
            if (task.state.isActive && task.canCancel) {
                BracketAction(stringResource(R.string.tasks_stop), Palette.red) {
                    runtime.taskCenter.cancel(task.id)
                }
            }
            if (task.state.isTerminal) {
                BracketAction(stringResource(R.string.activity_rerun), Palette.accent) {
                    runtime.taskCenter.rerun(task.id)
                }
            }
            if (task.log.isNotEmpty()) {
                BracketAction(if (expanded) "-" else "+", Palette.muted) {
                    expanded = !expanded
                }
            }
        }
        if (expanded && task.log.isNotEmpty()) {
            task.log.takeLast(8).forEach { line ->
                BasicText(line, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
    }
}

@Composable
private fun RunHistorySection(runtime: Runtime) {
    val projects by runtime.projectStore.projects.collectAsState()
    val jobEntries by runtime.jobStore.entries.collectAsState()
    var filterProjectId by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val runs =
        remember(jobEntries, filterProjectId, refreshTick) {
            runtime.jobStore.listAllRuns(filterProjectId).take(25)
        }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        SectionHeader(stringResource(R.string.activity_section_runs))
        if (runs.isNotEmpty()) {
            BracketAction(stringResource(R.string.activity_erase_history), Palette.red) {
                runtime.jobStore.eraseHistory(includePinned = false)
                refreshTick++
            }
        }
    }

    if (projects.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BracketAction(
                stringResource(R.string.activity_filter_all),
                if (filterProjectId == null) Palette.green else Palette.muted,
            ) {
                filterProjectId = null
            }
            for (p in projects) {
                BracketAction(
                    p.name,
                    if (filterProjectId == p.id) Palette.green else Palette.muted,
                ) {
                    filterProjectId = p.id
                }
            }
        }
    }

    runs.forEach { rec ->
        RunHistoryCard(
            runtime = runtime,
            rec = rec,
            onChanged = { refreshTick++ },
        )
    }
}

@Composable
private fun RunHistoryCard(
    runtime: Runtime,
    rec: RunRecord,
    onChanged: () -> Unit,
) {
    var expanded by remember(rec.runId) { mutableStateOf(false) }
    var stagingMsg by remember(rec.runId) { mutableStateOf<String?>(null) }
    var rerunMsg by remember(rec.runId) { mutableStateOf<String?>(null) }
    val resources = LocalContext.current.resources
    val project = rec.projectId?.let { runtime.projectStore.find(it) }
    val stateColor =
        when (rec.status) {
            RunStatus.WAITING_FOR_USER -> Palette.accent
            RunStatus.FAILED, RunStatus.INTERRUPTED, RunStatus.SKIPPED -> Palette.red
            RunStatus.DONE -> Palette.green
            else -> Palette.muted
        }

    Column(Modifier.fillMaxWidth().card().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            BasicText(
                listOfNotNull(project?.name, rec.jobId).joinToString(" · "),
                style = Mono,
            )
            BasicText(stringResource(rec.status.label()), style = Mono.copy(color = stateColor, fontSize = TextSize.Small))
        }
        val elapsedSec = rec.metrics?.elapsedMs?.let { "${it / 1000}s" } ?: "-"
        val waitSec = rec.metrics?.queueWaitMs?.let { "${it / 1000}s" } ?: "0s"
        BasicText(
            "${rec.agent} · ${stringResource(rec.mode.label())} · ${stringResource(rec.source.label())} · " +
                stringResource(R.string.activity_run_timing, waitSec, elapsedSec),
            style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
        )
        val hasUsage = rec.metrics?.inputTokens != null || rec.metrics?.outputTokens != null || rec.metrics?.costUsd != null
        if (!hasUsage && rec.status.isTerminal) {
            BasicText(
                stringResource(R.string.activity_metrics_unavailable),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        }
        rec.statusLine(resources)?.let { text ->
            BasicText(text.take(240), style = Mono.copy(color = Mono.color, fontSize = TextSize.Small))
        }
        if (rec.stagingStatus == RunStagingStatus.DIRECT_WRITE) {
            BasicText(
                stringResource(R.string.activity_direct_write),
                style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
            )
        } else if (rec.status.isTerminal && (rec.stagingStatus == RunStagingStatus.STAGED || rec.stagingStatus == RunStagingStatus.CONFLICT)) {
            val workdir = rec.workdir
            val hostDir = workdir?.let { runtime.proot.guestFile(it) ?: java.io.File(it) }
            val diff =
                remember(rec.runId, rec.stagingStatus) {
                    if (hostDir != null) ChangeStaging.computeDiff(runtime.jobStore.runDir(rec.jobId, rec.runId), hostDir) else null
                }
            if (diff != null) {
                BasicText(
                    stringResource(R.string.activity_staged_ready, diff.changes.size) + " (${diff.baseRevision})",
                    style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
                )
                if (diff.conflicts.isNotEmpty()) {
                    BasicText(
                        stringResource(R.string.activity_staged_conflict, diff.conflicts.joinToString()),
                        style = Mono.copy(color = Palette.red, fontSize = TextSize.Small),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BracketAction(stringResource(R.string.activity_apply_changes), Palette.green) {
                        when (val res = runtime.jobRunner.applyStagedRun(rec.jobId, rec.runId)) {
                            is ApplyStagingResult.Applied -> stagingMsg = resources.getString(R.string.activity_staging_applied, res.fileCount)
                            is ApplyStagingResult.Conflict ->
                                stagingMsg = resources.getString(R.string.activity_staged_conflict, res.paths.joinToString())
                            is ApplyStagingResult.Failed -> stagingMsg = resources.getString(R.string.activity_staging_failed)
                        }
                        onChanged()
                    }
                    BracketAction(stringResource(R.string.activity_discard_changes), Palette.red) {
                        runtime.jobRunner.discardStagedRun(rec.jobId, rec.runId)
                        onChanged()
                    }
                }
            }
        }
        stagingMsg?.let { msg ->
            BasicText(msg, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }
        rerunMsg?.let { msg ->
            BasicText(msg, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (rec.status.isActive) {
                BracketAction(stringResource(R.string.tasks_stop), Palette.red) {
                    runtime.jobRunner.cancelRun(rec.runId)
                    onChanged()
                }
            } else {
                BracketAction(
                    stringResource(if (rec.pinned) R.string.activity_unpin else R.string.activity_pin),
                    if (rec.pinned) Palette.accent else Palette.muted,
                ) {
                    runtime.jobStore.setRunPinned(rec.jobId, rec.runId, !rec.pinned)
                    onChanged()
                }
                if ((rec.status == RunStatus.INTERRUPTED || rec.status == RunStatus.FAILED) &&
                    rec.sessionId != null &&
                    rec.resumedByRunId == null
                ) {
                    BracketAction(stringResource(R.string.jobs_resume), Palette.accent) {
                        runtime.jobRunner.resumeRun(rec.jobId, rec.runId)
                        onChanged()
                    }
                }
                BracketAction(stringResource(R.string.activity_rerun), Palette.accent) {
                    rerunMsg =
                        when (val result = runtime.jobRunner.rerunWith(rec.jobId, rec.runId)) {
                            is RerunResult.Started -> null
                            is RerunResult.Refused -> resources.getString(result.reason.label())
                        }
                    onChanged()
                }
            }
            if (rec.timeline.isNotEmpty()) {
                BracketAction(if (expanded) "-" else "+", Palette.muted) { expanded = !expanded }
            }
        }
        if (expanded && rec.timeline.isNotEmpty()) {
            rec.timeline.forEach { ev ->
                val text = ev.text(resources)
                BasicText(text, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
    }
}
