package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.JobEntry
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.TaskSchedule

internal enum class TaskBadge { AWAITING_APPROVAL, PAUSED }

internal enum class TaskRowAction { RUN_NOW, OPEN }

internal data class TaskRowModel(
    val jobId: String,
    val title: String,
    val schedule: TaskSchedule,
    val mode: JobMode,
    val badge: TaskBadge?,
    val lastRun: RunRecord?,
    val actions: List<TaskRowAction>,
)

internal fun taskRowModel(
    entry: JobEntry,
    lastRun: RunRecord?,
): TaskRowModel =
    TaskRowModel(
        jobId = entry.spec.id,
        title = entry.spec.title,
        schedule = TaskSchedule.of(entry.spec.schedule),
        mode = entry.spec.mode,
        badge =
            when {
                !entry.approved -> TaskBadge.AWAITING_APPROVAL
                entry.paused -> TaskBadge.PAUSED
                else -> null
            },
        lastRun = lastRun,
        actions = if (entry.approved) listOf(TaskRowAction.RUN_NOW, TaskRowAction.OPEN) else listOf(TaskRowAction.OPEN),
    )

internal fun latestRunByJob(runs: List<RunRecord>): Map<String, RunRecord> {
    val latest = LinkedHashMap<String, RunRecord>()
    for (run in runs) {
        val jobId = run.jobId ?: continue
        val known = latest[jobId]
        if (known == null || run.startedAtMs > known.startedAtMs) latest[jobId] = run
    }
    return latest
}

internal enum class TaskDetailAction { APPROVE, REAPPROVE, RUN_NOW, PAUSE, RESUME, DELETE }

internal fun taskDetailActions(
    needsApproval: Boolean,
    approved: Boolean,
    paused: Boolean,
): List<TaskDetailAction> =
    buildList {
        if (needsApproval) add(if (approved) TaskDetailAction.REAPPROVE else TaskDetailAction.APPROVE)
        if (approved) {
            add(TaskDetailAction.RUN_NOW)
            add(if (paused) TaskDetailAction.RESUME else TaskDetailAction.PAUSE)
        }
        add(TaskDetailAction.DELETE)
    }
