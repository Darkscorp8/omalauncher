package dev.omalauncher.jobs

import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.SubagentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SubagentHoldTest {
    private val done = LinkEvent.Done()

    private fun node(
        id: String,
        status: SubagentStatus,
        summary: String? = null,
    ) = LinkEvent.Subagent(id, null, id, status, summary)

    @Test fun aTurnWithoutSubagentsEndsAtOnce() {
        assertEquals(done, SubagentHold().turnEnded(done))
    }

    @Test fun aRunningSubagentHoldsTheEndUntilItFinishes() {
        val hold = SubagentHold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        assertNull(hold.turnEnded(done))
        assertNull(hold.subagent(node("a", SubagentStatus.RUNNING, "half way")))
        assertEquals(done, hold.subagent(node("a", SubagentStatus.DONE)))
    }

    @Test fun theEndIsReleasedOnlyWhenTheLastSubagentFinishes() {
        val hold = SubagentHold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        hold.subagent(node("b", SubagentStatus.RUNNING))
        assertNull(hold.turnEnded(done))
        assertNull(hold.subagent(node("a", SubagentStatus.DONE)))
        assertEquals(done, hold.subagent(node("b", SubagentStatus.FAILED)))
        assertNull(hold.subagent(node("b", SubagentStatus.FAILED)))
    }

    @Test fun aSubagentThatFinishedBeforeTheEndDoesNotHoldIt() {
        val hold = SubagentHold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        hold.subagent(node("a", SubagentStatus.DONE))
        assertEquals(done, hold.turnEnded(done))
    }

    @Test fun idleUnknownAndCancelledSubagentsDoNotHoldTheEnd() {
        val hold = SubagentHold()
        hold.subagent(node("i", SubagentStatus.IDLE))
        hold.subagent(node("u", SubagentStatus.UNKNOWN))
        hold.subagent(node("c", SubagentStatus.CANCELLED))
        assertEquals(done, hold.turnEnded(done))
    }

    @Test fun aSubagentThatNeedsActionHoldsTheEnd() {
        val hold = SubagentHold()
        hold.subagent(node("n", SubagentStatus.NEEDS_ACTION))
        assertNull(hold.turnEnded(done))
        assertEquals(done, hold.subagent(node("n", SubagentStatus.DONE)))
    }
}
