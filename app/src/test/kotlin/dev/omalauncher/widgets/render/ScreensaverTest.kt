package dev.omalauncher.widgets.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreensaverTest {
    @Test fun aWidgetFillsTheSideItReachesFirst() {
        assertEquals(1.6f, screensaverScale(500, 200, 1000, 2000), 0.001f)
        assertEquals(0.7f, screensaverScale(500, 1000, 2000, 1000), 0.001f)
    }

    @Test fun itStartsInTheMiddleAndStaysOnTheScreen() {
        assertEquals(0f to 0f, screensaverDrift(0))
        val hours = (0..600).map(::screensaverDrift)
        assertTrue(hours.all { (x, y) -> x in -1f..1f && y in -1f..1f })
        assertEquals(hours.size, hours.toSet().size)
    }

    @Test fun overAnHourItVisitsEveryPartOfTheScreen() {
        val quarters = (0 until 60).map(::screensaverDrift).groupingBy { (x, y) -> (x < 0) to (y < 0) }.eachCount()
        assertEquals(4, quarters.size)
        assertTrue(quarters.values.all { it >= 10 })
    }
}
