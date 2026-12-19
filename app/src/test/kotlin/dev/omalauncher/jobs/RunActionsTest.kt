package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RunActionsTest {
    private val resumable = AgentControl(stopCleanly = true, resumable = true)
    private val notResumable = AgentControl(stopCleanly = false, resumable = false)

    private fun snapshot(
        status: RunStatus,
        sessionId: String? = "s",
        resumedBy: String? = null,
        owned: Boolean = true,
        terminal: Boolean = false,
    ) = RunSnapshot(
        status = status,
        sessionId = sessionId,
        resumedByRunId = resumedBy,
        runnerOwned = owned,
        terminalWindowOpen = terminal,
        terminalRun = terminal,
    )

    private fun expectedActions(
        status: RunStatus,
        canResume: Boolean,
        terminal: Boolean,
    ): List<RunAction> {
        val actions =
            when (status) {
                RunStatus.WAITING_FOR_USER -> listOf(RunAction.ANSWER, RunAction.STOP)
                RunStatus.QUEUED -> listOf(RunAction.STOP)
                RunStatus.RUNNING ->
                    if (canResume) {
                        listOf(RunAction.PAUSE, RunAction.STOP, RunAction.SEND_INSTRUCTION)
                    } else {
                        listOf(RunAction.STOP)
                    }
                RunStatus.DONE,
                RunStatus.FAILED,
                RunStatus.CANCELLED,
                RunStatus.INTERRUPTED,
                RunStatus.PAUSED,
                RunStatus.SKIPPED,
                -> (if (canResume) listOf(RunAction.CONTINUE) else emptyList()) +
                    listOf(RunAction.RUN_AGAIN, RunAction.PIN, RunAction.DELETE)
            }
        return if (terminal) actions + RunAction.OPEN_TERMINAL else actions
    }

    @Test
    fun everyStatusAndCapabilityGivesTheActionsOfTheTable() {
        for (status in RunStatus.entries) {
            for (canResume in listOf(true, false)) {
                for (terminal in listOf(false, true)) {
                    val control = if (canResume) resumable else notResumable
                    val actions = runActions(snapshot(status, terminal = terminal), control)
                    assertEquals(
                        "$status resumable=$canResume terminal=$terminal",
                        expectedActions(status, canResume, terminal),
                        actions.available,
                    )
                }
            }
        }
    }

    @Test
    fun aMissingUsualActionSaysWhy() {
        assertEquals(
            mapOf(RunAction.PAUSE to RunUnavailable.AGENT_CANNOT_RESUME, RunAction.SEND_INSTRUCTION to RunUnavailable.AGENT_CANNOT_RESUME),
            runActions(snapshot(RunStatus.RUNNING), notResumable).unavailable,
        )
        assertEquals(
            mapOf(RunAction.PAUSE to RunUnavailable.NO_SESSION, RunAction.SEND_INSTRUCTION to RunUnavailable.NO_SESSION),
            runActions(snapshot(RunStatus.RUNNING, sessionId = null), resumable).unavailable,
        )
        assertEquals(
            mapOf(
                RunAction.PAUSE to RunUnavailable.NOT_CONTROLLED_HERE,
                RunAction.STOP to RunUnavailable.NOT_CONTROLLED_HERE,
                RunAction.SEND_INSTRUCTION to RunUnavailable.NOT_CONTROLLED_HERE,
            ),
            runActions(snapshot(RunStatus.RUNNING, owned = false), resumable).unavailable,
        )
        assertEquals(
            mapOf(RunAction.CONTINUE to RunUnavailable.ALREADY_CONTINUED),
            runActions(snapshot(RunStatus.FAILED, resumedBy = "run-2"), resumable).unavailable,
        )
        assertEquals(
            mapOf(RunAction.CONTINUE to RunUnavailable.NO_SESSION),
            runActions(snapshot(RunStatus.PAUSED, sessionId = null), resumable).unavailable,
        )
        assertEquals(
            mapOf(RunAction.CONTINUE to RunUnavailable.AGENT_CANNOT_RESUME),
            runActions(snapshot(RunStatus.DONE), notResumable).unavailable,
        )
        assertEquals(emptyMap<RunAction, RunUnavailable>(), runActions(snapshot(RunStatus.RUNNING), resumable).unavailable)
    }

    @Test
    fun aTerminalRunStaysStoppableAfterItsWindowIsClosed() {
        val closed = RunSnapshot(RunStatus.RUNNING, "s", null, runnerOwned = false, terminalWindowOpen = false, terminalRun = true)
        val actions = runActions(closed, resumable)
        assertTrue(RunAction.STOP in actions.available)
        assertTrue(RunAction.OPEN_TERMINAL !in actions.available)
    }

    @Test
    fun aContinuedRunOpensItsContinuation() {
        assertTrue(RunAction.OPEN_CONTINUATION in runActions(snapshot(RunStatus.FAILED, resumedBy = "run-2"), resumable).available)
        assertTrue(RunAction.OPEN_CONTINUATION !in runActions(snapshot(RunStatus.FAILED), resumable).available)
    }

    @Test
    fun pausedIsFinishedNotActive() {
        assertEquals(RunStatus.PAUSED, RunStatus.parse("paused"))
        assertEquals(false, RunStatus.PAUSED.isActive)
        assertEquals(true, RunStatus.PAUSED.isTerminal)
    }
}
