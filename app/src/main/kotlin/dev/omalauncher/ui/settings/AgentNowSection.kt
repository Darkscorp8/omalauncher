package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import dev.omalauncher.ui.LocalPanelScrollEnd
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.BadgeTone
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.InfoRow
import dev.omalauncher.ui.kit.NavRow
import dev.omalauncher.ui.kit.SectionHeader
import dev.omalauncher.ui.kit.StatusBadge
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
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
    val processCount = rememberProcessReading(runtime, PROCESS_COUNT_REFRESH_MS)?.let { countProcesses(it.snapshot) } ?: 0
    if (lists == null) return
    LazyColumn(contentPadding = LocalPanelScrollEnd.current, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (lists.isEmpty) {
            item(key = "empty") {
                Text(stringResource(R.string.agents_now_empty), tone = TextTone.Muted, size = TextSize.Small)
            }
        }
        if (lists.waiting.isNotEmpty()) {
            item(key = "waiting-header") { SectionHeader(stringResource(R.string.activity_section_waiting)) }
            items(lists.waiting, key = { it.task.id }) { entry ->
                WaitingRunRow(runtime, entry, entry.run?.jobId?.let { jobTitles[it] }, nowMs)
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
                val openProcesses: () -> Unit = { runtime.openProcesses() }
                Group(card = true, cardPadding = 12.dp, onClick = openProcesses) {
                    NavRow(stringResource(R.string.processes_now_count, processCount), onClick = openProcesses)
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
    nowMs: Long,
) {
    val task = entry.task
    val run = entry.run
    val title = run?.let { runListTitle(it, jobTitle, task.title, runGenericTitles()) } ?: task.title
    val agent = run?.let { r -> AGENTS.firstOrNull { it.bin == r.agent }?.name } ?: task.agentLine
    val project = run?.projectId?.let { runtime.projectStore.find(it)?.name }
    val mark = run?.timeMark() ?: RunTimeMark.Since(task.startedAtMs)
    val open: () -> Unit = { if (run != null) runtime.openRun(run.jobId, run.runId) else runtime.taskCenter.open(task.id) }
    Group(card = true, cardPadding = 12.dp, onClick = open) {
        InfoRow(
            title = title,
            detail = joinStatusParts(listOf(agent, project, runTimeText(mark, nowMs))),
            verbatim = true,
            content = {
                StatusBadge(stringResource(TaskState.WAITING_FOR_USER.label()), tone = BadgeTone.Warning)
                task.request?.let { TaskRequestText(it, collapsible = true) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (task.answersFitARow()) {
                        TaskAnswerButtons(runtime, task)
                    } else {
                        Button(stringResource(R.string.agents_answer), open, variant = ButtonVariant.Primary)
                    }
                }
            },
        )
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
    val agentName = AGENTS.firstOrNull { it.bin == run.agent }?.name
    val projectName = run.projectId?.let { runtime.projectStore.find(it)?.name }
    var stopping by remember(run.runId) { mutableStateOf(false) }
    val stoppable = run.isTerminalConversation && run.status.isActive
    Group(card = true, cardPadding = 12.dp, onClick = { runtime.openRun(run.jobId, run.runId) }) {
        InfoRow(
            title = runListTitle(run, jobTitle, null, runGenericTitles()),
            detail = joinStatusParts(listOf(agentName, projectName, runTimeText(run.timeMark(), nowMs))),
            verbatim = true,
            content = {
                StatusBadge(stringResource(run.status.label()), tone = runStatusTone(run.status))
                now?.let { Text(it, tone = TextTone.Muted, size = TextSize.Small, maxLines = 2, overflow = TextOverflow.Ellipsis, verbatim = true) }
                val actions = runRowActions(hasWindow = window != null, stoppable = stoppable)
                if (actions.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (action in actions) {
                            when (action) {
                                RunRowAction.OPEN_TERMINAL ->
                                    window?.let { w ->
                                        Button(stringResource(R.string.run_action_open_terminal), { runtime.openTerminalWindow(w) }, variant = ButtonVariant.Primary)
                                    }
                                RunRowAction.STOP -> Button(stringResource(R.string.tasks_stop), { stopping = true }, variant = ButtonVariant.Danger)
                            }
                        }
                    }
                }
            },
        )
    }
    if (stopping) {
        Confirm(
            title = stringResource(R.string.run_stop_title),
            message = stringResource(R.string.run_stop_message),
            confirm = stringResource(R.string.tasks_stop),
            onDismiss = { stopping = false },
            onConfirm = {
                stopping = false
                runtime.stopRun(run.runId, run.terminalSessionId)
            },
            danger = true,
        )
    }
}
