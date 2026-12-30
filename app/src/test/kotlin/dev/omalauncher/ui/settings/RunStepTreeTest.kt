package dev.omalauncher.ui.settings

import dev.omalauncher.jobs.RunTimelineEvent
import dev.omalauncher.voice.SubagentStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunStepTreeTest {
    private fun step(
        atMs: Long,
        node: String? = null,
    ) = RunTimelineEvent("step", atMs, listOf("Read", "a.kt"), node = node)

    private fun sub(
        atMs: Long,
        id: String,
        parent: String? = null,
        label: String = "",
        status: String = "running",
    ) = RunTimelineEvent("subagent", atMs, listOf(label, status), node = id, parent = parent)

    @Test
    fun twoLevelsBuildATreeWithTheirStepsInOrder() {
        val tree =
            buildRunTree(
                listOf(
                    step(1, null),
                    sub(2, "a", label = "research"),
                    step(3, "a"),
                    sub(4, "b", parent = "a", label = "check sources", status = "done"),
                    step(5, "b"),
                    step(6, "b"),
                    step(7, "a"),
                    step(8, null),
                ),
            )
        val main = listOf(step(1, null), step(8, null))
        assertEquals(listOf(RunEntry.Line(main[0]), RunEntry.Subagent("a"), RunEntry.Line(main[1])), tree.entries)

        val a = tree.node("a")!!
        val b = tree.node("b")!!
        assertNull(a.parent)
        assertEquals(1, a.depth)
        assertEquals("research", a.label)
        assertEquals(SubagentStatus.RUNNING, a.status)
        assertEquals(listOf(RunEntry.Line(step(3, "a")), RunEntry.Subagent("b"), RunEntry.Line(step(7, "a"))), a.entries)

        assertEquals("a", b.parent)
        assertEquals(2, b.depth)
        assertEquals(SubagentStatus.DONE, b.status)
        assertEquals(listOf(RunEntry.Line(step(5, "b")), RunEntry.Line(step(6, "b"))), b.entries)
    }

    @Test
    fun aSubagentOpensItsOwnScreenFromTheSecondLevelOnly() {
        val tree = buildRunTree(listOf(sub(1, "a"), sub(2, "b", parent = "a"), sub(3, "c", parent = "b")))
        assertFalse(tree.node("a")!!.opensScreen)
        assertTrue(tree.node("b")!!.opensScreen)
        assertTrue(tree.node("c")!!.opensScreen)
        assertEquals(3, tree.node("c")!!.depth)
    }

    @Test
    fun aSubagentWhoseParentIsUnknownGoesToTheTopLevel() {
        val tree = buildRunTree(listOf(step(1, null), sub(2, "c", parent = "missing", label = "orphan")))
        val orphan = tree.node("c")!!
        assertNull(orphan.parent)
        assertEquals(1, orphan.depth)
        assertEquals(listOf(RunEntry.Line(step(1, null)), RunEntry.Subagent("c")), tree.entries)
    }

    @Test
    fun anEmptyLabelHasNoTextAndALaterLabelWins() {
        val tree = buildRunTree(listOf(sub(1, "d", label = ""), sub(2, "d", label = "  "), sub(3, "e", label = ""), sub(4, "e", label = "draft")))
        assertNull(tree.node("d")!!.label)
        assertEquals("draft", tree.node("e")!!.label)
    }

    @Test
    fun stepsWithoutAKnownNodeStayAtTheTopLevel() {
        val lost = step(2, "ghost")
        val tree = buildRunTree(listOf(step(1, null), lost))
        assertEquals(listOf(RunEntry.Line(step(1, null)), RunEntry.Line(lost)), tree.entries)
        assertEquals(emptyMap<String, SubagentNode>(), tree.nodes)
    }

    @Test
    fun aSubagentEventWithoutANodeIsALineAndNeverANode() {
        val event = RunTimelineEvent("subagent", 1L, listOf("x", "running"))
        val tree = buildRunTree(listOf(event))
        assertEquals(listOf(RunEntry.Line(event)), tree.entries)
        assertTrue(tree.nodes.isEmpty())
    }

    @Test
    fun aCycleIsCutOnceAndEveryNodeStillShows() {
        val tree =
            buildRunTree(
                listOf(
                    sub(1, "x", parent = "y"),
                    sub(2, "y", parent = "x"),
                    sub(3, "z", parent = "z"),
                    sub(4, "p", parent = "q"),
                    sub(5, "q", parent = "r"),
                    sub(6, "r", parent = "p"),
                ),
            )
        assertNull(tree.node("x")!!.parent)
        assertEquals("x", tree.node("y")!!.parent)
        assertNull(tree.node("z")!!.parent)
        assertNull(tree.node("p")!!.parent)
        assertEquals("r", tree.node("q")!!.parent)
        assertEquals("p", tree.node("r")!!.parent)
        assertEquals(3, tree.node("q")!!.depth)
        assertEquals(
            listOf(RunEntry.Subagent("x"), RunEntry.Subagent("z"), RunEntry.Subagent("p")),
            tree.entries,
        )
        assertEquals(listOf(RunEntry.Subagent("y")), tree.node("x")!!.entries)
    }

    @Test
    fun theElapsedTimeOfAWorkingSubagentRunsToNowAndAFinishedOneStops() {
        val tree =
            buildRunTree(
                listOf(
                    sub(1_000, "a", status = "running"),
                    step(4_000, "a"),
                    sub(1_000, "b", status = "running"),
                    sub(4_000, "b", status = "done"),
                    sub(1_000, "u", status = "something-new"),
                ),
            )
        assertEquals(9_000L, tree.node("a")!!.elapsedMs(10_000L))
        assertEquals(3_000L, tree.node("b")!!.elapsedMs(10_000L))
        assertNull(tree.node("u")!!.status)
    }

    @Test
    fun stepCountsCountOnlyTheStepsOfThatSubagentAndInstructionsAreNotSteps() {
        val tree =
            buildRunTree(
                listOf(
                    RunTimelineEvent("instruction", 0L, listOf("more")),
                    sub(1, "a"),
                    step(2, "a"),
                    step(3, "a"),
                    sub(4, "b", parent = "a"),
                    step(5, "b"),
                    step(6, null),
                ),
            )
        assertEquals(2, tree.node("a")!!.stepCount)
        assertEquals(1, tree.node("b")!!.stepCount)
        assertEquals(listOf(RunEntry.Subagent("a"), RunEntry.Line(step(6, null))), tree.entries)
    }

    @Test
    fun laterMissingStatusDoesNotEraseTheLastLabelOrParentAndLineIdentityIsKept() {
        val mutableArgs = mutableListOf("Read", "file")
        val line = RunTimelineEvent("step", 10, mutableArgs, node = "child")
        val tree = buildRunTree(
            listOf(
                line,
                sub(50, "child", parent = "parent", label = "work", status = "running"),
                sub(40, "parent", label = "leader"),
                RunTimelineEvent("subagent", 30, listOf("  "), node = "child", parent = " "),
                RunTimelineEvent("instruction", Long.MIN_VALUE, node = "child"),
                step(20, "child"),
            ),
        )
        val child = tree.node("child")!!
        assertEquals(listOf("child", "parent"), tree.nodes.keys.toList())
        assertEquals(listOf(RunEntry.Subagent("parent")), tree.entries)
        assertEquals("parent", child.parent)
        assertEquals("work", child.label)
        assertNull(child.status)
        assertEquals(2, child.stepCount)
        assertEquals(40L, child.elapsedMs(100L))
        org.junit.Assert.assertSame(line, (child.entries.first() as RunEntry.Line).event)
        mutableArgs[1] = "changed"
        assertEquals("changed", (child.entries.first() as RunEntry.Line).event.args[1])
    }
}
