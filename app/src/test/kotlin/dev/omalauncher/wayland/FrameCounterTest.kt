package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameCounterTest {
    @Test
    fun countsFramesPerSecondAndTheMeanTimeInside() {
        val published = mutableListOf<FrameStats>()
        val counter = FrameCounter { published += it }
        for (i in 0..63) counter.frame(i * 16_000_000L, busy = 2_000_000L)
        assertEquals(listOf(FrameStats(63, 2.0)), published)
    }

    @Test
    fun publishesNothingBeforeASecondHasPassed() {
        val published = mutableListOf<FrameStats>()
        val counter = FrameCounter { published += it }
        for (i in 0 until 10) counter.frame(i * 16_000_000L, busy = 1_000_000L)
        assertEquals(emptyList<FrameStats>(), published)
    }
}
