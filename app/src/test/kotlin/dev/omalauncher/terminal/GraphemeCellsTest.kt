package dev.omalauncher.terminal

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

class GraphemeCellsTest {
    private val values = listOf("e\u0301", "e\u0302", "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67", "a\uFE0F", "x\u0323\u0301")

    private fun screen(
        into: Cells,
        cols: Int,
        rows: Int,
        all: Boolean,
        scrolled: Int,
        expected: Map<Int, String>,
        changed: BooleanArray,
        supplied: Map<Int, String> = expected,
    ) {
        val entries = supplied.flatMap { (cell, value) ->
            val cp = value.codePoints().toArray()
            listOf(cell, cp.size) + cp.toList()
        }
        into.ensure(cols, rows, entries.size)
        into.flags.fill(0)
        into.codepoints.fill(0)
        for ((i, text) in expected) {
            into.flags[i] = Cells.CLUSTER
            into.codepoints[i] = text.codePointAt(0)
        }
        changed.copyInto(into.changes)
        entries.toIntArray().copyInto(into.more)
        val info = IntArray(Vt.INFO_COUNT)
        info[Vt.INFO_COLS] = cols
        info[Vt.INFO_ROWS] = rows
        info[Vt.INFO_ALL] = if (all) 1 else 0
        info[Vt.INFO_SCROLLED] = scrolled
        info[Vt.INFO_MORE] = entries.size
        into.take(info)
    }

    @Test
    fun unchangedAndMovedClustersRetainStringsButEditedGraphemesInvalidate() {
        val cells = Cells()
        val initial = mapOf(0 to values[0], 3 to values[2], 7 to values[3], 9 to values[0])
        screen(cells, 3, 4, true, 0, initial, BooleanArray(4) { true })
        val family = cells.text(3)
        val selector = cells.text(7)
        val accent = cells.text(9)
        screen(cells, 3, 4, false, 0, initial, BooleanArray(4))
        assertSame(family, cells.text(3))
        assertSame(selector, cells.text(7))
        assertSame(accent, cells.text(9))
        assertArrayEquals(BooleanArray(4), cells.changes)
        val moved = mapOf(0 to values[2], 4 to values[3], 6 to values[0], 10 to values[4])
        screen(cells, 3, 4, false, 1, moved, booleanArrayOf(false, false, false, true))
        assertSame(family, cells.text(0))
        assertSame(selector, cells.text(4))
        assertSame(accent, cells.text(6))
        assertEquals(values[4], cells.text(10))
        assertArrayEquals(booleanArrayOf(false, false, false, true), cells.changes)
        val replaced = moved + (6 to values[1])
        screen(cells, 3, 4, false, 0, replaced, BooleanArray(4), mapOf(6 to values[1]))
        assertEquals(values[1], cells.text(6))
        assertNotSame(accent, cells.text(6))
        assertArrayEquals(booleanArrayOf(false, false, true, false), cells.changes)
    }

    @Test
    fun scrollingBothDirectionsAndWrapNeverRestoresDroppedCells() {
        val cells = Cells()
        var expected = (0 until 18).associateWith { values[it % values.size] }
        screen(cells, 3, 6, true, 0, expected, BooleanArray(6) { true })
        repeat(80) { frame ->
            val shift = if (frame % 3 == 0) -4 else 2
            expected = expected.mapKeys { it.key - shift * 3 }.filterKeys { it in 0 until 18 }
            val edge = if (shift > 0) 16 else 1
            expected += edge to values[frame % values.size]
            screen(cells, 3, 6, false, shift, expected, BooleanArray(6))
            for (i in 0 until 18) assertEquals(expected[i].orEmpty(), cells.text(i))
        }
    }

    @Test
    fun fullReadGridChangeAndRemovalDropPreviousClusters() {
        val cells = Cells()
        screen(cells, 4, 3, true, 0, mapOf(2 to values[0], 11 to values[2]), BooleanArray(3))
        screen(cells, 4, 3, false, -2, mapOf(10 to values[0]), BooleanArray(3))
        assertEquals(values[0], cells.text(10))
        screen(cells, 3, 4, true, 0, mapOf(1 to values[4]), BooleanArray(4))
        assertEquals(values[4], cells.text(1))
        assertEquals("", cells.text(10))
        screen(cells, 3, 4, false, 0, emptyMap(), BooleanArray(4))
        assertEquals("", cells.text(1))
        screen(cells, 2, 2, true, 0, mapOf(3 to values[0]), BooleanArray(2))
        assertEquals(values[0], cells.text(3))
    }

    @Test
    fun randomNativeFrameSequenceMatchesFormerSparseMapTextAndDirtyRows() {
        val random = Random(851)
        val cells = Cells()
        var former = HashMap<Int, String>()
        var expected = HashMap<Int, String>()
        var cols = 8
        var rows = 5
        repeat(4000) { n ->
            val all = n % 73 == 0
            if (all) {
                cols = random.nextInt(1, 24)
                rows = random.nextInt(2, 20)
                former.clear()
                expected.clear()
            }
            val shift = if (all || n % 3 == 0) 0 else random.nextInt(1 - rows, rows)
            val size = cols * rows
            if (shift != 0) {
                expected = HashMap(expected.mapKeys { it.key - shift * cols }.filterKeys { it in 0 until size })
                val moved = former.entries.map { it.key - shift * cols to it.value }
                former.clear()
                for ((cell, text) in moved) if (cell in 0 until size) former[cell] = text
            }
            val dirty = BooleanArray(rows) { all || random.nextInt(5) == 0 }
            for (r in 0 until rows) {
                if (shift > 0 && r >= rows - shift || shift < 0 && r < -shift) dirty[r] = true
                if (!dirty[r]) continue
                for (c in 0 until cols) {
                    val i = r * cols + c
                    if (random.nextBoolean()) {
                        if (random.nextInt(4) == 0) expected.remove(i)
                        else expected[i] = values.random(random)
                    }
                }
            }
            val supplied = expected.filterKeys { all || shift != 0 || dirty[it / cols] }
            val was = dirty.copyOf()
            for ((cell, text) in supplied) if (former.put(cell, text) != text) dirty[cell / cols] = true
            former.keys.removeIf { it !in expected }
            screen(cells, cols, rows, all, shift, expected, was, supplied)
            for (i in 0 until size) assertEquals("frame $n cell $i", former[i].orEmpty(), cells.text(i))
            assertArrayEquals("frame $n", dirty, cells.changes.copyOf(rows))
        }
    }
}
