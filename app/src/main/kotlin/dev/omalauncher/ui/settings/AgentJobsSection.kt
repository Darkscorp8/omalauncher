package dev.omalauncher.ui.settings

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.JobEntry
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.jobs.JobSpec
import dev.omalauncher.jobs.ProjectException
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.Schedule
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.system.declares
import dev.omalauncher.ui.ActionsRow
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.Mono
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private data class LogsTarget(
    val entry: JobEntry,
    val runId: String?,
)

@Composable
fun AgentJobsSection(
    runtime: Runtime,
    focus: JobFocus? = null,
) {
    val context = LocalContext.current
    val entries by runtime.jobStore.entries.collectAsState()
    val tasks by runtime.taskCenter.tasks.collectAsState()
    val settings = remember(entries) { runtime.jobStore.settings() }
    var showCreate by remember { mutableStateOf(false) }
    var logs by remember(focus) {
        mutableStateOf(
            if (focus?.runId == null) {
                null
            } else {
                entries.firstOrNull { it.spec.id == focus.jobId }?.let { LogsTarget(it, focus.runId) }
            },
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        AgentProjectsSection(runtime)
        ActionsRow(
            actions = {
                BracketAction(stringResource(R.string.jobs_new), Palette.accent) { showCreate = true }
            },
        ) {
            Column {
                BasicText(stringResource(R.string.jobs_title), style = Mono.copy(fontSize = TextSize.Item))
                BasicText(stringResource(R.string.jobs_subtitle), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }

        if (context.declares(Manifest.permission.SCHEDULE_EXACT_ALARM)) {
            val exactOn = settings.exactMode
            BracketAction(
                label = stringResource(if (exactOn) R.string.jobs_exact_on else R.string.jobs_exact_off),
                color = if (exactOn) Palette.green else Palette.muted,
            ) {
                runtime.jobStore.updateSettings { it.copy(exactMode = !exactOn) }
            }
        } else {
            BasicText(stringResource(R.string.jobs_exact_unavailable), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        }

        if (entries.isEmpty()) {
            BasicText(stringResource(R.string.jobs_empty), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        } else {
            for (entry in entries) {
                val live = entry.lastRun?.takeIf { it.status.isActive }?.let { run -> tasks.firstOrNull { it.id == JobRunner.taskId(run.runId) } }
                JobRow(
                    entry = entry,
                    focus = focus?.takeIf { it.jobId == entry.spec.id },
                    live = live?.let { task -> { TaskCard(runtime, task) } },
                    onApprove = {
                        val agentBin = runtime.jobRunner.resolveAgent(entry.spec.agent)?.bin ?: entry.spec.agent
                        if (runtime.jobStore.approve(entry.spec.id, agentBin, entry.spec.mode, expectedDigest = dev.omalauncher.jobs.JobToml.digest(entry.spec))) {
                            runtime.savedScenarios.bindApprovedJob(entry.spec, approved = true)
                        }
                        runtime.jobCoordinator.reconcile()
                    },
                    onRunNow = { runtime.jobRunner.startJob(entry.spec) },
                    onTogglePause = {
                        runtime.jobStore.setPaused(entry.spec.id, !entry.spec.paused)
                        runtime.jobCoordinator.reconcile()
                    },
                    onLogs = { logs = LogsTarget(entry, runId = null) },
                    onDelete = {
                        runtime.jobStore.delete(entry.spec.id)
                        runtime.savedScenarios.remove("job-${entry.spec.id}")
                        runtime.jobCoordinator.reconcile()
                    },
                )
            }
        }
    }

    if (showCreate) {
        NewJobDialog(
            runtime = runtime,
            onDismiss = { showCreate = false },
        )
    }

    logs?.let { target ->
        JobLogsDialog(
            runtime = runtime,
            entry = target.entry,
            runId = target.runId,
            onDismiss = { logs = null },
        )
    }
}

@Composable
private fun AgentProjectsSection(runtime: Runtime) {
    val projects by runtime.projectStore.projects.collectAsState()
    val selectedId by runtime.projectStore.selectedProjectId.collectAsState()
    var showAdd by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ActionsRow(
            actions = {
                BracketAction(stringResource(R.string.projects_add), Palette.accent) { showAdd = true }
            },
        ) {
            BasicText(stringResource(R.string.projects_section_title), style = Mono.copy(fontSize = TextSize.Item))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BracketAction(
                label = stringResource(R.string.projects_none),
                color = if (selectedId == null) Palette.green else Palette.muted,
            ) {
                runtime.projectStore.select(null)
            }
            for (project in projects) {
                val active = project.id == selectedId
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    BracketAction(
                        label = if (active) "${project.name} (${stringResource(R.string.projects_active)})" else project.name,
                        color = if (active) Palette.green else Mono.color,
                    ) {
                        runtime.projectStore.select(project.id)
                    }
                    BracketAction(stringResource(R.string.projects_delete), Palette.red) {
                        runtime.projectStore.delete(project.id)
                    }
                }
            }
        }
        selectedId?.let { id ->
            projects.firstOrNull { it.id == id }?.let { active ->
                BasicText(
                    "${active.workdir} · ${active.preferredAgent ?: JobSpec.DEFAULT_AGENT}",
                    style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                )
            }
        }
    }

    if (showAdd) {
        NewProjectDialog(runtime = runtime, onDismiss = { showAdd = false })
    }
}

@Composable
private fun NewProjectDialog(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var workdir by remember { mutableStateOf("~/") }
    var agentBin by remember { mutableStateOf(runtime.agents.default?.bin ?: "") }
    var error by remember { mutableStateOf<Int?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().card().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BasicText(stringResource(R.string.projects_add), style = Mono.copy(fontSize = TextSize.Item))
            DialogField(stringResource(R.string.projects_name_label), name) { name = it }
            DialogField(stringResource(R.string.projects_workdir_label), workdir) { workdir = it }
            DialogField(stringResource(R.string.jobs_field_agent), agentBin) { agentBin = it }
            error?.let { BasicText(stringResource(it), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small)) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BracketAction(stringResource(R.string.jobs_cancel), Palette.muted, onClick = onDismiss)
                BracketAction(stringResource(R.string.jobs_save), Palette.green) {
                    val created = runtime.projectStore.create(name, workdir, agentBin.ifBlank { null })
                    created.onSuccess { p ->
                        runtime.projectStore.select(p.id)
                        onDismiss()
                    }.onFailure { err ->
                        error = (err as? ProjectException)?.problem?.label() ?: R.string.projects_error_save
                    }
                }
            }
        }
    }
}

@Composable
private fun JobRow(
    entry: JobEntry,
    focus: JobFocus?,
    live: (@Composable () -> Unit)?,
    onApprove: () -> Unit,
    onRunNow: () -> Unit,
    onTogglePause: () -> Unit,
    onLogs: () -> Unit,
    onDelete: () -> Unit,
) {
    val formatter = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
    val resources = LocalContext.current.resources
    val scrollHere = remember { BringIntoViewRequester() }
    LaunchedEffect(focus) {
        if (focus != null) scrollHere.bringIntoView()
    }
    Column(Modifier.card(10.dp).bringIntoViewRequester(scrollHere), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ActionsRow(
            actions = {
                if (entry.needsApproval) {
                    BracketAction(
                        stringResource(if (entry.approved) R.string.jobs_approve_again else R.string.jobs_approve),
                        Palette.green,
                        onClick = onApprove,
                    )
                }
                if (entry.approved) {
                    BracketAction(stringResource(R.string.jobs_run_now), Palette.accent, onClick = onRunNow)
                    BracketAction(
                        stringResource(if (entry.spec.paused) R.string.jobs_resume else R.string.jobs_pause),
                        Palette.muted,
                        onClick = onTogglePause,
                    )
                }
                BracketAction(stringResource(R.string.jobs_logs), Palette.muted, onClick = onLogs)
                BracketAction(stringResource(R.string.jobs_delete), Palette.red, onClick = onDelete)
            },
        ) {
            Column {
                val badge =
                    when {
                        !entry.approved -> " · " + stringResource(R.string.jobs_awaiting_approval)
                        entry.paused -> " · " + stringResource(R.string.jobs_paused_badge)
                        else -> ""
                    }
                BasicText("${entry.spec.title}$badge", style = Mono.copy(fontSize = TextSize.Item))
                BasicText("${entry.spec.agent} · ${stringResource(entry.spec.mode.label())}", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                if (entry.nextRunAtMs != null) {
                    BasicText(
                        stringResource(R.string.jobs_next_run, formatter.format(Instant.ofEpochMilli(entry.nextRunAtMs))),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }
                entry.lastRun?.takeIf { live == null }?.let { last ->
                    val summary = last.statusLine(resources)?.take(80)?.let { " · $it" }.orEmpty()
                    BasicText(
                        stringResource(R.string.jobs_last_run, stringResource(last.status.label()) + summary),
                        style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small),
                    )
                }
            }
        }
        live?.invoke()
    }
}

@Composable
private fun NewJobDialog(
    runtime: Runtime,
    onDismiss: () -> Unit,
) {
    var title by remember { mutableStateOf("") }
    var agentBin by remember { mutableStateOf(runtime.agents.default?.bin ?: "claude") }
    var prompt by remember { mutableStateOf("") }
    var schedule by remember { mutableStateOf("") }
    var workdir by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(JobMode.READ_ONLY) }
    var confirmFull by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(Palette.background)
                    .border(1.dp, Palette.border)
                    .padding(14.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText(stringResource(R.string.jobs_new), style = Mono.copy(fontSize = TextSize.Item))
            DialogField(stringResource(R.string.jobs_field_title), title) { title = it }
            DialogField(stringResource(R.string.jobs_field_agent), agentBin) { agentBin = it }
            DialogField(stringResource(R.string.jobs_field_prompt), prompt) { prompt = it }
            DialogField(stringResource(R.string.jobs_field_schedule), schedule) { schedule = it }
            DialogField(stringResource(R.string.jobs_field_workdir), workdir) { workdir = it }

            BasicText(stringResource(R.string.jobs_field_mode), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (m in JobMode.entries) {
                    val selected = mode == m
                    BracketAction(
                        label = stringResource(m.label()),
                        color = if (selected) Palette.accent else Palette.muted,
                    ) {
                        if (m == JobMode.FULL && !selected) {
                            confirmFull = true
                        } else {
                            mode = m
                        }
                    }
                }
            }

            if (confirmFull) {
                Column(Modifier.card(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    BasicText(stringResource(R.string.jobs_full_confirm), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BracketAction(stringResource(R.string.jobs_approve), Palette.red) {
                            mode = JobMode.FULL
                            confirmFull = false
                        }
                        BracketAction(stringResource(R.string.jobs_cancel), Palette.muted) { confirmFull = false }
                    }
                }
            }

            error?.let { BasicText(stringResource(it), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small)) }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                BracketAction(stringResource(R.string.jobs_save), Palette.green) {
                    val p = prompt.trim()
                    if (p.isEmpty()) {
                        error = R.string.jobs_error_prompt_required
                        return@BracketAction
                    }
                    val parsed = Schedule.parse(schedule.trim())
                    if (parsed.isFailure) {
                        error = R.string.jobs_error_schedule
                        return@BracketAction
                    }
                    val cleanTitle = title.trim().ifEmpty { JobSpec.titleFromPrompt(p) }
                    val id = JobSpec.sanitizeId(cleanTitle + "-" + (System.currentTimeMillis() % 10_000))
                    val resolvedAgent = AGENTS.firstOrNull { it.bin == agentBin.trim() }?.bin ?: agentBin.trim()
                    val spec =
                        JobSpec(
                            id = id,
                            title = cleanTitle,
                            agent = resolvedAgent,
                            prompt = p,
                            workdir = workdir.trim().ifEmpty { null },
                            schedule = schedule.trim(),
                            mode = mode,
                        )
                    runtime.jobStore.saveFromUi(spec, resolvedAgent, mode)
                    runtime.jobCoordinator.reconcile()
                    onDismiss()
                }
                BracketAction(stringResource(R.string.jobs_cancel), Palette.muted, onClick = onDismiss)
            }
        }
    }
}

@Composable
internal fun DialogField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(label, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
        Box(
            Modifier
                .fillMaxWidth()
                .border(1.dp, Palette.border)
                .padding(8.dp),
        ) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = Mono.copy(fontSize = TextSize.Item, color = Palette.foreground),
                cursorBrush = SolidColor(Palette.accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

internal fun runToShow(
    runs: List<RunRecord>,
    runId: String?,
): RunRecord? = runId?.let { id -> runs.firstOrNull { it.runId == id } } ?: runs.firstOrNull()

@Composable
private fun JobLogsDialog(
    runtime: Runtime,
    entry: JobEntry,
    runId: String?,
    onDismiss: () -> Unit,
) {
    val runs = remember(entry.spec.id) { runtime.jobStore.listRuns(entry.spec.id) }
    val shown = runToShow(runs, runId)
    val logText = remember(shown?.runId) { shown?.let { runtime.jobStore.readRunLog(entry.spec.id, it.runId) }.orEmpty() }
    val resources = LocalContext.current.resources

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .background(Palette.background)
                    .border(1.dp, Palette.border)
                    .padding(14.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            BasicText("${entry.spec.title} · ${stringResource(R.string.jobs_logs)}", style = Mono.copy(fontSize = TextSize.Item))
            if (shown == null) {
                BasicText(stringResource(R.string.jobs_empty), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            } else {
                BasicText("${shown.runId} · ${stringResource(shown.status.label())}", style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small))
                if (shown.approvals.isNotEmpty()) {
                    for (a in shown.approvals) {
                        val decision = approvalDecisionLabel(a.decision)?.let { stringResource(it) } ?: a.decision
                        BasicText("• $decision: ${a.summary}", style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    }
                }
                BasicText(logText.ifEmpty { shown.statusLine(resources).orEmpty() }, style = Mono.copy(fontSize = TextSize.Small))
            }
            BracketAction(stringResource(R.string.jobs_cancel), Palette.muted, onClick = onDismiss)
        }
    }
}
