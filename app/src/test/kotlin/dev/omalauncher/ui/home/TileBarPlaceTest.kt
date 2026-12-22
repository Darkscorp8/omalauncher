package dev.omalauncher.ui.home

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class TileBarPlaceTest {
    private val area = IntRect(20, 100, 1060, 2100)

    private fun place(tile: IntRect) = TileBarPlace(tile, tile.left, area, gap = 20, inset = 80, least = 400)

    @Test fun itSitsAboveTheTileWhenItFitsThere() {
        assertEquals(IntOffset(60, 1080), place(IntRect(60, 1500, 230, 1700)).at(IntSize(900, 400)))
    }

    @Test fun itSitsUnderATileNearTheTop() {
        assertEquals(IntOffset(160, 520), place(IntRect(900, 300, 1060, 500)).at(IntSize(900, 700)))
    }

    @Test fun aTallMenuNeverCoversATileWithRoomBesideIt() {
        for (top in 100..1900 step 100) {
            val tile = IntRect(400, top, 570, top + 200)
            val place = place(tile)
            val size = IntSize(900, minOf(3000, place.maxHeight))
            assertFalse("tile at $top", IntRect(place.at(size), size).overlaps(tile))
        }
    }

    @Test fun aTileAsTallAsThePageHoldsItsMenuInside() {
        val tile = IntRect(20, 100, 1060, 2100)
        val place = place(tile)
        assertEquals(1920, place.maxHeight)
        assertEquals(IntOffset(90, 180), place.at(IntSize(900, 1920)))
    }
}
