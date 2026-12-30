package dev.omalauncher.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalConfiguration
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
import dev.omalauncher.theme.UiLook
import dev.omalauncher.ui.Icons
import dev.omalauncher.ui.Mono
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.TextSize
import dev.omalauncher.ui.kit.BarIcon
import dev.omalauncher.ui.kit.BottomBar
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.DisclosureRow
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.Input
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.StatusBadge
import dev.omalauncher.ui.kit.Text
import dev.omalauncher.ui.kit.TextTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

private const val CLOCK_TICK_MS = 30_000L
private val stampFormat = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(ZoneId.systemDefault())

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
                rec == null -> Note(stringResource(R.string.run_not_found))
                nodeId != null && tree.node(nodeId) == null -> Note(stringResource(R.string.run_subagent_not_found))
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
    val locale = LocalConfiguration.current.locales[0]
    val nowMs = rememberClockMillis()
    val agentName = AGENTS.firstOrNull { it.bin == rec.agent }?.name
    val projectName = rec.projectId?.let { runtime.projectStore.find(it) }?.name
    val waiting =
        tasks
            .firstOrNull { it.id == JobRunner.taskId(rec.runId) }
            ?.takeIf { it.state == TaskState.WAITING_FOR_USER && (it.request != null || it.actions.isNotEmpty()) }
    val details by produceState(RunDetails(), rec, nodeId) {
        value = rootRunDetails(nodeId, { RunDetails() }) {
            withContext(Dispatchers.IO) { loadRunDetails(runtime, rec) }
        }
    }
    val (prompt, instructions, log, diff) = details
    val answer = rec.summary?.let { storedText(it, resources) }?.takeIf { it.isNotBlank() }
    val changes = changedFilesSection(rec.stagingStatus, rec.changedFiles, diff)
    val sectionsState = remember(rec.runId) { RunSectionsState() }
    val processes = rememberRunProcesses(runtime, rec, watch = rec.status.isActive || sectionsState.picked == RunSection.PROCESSES)
    val sections =
        visibleRunSections(
            RunSectionContent(
                waiting = waiting != null,
                prompt = prompt != null || instructions.isNotEmpty(),
                steps = tree.entries.isNotEmpty(),
                changedFiles = changes.visible,
                processes = processes.rows.isNotEmpty() || processes.endedWithRun,
                log = log.isNotEmpty(),
            ),
        )
    val openSection = sectionsState.open(sections)
    val window = rec.terminalSessionId?.let { runtime.terminalWindows[it] }
    val actions = runtime.jobRunner.actionsFor(rec, terminalWindowOpen = window != null)
    val bar = runActionBar(actions.available)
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

    val promptMark =
        remember(prompt, locale) {
            prompt?.let { promptLanguageMark(it, locale.language) }?.let { tag ->
                Locale.forLanguageTag(tag).getDisplayLanguage(locale).lowercase(locale)
            }
        }

    val sectionBody: @Composable (RunSection) -> Unit = { section ->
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
                    instructions.forEach { event -> Note(event.text(resources), verbatim = true) }
                }
            RunSection.STEPS -> RunTreeEntries(runtime, rec.runId, tree, tree.entries, expanded, nowMs, toggleSubagent, openSubagent, askStopSubagent)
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
                    if (processes.rows.isEmpty()) Note(stringResource(R.string.run_processes_ended))
                }
            RunSection.LOG -> Text(log, tone = TextTone.Muted, size = TextSize.Small, verbatim = true)
        }
    }

    if (node == null) {
        val now = tasks.firstOrNull { it.id == JobRunner.taskId(rec.runId) }?.takeIf { it.state == TaskState.RUNNING }?.detail
        RunHeader(
            rec = rec,
            title = runDisplayTitle(rec.title, jobTitle, runTitleKind(rec.jobId, rec.isTerminalConversation)).text(runGenericTitles()),
            meta = runMetaText(rec, agentName, projectName, nowMs),
            now = now,
        )
    } else {
        SubagentHeader(node, nowMs) { runtime.openRun(rec.jobId, rec.runId, node.parent) }
    }

    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (node != null) {
            RunTreeEntries(runtime, rec.runId, tree, node.entries, expanded, nowMs, toggleSubagent, openSubagent, askStopSubagent)
        } else {
            answer?.let { RunAnswerCard(it) }
            RunActionRows(bar.rest, rec.pinned) { action -> perform(action) }
            Group {
                for (section in sections) {
                    val count = sectionCount(section, tree, changes, processes)
                    DisclosureRow(
                        label = sectionLabel(section, count, promptMark),
                        expanded = openSection == section,
                        onToggle = { sectionsState.toggle(section, sections) },
                    ) { sectionBody(section) }
                }
            }
        }
    }

    if (node == null) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            message?.let { Note(stringResource(it), tone = TextTone.Danger) }
            actions.unavailable.values.distinct().forEach { reason -> Note(stringResource(reason.label())) }
        }
        if (bar.primary != null || bar.icons.isNotEmpty()) {
            BottomBar(
                primary = bar.primary?.label(rec.pinned)?.let { stringResource(it) },
                onPrimary = { perform(RunAction.CONTINUE) },
                icons =
                    bar.icons.mapNotNull { action ->
                        val painter = action.barIcon() ?: return@mapNotNull null
                        val label = action.label(rec.pinned) ?: return@mapNotNull null
                        BarIcon(painter, stringResource(label), { perform(action) }, danger = action == RunAction.DELETE)
                    },
            )
        }
    }

    when (dialog) {
        RunDialog.INSTRUCTION ->
            Input(
                title = stringResource(R.string.run_action_instruction),
                message = stringResource(R.string.run_instruction_field),
                confirm = stringResource(R.string.run_action_instruction),
                onDismiss = { dialog = null },
                singleLine = false,
                allowBlank = true,
                onConfirm = { text ->
                    dialog = null
                    (runtime.jobRunner.sendInstruction(rec.runId, text) as? PauseResult.Refused)?.let { message = it.reason.label() }
                },
            )
        RunDialog.CONTINUE ->
            Input(
                title = stringResource(R.string.run_action_continue),
                message = stringResource(R.string.run_continue_field),
                confirm = stringResource(R.string.run_action_continue),
                onDismiss = { dialog = null },
                singleLine = false,
                allowBlank = true,
                onConfirm = { text ->
                    dialog = null
                    continueRun(text)
                },
            )
        RunDialog.RUN_AGAIN ->
            Input(
                title = stringResource(R.string.activity_rerun),
                message = stringResource(R.string.jobs_field_prompt),
                initial = rec.prompt.orEmpty(),
                confirm = stringResource(R.string.activity_rerun),
                onDismiss = { dialog = null },
                singleLine = false,
                allowBlank = true,
                onConfirm = { text ->
                    dialog = null
                    when (val result = runtime.jobRunner.rerunWith(rec.jobId, rec.runId, promptOverride = text)) {
                        is RerunResult.Started -> runtime.openRun(result.record.jobId, result.record.runId)
                        is RerunResult.Refused -> message = result.reason.label()
                    }
                },
            )
        RunDialog.STOP ->
            Confirm(
                title = stringResource(R.string.run_stop_title),
                message = stringResource(R.string.run_stop_message),
                confirm = stringResource(R.string.tasks_stop),
                onDismiss = { dialog = null },
                onConfirm = {
                    dialog = null
                    runtime.stopRun(rec.runId, rec.terminalSessionId)
                },
                danger = true,
            )
        RunDialog.DELETE ->
            Confirm(
                title = stringResource(R.string.run_delete_title),
                message = stringResource(R.string.run_delete_message),
                confirm = stringResource(R.string.run_action_delete),
                onDismiss = { dialog = null },
                onConfirm = {
                    dialog = null
                    scope.launch {
                        when (val result = withContext(Dispatchers.IO) { runtime.jobRunner.deleteRun(rec.jobId, rec.runId) }) {
                            DeleteResult.Deleted -> onDismiss()
                            is DeleteResult.Refused -> message = result.reason.label()
                        }
                    }
                },
                danger = true,
            )
        RunDialog.DISCARD ->
            Confirm(
                title = stringResource(R.string.run_discard_title),
                message = stringResource(R.string.run_discard_message),
                confirm = stringResource(R.string.activity_discard_changes),
                onDismiss = { dialog = null },
                onConfirm = {
                    dialog = null
                    scope.launch(Dispatchers.IO) { runtime.jobRunner.discardStagedRun(rec.jobId, rec.runId) }
                },
                danger = true,
            )
        null -> Unit
    }

    stopProcess?.let { ref ->
        Confirm(
            title = stringResource(R.string.processes_stop_title),
            message = stringResource(R.string.processes_stop_message),
            confirm = stringResource(R.string.tasks_stop),
            onDismiss = { stopProcess = null },
            onConfirm = {
                stopProcess = null
                scope.launch(Dispatchers.IO) { runtime.proot.guestProcesses.stop(ref) }
            },
            danger = true,
        )
    }

    stopNode?.let { id ->
        Confirm(
            title = stringResource(R.string.run_subagent_stop_title),
            message = stringResource(R.string.run_subagent_stop_message),
            confirm = stringResource(R.string.tasks_stop),
            onDismiss = { stopNode = null },
            onConfirm = {
                stopNode = null
                when (runtime.jobRunner.stopSubagent(rec.runId, id)) {
                    is StopSubagentResult.Stopped -> Unit
                    is StopSubagentResult.Refused -> message = R.string.run_subagent_stop_refused
                }
            },
            danger = true,
        )
    }

    diffPath?.let { path -> RunDiffDialog(runtime, rec, path) { diffPath = null } }
}

@Composable
private fun RunHeader(
    rec: RunRecord,
    title: String,
    meta: String,
    now: String?,
) {
    BasicText(title, style = Mono.copy(fontSize = TextSize.Item))
    StatusBadge(stringResource(rec.status.label()), tone = runStatusTone(rec.status))
    Note(meta, verbatim = true)
    now?.let { Note(it, verbatim = true) }
}

@Composable
private fun RunAnswerCard(text: String) {
    Group(title = stringResource(R.string.run_section_answer)) {
        BasicText(text, style = Mono.copy(fontSize = TextSize.Small))
    }
}

@Composable
private fun RunActionRows(
    actions: List<RunAction>,
    pinned: Boolean,
    onPerform: (RunAction) -> Unit,
) {
    val labelled = actions.mapNotNull { action -> action.label(pinned)?.let { action to it } }
    if (labelled.isEmpty()) return
    Group {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((action, label) in labelled) {
                Button(
                    label = stringResource(label),
                    onClick = { onPerform(action) },
                    variant = if (action == RunAction.STOP) ButtonVariant.Danger else ButtonVariant.Primary,
                )
            }
        }
    }
}

internal fun RunTitleKind.label(): Int =
    when (this) {
        RunTitleKind.JOB -> R.string.run_title_job
        RunTitleKind.CONVERSATION -> R.string.run_title_conversation
        RunTitleKind.AGENT_RUN -> R.string.run_title_agent
    }

@Composable
internal fun runGenericTitles(): Map<RunTitleKind, String> = RunTitleKind.entries.associateWith { stringResource(it.label()) }

@Composable
private fun runMetaText(
    rec: RunRecord,
    agentName: String?,
    projectName: String?,
    nowMs: Long,
): String {
    val look = UiLook.current
    return joinStatusParts(
        listOf(agentName, projectName, look.label(stringResource(rec.mode.label())), look.label(runTimeText(rec.timeMark(), nowMs))),
    )
}

@Composable
private fun sectionLabel(
    section: RunSection,
    count: Int?,
    promptMark: String?,
): String {
    val title =
        when {
            section == RunSection.PROMPT && promptMark != null -> "${stringResource(R.string.run_prompt_label)} · $promptMark"
            section == RunSection.PROMPT -> stringResource(R.string.run_prompt_label)
            else -> stringResource(sectionTitle(section))
        }
    return count?.let { stringResource(R.string.run_section_count, title, it) } ?: title
}

private fun sectionCount(
    section: RunSection,
    tree: RunTree,
    changes: ChangedFilesSection,
    processes: RunProcesses,
): Int? =
    when (section) {
        RunSection.STEPS -> tree.entries.size
        RunSection.CHANGED_FILES -> changes.files.size.takeIf { it > 0 }
        RunSection.PROCESSES -> processes.rows.size.takeIf { it > 0 }
        RunSection.WAITING, RunSection.PROMPT, RunSection.LOG -> null
    }

private fun sectionTitle(section: RunSection): Int =
    when (section) {
        RunSection.WAITING -> R.string.activity_section_waiting
        RunSection.PROMPT -> R.string.run_prompt_label
        RunSection.STEPS -> R.string.run_section_steps
        RunSection.CHANGED_FILES -> R.string.run_section_changed
        RunSection.PROCESSES -> R.string.run_section_processes
        RunSection.LOG -> R.string.jobs_logs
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

@Composable
private fun RunAction.barIcon(): Painter? =
    when (this) {
        RunAction.RUN_AGAIN -> Icons.Refresh
        RunAction.PIN -> Icons.Pin
        RunAction.DELETE -> Icons.Delete
        else -> null
    }
