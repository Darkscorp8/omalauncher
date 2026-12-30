package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState

internal const val HISTORY_PAGE_SIZE = 25
private const val ROW_ANSWER_LIMIT = 2

internal data class WaitingRun(
    val task: TaskRecord,
    val run: RunRecord?,
)

internal data class AgentNowLists(
    val waiting: List<WaitingRun>,
    val alive: List<RunRecord>,
) {
    val isEmpty: Boolean get() = waiting.isEmpty() && alive.isEmpty()
}

internal fun agentNowLists(
    tasks: List<TaskRecord>,
    runs: List<RunRecord>,
    hasOpenWindow: (String) -> Boolean,
): AgentNowLists {
    val runByTask = runs.associateBy { JobRunner.taskId(it.runId) }
    val waiting =
        tasks
            .filter { it.kind == TaskKind.AGENT_RUN && it.state == TaskState.WAITING_FOR_USER }
            .sortedBy { it.startedAtMs }
            .map { WaitingRun(it, runByTask[it.id]) }
    val waitingRunIds = waiting.mapNotNullTo(HashSet()) { it.run?.runId }
    val alive =
        runs
            .filter { it.runId !in waitingRunIds && it.isAlive(hasOpenWindow) }
            .sortedByDescending { it.startedAtMs }
    return AgentNowLists(waiting, alive)
}

private fun RunRecord.isAlive(hasOpenWindow: (String) -> Boolean): Boolean =
    status.isActive || status == RunStatus.PAUSED || terminalSessionId?.let(hasOpenWindow) == true

internal fun TaskRecord.answerCount(): Int = actions.sumOf { if (it.reply) it.choices.size else 1 }

internal fun TaskRecord.answersFitARow(): Boolean = answerCount() in 1..ROW_ANSWER_LIMIT

internal enum class RunRowAction { OPEN_TERMINAL, STOP }

internal fun runRowActions(
    hasWindow: Boolean,
    stoppable: Boolean,
): List<RunRowAction> = listOfNotNull(RunRowAction.OPEN_TERMINAL.takeIf { hasWindow }, RunRowAction.STOP.takeIf { stoppable })

internal data class RunHistoryPage(
    val shown: List<RunRecord>,
    val hasMore: Boolean,
)

internal fun runHistoryPage(
    runs: List<RunRecord>,
    projectId: String?,
    limit: Int,
): RunHistoryPage {
    val matching = runs.filter { projectId == null || it.projectId == projectId }.sortedByDescending { it.startedAtMs }
    return RunHistoryPage(shown = matching.take(limit), hasMore = matching.size > limit)
}

internal fun runHistoryPageSorted(
    runs: List<RunRecord>,
    projectId: String?,
    limit: Int,
): RunHistoryPage {
    if (limit < 0) return runHistoryPage(runs, projectId, limit)
    val shown = ArrayList<RunRecord>()
    for (run in runs) {
        if (projectId != null && run.projectId != projectId) continue
        if (shown.size == limit) return RunHistoryPage(shown, true)
        shown.add(run)
    }
    return RunHistoryPage(shown, false)
}
