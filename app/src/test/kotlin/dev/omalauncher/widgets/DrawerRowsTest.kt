package dev.omalauncher.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class DrawerRowsTest {
    @Test fun changingOneRowKeepsTheOthersAcrossReorderingAndForgetsRemovedRows() {
        val rows = DrawerRows<Pair<String, Boolean>, Any>()
        var builds = 0
        fun render(vararg items: Pair<String, Boolean>) =
            rows.render(items.toList(), { it.first }, { it }) { builds++; Any() }
        val first = render("a" to false, "b" to false)
        val next = render("b" to true, "a" to false)
        assertSame(first.first(), next.last())
        assertEquals(3, builds)
        render("a" to false)
        render("a" to false, "b" to true)
        assertEquals(4, builds)
    }
}
