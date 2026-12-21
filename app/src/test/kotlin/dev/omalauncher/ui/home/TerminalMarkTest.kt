package dev.omalauncher.ui.home

import dev.omalauncher.system.TaskState
import org.junit.Assert.assertEquals
import org.junit.Test

class TerminalMarkTest {
    @Test fun aRunningAgentShowsItWorksAndThenThatItWaitsForYou() {
        assertEquals(TerminalMark.Working, terminalMark(ended = false, run = TaskState.RUNNING))
        assertEquals(TerminalMark.Waiting, terminalMark(ended = false, run = TaskState.WAITING_FOR_USER))
    }

    @Test fun anEndedTerminalIsDoneUnlessItsRunFailed() {
        assertEquals(TerminalMark.Done, terminalMark(ended = true, run = TaskState.RUNNING))
        assertEquals(TerminalMark.Done, terminalMark(ended = true, run = null))
        assertEquals(TerminalMark.Failed, terminalMark(ended = true, run = TaskState.FAILED))
    }

    @Test fun aTerminalWithoutARunIsPlain() {
        assertEquals(TerminalMark.Plain, terminalMark(ended = false, run = null))
    }
}
