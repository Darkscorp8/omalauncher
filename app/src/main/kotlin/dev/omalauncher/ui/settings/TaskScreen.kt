package dev.omalauncher.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.omalauncher.R
import dev.omalauncher.system.Guard
import dev.omalauncher.Runtime
import dev.omalauncher.jobs.JobEntry
import dev.omalauncher.jobs.JobSpec
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobToml
import dev.omalauncher.jobs.MissedPolicy
import dev.omalauncher.jobs.NotifyPolicy
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.needsExactAlarms
import dev.omalauncher.linux.Proot
import dev.omalauncher.ui.OverlayPanel
import dev.omalauncher.ui.ReadingWidth
import dev.omalauncher.ui.kit.Button
import dev.omalauncher.ui.kit.ButtonVariant
import dev.omalauncher.ui.kit.Chip
import dev.omalauncher.ui.kit.Confirm
import dev.omalauncher.ui.kit.Group
import dev.omalauncher.ui.kit.InfoRow
import dev.omalauncher.ui.kit.Note
import dev.omalauncher.ui.kit.TextTone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun TaskScreen(
    runtime: Runtime,
    jobId: String?,
    onDismiss: () -> Unit,
) {
    val entries by runtime.jobStore.entries.collectAsState()
    val entry = jobId?.let { id -> entries.firstOrNull { it.spec.id == id } }
    val title = if (jobId == null) stringResource(R.string.tasks_new) else entry?.spec?.title ?: stringResource(R.string.agents_section_tasks)
    OverlayPanel(title, onDismiss, contentWidth = ReadingWidth, scrollsUnderBars = true) {
        key(jobId) {
            if (jobId != null && entry == null) {
                Note(stringResource(R.string.tasks_not_found))
            } else {
                TaskEditor(runtime, entry, onDismiss)
            }
        }
    }
}

@Composable
private fun TaskEditor(
    runtime: Runtime,
    entry: JobEntry?,
    onDismiss: () -> Unit,
) {
    val installed = runtime.agents.installed
    val projects by runtime.projectStore.projects.collectAsState()
    val exactMode = remember(entry) { runtime.jobStore.settings().exactMode }
    val exactGranted = runtime.jobCoordinator.canUseExact()
    val resolvedAgent = remember(entry) { entry?.let { runtime.jobRunner.resolveAgent(it.spec.agent, it.spec.projectId)?.bin } }
    val nextFormat = remember { DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()) }
    val stored = entry?.let { taskDraftOf(it.spec, resolvedAgent) }
    var edit by remember(entry?.spec?.id) { mutableStateOf(TaskEdit.of(stored ?: newTaskDraft(runtime.agents.default?.bin))) }
    LaunchedEffect(stored) { stored?.let { edit = edit.follow(it) } }
    val draft = edit.draft
    var error by remember { mutableStateOf<TaskDraftError?>(null) }
    var pickingFolder by remember { mutableStateOf(false) }
    var confirmFull by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun save() {
        val spec = entry?.spec
        val id = spec?.id ?: newTaskId(draft.title, draft.prompt, System.currentTimeMillis())
        val check =
            draft.toSpec(
                id = id,
                paused = spec?.paused ?: false,
                projectExists = { project -> projects.any { it.id == project } },
                agentInstalled = { bin -> installed.any { it.bin == bin } },
            )
        when (check) {
            is DraftCheck.Invalid -> error = check.error
            is DraftCheck.Valid<JobSpec> -> {
                scope.launch {
                    withContext(Dispatchers.IO) { runtime.jobStore.saveFromUi(check.value, check.value.agent, check.value.mode) }
                    runtime.jobCoordinator.reconcile()
                    onDismiss()
                }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        DialogField(stringResource(R.string.jobs_field_title), draft.title) { edit = edit.edit(edit.draft.copy(title = it)) }

        FieldLabel(stringResource(R.string.jobs_field_agent))
        if (installed.isEmpty()) {
            Note(stringResource(R.string.tasks_no_agents))
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (agent in installed) {
                    Chip(agent.name, selected = draft.agentBin == agent.bin, onClick = { edit = edit.edit(edit.draft.copy(agentBin = agent.bin)) }, verbatim = true)
                }
            }
        }

        DialogField(stringResource(R.string.jobs_field_prompt), draft.prompt) { edit = edit.edit(edit.draft.copy(prompt = it)) }

        FieldLabel(stringResource(R.string.tasks_field_project))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip(stringResource(R.string.projects_none), selected = draft.projectId == null, onClick = { edit = edit.edit(edit.draft.copy(projectId = null)) })
            for (project in projects) {
                Chip(project.name, selected = draft.projectId == project.id, onClick = { edit = edit.edit(edit.draft.copy(projectId = project.id)) }, verbatim = true)
            }
        }

        if (draft.projectId == null) {
            FieldLabel(stringResource(R.string.tasks_field_folder))
            Group {
                InfoRow(
                    title = draft.folder.ifEmpty { stringResource(R.string.tasks_folder_none) },
                    actions = {
                        FlowRow { Button(stringResource(R.string.tasks_folder_choose), { pickingFolder = true }, variant = ButtonVariant.Primary) }
                    },
                    verbatim = true,
                )
            }
        }

        FieldLabel(stringResource(R.string.tasks_field_schedule))
        TaskScheduleEditor(draft.schedule) { edit = edit.edit(edit.draft.copy(schedule = it)) }
        if (needsExactAlarms(draft.exact, draft.schedule.timed, exactMode) && !exactGranted) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Note(stringResource(R.string.tasks_exact_needed))
                ExactAlarmAllow()
            }
        }
        entry?.nextRunAtMs?.let { next ->
            Note(stringResource(R.string.jobs_next_run, nextFormat.format(Instant.ofEpochMilli(next))))
        }

        FieldLabel(stringResource(R.string.jobs_field_mode))
        ChoiceRow(
            options = JobMode.entries.map { it to it.label() },
            selected = draft.mode,
            onPick = { mode ->
                if (mode == JobMode.FULL && draft.mode != JobMode.FULL) {
                    confirmFull = true
                } else {
                    edit = edit.edit(edit.draft.copy(mode = mode))
                }
            },
        )
        if (confirmFull) {
            Group(card = true, cardPadding = 8.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Note(stringResource(R.string.jobs_full_confirm), tone = TextTone.Danger)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(stringResource(R.string.jobs_approve), {
                            edit = edit.edit(edit.draft.copy(mode = JobMode.FULL))
                            confirmFull = false
                        }, variant = ButtonVariant.Danger)
                        Button(stringResource(R.string.jobs_cancel), { confirmFull = false }, variant = ButtonVariant.Text)
                    }
                }
            }
        }

        DialogField(stringResource(R.string.tasks_field_timeout), draft.timeout) { edit = edit.edit(edit.draft.copy(timeout = it)) }

        FieldLabel(stringResource(R.string.tasks_missed_label))
        ChoiceRow(
            options = listOf(MissedPolicy.RUN_ONCE to R.string.tasks_missed_run_once, MissedPolicy.SKIP to R.string.tasks_missed_skip),
            selected = draft.onMissed,
            onPick = { edit = edit.edit(edit.draft.copy(onMissed = it)) },
        )

        FieldLabel(stringResource(R.string.tasks_notify_label))
        ChoiceRow(
            options =
                listOf(
                    NotifyPolicy.ALWAYS to R.string.tasks_notify_always,
                    NotifyPolicy.ON_FAILURE to R.string.tasks_notify_failure,
                    NotifyPolicy.ON_NEEDS_INPUT to R.string.tasks_notify_input,
                ),
            selected = draft.notify,
            onPick = { edit = edit.edit(edit.draft.copy(notify = it)) },
        )

        FieldLabel(stringResource(R.string.tasks_resume_label))
        ChoiceRow(
            options = listOf(true to R.string.tasks_toggle_on, false to R.string.tasks_toggle_off),
            selected = draft.resume,
            onPick = { edit = edit.edit(edit.draft.copy(resume = it)) },
        )

        FieldLabel(stringResource(R.string.tasks_exact_label))
        ChoiceRow(
            options = listOf(true to R.string.tasks_toggle_on, false to R.string.tasks_toggle_off),
            selected = draft.exact,
            onPick = { edit = edit.edit(edit.draft.copy(exact = it)) },
        )

        error?.let { Note(stringResource(it.label()), tone = TextTone.Danger) }
        if (stored != null && edit.changedElsewhere(stored)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Note(stringResource(R.string.tasks_changed_elsewhere))
                Button(stringResource(R.string.tasks_load_changed), { edit = TaskEdit.of(stored) }, variant = ButtonVariant.Primary)
            }
        }

        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(stringResource(R.string.jobs_save), { save() }, variant = ButtonVariant.Positive)
            Button(stringResource(R.string.jobs_cancel), onDismiss, variant = ButtonVariant.Text)
        }

        entry?.let { TaskActions(runtime, it, onDismiss) }
        entry?.let { TaskRuns(runtime, it) }
    }

    if (pickingFolder) {
        TaskFolderPicker(
            runtime = runtime,
            start = draft.folder.ifEmpty { Proot.GUEST_HOME },
            onPick = {
                edit = edit.edit(edit.draft.copy(folder = it))
                pickingFolder = false
            },
            onDismiss = { pickingFolder = false },
        )
    }
}

@Composable
private fun TaskActions(
    runtime: Runtime,
    entry: JobEntry,
    onDismiss: () -> Unit,
) {
    val spec = entry.spec
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun approve() {
        scope.launch {
            if (!runtime.identity.passes(Guard.AGENTS)) return@launch
            val agentBin = runtime.jobRunner.resolveAgent(spec.agent)?.bin ?: spec.agent
            val approved =
                withContext(Dispatchers.IO) { runtime.jobStore.approve(spec.id, agentBin, spec.mode, expectedDigest = JobToml.digest(spec)) }
            if (approved) {
                runtime.savedScenarios.bindApprovedJob(spec, approved = true)
            }
            runtime.jobCoordinator.reconcile()
        }
    }
    fun setPaused(paused: Boolean) {
        scope.launch {
            withContext(Dispatchers.IO) { runtime.jobStore.setPaused(spec.id, paused) }
            runtime.jobCoordinator.reconcile()
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (action in taskDetailActions(needsApproval = entry.needsApproval, approved = entry.approved, paused = spec.paused)) {
            when (action) {
                TaskDetailAction.APPROVE ->
                    Button(stringResource(R.string.jobs_approve), { approve() }, variant = ButtonVariant.Positive)
                TaskDetailAction.REAPPROVE ->
                    Button(stringResource(R.string.jobs_approve_again), { approve() }, variant = ButtonVariant.Positive)
                TaskDetailAction.RUN_NOW ->
                    Button(stringResource(R.string.jobs_run_now), { runtime.jobRunner.startJob(spec) }, variant = ButtonVariant.Primary)
                TaskDetailAction.PAUSE ->
                    Button(stringResource(R.string.jobs_pause), { setPaused(true) }, variant = ButtonVariant.Text)
                TaskDetailAction.RESUME ->
                    Button(stringResource(R.string.jobs_resume), { setPaused(false) }, variant = ButtonVariant.Text)
                TaskDetailAction.DELETE ->
                    Button(stringResource(R.string.jobs_delete), { confirmDelete = true }, variant = ButtonVariant.Danger)
            }
        }
    }
    if (confirmDelete) {
        Confirm(
            title = stringResource(R.string.tasks_delete_title),
            message = stringResource(R.string.tasks_delete_message),
            confirm = stringResource(R.string.jobs_delete),
            onDismiss = { confirmDelete = false },
            onConfirm = {
                runtime.jobStore.delete(spec.id)
                runtime.savedScenarios.remove("job-${spec.id}")
                runtime.jobCoordinator.reconcile()
                onDismiss()
            },
            danger = true,
        )
    }
}

@Composable
private fun TaskRuns(
    runtime: Runtime,
    entry: JobEntry,
) {
    val jobId = entry.spec.id
    val entries by runtime.jobStore.entries.collectAsState()
    val runs by produceState<List<RunRecord>?>(null, jobId, entries) {
        value = withContext(Dispatchers.IO) { runtime.jobStore.listRuns(jobId) }
    }
    val nowMs = rememberClockMillis()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FieldLabel(stringResource(R.string.tasks_runs_title))
        val list = runs
        when {
            list == null -> Unit
            list.isEmpty() -> Note(stringResource(R.string.tasks_no_runs))
            else -> {
                for (run in list) {
                    RunListRow(runtime, run, entry.spec.title, nowMs)
                }
            }
        }
    }
}

@StringRes
private fun TaskDraftError.label(): Int =
    when (this) {
        TaskDraftError.PROMPT_REQUIRED -> R.string.jobs_error_prompt_required
        TaskDraftError.AGENT_REQUIRED -> R.string.tasks_error_agent
        TaskDraftError.PROJECT_MISSING -> R.string.projects_error_not_found
        TaskDraftError.SCHEDULE_INVALID -> R.string.jobs_error_schedule
        TaskDraftError.EVERY_INVALID -> R.string.tasks_error_every
        TaskDraftError.TIME_INVALID -> R.string.tasks_error_time
        TaskDraftError.DAYS_REQUIRED -> R.string.tasks_error_days
        TaskDraftError.TIMEOUT_INVALID -> R.string.tasks_error_timeout
    }
