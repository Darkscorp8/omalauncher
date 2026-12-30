package dev.omalauncher.ui.home

import dev.omalauncher.widgets.Cell

internal fun fitGridCell(
    c: Cell,
    cols: Int,
    rows: Int,
    resizable: Boolean,
): Cell {
    val w = if (resizable) c.w.coerceIn(1, cols) else 1
    val h = if (resizable) c.h.coerceIn(1, rows) else 1
    val x = c.x.coerceIn(0, cols - w)
    val y = c.y.coerceIn(0, rows - h)
    return if (x == c.x && y == c.y && w == c.w && h == c.h) c else Cell(x, y, w, h)
}

internal class DragPlacements<T : Any> {
    private val items = ArrayList<T>()
    private val cells = ArrayList<Cell>()

    fun clear() {
        items.clear()
        cells.clear()
    }

    fun add(item: T, cell: Cell) {
        items += item
        cells += cell
    }

    fun lastMatching(test: (T, Cell) -> Boolean): Pair<T, Cell>? {
        for (i in items.lastIndex downTo 0) {
            val item = items[i]
            val cell = cells[i]
            if (test(item, cell)) return item to cell
        }
        return null
    }

    fun overlaps(cell: Cell): Boolean {
        for (i in cells.indices) {
            if (cells[i].overlaps(cell)) return true
        }
        return false
    }
}
