package dev.omalauncher.widgets.render

import org.junit.Assert.assertEquals
import org.junit.Test

class FrostCacheTest {
    @Test
    fun theBlurReachesTheSameDistanceOnScreenAtEveryScale() {
        for (scale in listOf(8, 16)) {
            val radius = FrostCache.radius(16.0, 2f, scale)
            assertEquals(32, radius * scale)
        }
    }

    @Test
    fun theRadiusStaysWithinItsBounds() {
        assertEquals(1, FrostCache.radius(0.1, 1f, 16))
        assertEquals(24, FrostCache.radius(400.0, 3f, 8))
    }
}
