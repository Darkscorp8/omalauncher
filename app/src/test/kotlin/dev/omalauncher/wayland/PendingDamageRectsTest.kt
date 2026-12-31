package dev.omalauncher.wayland

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import java.util.Random

class PendingDamageRectsTest {
    private fun original(
        buffer: List<IntArray>,
        surface: List<IntArray>,
        width: Int,
        height: Int,
        scale: Int,
    ): IntArray {
        val all = buffer.map { r -> LongArray(4) { r[it].toLong() } } + surface.map { r -> LongArray(4) { r[it].toLong() * scale } }
        val rects = all.mapNotNull { r ->
            val x = r[0].coerceIn(0, width.toLong())
            val y = r[1].coerceIn(0, height.toLong())
            val right = (r[0] + r[2]).coerceIn(x, width.toLong())
            val bottom = (r[1] + r[3]).coerceIn(y, height.toLong())
            if (right > x && bottom > y) intArrayOf(x.toInt(), y.toInt(), (right - x).toInt(), (bottom - y).toInt()) else null
        }
        val flat = IntArray(rects.size * 4)
        rects.forEachIndexed { i, r -> r.copyInto(flat, i * 4) }
        return flat
    }

    private fun upload(
        pending: PendingDamageRects,
        rects: List<IntArray>,
    ) {
        for (r in rects) pending.add(r[0], r[1], r[2], r[3])
    }

    @Test fun exactClippingAndBufferThenSurfaceOrderAcrossCommits() {
        val rnd = Random(53)
        val buffer = PendingDamageRects()
        val surface = PendingDamageRects()
        fun edge(n: Int): Int = when (rnd.nextInt(10)) {
            0 -> Int.MIN_VALUE
            1 -> Int.MAX_VALUE
            2 -> -1
            3 -> 0
            else -> rnd.nextInt(3 * n) - n
        }
        repeat(5000) { tick ->
            val w = 1 + rnd.nextInt(2048)
            val h = 1 + rnd.nextInt(4096)
            val scale = 1 + rnd.nextInt(4)
            val rawBuffer = List(rnd.nextInt(if (tick % 25 == 0) 200 else 4)) { intArrayOf(edge(w), edge(h), edge(w), edge(h)) }
            val rawSurface = List(rnd.nextInt(if (tick % 25 == 0) 200 else 4)) { intArrayOf(edge(w), edge(h), edge(w), edge(h)) }
            upload(buffer, rawBuffer)
            upload(surface, rawSurface)
            val result = buffer.uploadRects(surface, w, h, scale)
            val expected = original(rawBuffer, rawSurface, w, h, scale)
            assertEquals("count $tick", expected.size / 4, result.count)
            assertArrayEquals("rects $tick", expected, result.flat.copyOf(result.count * 4))
            buffer.clear()
            surface.clear()
            assertArrayEquals("deferred snapshot $tick", expected, result.flat.copyOf(result.count * 4))
            assertSame(DamageUploadRects.EMPTY, buffer.uploadRects(surface, w, h, scale))
        }
    }

    @Test fun sparseValidRectsDoNotKeepLargeInvalidTail() {
        val buffer = PendingDamageRects()
        val surface = PendingDamageRects()
        repeat(300) {
            buffer.add(-1000, -1000, 1, 1)
            surface.add(Int.MAX_VALUE, 0, 1, 1)
        }
        surface.add(2, 3, 1, 1)
        val upload = buffer.uploadRects(surface, 16, 16, 2)
        assertEquals(1, upload.count)
        assertArrayEquals(intArrayOf(4, 6, 2, 2), upload.flat)
    }

    @Test fun uploadSnapshotDoesNotAliasReusedPendingStorage() {
        val buffer = PendingDamageRects()
        val surface = PendingDamageRects()
        buffer.add(1, 2, 3, 4)
        surface.add(4, 5, Int.MAX_VALUE, Int.MAX_VALUE)
        val first = buffer.uploadRects(surface, 22, 31, 3)
        buffer.clear()
        surface.clear()
        repeat(300) { buffer.add(it, it, 2, 2) }
        buffer.clear()
        buffer.add(9, 10, 11, 12)
        surface.add(-100, -100, 1, 1)
        val second = buffer.uploadRects(surface, 22, 31, 3)
        assertArrayEquals(intArrayOf(1, 2, 3, 4, 12, 15, 10, 16), first.flat.copyOf(first.count * 4))
        assertArrayEquals(intArrayOf(9, 10, 11, 12), second.flat.copyOf(second.count * 4))
        assertArrayEquals(intArrayOf(0, 0, 22, 31), DamageUploadRects.full(22, 31).flat)
    }
}
