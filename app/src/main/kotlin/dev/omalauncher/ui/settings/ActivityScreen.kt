package dev.omalauncher.ui.settings

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.ConsentDecision
import dev.omalauncher.system.TaskKind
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
    val waiting = task.state == TaskState.WAITING_FOR_USER
    val stateColor =
        when (task.state) {
            TaskState.WAITING_FOR_USER -> Palette.accent
            TaskState.FAILED, TaskState.INTERRUPTED -> Palette.red
            else -> Palette.muted
        }
    Column(Modifier.fillMaxWidth().card().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val opensRun = task.kind == TaskKind.AGENT_RUN
            BasicText(
                task.title,
                style = Mono,
                modifier = if (opensRun) Modifier.clickable { runtime.taskCenter.open(task.id) } else Modifier,
            )
            BasicText(stringResource(task.state.label()), style = Mono.copy(color = stateColor, fontSize = TextSize.Small))
        }
        if (waiting) {
            listOfNotNull(task.agentLine, task.prompt).filter { it.isNotBlank() }.forEach { line ->
                BasicText(line, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        val request = task.request?.takeIf { waiting }
        if (request != null) {
            TaskRequestText(request, collapsible = true)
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
            TaskAnswerButtons(runtime, task)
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
        RunRow(
            runtime = runtime,
            rec = rec,
            jobTitle = jobEntries.firstOrNull { it.spec.id == rec.jobId }?.spec?.title,
        )
    }
}

@Composable
private fun RunRow(
    runtime: Runtime,
    rec: RunRecord,
    jobTitle: String?,
) {
    val fallback = stringResource(R.string.run_title)
    val project = rec.projectId?.let { runtime.projectStore.find(it) }
    val agentName = AGENTS.firstOrNull { it.bin == rec.agent }?.name
    val stateColor =
        when (rec.status) {
            RunStatus.WAITING_FOR_USER -> Palette.accent
            RunStatus.FAILED, RunStatus.INTERRUPTED, RunStatus.SKIPPED -> Palette.red
            RunStatus.DONE -> Palette.green
            else -> Palette.muted
        }
    Column(Modifier.fillMaxWidth().card(12.dp) { runtime.openRun(rec.jobId, rec.runId) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(runTitle(jobTitle, rec.prompt, fallback), style = Mono)
        BasicText(
            runStatusLine(rec, agentName, project?.name, System.currentTimeMillis()),
            style = Mono.copy(color = stateColor, fontSize = TextSize.Small),
        )
    }
}
