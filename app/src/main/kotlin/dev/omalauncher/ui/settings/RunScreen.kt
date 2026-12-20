package dev.omalauncher.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.ApplyStagingResult
import dev.omalauncher.jobs.ChangeStaging
import dev.omalauncher.jobs.DeleteResult
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.jobs.PauseResult
import dev.omalauncher.jobs.RerunResult
import dev.omalauncher.jobs.ResumeResult
import dev.omalauncher.jobs.RunAction
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStagingStatus
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.jobs.RunTimelineEvent
import dev.omalauncher.jobs.StagingDiff
import dev.omalauncher.jobs.StopSubagentResult
import dev.omalauncher.jobs.isTerminalConversation
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.GuestRef
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import dev.omalauncher.theme.Palette
import dev.omalauncher.ui.BracketAction
import dev.omalauncher.ui.ConfirmDialog
import dev.omalauncher.ui.DialogFrame
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private const val CLOCK_TICK_MS = 30_000L
private val stampFormat = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

private enum class RunDialog {
    INSTRUCTION,
    CONTINUE,
    RUN_AGAIN,
    STOP,
    DELETE,
    DISCARD,
}

private class LoadedRun(
    val rec: RunRecord?,
)

@Composable
fun RunScreen(
    runtime: Runtime,
    jobId: String?,
    runId: String,
    nodeId: String?,
    onDismiss: () -> Unit,
) {
    val entries by runtime.jobStore.entries.collectAsState()
    val tasks by runtime.taskCenter.tasks.collectAsState()
    val loaded by produceState<LoadedRun?>(null, entries, jobId, runId) {
        value = LoadedRun(withContext(Dispatchers.IO) { runtime.jobStore.readRun(jobId, runId) })
    }
    val rec = loaded?.rec
    val tree = remember(rec) { buildRunTree(rec?.timeline.orEmpty()) }
    OverlayPanel(stringResource(R.string.run_title), onDismiss, contentWidth = ReadingWidth) {
        key(runId, nodeId) {
            when {
                loaded == null -> Unit
                rec == null -> BasicText(stringResource(R.string.run_not_found), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                nodeId != null && tree.node(nodeId) == null ->
                    BasicText(stringResource(R.string.run_subagent_not_found), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                else -> RunBody(runtime, rec, entries.firstOrNull { it.spec.id == jobId }?.spec?.title, tasks, tree, nodeId, onDismiss)
            }
        }
    }
}

@Composable
internal fun rememberClockMillis(): Long {
    val nowMs by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    return nowMs
}

@Composable
internal fun runTimeText(
    mark: RunTimeMark,
    nowMs: Long,
): String =
    when (mark) {
        is RunTimeMark.Since -> durationText(nowMs - mark.sinceMs)
        is RunTimeMark.At -> stampFormat.format(Instant.ofEpochMilli(mark.atMs))
    }

@Composable
internal fun runStatusLine(
    rec: RunRecord,
    agentName: String?,
    projectName: String?,
    nowMs: Long,
): String =
    joinStatusParts(
        listOf(agentName, projectName, stringResource(rec.mode.label()), stringResource(rec.status.label()), runTimeText(rec.timeMark(), nowMs)),
    )

@Composable
internal fun durationText(ms: Long): String =
    when (val age = runAge(ms)) {
        RunAge.UnderMinute -> stringResource(R.string.run_age_under_minute)
        is RunAge.Minutes -> stringResource(R.string.run_age_minutes, age.minutes)
        is RunAge.Hours -> stringResource(R.string.run_age_hours, age.hours)
    }

@Composable
private fun ColumnScope.RunBody(
    runtime: Runtime,
    rec: RunRecord,
    jobTitle: String?,
    tasks: List<TaskRecord>,
    tree: RunTree,
    nodeId: String?,
    onDismiss: () -> Unit,
) {
    val resources = LocalContext.current.resources
    val fallbackTitle = stringResource(R.string.run_title)
    val nowMs = rememberClockMillis()
    val agentName = AGENTS.firstOrNull { it.bin == rec.agent }?.name
    val projectName = rec.projectId?.let { runtime.projectStore.find(it) }?.name
    val waiting =
        tasks
            .firstOrNull { it.id == JobRunner.taskId(rec.runId) }
            ?.takeIf { it.state == TaskState.WAITING_FOR_USER && (it.request != null || it.actions.isNotEmpty()) }
    val details by produceState(RunDetails(), rec) { value = withContext(Dispatchers.IO) { loadRunDetails(runtime, rec) } }
    val (prompt, instructions, log, diff) = details
    val answer = rec.summary?.let { storedText(it, resources) }?.takeIf { it.isNotBlank() }
    val changes = changedFilesSection(rec.stagingStatus, rec.changedFiles, diff)
    val openSections = remember(rec.runId) { mutableStateMapOf<RunSection, Boolean>() }
    val processes =
        rememberRunProcesses(runtime, rec, open = openSections[RunSection.PROCESSES] ?: RunSection.PROCESSES.startsOpen)
    val sections =
        visibleRunSections(
            RunSectionContent(
                waiting = waiting != null,
                prompt = prompt != null || instructions.isNotEmpty(),
                steps = tree.entries.isNotEmpty(),
                answer = answer != null,
                changedFiles = changes.visible,
                processes = processes.rows.isNotEmpty() || processes.endedWithRun,
                log = log.isNotEmpty(),
            ),
        )
    val window = rec.terminalSessionId?.let { runtime.terminalWindows[it] }
    val actions = runtime.jobRunner.actionsFor(rec, terminalWindowOpen = window != null)
    val node = nodeId?.let { tree.node(it) }

    var message by remember(rec.runId) { mutableStateOf<Int?>(null) }
    var stagingMessage by remember(rec.runId) { mutableStateOf<String?>(null) }
    var diffPath by remember(rec.runId) { mutableStateOf<String?>(null) }
    var dialog by remember(rec.runId) { mutableStateOf<RunDialog?>(null) }
    var stopNode by remember(rec.runId) { mutableStateOf<String?>(null) }
    var stopProcess by remember(rec.runId) { mutableStateOf<GuestRef?>(null) }
    val scope = rememberCoroutineScope()
    val expanded = remember(rec.runId) { mutableStateMapOf<String, Boolean>() }
    val toggleSubagent: (String) -> Unit = { id -> expanded[id] = expanded[id] != true }
    val openSubagent: (String) -> Unit = { id -> runtime.openRun(rec.jobId, rec.runId, id) }
    val askStopSubagent: (String) -> Unit = { id -> stopNode = id }

    fun continueRun(text: String?) {
        when (val result = runtime.jobRunner.resumeRun(rec.jobId, rec.runId, text)) {
            is ResumeResult.Started -> runtime.openRun(result.record.jobId, result.record.runId)
            is ResumeResult.Refused -> message = result.reason.label()
            ResumeResult.Opening -> Unit
        }
    }

    fun perform(action: RunAction) {
        when (action) {
            RunAction.PAUSE -> (runtime.jobRunner.pauseRun(rec.runId) as? PauseResult.Refused)?.let { message = it.reason.label() }
            RunAction.SEND_INSTRUCTION -> dialog = RunDialog.INSTRUCTION
            RunAction.CONTINUE ->
                if (rec.isTerminalConversation) {
                    continueRun(null)
                } else {
                    dialog = RunDialog.CONTINUE
                }
            RunAction.RUN_AGAIN -> dialog = RunDialog.RUN_AGAIN
            RunAction.STOP -> dialog = RunDialog.STOP
            RunAction.DELETE -> dialog = RunDialog.DELETE
            RunAction.PIN -> scope.launch(Dispatchers.IO) { runtime.jobStore.setRunPinned(rec.jobId, rec.runId, !rec.pinned) }
            RunAction.OPEN_CONTINUATION -> rec.resumedByRunId?.let { runtime.openRun(rec.jobId, it) }
            RunAction.OPEN_TERMINAL -> window?.let { runtime.openTerminalWindow(it) }
            RunAction.ANSWER -> Unit
        }
    }

    if (node == null) {
        val now = tasks.firstOrNull { it.id == JobRunner.taskId(rec.runId) }?.takeIf { it.state == TaskState.RUNNING }?.detail
        RunHeader(rec, runTitle(jobTitle, rec.prompt, fallbackTitle), runStatusLine(rec, agentName, projectName, nowMs), now)
    } else {
        SubagentHeader(node, nowMs) { runtime.openRun(rec.jobId, rec.runId, node.parent) }
    }

    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (node != null) {
            RunTreeEntries(runtime, rec.runId, tree, node.entries, expanded, nowMs, toggleSubagent, openSubagent, askStopSubagent)
        }
        if (node == null) for (section in sections) {
            val open = openSections[section] ?: section.startsOpen
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val toggle = stringResource(if (open) R.string.run_section_hide else R.string.run_section_show)
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = toggle) { openSections[section] = !open },
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(sectionTitle(section), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    BracketAction(toggle, Palette.muted) {
                        openSections[section] = !open
                    }
                }
                if (open) {
                    when (section) {
                        RunSection.WAITING ->
                            waiting?.let { task ->
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    task.request?.let { TaskRequestText(it, collapsible = false) }
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) { TaskAnswerButtons(runtime, task) }
                                }
                            }
                        RunSection.PROMPT ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                prompt?.let { BasicText(it, style = Mono.copy(fontSize = TextSize.Small)) }
                                instructions.forEach { event ->
                                    BasicText(event.text(resources), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                                }
                            }
                        RunSection.STEPS -> RunTreeEntries(runtime, rec.runId, tree, tree.entries, expanded, nowMs, toggleSubagent, openSubagent, askStopSubagent)
                        RunSection.ANSWER -> answer?.let { BasicText(it, style = Mono.copy(fontSize = TextSize.Small)) }
                        RunSection.CHANGED_FILES ->
                            ChangedFilesContent(
                                section = changes,
                                stagingMessage = stagingMessage,
                                onApply = {
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) { runtime.jobRunner.applyStagedRun(rec.jobId, rec.runId) }
                                        stagingMessage =
                                            when (result) {
                                                is ApplyStagingResult.Applied -> resources.getString(R.string.activity_staging_applied, result.fileCount)
                                                is ApplyStagingResult.Conflict ->
                                                    resources.getString(R.string.activity_staged_conflict, result.paths.joinToString())
                                                is ApplyStagingResult.Failed -> resources.getString(R.string.activity_staging_failed)
                                            }
                                    }
                                },
                                onDiscard = { dialog = RunDialog.DISCARD },
                                onShowDiff = { diffPath = it },
                            )
                        RunSection.PROCESSES ->
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (row in processes.rows) {
                                    ProcessRowItem(row) { stopProcess = row.ref }
                                }
                                if (processes.rows.isEmpty()) {
                                    BasicText(stringResource(R.string.run_processes_ended), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                                }
                            }
                        RunSection.LOG -> BasicText(log, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        message?.let { BasicText(stringResource(it), style = Mono.copy(color = Palette.red, fontSize = TextSize.Small)) }
        if (node == null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                actions.available.forEach { action ->
                    action.label(rec.pinned)?.let { label ->
                        BracketAction(stringResource(label), action.color()) { perform(action) }
                    }
                }
            }
            actions.unavailable.values.distinct().forEach { reason ->
                BasicText(stringResource(reason.label()), style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
            }
        }
    }

    when (dialog) {
        RunDialog.INSTRUCTION ->
            RunTextDialog(
                title = stringResource(R.string.run_action_instruction),
                fieldLabel = stringResource(R.string.run_instruction_field),
                initial = "",
                confirm = stringResource(R.string.run_action_instruction),
                onDismiss = { dialog = null },
            ) { text ->
                dialog = null
                (runtime.jobRunner.sendInstruction(rec.runId, text) as? PauseResult.Refused)?.let { message = it.reason.label() }
            }
        RunDialog.CONTINUE ->
            RunTextDialog(
                title = stringResource(R.string.run_action_continue),
                fieldLabel = stringResource(R.string.run_continue_field),
                initial = "",
                confirm = stringResource(R.string.run_action_continue),
                onDismiss = { dialog = null },
            ) { text ->
                dialog = null
                continueRun(text)
            }
        RunDialog.RUN_AGAIN ->
            RunTextDialog(
                title = stringResource(R.string.activity_rerun),
                fieldLabel = stringResource(R.string.jobs_field_prompt),
                initial = rec.prompt.orEmpty(),
                confirm = stringResource(R.string.activity_rerun),
                onDismiss = { dialog = null },
            ) { text ->
                dialog = null
                when (val result = runtime.jobRunner.rerunWith(rec.jobId, rec.runId, promptOverride = text)) {
                    is RerunResult.Started -> runtime.openRun(result.record.jobId, result.record.runId)
                    is RerunResult.Refused -> message = result.reason.label()
                }
            }
        RunDialog.STOP ->
            ConfirmDialog(
                title = stringResource(R.string.run_stop_title),
                message = stringResource(R.string.run_stop_message),
                confirm = stringResource(R.string.tasks_stop),
                onDismiss = { dialog = null },
            ) {
                dialog = null
                runtime.stopRun(rec.runId, rec.terminalSessionId)
            }
        RunDialog.DELETE ->
            ConfirmDialog(
                title = stringResource(R.string.run_delete_title),
                message = stringResource(R.string.run_delete_message),
                confirm = stringResource(R.string.run_action_delete),
                onDismiss = { dialog = null },
            ) {
                dialog = null
                scope.launch {
                    when (val result = withContext(Dispatchers.IO) { runtime.jobRunner.deleteRun(rec.jobId, rec.runId) }) {
                        DeleteResult.Deleted -> onDismiss()
                        is DeleteResult.Refused -> message = result.reason.label()
                    }
                }
            }
        RunDialog.DISCARD ->
            ConfirmDialog(
                title = stringResource(R.string.run_discard_title),
                message = stringResource(R.string.run_discard_message),
                confirm = stringResource(R.string.activity_discard_changes),
                onDismiss = { dialog = null },
            ) {
                dialog = null
                scope.launch(Dispatchers.IO) { runtime.jobRunner.discardStagedRun(rec.jobId, rec.runId) }
            }
        null -> Unit
    }

    stopProcess?.let { ref ->
        ConfirmDialog(
            title = stringResource(R.string.processes_stop_title),
            message = stringResource(R.string.processes_stop_message),
            confirm = stringResource(R.string.tasks_stop),
            onDismiss = { stopProcess = null },
        ) {
            stopProcess = null
            scope.launch(Dispatchers.IO) { runtime.proot.guestProcesses.stop(ref) }
        }
    }

    stopNode?.let { id ->
        ConfirmDialog(
            title = stringResource(R.string.run_subagent_stop_title),
            message = stringResource(R.string.run_subagent_stop_message),
            confirm = stringResource(R.string.tasks_stop),
            onDismiss = { stopNode = null },
        ) {
            stopNode = null
            when (runtime.jobRunner.stopSubagent(rec.runId, id)) {
                is StopSubagentResult.Stopped -> Unit
                is StopSubagentResult.Refused -> message = R.string.run_subagent_stop_refused
            }
        }
    }

    diffPath?.let { path -> RunDiffDialog(runtime, rec, path) { diffPath = null } }
}

@Composable
private fun RunHeader(
    rec: RunRecord,
    title: String,
    statusLine: String,
    now: String?,
) {
    BasicText(title, style = Mono.copy(fontSize = TextSize.Item))
    BasicText(statusLine, style = Mono.copy(color = statusColor(rec.status), fontSize = TextSize.Small))
    if (now != null) BasicText(now, style = Mono.copy(color = Palette.muted, fontSize = TextSize.Small))
}

@Composable
private fun sectionTitle(section: RunSection): String =
    stringResource(
        when (section) {
            RunSection.WAITING -> R.string.activity_section_waiting
            RunSection.PROMPT -> R.string.run_section_prompt
            RunSection.STEPS -> R.string.run_section_steps
            RunSection.ANSWER -> R.string.run_section_answer
            RunSection.CHANGED_FILES -> R.string.run_section_changed
            RunSection.PROCESSES -> R.string.run_section_processes
            RunSection.LOG -> R.string.jobs_logs
        },
    )

@Composable
private fun RunTextDialog(
    title: String,
    fieldLabel: String,
    initial: String,
    confirm: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember { mutableStateOf(initial) }
    DialogFrame(onDismiss) {
        BasicText(title, style = Mono.copy(fontSize = TextSize.Title))
        DialogField(fieldLabel, text) { text = it }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            BracketAction(stringResource(R.string.jobs_cancel), Palette.muted, onClick = onDismiss)
            BracketAction(confirm, Palette.accent) { onConfirm(text.trim()) }
        }
    }
}

private data class RunDetails(
    val prompt: String? = null,
    val instructions: List<RunTimelineEvent> = emptyList(),
    val log: String = "",
    val diff: StagingDiff? = null,
)

private fun loadRunDetails(
    runtime: Runtime,
    rec: RunRecord,
): RunDetails {
    val chain = runChain(rec) { id -> runtime.jobStore.readRun(rec.jobId, id) }
    return RunDetails(
        prompt = chain.first().prompt?.trim()?.takeIf { it.isNotEmpty() },
        instructions = instructionsOf(chain),
        log = runtime.jobStore.readRunLog(rec.jobId, rec.runId).trim(),
        diff = stagedDiff(runtime, rec),
    )
}

private fun stagedDiff(
    runtime: Runtime,
    rec: RunRecord,
): StagingDiff? {
    if (rec.stagingStatus != RunStagingStatus.STAGED && rec.stagingStatus != RunStagingStatus.CONFLICT) return null
    val workdir = rec.workdir ?: return null
    return ChangeStaging.computeDiff(runtime.jobStore.runDir(rec.jobId, rec.runId), hostWorkdirOf(runtime, workdir))
}

internal fun statusColor(status: RunStatus): Color =
    when (status) {
        RunStatus.WAITING_FOR_USER -> Palette.accent
        RunStatus.FAILED, RunStatus.INTERRUPTED, RunStatus.SKIPPED -> Palette.red
        RunStatus.DONE -> Palette.green
        else -> Palette.muted
    }

private fun RunAction.color(): Color =
    when (this) {
        RunAction.STOP, RunAction.DELETE -> Palette.red
        RunAction.PIN -> Palette.muted
        else -> Palette.accent
    }
