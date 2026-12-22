package dev.omalauncher.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class TileShapeTest {
    private fun corners(
        shape: TileShape,
        direction: LayoutDirection = LayoutDirection.Ltr,
    ): List<Float> {
        val outline = shape.outline(16.dp, 1f).createOutline(Size(200f, 100f), direction, Density(1f)) as Outline.Rounded
        return with(outline.roundRect) { listOf(topLeftCornerRadius.x, topRightCornerRadius.x, bottomRightCornerRadius.x, bottomLeftCornerRadius.x) }
    }

    @Test
    fun eachShapeHasItsOwnCorners() {
        assertEquals(listOf(16f, 16f, 16f, 16f), corners(TileShape.Rounded))
        assertEquals(listOf(50f, 50f, 50f, 50f), corners(TileShape.Capsule))
        assertEquals(listOf(12f, 32f, 12f, 32f), corners(TileShape.LeafLeft))
        assertEquals(listOf(12f, 32f, 32f, 32f), corners(TileShape.DropLeft))
    }

    @Test
    fun aLeafKeepsItsSideWhereTextRunsRightToLeft() {
        assertEquals(corners(TileShape.LeafLeft), corners(TileShape.LeafLeft, LayoutDirection.Rtl))
    }

    @Test
    fun aWidgetIsToldTheCornerThatFitsInsideTheShape() {
        assertEquals(24.dp, TileShape.Rounded.smallestCorner(24.dp, 1f, 200.dp, 100.dp))
        assertEquals(50.dp, TileShape.Capsule.smallestCorner(24.dp, 1f, 200.dp, 100.dp))
        assertEquals(12.dp, TileShape.LeafRight.smallestCorner(24.dp, 1f, 200.dp, 100.dp))
    }

    @Test
    fun withoutAShapeNothingIsCutAndAWidgetKeepsItsOwnCorner() {
        assertEquals(RectangleShape, TileShape.None.outline(24.dp, 1f))
        assertEquals(24.dp, TileShape.None.smallestCorner(24.dp, 0.5f, 200.dp, 100.dp))
    }

    @Test
    fun anUnknownNameIsRounded() {
        assertEquals(TileShape.Rounded, TileShape.of(null))
        assertEquals(TileShape.Rounded, TileShape.of("star"))
    }
}
