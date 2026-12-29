package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class DamageRegionTest {
    private fun DamageRegion.hits(
        x: Int,
        y: Int,
    ): Int =
        (0 until count).count { i ->
            val p = i * 4
            x in rects[p] until rects[p + 2] && y in rects[p + 1] until rects[p + 3]
        }

    private fun DamageRegion.area(): Long =
        (0 until count).sumOf { i ->
            val p = i * 4
            (rects[p + 2] - rects[p]).toLong() * (rects[p + 3] - rects[p + 1])
        }

    @Test fun oppositeCornersStayDisjoint() {
        val region = DamageRegion()
        region.add(0, 0, 16, 16)
        region.add(1904, 1064, 1920, 1080)
        assertEquals(2, region.count)
        assertEquals(512L, region.area())
    }

    @Test fun capacitySaturationConservativelyKeepsBoundingBox() {
        val region = DamageRegion()
        repeat(DamageRegion.CAPACITY) { region.add(it * 10, it * 10, it * 10 + 1, it * 10 + 1) }
        assertEquals(DamageRegion.CAPACITY, region.count)
        region.add(80, 80, 81, 81)
        region.add(95, 0, 100, 7)
        assertEquals(1, region.count)
        assertEquals(listOf(0, 0, 100, 81), region.rects.take(4))
        region.clear()
        region.add(0, 0, 1, 1)
        region.add(2, 2, 3, 3)
        assertEquals(2, region.count)
    }

    @Test fun randomRegionsCoverEveryChangedPixelOnlyOnce() {
        val random = Random(412)
        repeat(300) {
            val region = DamageRegion()
            val expected = BooleanArray(40 * 40)
            repeat(random.nextInt(25) + 1) {
                val l = random.nextInt(40)
                val t = random.nextInt(40)
                val r = l + random.nextInt(41 - l)
                val b = t + random.nextInt(41 - t)
                region.add(l, t, r, b)
                for (y in t until b) for (x in l until r) expected[y * 40 + x] = true
            }
            assertTrue(region.count <= DamageRegion.CAPACITY)
            for (y in 0 until 40) for (x in 0 until 40) {
                val hits = region.hits(x, y)
                assertTrue(hits <= 1)
                if (expected[y * 40 + x]) assertEquals(1, hits)
            }
        }
    }

    @Test fun fixedPointSamplingDoesNotLoseLastPixelOfUpscaledDamage() {
        val source = DamageRegion().apply { add(0, 0, 1, 1) }
        val region = DamageRegion()
        region.addScaled(source, 3, 3, 0, 0, 9, 9, 9, 9)
        assertEquals(listOf(0, 0, 4, 4), region.rects.take(4))
    }

    @Test fun projectedDamageMatchesNativeNearestNeighborSampling() {
        val random = Random(543)
        repeat(800) {
            val sw = random.nextInt(60) + 1
            val sh = random.nextInt(60) + 1
            val dw = random.nextInt(80) + 1
            val dh = random.nextInt(80) + 1
            val dx = random.nextInt(80) - 40
            val dy = random.nextInt(80) - 40
            val l = random.nextInt(sw)
            val r = l + random.nextInt(sw - l) + 1
            val t = random.nextInt(sh)
            val b = t + random.nextInt(sh - t) + 1
            val region = DamageRegion()
            val source = DamageRegion().apply { add(l, t, r, b) }
            region.addScaled(source, sw, sh, dx, dy, dw, dh, 80, 80)
            for (y in 0 until 80) for (x in 0 until 80) {
                val sx = ((x - dx) * ((sw shl 16) / dw)) shr 16
                val sy = ((y - dy) * ((sh shl 16) / dh)) shr 16
                val hit = x in dx until dx + dw && y in dy until dy + dh && sx in l until r && sy in t until b
                assertEquals(if (hit) 1 else 0, region.hits(x, y))
            }
        }
    }
}
