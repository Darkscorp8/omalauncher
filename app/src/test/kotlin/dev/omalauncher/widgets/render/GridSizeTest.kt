package dev.omalauncher.widgets.render

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GridSizeTest {
    @Test fun aBoundedGridSplitsItsWidth() {
        assertEquals(30, gridCell(100, 500, 3, 5))
        assertEquals(100, gridWidth(0, 100, 3, 5, 30))
    }

    @Test fun aGridInASidewaysScrollSplitsTheWindowsWidth() {
        val cell = gridCell(Constraints.Infinity, 500, 3, 10)
        assertEquals(160, cell)
        assertEquals(500, gridWidth(0, Constraints.Infinity, 3, 10, cell))
        assertEquals(600, gridWidth(600, Constraints.Infinity, 3, 10, cell))
    }

    @Test fun aGridWithNoWidthAnywhereStaysMeasurable() {
        val cell = gridCell(Constraints.Infinity, 0, 12, 1000)
        val c = Constraints.fitPrioritizingWidth(0, cell, 0, Constraints.Infinity)
        assertEquals(cell, c.maxWidth)
        assertTrue(gridWidth(0, Constraints.Infinity, 12, 1000, cell) in 0 until (1 shl 24))
    }

    @Test fun gapsWiderThanTheRoomLeaveEmptyCells() {
        assertEquals(0, gridCell(100, 500, 3, 100))
    }

    @Test fun aGridWithTheLeastWidthOfACellCountsItsColumns() {
        val density = Density(2f)
        fun columns(most: Int, least: Int) = GridColumns(most, least.dp).count(480, 1000, 12, density)
        assertEquals(3, columns(12, 76))
        assertEquals(2, columns(12, 77))
        assertEquals(1, columns(12, 1000))
        assertEquals(12, columns(12, 0))
        assertEquals(4, columns(4, 20))
        assertEquals(6, GridColumns(12, 76.dp).count(Constraints.Infinity, 1000, 12, density))
        assertEquals(2, GridColumns(2).count(480, 1000, 12, density))
    }
}
