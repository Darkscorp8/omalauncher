package dev.omalauncher.widgets.render

import org.junit.Assert.assertEquals
import org.junit.Test

class BackdropPlacementTest {
    @Test fun glassOnlyBendsTheWallpaperNearTheEdge() {
        fun sample(x: Float, y: Float) = glassSample(x, y, 320f, 48f, 24f, 14f)
        assertEquals(160f, sample(160f, 24f).x, EPS)
        assertEquals(14f, sample(14f, 24f).x, EPS)
        assertEquals(-11.9f, sample(0f, 24f).x, EPS)
        assertEquals(331.9f, sample(320f, 24f).x, EPS)
        assertEquals(320f, sample(8f, 8f).x + sample(312f, 8f).x, EPS)
        assertEquals(48f, sample(8f, 8f).y + sample(8f, 40f).y, EPS)
        assertEquals(0f, glassSample(0f, 0f, 0f, 0f, 0f, 0f).x, EPS)
    }

    @Test
    fun anImageOfTheWindowsShapeFillsIt() {
        val p = backdropPlacement(1080f, 2400f, 1080f, 2400f, 0.5f)
        assertEquals(1f, p.scale, EPS)
        assertEquals(0f, p.left, EPS)
        assertEquals(0f, p.top, EPS)
    }

    @Test
    fun aWiderImageTravelsAcrossTheWindowByTheOffset() {
        assertEquals(250f, backdropPlacement(2000f, 1000f, 1000f, 1000f, 0f).left, EPS)
        assertEquals(500f, backdropPlacement(2000f, 1000f, 1000f, 1000f, 0.5f).left, EPS)
        assertEquals(750f, backdropPlacement(2000f, 1000f, 1000f, 1000f, 1f).left, EPS)
    }

    @Test
    fun theOffsetIsClampedToTheImage() {
        assertEquals(backdropPlacement(2000f, 1000f, 1000f, 1000f, 0f).left, backdropPlacement(2000f, 1000f, 1000f, 1000f, -1f).left, EPS)
        assertEquals(backdropPlacement(2000f, 1000f, 1000f, 1000f, 1f).left, backdropPlacement(2000f, 1000f, 1000f, 1000f, 2f).left, EPS)
    }

    @Test
    fun aSmallerImageIsScaledUpToCoverTheWindow() {
        val p = backdropPlacement(1000f, 500f, 1000f, 1000f, 0.5f)
        assertEquals(2f, p.scale, EPS)
        assertEquals(250f, p.left, EPS)
        assertEquals(0f, p.top, EPS)
    }

    private companion object {
        const val EPS = 1e-4f
    }
}
