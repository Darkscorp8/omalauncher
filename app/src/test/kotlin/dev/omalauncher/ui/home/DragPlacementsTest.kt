package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Cell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

class DragPlacementsTest {
    private data class Tile(val key: Int, val cell: Cell?, val resizable: Boolean)
    private fun oldFit(c: Cell, cols: Int, rows: Int, resizable: Boolean): Cell {
        val w = if (resizable) c.w.coerceIn(1, cols) else 1
        val h = if (resizable) c.h.coerceIn(1, rows) else 1
        return Cell(c.x.coerceIn(0, cols - w), c.y.coerceIn(0, rows - h), w, h)
    }

    @Test
    fun exactFitAndSameIdentityWhenUnchanged() {
        val rand = Random(0x464954)
        repeat(12000) {
            val cols = rand.nextInt(1, 100)
            val rows = rand.nextInt(1, 100)
            val c = Cell(rand.nextInt(-10, cols + 10), rand.nextInt(-10, rows + 10), rand.nextInt(-5, cols + 5), rand.nextInt(-5, rows + 5))
            val resizable = rand.nextBoolean()
            val expected = oldFit(c, cols, rows, resizable)
            val actual = fitGridCell(c, cols, rows, resizable)
            assertEquals(expected, actual)
            if (expected == c) assertSame(c, actual)
        }
        for (c in listOf(Cell(Int.MIN_VALUE, Int.MAX_VALUE, Int.MIN_VALUE, Int.MAX_VALUE), Cell(Int.MAX_VALUE, Int.MIN_VALUE, Int.MAX_VALUE, Int.MIN_VALUE))) {
            for (resizable in listOf(true, false)) assertEquals(oldFit(c, 6, 10, resizable), fitGridCell(c, 6, 10, resizable))
        }
    }

    @Test
    fun successiveDragSnapshotsPreserveReverseHitForwardOverlapAndExclusion() {
        val rand = Random(0x44524147)
        val scratch = DragPlacements<Tile>()
        repeat(16000) {
            val cols = rand.nextInt(1, 24)
            val rows = rand.nextInt(1, 40)
            val tiles = List(rand.nextInt(0, 100)) {
                Tile(rand.nextInt(0, 120), if (rand.nextInt(8) == 0) null else Cell(rand.nextInt(-4, cols + 4), rand.nextInt(-4, rows + 4), rand.nextInt(1, 5), rand.nextInt(1, 5)), rand.nextBoolean())
            }
            val owner = if (rand.nextInt(8) == 0) tiles.firstOrNull()?.key else null
            val excluded = if (tiles.isEmpty()) -1 else tiles[rand.nextInt(tiles.size)].key
            val old = tiles.mapNotNull { t -> if (t.key == owner) t to Cell(0, 0, cols, rows) else t.cell?.let { t to oldFit(it, cols, rows, t.resizable) } }.filter { it.first.key != excluded }
            scratch.clear()
            for (tile in tiles) {
                val fitted = if (tile.key == owner) Cell(0, 0, cols, rows) else tile.cell?.let { fitGridCell(it, cols, rows, tile.resizable) } ?: continue
                if (tile.key != excluded) scratch.add(tile, fitted)
            }
            val x = rand.nextInt(-2, cols + 2)
            val y = rand.nextInt(-2, rows + 2)
            fun has(tile: Tile, c: Cell) = if (tile.key == owner) x in 0 until cols && y in 0 until rows else x in c.x until c.right && y in c.y until c.bottom
            val oldVisited = ArrayList<Int>()
            val newVisited = ArrayList<Int>()
            val expected = old.lastOrNull { (tile, c) -> oldVisited += tile.key; has(tile, c) }
            val actual = scratch.lastMatching { tile, c -> newVisited += tile.key; has(tile, c) }
            assertEquals(expected, actual)
            assertEquals(oldVisited, newVisited)
            val proposed = Cell(rand.nextInt(cols), rand.nextInt(rows), rand.nextInt(1, 5), rand.nextInt(1, 5))
            assertEquals(old.any { it.second.overlaps(proposed) }, scratch.overlaps(proposed))
            if (it % 10 == 0) {
                scratch.clear()
                assertEquals(null, scratch.lastMatching { _, _ -> true })
                assertEquals(false, scratch.overlaps(proposed))
            }
        }
    }
}
