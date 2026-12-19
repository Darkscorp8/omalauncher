package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobSpec
import dev.omalauncher.jobs.MissedPolicy
import dev.omalauncher.jobs.NotifyPolicy
import dev.omalauncher.jobs.Schedule
import dev.omalauncher.jobs.TaskSchedule
import java.time.DayOfWeek
import java.time.LocalTime

internal enum class ScheduleKind { BY_HAND, EVERY, DAILY, WEEKLY, OTHER }

internal enum class EveryUnit { MINUTES, HOURS }

internal data class ScheduleDraft(
    val kind: ScheduleKind,
    val every: String,
    val unit: EveryUnit,
    val time: String,
    val days: Set<DayOfWeek>,
    val other: String,
) {
    val timed: Boolean get() = kind != ScheduleKind.BY_HAND
}

internal data class TaskDraft(
    val title: String,
    val agentBin: String?,
    val prompt: String,
    val projectId: String?,
    val folder: String,
    val schedule: ScheduleDraft,
    val mode: JobMode,
    val timeout: String,
    val onMissed: MissedPolicy,
    val notify: NotifyPolicy,
    val resume: Boolean,
    val exact: Boolean,
)

internal data class TaskEdit(
    val base: TaskDraft,
    val draft: TaskDraft,
) {
    fun edit(change: TaskDraft): TaskEdit = copy(draft = change)

    fun follow(stored: TaskDraft): TaskEdit = if (draft == base) of(stored) else this

    fun changedElsewhere(stored: TaskDraft): Boolean = stored != base

    companion object {
        fun of(draft: TaskDraft) = TaskEdit(draft, draft)
    }
}

internal enum class TaskDraftError {
    PROMPT_REQUIRED,
    AGENT_REQUIRED,
    PROJECT_MISSING,
    SCHEDULE_INVALID,
    EVERY_INVALID,
    TIME_INVALID,
    DAYS_REQUIRED,
    TIMEOUT_INVALID,
}

internal sealed interface DraftCheck<out T> {
    data class Valid<out T>(
        val value: T,
    ) : DraftCheck<T>

    data class Invalid(
        val error: TaskDraftError,
    ) : DraftCheck<Nothing>
}

internal fun scheduleDraftOf(schedule: TaskSchedule): ScheduleDraft {
    val base =
        ScheduleDraft(
            kind = ScheduleKind.BY_HAND,
            every = "30",
            unit = EveryUnit.MINUTES,
            time = "9:00",
            days = setOf(DayOfWeek.MONDAY),
            other = "",
        )
    return when (schedule) {
        TaskSchedule.ByHand -> base
        is TaskSchedule.Every ->
            if (schedule.minutes % 60 == 0) {
                base.copy(kind = ScheduleKind.EVERY, every = (schedule.minutes / 60).toString(), unit = EveryUnit.HOURS)
            } else {
                base.copy(kind = ScheduleKind.EVERY, every = schedule.minutes.toString())
            }
        is TaskSchedule.Daily -> base.copy(kind = ScheduleKind.DAILY, time = TaskSchedule.formatTime(schedule.time))
        is TaskSchedule.Weekly -> base.copy(kind = ScheduleKind.WEEKLY, time = TaskSchedule.formatTime(schedule.time), days = schedule.days)
        is TaskSchedule.Other -> base.copy(kind = ScheduleKind.OTHER, other = schedule.text)
    }
}

internal fun ScheduleDraft.toSchedule(): DraftCheck<TaskSchedule> =
    when (kind) {
        ScheduleKind.BY_HAND -> DraftCheck.Valid(TaskSchedule.ByHand)
        ScheduleKind.EVERY -> everyCheck()
        ScheduleKind.DAILY -> timeCheck()?.let { DraftCheck.Valid(TaskSchedule.Daily(it)) } ?: DraftCheck.Invalid(TaskDraftError.TIME_INVALID)
        ScheduleKind.WEEKLY -> weeklyCheck()
        ScheduleKind.OTHER -> DraftCheck.Valid(TaskSchedule.Other(other))
    }

private fun ScheduleDraft.everyCheck(): DraftCheck<TaskSchedule> {
    val count = every.trim().toLongOrNull() ?: return DraftCheck.Invalid(TaskDraftError.EVERY_INVALID)
    val limit = if (unit == EveryUnit.HOURS) TaskSchedule.MAX_MINUTES / 60 else TaskSchedule.MAX_MINUTES
    if (count < TaskSchedule.MIN_MINUTES || count > limit) return DraftCheck.Invalid(TaskDraftError.EVERY_INVALID)
    val minutes = if (unit == EveryUnit.HOURS) count * 60 else count
    return DraftCheck.Valid(TaskSchedule.Every(minutes.toInt()))
}

private fun ScheduleDraft.timeCheck(): LocalTime? = TaskSchedule.parseTime(time)

private fun ScheduleDraft.weeklyCheck(): DraftCheck<TaskSchedule> {
    val at = timeCheck() ?: return DraftCheck.Invalid(TaskDraftError.TIME_INVALID)
    if (days.isEmpty()) return DraftCheck.Invalid(TaskDraftError.DAYS_REQUIRED)
    return DraftCheck.Valid(TaskSchedule.Weekly(days, at))
}

internal fun taskDraftOf(
    spec: JobSpec,
    agentBin: String?,
): TaskDraft =
    TaskDraft(
        title = spec.title,
        agentBin = agentBin,
        prompt = spec.prompt,
        projectId = spec.projectId,
        folder = spec.workdir.orEmpty(),
        schedule = scheduleDraftOf(TaskSchedule.of(spec.schedule)),
        mode = spec.mode,
        timeout = spec.timeoutMinutes.toString(),
        onMissed = spec.onMissed,
        notify = spec.notify,
        resume = spec.resume,
        exact = spec.exact,
    )

internal fun newTaskDraft(defaultAgentBin: String?): TaskDraft =
    TaskDraft(
        title = "",
        agentBin = defaultAgentBin,
        prompt = "",
        projectId = null,
        folder = "",
        schedule = scheduleDraftOf(TaskSchedule.ByHand),
        mode = JobMode.READ_ONLY,
        timeout = JobSpec.DEFAULT_TIMEOUT_MINUTES.toString(),
        onMissed = MissedPolicy.RUN_ONCE,
        notify = NotifyPolicy.ALWAYS,
        resume = false,
        exact = false,
    )

internal fun newTaskId(
    title: String,
    prompt: String,
    nowMs: Long,
): String {
    val name = title.trim().ifEmpty { JobSpec.titleFromPrompt(prompt.trim()) }
    return JobSpec.sanitizeId(name + "-" + (nowMs % 10_000))
}

internal fun TaskDraft.toSpec(
    id: String,
    paused: Boolean,
    projectExists: (String) -> Boolean,
    agentInstalled: (String) -> Boolean,
): DraftCheck<JobSpec> {
    val text = prompt.trim()
    if (text.isEmpty()) return DraftCheck.Invalid(TaskDraftError.PROMPT_REQUIRED)
    val agent = agentBin?.trim()?.takeIf { agentInstalled(it) } ?: return DraftCheck.Invalid(TaskDraftError.AGENT_REQUIRED)
    val project = projectId
    if (project != null && !projectExists(project)) return DraftCheck.Invalid(TaskDraftError.PROJECT_MISSING)
    val chosen =
        when (val check = schedule.toSchedule()) {
            is DraftCheck.Invalid -> return check
            is DraftCheck.Valid<TaskSchedule> -> check.value
        }
    val scheduleText = chosen.toText()
    if (Schedule.parse(scheduleText).isFailure) return DraftCheck.Invalid(TaskDraftError.SCHEDULE_INVALID)
    val minutes =
        timeout.trim().toIntOrNull()?.takeIf { it in 1..JobSpec.MAX_TIMEOUT_MINUTES }
            ?: return DraftCheck.Invalid(TaskDraftError.TIMEOUT_INVALID)
    return DraftCheck.Valid(
        JobSpec(
            id = id,
            title = title.trim().ifEmpty { JobSpec.titleFromPrompt(text) },
            agent = agent,
            prompt = text,
            workdir = if (project == null) folder.trim().ifEmpty { null } else null,
            projectId = project,
            schedule = scheduleText,
            mode = mode,
            onMissed = onMissed,
            notify = notify,
            timeoutMinutes = minutes,
            resume = resume,
            exact = exact,
            paused = paused,
        ),
    )
}
