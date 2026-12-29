package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Test

class BufferDamageTest {
    private val buffers = BufferDamage()
    private val full = listOf(listOf(0, 0, W, H))

    private fun frame(
        id: Long,
        vararg dirty: Int,
        canary: Long = id * 31,
    ): List<List<Int>> {
        val region = DamageRegion()
        for (i in dirty.indices step 4) region.add(dirty[i], dirty[i + 1], dirty[i + 2], dirty[i + 3])
        buffers.repaint(id, canary, region, W, H)
        buffers.drawn(id, id * 31)
        return (0 until region.count).map { region.rects.slice(it * 4 until it * 4 + 4) }.sortedBy { it[0] }
    }

    @Test fun aBufferSeenForTheFirstTimeIsRepaintedWhole() {
        assertEquals(full, frame(1, 10, 10, 20, 20))
        assertEquals(full, frame(2, 10, 10, 20, 20))
    }

    @Test fun aBufferCatchesUpOnTheFramesItSatOut() {
        frame(1, 0, 0, W, H)
        frame(2, 10, 10, 20, 20)
        frame(3, 30, 40, 50, 60)
        assertEquals(listOf(listOf(5, 65, 8, 70), listOf(10, 10, 20, 20), listOf(30, 40, 50, 60)), frame(1, 5, 65, 8, 70))
        assertEquals(listOf(listOf(5, 65, 8, 70), listOf(30, 40, 50, 60)), frame(2, 6, 66, 7, 67))
    }

    @Test fun theSameSmallChangeEachFrameStaysSmall() {
        for (id in 1L..3L) frame(id, 0, 0, W, H)
        for (id in 1L..3L) frame(id, 8, 62, 428, 89)
        repeat(9) { assertEquals(listOf(listOf(8, 62, 428, 89)), frame(it % 3 + 1L, 8, 62, 428, 89)) }
    }

    @Test fun aFullRedrawReachesEveryBuffer() {
        for (id in 1L..3L) frame(id, 10, 10, 20, 20)
        assertEquals(full, frame(1, 0, 0, W, H))
        assertEquals(full, frame(2, 10, 10, 20, 20))
        assertEquals(full, frame(3, 10, 10, 20, 20))
        assertEquals(listOf(listOf(10, 10, 20, 20)), frame(1, 10, 10, 20, 20))
    }

    @Test fun aBufferThatLostOurPixelsIsRepaintedWhole() {
        for (id in 1L..3L) frame(id, 0, 0, W, H)
        assertEquals(full, frame(1, 10, 10, 20, 20, canary = 0))
        frame(2, 10, 10, 20, 20)
        frame(3, 10, 10, 20, 20)
        assertEquals(listOf(listOf(10, 10, 20, 20)), frame(1, 10, 10, 20, 20))
    }

    @Test fun moreBuffersThanPlacesForgetsTheOneUnusedLongest() {
        for (id in 1L..8L) frame(id, 0, 0, W, H)
        for (id in 1L..8L) frame(id, 10, 10, 20, 20)
        assertEquals(full, frame(9, 10, 10, 20, 20))
        assertEquals(listOf(listOf(10, 10, 20, 20)), frame(2, 10, 10, 20, 20))
        assertEquals(full, frame(1, 10, 10, 20, 20))
    }

    private companion object {
        const val W = 1080
        const val H = 2400
    }
}
