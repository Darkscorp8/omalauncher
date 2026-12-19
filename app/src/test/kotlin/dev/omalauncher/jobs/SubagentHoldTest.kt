package dev.omalauncher.jobs

import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.SubagentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubagentHoldTest {
    private val done = LinkEvent.Done()
    private val quietTimers = ArrayList<() -> Unit>()
    private val released = ArrayList<Pair<List<LinkEvent.Subagent>, LinkEvent.Done>>()
    private var cancelledTimers = 0

    private fun timer(block: () -> Unit): () -> Unit {
        quietTimers += block
        return { cancelledTimers++ }
    }

    private fun hold() =
        SubagentHold(
            quietMs = QUIET_MS,
            schedule = { delayMs, block ->
                assertEquals(QUIET_MS, delayMs)
                timer(block)
            },
            onQuiet = { unknown, end -> released += unknown to end },
        )

    private fun node(
        id: String,
        status: SubagentStatus,
        summary: String? = null,
    ) = LinkEvent.Subagent(id, null, id, status, summary)

    @Test fun aTurnWithoutSubagentsEndsAtOnce() {
        assertEquals(done, hold().turnEnded(done))
    }

    @Test fun aRunningSubagentHoldsTheEndUntilItFinishes() {
        val hold = hold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        assertNull(hold.turnEnded(done))
        assertNull(hold.subagent(node("a", SubagentStatus.RUNNING, "half way")))
        assertEquals(done, hold.subagent(node("a", SubagentStatus.DONE)))
    }

    @Test fun theEndIsReleasedOnlyWhenTheLastSubagentFinishes() {
        val hold = hold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        hold.subagent(node("b", SubagentStatus.RUNNING))
        assertNull(hold.turnEnded(done))
        assertNull(hold.subagent(node("a", SubagentStatus.DONE)))
        assertEquals(done, hold.subagent(node("b", SubagentStatus.FAILED)))
        assertNull(hold.subagent(node("b", SubagentStatus.FAILED)))
    }

    @Test fun aSubagentThatFinishedBeforeTheEndDoesNotHoldIt() {
        val hold = hold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        hold.subagent(node("a", SubagentStatus.DONE))
        assertEquals(done, hold.turnEnded(done))
    }

    @Test fun idleUnknownAndCancelledSubagentsDoNotHoldTheEnd() {
        val hold = hold()
        hold.subagent(node("i", SubagentStatus.IDLE))
        hold.subagent(node("u", SubagentStatus.UNKNOWN))
        hold.subagent(node("c", SubagentStatus.CANCELLED))
        assertEquals(done, hold.turnEnded(done))
    }

    @Test fun aSubagentThatNeedsActionHoldsTheEnd() {
        val hold = hold()
        hold.subagent(node("n", SubagentStatus.NEEDS_ACTION))
        assertNull(hold.turnEnded(done))
        assertEquals(done, hold.subagent(node("n", SubagentStatus.DONE)))
    }

    @Test fun aSilentSubagentIsReleasedAsUnknownAfterTheQuietTime() {
        val hold = hold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        assertNull(hold.turnEnded(done))
        assertTrue(released.isEmpty())

        quietTimers.single().invoke()

        assertEquals(listOf(listOf(node("a", SubagentStatus.UNKNOWN)) to done), released)
    }

    @Test fun aReportFromASubagentRestartsTheQuietTime() {
        val hold = hold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        hold.turnEnded(done)
        assertNull(hold.subagent(node("a", SubagentStatus.RUNNING, "half way")))
        assertEquals(1, cancelledTimers)

        quietTimers[0].invoke()
        assertTrue(released.isEmpty())

        quietTimers[1].invoke()
        assertEquals(1, released.size)
    }

    @Test fun aSubagentFinishingAfterTheEndCancelsTheQuietTime() {
        val hold = hold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        hold.turnEnded(done)
        assertEquals(done, hold.subagent(node("a", SubagentStatus.DONE)))
        assertEquals(1, cancelledTimers)

        quietTimers.single().invoke()
        assertTrue(released.isEmpty())
    }

    @Test fun whenTheRunEndsTheSubagentsStillWorkingAreUnknown() {
        val hold = hold()
        hold.subagent(node("a", SubagentStatus.RUNNING))
        hold.subagent(node("b", SubagentStatus.NEEDS_ACTION))
        hold.subagent(node("c", SubagentStatus.DONE))

        assertEquals(
            listOf(node("a", SubagentStatus.UNKNOWN), node("b", SubagentStatus.UNKNOWN)),
            hold.unfinished(),
        )
        assertTrue(hold.unfinished().isEmpty())
    }

    private companion object {
        const val QUIET_MS = 60_000L
    }
}
