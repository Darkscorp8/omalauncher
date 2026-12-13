package dev.omalauncher.ui.home

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class QuickViewTest {
    private val window = IntSize(1000, 2000)
    private val content = IntSize(360, 500)
    private val gap = 8
    private val margin = 12

    @Test fun aTileInTheUpperHalfOpensBelowItWhenThereIsRoom() {
        val tile = IntRect(100, 200, 300, 400)
        assertEquals(IntOffset(100, 408), quickViewOffset(tile, window, content, gap, margin))
    }

    @Test fun aTileNearTheBottomOpensAboveItWhenBelowHasNoRoom() {
        val tile = IntRect(100, 1500, 300, 1800)
        assertEquals(IntOffset(100, 1492 - 500), quickViewOffset(tile, window, content, gap, margin))
    }

    @Test fun aTileWithNoRoomOnEitherSideStaysInsideTheWindowAtTheBottomMargin() {
        val short = IntSize(1000, 600)
        val tile = IntRect(100, 200, 300, 400)
        assertEquals(IntOffset(100, 600 - 12 - 500), quickViewOffset(tile, short, content, gap, margin))
    }

    @Test fun theLeftEdgeFollowsTheTileButStaysInsideTheMargins() {
        assertEquals(12, quickViewOffset(IntRect(-50, 200, 0, 300), window, content, gap, margin).x)
        assertEquals(1000 - 12 - 360, quickViewOffset(IntRect(900, 200, 990, 300), window, content, gap, margin).x)
    }

    @Test fun theSizeIsHalfTheWindowHeightAndAtMostTheLimits() {
        assertEquals(IntSize(360, 480), quickViewSize(IntSize(1000, 2000), maxWidth = 360, maxHeight = 480, margin = 12))
        assertEquals(IntSize(976, 500), quickViewSize(IntSize(1000, 1000), maxWidth = 1000, maxHeight = 500, margin = 12))
    }
}
