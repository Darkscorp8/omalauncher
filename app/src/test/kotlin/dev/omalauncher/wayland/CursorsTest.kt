package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Test

class CursorsTest {
    @Test fun theProtocolsShapesNameTheirCursors() {
        assertEquals(GuestCursor.DEFAULT, GuestCursor.ofShape(1))
        assertEquals(GuestCursor.POINTER, GuestCursor.ofShape(4))
        assertEquals(GuestCursor.TEXT, GuestCursor.ofShape(9))
        assertEquals(GuestCursor.ZOOM_OUT, GuestCursor.ofShape(34))
    }

    @Test fun aNumberTheProtocolDoesNotNameIsTheArrow() {
        assertEquals(GuestCursor.DEFAULT, GuestCursor.ofShape(0))
        assertEquals(GuestCursor.DEFAULT, GuestCursor.ofShape(35))
        assertEquals(GuestCursor.DEFAULT, GuestCursor.ofShape(-1))
    }

    @Test fun everyShapeOfTheProtocolIsOnceAndNoShapeIsHidden() {
        val shapes = GuestCursor.entries.filter { it != GuestCursor.HIDDEN }.map { it.shape }
        assertEquals((1..34).toList(), shapes)
    }
}
