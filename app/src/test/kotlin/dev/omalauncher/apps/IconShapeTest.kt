package dev.omalauncher.apps

import dev.omalauncher.theme.Style
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class IconShapeTest {
    private val size = 100f

    @Test fun circleKeepsTheMiddleAndDropsTheCorners() {
        assertTrue(IconShape.CIRCLE.contains(50f, 50f, size))
        assertTrue(IconShape.CIRCLE.contains(50f, 2f, size))
        assertFalse(IconShape.CIRCLE.contains(2f, 2f, size))
    }

    @Test fun squircleIsFullerThanACircle() {
        assertTrue(IconShape.SQUIRCLE.contains(3f, 50f, size))
        assertTrue(IconShape.SQUIRCLE.contains(10f, 10f, size))
        assertFalse(IconShape.SQUIRCLE.contains(1f, 1f, size))
        assertFalse(IconShape.CIRCLE.contains(10f, 10f, size))
    }

    @Test fun roundedCutsOnlyTheCorners() {
        assertTrue(IconShape.ROUNDED.contains(1f, 50f, size))
        assertTrue(IconShape.ROUNDED.contains(50f, 1f, size))
        assertTrue(IconShape.ROUNDED.contains(12f, 12f, size))
        assertFalse(IconShape.ROUNDED.contains(1f, 1f, size))
    }

    @Test fun noShapeKeepsEveryPixel() {
        assertTrue(IconShape.NONE.alphas(8).all { it == 255 })
    }

    @Test fun antialiasedCoverageOfACircleIsItsArea() {
        val alphas = IconShape.CIRCLE.alphas(64)
        val covered = alphas.sumOf { it.toDouble() } / 255 / alphas.size
        assertEquals(PI / 4, covered, 0.01)
        assertTrue(alphas.any { it in 1..254 })
    }

    @Test fun defaultStyleLeavesIconsAsTheyWere() {
        val look = IconLook.of(Style())
        assertEquals(IconLook.PLAIN, look)
        assertTrue(look.plain)
        assertFalse(IconLook.of(Style().with(Style.ICON_SHAPE, "circle")).plain)
        assertFalse(IconLook.of(Style().with(Style.ICON_BACKPLATE, true)).plain)
    }

    @Test fun readsTheShapeNames() {
        assertEquals(IconShape.SQUIRCLE, IconShape.of("squircle"))
        assertEquals(IconShape.NONE, IconShape.of("none"))
        assertEquals(4, IconShape.entries.size)
    }
}
