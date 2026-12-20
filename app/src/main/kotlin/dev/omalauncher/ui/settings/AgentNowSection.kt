package dev.omalauncher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.isTerminalConversation
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.system.TaskState
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.card
import dev.omalauncher.ui.terminal.TerminalWindows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun AgentNowList(runtime: Runtime) {
    val entries by runtime.jobStore.entries.collectAsState()
    val tasks by runtime.taskCenter.tasks.collectAsState()
    val openWindows by runtime.terminalWindows.windows.collectAsState()
    val openWindowIds = remember(openWindows) { openWindows.mapTo(HashSet()) { it.id } }
    val runs by produceState<List<RunRecord>?>(null, entries) {
        value = withContext(Dispatchers.IO) { runtime.jobStore.listAllRuns() }
    }
    val lists = remember(runs, tasks, openWindowIds) { runs?.let { agentNowLists(tasks, it) { id -> id in openWindowIds } } }
    val jobTitles = remember(entries) { entries.associate { it.spec.id to it.spec.title } }
    val nowMs = rememberClockMillis()
    val fallback = stringResource(R.string.run_title)
    val processCount = rememberProcessReading(runtime, PROCESS_COUNT_REFRESH_MS)?.let { countProcesses(it.snapshot) } ?: 0
    if (lists == null) return
    LazyColumn(contentPadding = LocalPanelScrollEnd.current, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (lists.isEmpty) {
            item(key = "empty") {
                BasicText(stringResource(R.string.agents_now_empty), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
        if (lists.waiting.isNotEmpty()) {
            item(key = "waiting-header") { SectionHeader(stringResource(R.string.activity_section_waiting)) }
            items(lists.waiting, key = { it.task.id }) { entry ->
                WaitingRunRow(runtime, entry, entry.run?.jobId?.let { jobTitles[it] }, fallback, nowMs)
            }
        }
        if (lists.alive.isNotEmpty()) {
            item(key = "running-header") { SectionHeader(stringResource(R.string.activity_section_running)) }
            items(lists.alive, key = { it.runId }) { run ->
                val now = tasks.firstOrNull { it.id == JobRunner.taskId(run.runId) }?.takeIf { it.state == TaskState.RUNNING }?.detail
                RunListRow(runtime, run, run.jobId?.let(jobTitles::get), nowMs, openWindows.firstOrNull { it.id == run.terminalSessionId }, now)
            }
        }
        if (processCount > 0) {
            item(key = "processes") {
                Column(Modifier.fillMaxWidth().card(12.dp) { runtime.openProcesses() }) {
                    BasicText(stringResource(R.string.processes_now_count, processCount), style = Mono)
                }
            }
        }
    }
}

@Composable
private fun WaitingRunRow(
    runtime: Runtime,
    entry: WaitingRun,
    jobTitle: String?,
    fallback: String,
    nowMs: Long,
) {
    val task = entry.task
    val run = entry.run
    val title = run?.let { runTitle(jobTitle, it.prompt, fallback) } ?: task.title
    val agent = run?.let { r -> AGENTS.firstOrNull { it.bin == r.agent }?.name } ?: task.agentLine
    val project = run?.projectId?.let { runtime.projectStore.find(it)?.name }
    val mark = run?.timeMark() ?: RunTimeMark.Since(task.startedAtMs)
    val open: () -> Unit = { if (run != null) runtime.openRun(run.jobId, run.runId) else runtime.taskCenter.open(task.id) }
    Column(Modifier.fillMaxWidth().card(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(title, style = Mono, modifier = Modifier.clickable(onClick = open))
        BasicText(
            joinStatusParts(listOf(agent, project, stringResource(TaskState.WAITING_FOR_USER.label()), runTimeText(mark, nowMs))),
            style = Mono.copy(color = Palette.accent, fontSize = TextSize.Small),
        )
        task.request?.let { TaskRequestText(it, collapsible = true) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (task.answersFitARow()) {
                TaskAnswerButtons(runtime, task)
            } else {
                BracketAction(stringResource(R.string.agents_answer), Palette.accent, onClick = open)
            }
        }
    }
}

@Composable
internal fun RunListRow(
    runtime: Runtime,
    run: RunRecord,
    jobTitle: String?,
    nowMs: Long,
    window: TerminalWindows.Window? = null,
    now: String? = null,
) {
    val fallback = stringResource(R.string.run_title)
    val agentName = AGENTS.firstOrNull { it.bin == run.agent }?.name
    val projectName = run.projectId?.let { runtime.projectStore.find(it)?.name }
    var stopping by remember(run.runId) { mutableStateOf(false) }
    val stoppable = run.isTerminalConversation && run.status.isActive
    Column(Modifier.fillMaxWidth().card(12.dp) { runtime.openRun(run.jobId, run.runId) }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicText(runTitle(jobTitle, run.prompt, fallback), style = Mono)
        BasicText(
            joinStatusParts(listOf(agentName, projectName, stringResource(run.status.label()), runTimeText(run.timeMark(), nowMs))),
            style = Mono.copy(color = statusColor(run.status), fontSize = TextSize.Small),
        )
        if (now != null) BasicText(now, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small), maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (window != null || stoppable) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (window != null) {
                    BracketAction(stringResource(R.string.run_action_open_terminal), Palette.accent) { runtime.openTerminalWindow(window) }
                }
                if (stoppable) BracketAction(stringResource(R.string.tasks_stop), Palette.red) { stopping = true }
            }
        }
    }
    if (stopping) {
        ConfirmDialog(
            stringResource(R.string.run_stop_title),
            stringResource(R.string.run_stop_message),
            stringResource(R.string.tasks_stop),
            onDismiss = { stopping = false },
        ) {
            stopping = false
            runtime.stopRun(run.runId, run.terminalSessionId)
        }
    }
}
