package dev.omalauncher.ui.bubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleTouchTest {
    private val touch = BubbleTouch(slop = 10f).apply { down(100f, 200f) }

    @Test fun aSmallMoveIsStillATap() {
        assertNull(touch.move(3f, 4f))
        assertEquals(BubbleRelease.Tapped, touch.up())
    }

    @Test fun pastTheSlopTheBubbleFollowsTheFinger() {
        assertNull(touch.move(6f, 0f))
        assertEquals(112f to 200f, touch.move(6f, 0f))
        assertEquals(BubbleRelease.Dragged, touch.up())
    }

    @Test fun afterAHoldTheFingerNoLongerDrags() {
        assertTrue(touch.hold())
        assertNull(touch.move(50f, 50f))
        assertEquals(BubbleRelease.Held, touch.up())
    }

    @Test fun aDragIsNotAHold() {
        touch.move(20f, 0f)
        assertFalse(touch.hold())
    }

    @Test fun aCancelledTouchDoesNothing() {
        assertEquals(BubbleRelease.Cancelled, touch.up(cancelled = true))
    }
}
