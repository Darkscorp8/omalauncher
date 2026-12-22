package dev.omalauncher.widgets.android

import org.junit.Assert.assertEquals
import org.junit.Test

class OneUiWidgetOptionsTest {
    @Test
    fun sizesOneUiGivesItsWidgetsMeanTheSameSpans() {
        assertEquals(2 to 2, OneUiWidgetOptions.spans(156.4f, 179.9f))
        assertEquals(4 to 2, OneUiWidgetOptions.spans(334.2f, 179.9f))
        assertEquals(4 to 1, OneUiWidgetOptions.spans(334.2f, 95.1f))
    }

    @Test
    fun aTileOfTheFinerHomeGridIsMeasuredInOneUiCells() {
        assertEquals(3 to 3, OneUiWidgetOptions.spans(229f, 295f))
        assertEquals(1 to 1, OneUiWidgetOptions.spans(40f, 30f))
    }

    @Test
    fun theSizeNameFollowsOneUisTable() {
        val byRows = { columns: Int -> (1..6).map { OneUiWidgetOptions.size(columns, it) } }
        assertEquals(listOf(2, 8, 8, 8, 8, 8), byRows(2))
        assertEquals(listOf(2, 8, 8, 8, 8, 8), byRows(3))
        assertEquals(listOf(4, 16, 16, 32, 32, 64), byRows(4))
        assertEquals(listOf(4, 16, 16, 32, 32, 64), byRows(6))
        assertEquals(1, OneUiWidgetOptions.size(1, 1))
    }
}
