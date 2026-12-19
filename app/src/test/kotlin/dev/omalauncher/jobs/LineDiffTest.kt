package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LineDiffTest {
    private fun edits(
        old: List<String>,
        new: List<String>,
    ): List<LineEdit> = LineDiff.script(old, new) ?: error("script was refused")

    private fun List<LineEdit>.without(kind: LineEditKind) = filter { it.kind != kind }.map { it.text }

    @Test
    fun countsOfAnInsertionDeletionAndReplacement() {
        assertEquals(1 to 0, LineDiff.counts(listOf("a"), listOf("a", "b")))
        assertEquals(0 to 2, LineDiff.counts(listOf("a", "b", "c"), listOf("a")))
        assertEquals(1 to 1, LineDiff.counts(listOf("a"), listOf("b")))
        assertEquals(0 to 0, LineDiff.counts(listOf("a", "b"), listOf("a", "b")))
        assertEquals(3 to 0, LineDiff.counts(emptyList(), listOf("x", "y", "z")))
    }

    @Test
    fun theScriptRebuildsBothSidesAndAgreesWithTheCounts() {
        val old = listOf("one", "two", "three", "four", "five")
        val new = listOf("one", "2", "three", "five", "six", "seven")
        val script = edits(old, new)
        assertEquals(old, script.without(LineEditKind.ADDED))
        assertEquals(new, script.without(LineEditKind.REMOVED))
        val (added, removed) = LineDiff.counts(old, new)!!
        assertEquals(added, script.count { it.kind == LineEditKind.ADDED })
        assertEquals(removed, script.count { it.kind == LineEditKind.REMOVED })
    }

    @Test
    fun aScriptOfEmptyFilesIsEmpty() {
        assertEquals(emptyList<LineEdit>(), edits(emptyList(), emptyList()))
    }

    @Test
    fun aScriptBeyondTheBoundIsRefusedAndTheCountsStillFit() {
        val old = List(600) { "old $it" }
        val new = List(600) { "new $it" }
        assertNull(LineDiff.script(old, new))
        assertEquals(600 to 600, LineDiff.counts(old, new))
    }

    @Test
    fun countsBeyondTheCountBoundAreUnknown() {
        val old = List(LineDiff.MAX_COUNT_EDITS) { "old $it" }
        val new = List(LineDiff.MAX_COUNT_EDITS) { "new $it" }
        assertNull(LineDiff.counts(old, new))
    }
}
