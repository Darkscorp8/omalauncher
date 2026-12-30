package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class FreeCellTest {
    private fun old(w: Int, h: Int, others: List<Cell>, cols: Int, rows: Int): Cell? {
        for (y in 0..rows - h) for (x in 0..cols - w) {
            val c = Cell(x, y, w, h)
            if (others.none { it.overlaps(c) }) return c
        }
        return null
    }

    @Test
    fun exactRowMajorPlacementForOrdinaryAndDamagedCells() {
        val random = Random(0x504c4143)
        fun number(limit: Int): Int = when (random.nextInt(24)) {
            0 -> Int.MIN_VALUE
            1 -> Int.MAX_VALUE
            else -> random.nextInt(-limit, limit * 2 + 1)
        }
        repeat(12000) {
            val cols = random.nextInt(1, 80)
            val rows = random.nextInt(1, 42)
            val w = random.nextInt(1, cols + 1)
            val h = random.nextInt(1, rows + 1)
            val malformed = it % 3 == 0
            val others = List(random.nextInt(0, 120)) {
                if (malformed) Cell(number(cols), number(rows), number(cols), number(rows))
                else Cell(random.nextInt(0, cols), random.nextInt(0, rows), random.nextInt(1, 6), random.nextInt(1, 6))
            }
            assertEquals(old(w, h, others, cols, rows), findFreeCell(w, h, others, cols, rows))
        }
    }

    @Test
    fun repeatedPlacementAndFullGrid() {
        for (cols in listOf(1, 6, 8, 16, 64, 65, 128)) {
            val rows = 24
            val reference = ArrayList<Cell>()
            val actual = ArrayList<Cell>()
            val random = Random(cols)
            repeat(if (cols <= 16) cols * rows * 2 else 0) {
                val w = random.nextInt(1, minOf(cols + 1, 5))
                val h = random.nextInt(1, 5)
                val expected = old(w, h, reference, cols, rows)
                val got = findFreeCell(w, h, actual, cols, rows)
                assertEquals(expected, got)
                if (expected != null) reference += expected
                if (got != null) actual += got
            }
            assertEquals(reference, actual)
            val full = List(cols * rows) { Cell(it % cols, it / cols, 1, 1) }
            assertEquals(null, findFreeCell(1, 1, full, cols, rows))
            assertEquals(Cell(cols - 1, rows - 1, 1, 1), findFreeCell(1, 1, full.dropLast(1), cols, rows))
        }
    }
}
