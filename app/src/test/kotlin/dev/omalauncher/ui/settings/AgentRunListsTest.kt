package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.jobs.RunRecord
import dev.omalauncher.jobs.RunStatus
import dev.omalauncher.system.TaskAction
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRunListsTest {
    private fun run(
        id: String,
        status: RunStatus = RunStatus.DONE,
        startedAtMs: Long = 0L,
        projectId: String? = null,
        terminalSessionId: String? = null,
    ) = RunRecord(
        runId = id,
        jobId = null,
        revision = "r",
        agent = "claude",
        mode = JobMode.ASK,
        status = status,
        startedAtMs = startedAtMs,
        projectId = projectId,
        terminalSessionId = terminalSessionId,
    )

    private fun waitingTask(
        runId: String,
        startedAtMs: Long,
        actions: List<TaskAction> = listOf(TaskAction("allow", "allow"), TaskAction("deny", "deny")),
    ) = TaskRecord(
        id = JobRunner.taskId(runId),
        kind = TaskKind.AGENT_RUN,
        title = "task $runId",
        state = TaskState.WAITING_FOR_USER,
        startedAtMs = startedAtMs,
        actions = actions,
    )

    @Test
    fun waitingRunsComeFirstOldestFirstThenTheAliveRunsNewestFirst() {
        val runs =
            listOf(
                run("w1", RunStatus.WAITING_FOR_USER, startedAtMs = 100),
                run("w2", RunStatus.WAITING_FOR_USER, startedAtMs = 50),
                run("r1", RunStatus.RUNNING, startedAtMs = 300),
                run("p1", RunStatus.PAUSED, startedAtMs = 200),
                run("d1", RunStatus.DONE, startedAtMs = 400),
            )
        val tasks = listOf(waitingTask("w1", 100), waitingTask("w2", 50))

        val lists = agentNowLists(tasks, runs) { false }

        assertEquals(listOf("w2", "w1"), lists.waiting.map { it.run?.runId })
        assertEquals(listOf("r1", "p1"), lists.alive.map { it.runId })
    }

    @Test
    fun aWaitingRunIsShownOnceInWaiting() {
        val runs = listOf(run("w1", RunStatus.WAITING_FOR_USER, startedAtMs = 100))

        val lists = agentNowLists(listOf(waitingTask("w1", 100)), runs) { false }

        assertEquals(1, lists.waiting.size)
        assertTrue(lists.alive.isEmpty())
    }

    @Test
    fun aWaitingTaskWithoutARunStaysInWaiting() {
        val approval =
            TaskRecord(
                id = "job-approval:nightly",
                kind = TaskKind.AGENT_RUN,
                title = "approve",
                state = TaskState.WAITING_FOR_USER,
                startedAtMs = 10,
                actions = listOf(TaskAction("approve", "approve"), TaskAction("delete", "delete")),
            )

        val lists = agentNowLists(listOf(approval), emptyList()) { false }

        assertEquals(listOf(approval), lists.waiting.map { it.task })
        assertNull(lists.waiting.single().run)
    }

    @Test
    fun onlyAgentWaitingTasksAreWaiting() {
        val other = waitingTask("x", 1).copy(kind = TaskKind.OTHER)

        val lists = agentNowLists(listOf(other), emptyList()) { false }

        assertTrue(lists.waiting.isEmpty())
    }

    @Test
    fun queuedRunsAndRunsWithAnOpenWindowAreAlive() {
        val runs =
            listOf(
                run("q1", RunStatus.QUEUED, startedAtMs = 5),
                run("t1", RunStatus.DONE, startedAtMs = 6, terminalSessionId = "term-1"),
                run("t2", RunStatus.DONE, startedAtMs = 7, terminalSessionId = "term-2"),
            )

        val lists = agentNowLists(emptyList(), runs) { it == "term-1" }

        assertEquals(listOf("t1", "q1"), lists.alive.map { it.runId })
    }

    @Test
    fun aRunLeavesTheAliveListWhenItsWindowCloses() {
        val runs = listOf(run("t1", RunStatus.DONE, startedAtMs = 6, terminalSessionId = "term-1"))

        assertEquals(listOf("t1"), agentNowLists(emptyList(), runs) { it == "term-1" }.alive.map { it.runId })
        assertTrue(agentNowLists(emptyList(), runs) { false }.isEmpty)
    }

    @Test
    fun aRunningRunStaysAliveWhenItsWindowCloses() {
        val runs = listOf(run("r1", RunStatus.RUNNING, startedAtMs = 6, terminalSessionId = "term-1"))

        assertEquals(listOf("r1"), agentNowLists(emptyList(), runs) { false }.alive.map { it.runId })
    }

    @Test
    fun emptyStatesHaveNoRows() {
        assertTrue(agentNowLists(emptyList(), emptyList()) { false }.isEmpty)
        val finished = listOf(run("d1", RunStatus.DONE), run("f1", RunStatus.FAILED))
        assertTrue(agentNowLists(emptyList(), finished) { false }.isEmpty)
    }

    @Test
    fun theHistoryIsNewestFirstAndPagedWithAMore() {
        val runs = (0 until 60).map { run("r$it", startedAtMs = it.toLong()) }

        val first = runHistoryPage(runs, projectId = null, limit = HISTORY_PAGE_SIZE)
        assertEquals(HISTORY_PAGE_SIZE, first.shown.size)
        assertEquals("r59", first.shown.first().runId)
        assertTrue(first.hasMore)

        val all = runHistoryPage(runs, projectId = null, limit = 100)
        assertEquals(60, all.shown.size)
        assertFalse(all.hasMore)
    }

    @Test
    fun theHistoryFiltersByProjectOnlyWhenAskedAndHasNoRowsWhenEmpty() {
        val runs = listOf(run("a1", projectId = "alpha", startedAtMs = 2), run("n1", startedAtMs = 3), run("a2", projectId = "alpha", startedAtMs = 1))

        assertEquals(listOf("n1", "a1", "a2"), runHistoryPage(runs, null, 10).shown.map { it.runId })
        assertEquals(listOf("a1", "a2"), runHistoryPage(runs, "alpha", 10).shown.map { it.runId })

        val none = runHistoryPage(emptyList(), null, HISTORY_PAGE_SIZE)
        assertTrue(none.shown.isEmpty())
        assertFalse(none.hasMore)
    }

    @Test
    fun answersFitARowOnlyWhenThereAreOneOrTwo() {
        val allowAlwaysDeny = waitingTask("a", 1, listOf(TaskAction("allow", "allow"), TaskAction("always", "always"), TaskAction("deny", "deny")))
        val allowDeny = waitingTask("b", 1)
        val none = waitingTask("c", 1, emptyList())
        val twoChoices = waitingTask("d", 1, listOf(TaskAction("reply", "reply", reply = true, choices = listOf("yes", "no"))))
        val threeChoices = waitingTask("e", 1, listOf(TaskAction("reply", "reply", reply = true, choices = listOf("a", "b", "c"))))

        assertFalse(allowAlwaysDeny.answersFitARow())
        assertTrue(allowDeny.answersFitARow())
        assertFalse(none.answersFitARow())
        assertTrue(twoChoices.answersFitARow())
        assertFalse(threeChoices.answersFitARow())
    }

    @Test
    fun theAgentsSectionOpenedFirstIsTheRequestedOneThenSetupWithoutAgentsThenNow() {
        assertEquals(AgentsSection.HISTORY, initialAgentsSection("HISTORY", hasAgents = false))
        assertEquals(AgentsSection.SETUP, initialAgentsSection("SETUP", hasAgents = true))
        assertEquals(AgentsSection.TASKS, initialAgentsSection("TASKS", hasAgents = true))
        assertEquals(AgentsSection.SETUP, initialAgentsSection(null, hasAgents = false))
        assertEquals(AgentsSection.NOW, initialAgentsSection(null, hasAgents = true))
        assertEquals(AgentsSection.NOW, initialAgentsSection("unknown", hasAgents = true))
    }

    @Test
    fun aRunRowOffersItsTerminalAndStopOnlyWhenThereIsOne() {
        assertEquals(emptyList<RunRowAction>(), runRowActions(hasWindow = false, stoppable = false))
        assertEquals(listOf(RunRowAction.OPEN_TERMINAL), runRowActions(hasWindow = true, stoppable = false))
        assertEquals(listOf(RunRowAction.STOP), runRowActions(hasWindow = false, stoppable = true))
        assertEquals(listOf(RunRowAction.OPEN_TERMINAL, RunRowAction.STOP), runRowActions(hasWindow = true, stoppable = true))
    }
}
