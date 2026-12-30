package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

internal fun referenceNow(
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
            .filter { it.runId !in waitingRunIds && (it.status.isActive || it.status == RunStatus.PAUSED || it.terminalSessionId?.let(hasOpenWindow) == true) }
            .sortedByDescending { it.startedAtMs }
    return AgentNowLists(waiting, alive)
}

internal fun referenceHistory(runs: List<RunRecord>, projectId: String?, limit: Int): RunHistoryPage {
    val matching = runs.filter { projectId == null || it.projectId == projectId }.sortedByDescending { it.startedAtMs }
    return RunHistoryPage(shown = matching.take(limit), hasMore = matching.size > limit)
}

internal fun parityRun(id: String, status: RunStatus, started: Long, project: String?, terminal: String?) =
    RunRecord(runId = id, jobId = null, revision = "r", agent = "agent", mode = JobMode.ASK,
        status = status, startedAtMs = started, projectId = project, terminalSessionId = terminal)

internal fun parityTask(id: String, state: TaskState, started: Long, agent: Boolean) =
    TaskRecord(id = id, kind = if (agent) TaskKind.AGENT_RUN else TaskKind.OTHER, title = "task", state = state, startedAtMs = started)

class AgentRunListsParityTest {
    @Test fun exactRandomRowsOrderingAndWindowCallbackSequence() {
        val rng = Random(3721)
        repeat(2000) { i ->
            val raw = List(rng.nextInt(300)) {
                parityRun("run${rng.nextInt(60)}", RunStatus.entries.random(rng),
                    listOf(Long.MIN_VALUE, Long.MAX_VALUE, 0L, rng.nextLong(30)).random(rng),
                    listOf(null, "a", "b").random(rng), listOf(null, "term-${rng.nextInt(10)}").random(rng))
            }
            val runs = if (i%2 == 0) raw.sortedByDescending { it.startedAtMs } else raw
            val tasks = List(rng.nextInt(20)) {
                parityTask(JobRunner.taskId("run${rng.nextInt(60)}"), TaskState.entries.random(rng), rng.nextLong(10), rng.nextBoolean())
            }
            val oldCalls = ArrayList<String>()
            val newCalls = ArrayList<String>()
            val old = referenceNow(tasks, runs) { oldCalls += it; oldCalls.size%3 == 0 }
            val actual = agentNowLists(tasks, runs) { newCalls += it; newCalls.size%3 == 0 }
            assertEquals(old, actual)
            assertEquals(oldCalls, newCalls)
            for ((a,b) in old.waiting.zip(actual.waiting)) assertSame(a.run, b.run)
            for ((a,b) in old.alive.zip(actual.alive)) assertSame(a,b)
            for (project in listOf(null, "a", "missing")) {
                for (cap in listOf(0, 1, 25, 1000, Int.MAX_VALUE)) {
                    val reference = referenceHistory(runs, project, cap)
                    val page = runHistoryPage(runs, project, cap)
                    assertEquals(reference, page)
                    for ((a,b) in reference.shown.zip(page.shown)) assertSame(a,b)
                    if (i%2 == 0) {
                        val sortedPage = runHistoryPageSorted(runs, project, cap)
                        assertEquals(reference, sortedPage)
                        for ((a,b) in reference.shown.zip(sortedPage.shown)) assertSame(a,b)
                    }
                }
            }
        }
    }

    @Test fun negativeLimitPreservesOriginalFailure() {
        val old = runCatching { referenceHistory(emptyList(), null, -1) }.exceptionOrNull()
        val actual = runCatching { runHistoryPage(emptyList(), null, -1) }.exceptionOrNull()
        assertEquals(old?.javaClass, actual?.javaClass)
        assertEquals(old?.message, actual?.message)
    }
}
