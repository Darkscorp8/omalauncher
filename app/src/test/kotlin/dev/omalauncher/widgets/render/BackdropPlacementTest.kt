package dev.omalauncher.widgets.render

import org.junit.Assert.assertEquals
import org.junit.Test

class BackdropPlacementTest {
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
