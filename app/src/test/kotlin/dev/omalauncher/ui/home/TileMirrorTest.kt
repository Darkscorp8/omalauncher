package dev.omalauncher.ui.home

import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Test

class TileMirrorTest {
    private val room = IntSize(400, 200)

    @Test
    fun aTileKeepsItsProportionsAndNeverGrows() {
        assertEquals(0.5f, fitInside(IntSize(800, 200), room))
        assertEquals(0.25f, fitInside(IntSize(400, 800), room))
        assertEquals(1f, fitInside(IntSize(100, 100), room))
    }

    @Test
    fun aTileNotLaidOutYetTakesNoRoom() {
        assertEquals(0f, fitInside(IntSize.Zero, room))
    }
}
