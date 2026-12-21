package dev.omalauncher.ui.kit

import org.junit.Assert.assertEquals
import org.junit.Test

class SliderStepTest {
    @Test
    fun withoutAStepTheValueIsKeptExact() {
        assertEquals(0.9123456, snapped(0.9123456, 0.0..1.0, null), 0.0)
    }

    @Test
    fun aStepCountsFromTheMinimum() {
        assertEquals(5.0, snapped(4.1, 1.0..11.0, 2.0), 0.0)
        assertEquals(1.0, snapped(0.2, 1.0..11.0, 2.0), 0.0)
    }

    @Test
    fun aSnappedValueStaysInsideTheRange() {
        assertEquals(10.0, snapped(10.0, 0.0..10.0, 4.0), 0.0)
    }
}
