package dev.omalauncher.ui.home

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TwoFingersTest {
    private fun detector() = TwoFingerDetector(slop = 10f, swipeDistance = 40f, pinchDistance = 40f, tapTimeoutMillis = 300L)

    @Test fun aSingleFingerNeverGivesAResult() {
        val d = detector()
        d.down(1, Offset(0f, 0f), 0)
        assertNull(d.move(1, Offset(0f, 500f)))
        assertNull(d.up(1, 100))
    }

    @Test fun spreadingTwoFingersApartIsPinchOut() {
        val d = detector()
        d.down(1, Offset(0f, 100f), 0)
        d.down(2, Offset(0f, 200f), 0)
        assertNull(d.move(1, Offset(0f, 70f)))
        assertEquals(TwoFingerGesture.PINCH_OUT, d.move(2, Offset(0f, 230f)))
    }

    @Test fun pinchingTwoFingersTogetherIsPinchIn() {
        val d = detector()
        d.down(1, Offset(0f, 0f), 0)
        d.down(2, Offset(0f, 200f), 0)
        assertEquals(TwoFingerGesture.PINCH_IN, d.move(1, Offset(0f, 80f)))
    }

    private fun slide(by: Float): TwoFingerGesture? {
        val d = detector()
        d.down(1, Offset(0f, 300f), 0)
        d.down(2, Offset(10f, 300f), 0)
        var result: TwoFingerGesture? = null
        for (step in 1..4) {
            assertNull(result)
            d.move(1, Offset(0f, 300f + by * step))
            result = d.move(2, Offset(10f, 300f + by * step))
        }
        return result
    }

    @Test fun slidingTwoFingersUpIsUpAndDownIsDown() {
        assertEquals(TwoFingerGesture.UP, slide(-10f))
        assertEquals(TwoFingerGesture.DOWN, slide(10f))
    }

    @Test fun aSidewaysSlideIsNoGesture() {
        val d = detector()
        d.down(1, Offset(0f, 300f), 0)
        d.down(2, Offset(10f, 300f), 0)
        for (step in 1..8) {
            assertNull(d.move(1, Offset(step * 10f, 300f)))
            assertNull(d.move(2, Offset(10f + step * 10f, 300f)))
        }
        assertNull(d.up(1, 100))
        assertNull(d.up(2, 110))
    }

    @Test fun aQuickTapWithTwoFingersIsTap() {
        val d = detector()
        d.down(1, Offset(0f, 0f), 0)
        d.down(2, Offset(0f, 200f), 0)
        assertNull(d.up(1, 100))
        assertEquals(TwoFingerGesture.TAP, d.up(2, 120))
    }

    @Test fun aSlowTapIsNoGesture() {
        val d = detector()
        d.down(1, Offset(0f, 0f), 0)
        d.down(2, Offset(0f, 200f), 0)
        assertNull(d.up(1, 100))
        assertNull(d.up(2, 400))
    }

    @Test fun aMoveThatIsNeitherPinchNorSlideIsNoGesture() {
        val d = detector()
        d.down(1, Offset(0f, 0f), 0)
        d.down(2, Offset(0f, 200f), 0)
        assertNull(d.move(1, Offset(0f, -20f)))
        assertNull(d.up(1, 100))
        assertNull(d.up(2, 110))
    }

    @Test fun aThirdFingerEndsTheTouchWithoutAResult() {
        val d = detector()
        d.down(1, Offset(0f, 100f), 0)
        d.down(2, Offset(0f, 200f), 0)
        d.down(3, Offset(50f, 150f), 0)
        assertNull(d.move(1, Offset(0f, 0f)))
        assertNull(d.up(1, 100))
        assertNull(d.up(2, 110))
        assertNull(d.up(3, 120))
    }

    @Test fun aTouchGivesOneResultAndIsSpentUntilEveryFingerIsUp() {
        val d = detector()
        d.down(1, Offset(0f, 0f), 0)
        d.down(2, Offset(0f, 200f), 0)
        assertEquals(TwoFingerGesture.PINCH_IN, d.move(1, Offset(0f, 80f)))
        assertNull(d.move(2, Offset(0f, 400f)))
        assertNull(d.up(1, 500))
        assertNull(d.up(2, 510))

        d.down(1, Offset(0f, 0f), 600)
        d.down(2, Offset(0f, 200f), 600)
        assertEquals(TwoFingerGesture.PINCH_IN, d.move(2, Offset(0f, 100f)))
    }

    @Test fun cancelForgetsTheFingers() {
        val d = detector()
        d.down(1, Offset(0f, 0f), 0)
        d.down(2, Offset(0f, 200f), 0)
        d.cancel()
        assertNull(d.move(1, Offset(0f, 80f)))
        assertNull(d.up(1, 100))
    }
}
