package dev.omalauncher.wayland

import dev.omalauncher.HostNative
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.Random

class WaylandNativeDamageTest {
    private external fun render(
        pixels: IntArray,
        width: Int,
        height: Int,
        stride: Int,
        translucent: Boolean,
        background: Int,
        dirty: IntArray,
        fills: IntArray,
        layers: IntArray,
        source: IntArray,
        replaceFirst: Boolean,
    )

    @Before fun load() {
        assumeTrue("wlbridge host test needs Linux", System.getProperty("os.name").startsWith("Linux"))
        HostNative.load("../../test/cpp/wayland_damage_test.c", extra = listOf("-I${File("src/test/cpp").absolutePath}"))
    }

    private fun draw(
        pixels: IntArray,
        translucent: Boolean,
        dirty: DamageRegion,
        source: IntArray,
        layers: IntArray,
        firstOpaque: Boolean,
    ) {
        val fills = IntArray(dirty.count * 16)
        var n = 0
        for (i in 0 until dirty.count) {
            if (firstOpaque) {
                n += uncovered(dirty.rects, layers[3], layers[4], layers[3] + layers[5], layers[4] + layers[6], fills, i, n)
            } else {
                dirty.rects.copyInto(fills, n++ * 4, i * 4, i * 4 + 4)
            }
        }
        render(pixels, W, H, STRIDE, translucent, 0xA0703010.toInt(), dirty.rects.copyOf(dirty.count * 4), fills.copyOf(n * 4), layers, source, false)
    }

    @Test fun sparseDamageWithAlphaAndScalingMatchesWholeFrameOverBufferHistory() {
        val random = Random(8983)
        for (translucent in listOf(false, true)) for (firstOpaque in listOf(false, true)) {
            val nativeBuffers = Array(3) { IntArray(STRIDE * H) { PAD } }
            val history = BufferDamage()
            val sw = 31
            val sh = 23
            val pw = 11
            val ph = 17
            val src = IntArray(sw * sh + pw * ph)
            val layers =
                intArrayOf(
                    0, sw, sh, -2, 3, 49, 33, if (firstOpaque) 1 else 0,
                    sw * sh, pw, ph, 37, -4, 19, 26, 0,
                )
            val full = DamageRegion().apply { add(0, 0, W, H) }
            fun color(opaque: Boolean): Int {
                val a = if (opaque) 255 else random.nextInt(256)
                return (a shl 24) or (random.nextInt(a + 1) shl 16) or (random.nextInt(a + 1) shl 8) or random.nextInt(a + 1)
            }
            for (i in src.indices) src[i] = color(firstOpaque && i < sw * sh)
            repeat(70) { tick ->
                val dirty = DamageRegion()
                for (i in 0..1) {
                    val p = i * 8
                    val w = layers[p + 1]
                    val h = layers[p + 2]
                    val l = if (i == 0) 1 else w - 3
                    val t = if (i == 0) h - 3 else 3
                    val changed = DamageRegion()
                    repeat(if (tick % 11 == 0) 17 else 1) { j ->
                        val x = if (j == 0) l else random.nextInt(w)
                        val y = if (j == 0) t else random.nextInt(h)
                        val r = minOf(x + 2, w)
                        val b = minOf(y + 2, h)
                        changed.add(x, y, r, b)
                        for (sy in y until b) for (sx in x until r) src[layers[p] + sy * w + sx] = color(i == 0 && firstOpaque)
                    }
                    dirty.addScaled(changed, w, h, layers[p + 3], layers[p + 4], layers[p + 5], layers[p + 6], W, H)
                }
                if (tick % 14 == 0) {
                    layers[11] = if (layers[11] == 37) 27 else 37
                    dirty.copyFrom(full)
                }
                val index = tick % nativeBuffers.size
                val buffer = nativeBuffers[index]
                val id = index.toLong() + 1
                val canary = if (tick == 32) 0L else id
                if (tick == 32) buffer.fill(PAD)
                history.repaint(id, canary, dirty, W, H)
                draw(buffer, translucent, dirty, src, layers, firstOpaque)
                history.drawn(id, id)
                val expected = IntArray(STRIDE * H) { PAD }
                draw(expected, translucent, full, src, layers, firstOpaque)
                assertArrayEquals("translucent=$translucent firstOpaque=$firstOpaque tick=$tick", expected, buffer)
            }
        }
    }

    @Test fun twoDisjointClipRectsLeaveTheGapAndRowPaddingUntouched() {
        val pixels = IntArray(STRIDE * H) { PAD }
        val dirty = DamageRegion().apply {
            add(0, 0, 2, 3)
            add(W - 2, H - 3, W, H)
        }
        val source = intArrayOf(0xFF020304.toInt())
        draw(pixels, false, dirty, source, intArrayOf(0, 1, 1, 0, 0, W, H, 1), firstOpaque = true)
        for (y in 0 until H) for (x in 0 until STRIDE) {
            val inDamage = (x < 2 && y < 3) || (x in W - 2 until W && y >= H - 3)
            assertEquals(if (inDamage) source[0] else PAD, pixels[y * STRIDE + x])
        }
    }

    @Test fun opaqueScaledBlitsMatchNearestNeighbourAcrossClippedRowsAndPadding() {
        val random = Random(17429)
        repeat(250) { tick ->
            val sw = 1 + random.nextInt(W * 2)
            val sh = 1 + random.nextInt(H * 2)
            val dw = if (tick % 3 == 0) sw else 1 + random.nextInt(W * 2)
            val dh = if (tick % 4 == 0) sh else 1 + random.nextInt(H * 2)
            val dx = random.nextInt(W) - W / 2
            val dy = random.nextInt(H) - H / 2
            val source = IntArray(sw * sh) { random.nextInt() or 0xFF000000.toInt() }
            val pixels = IntArray(STRIDE * H) { PAD }
            val full = DamageRegion().apply {
                add(0, 0, W, H / 2)
                add(1, H / 2 + 1, W - 1, H)
            }
            draw(pixels, true, full, source, intArrayOf(0, sw, sh, dx, dy, dw, dh, 1), firstOpaque = true)
            val sx = (sw.toLong() shl 16) / dw
            val sy = (sh.toLong() shl 16) / dh
            for (y in 0 until H) for (x in 0 until STRIDE) {
                val damaged = (x < W && y < H / 2) || (x in 1 until W - 1 && y > H / 2)
                val covered = x in dx until dx + dw && y in dy until dy + dh
                if (!damaged) {
                    assertEquals("padding/gap tick=$tick x=$x y=$y", PAD, pixels[y * STRIDE + x])
                } else if (covered) {
                    val srcX = (((x - dx) * sx) shr 16).toInt()
                    val srcY = (((y - dy) * sy) shr 16).toInt()
                    assertEquals("sample tick=$tick x=$x y=$y", source[srcY * sw + srcX], pixels[y * STRIDE + x])
                }
            }
        }
    }

    @Test fun firstTransparentLayerReplacesClearedPixelsExactly() {
        val random = Random(33419)
        repeat(1200) { tick ->
            val sw = 1 + random.nextInt(W * 2)
            val sh = 1 + random.nextInt(H * 2)
            val dw = if (tick % 3 == 0) sw else 1 + random.nextInt(W * 2)
            val dh = if (tick % 4 == 0) sh else 1 + random.nextInt(H * 2)
            val dx = random.nextInt(W) - W / 2
            val dy = random.nextInt(H) - H / 2
            val pw = 10
            val ph = 12
            val firstOpaque = tick % 7 == 0
            val source = IntArray(sw * sh + pw * ph) { i ->
                when (i % 7) {
                    0 -> random.nextInt() and 0x00FFFFFF
                    1 -> random.nextInt() or 0xFF000000.toInt()
                    else -> random.nextInt()
                }
            }
            val layers = intArrayOf(
                0, sw, sh, dx, dy, dw, dh, if (firstOpaque) 1 else 0,
                sw * sh, pw, ph, dx + 10, dy - 3, 17, 29, 0,
            )
            val damage = DamageRegion().apply {
                repeat(if (tick % 5 == 0) 20 else 3) {
                    val x = random.nextInt(W)
                    val y = random.nextInt(H)
                    add(x, y, minOf(W, x + 1 + random.nextInt(W)), minOf(H, y + 1 + random.nextInt(H)))
                }
            }
            val dirty = damage.rects.copyOf(damage.count * 4)
            val fills = IntArray(damage.count * 16)
            var n = 0
            for (i in 0 until damage.count) {
                n += uncovered(damage.rects, dx, dy, dx + dw, dy + dh, fills, i, n)
            }
            val old = IntArray(STRIDE * H) { random.nextInt() }
            val new = old.copyOf()
            val before = old.copyOf()
            val bg = if (tick % 11 == 0) 0x50102342 else 0
            val translucent = tick % 13 != 0
            val replace = translucent && bg == 0
            val oldFills = if (firstOpaque) fills.copyOf(n * 4) else dirty
            val newFills = if (replace || firstOpaque) fills.copyOf(n * 4) else dirty
            render(old, W, H, STRIDE, translucent, bg, dirty, oldFills, layers, source, false)
            render(new, W, H, STRIDE, translucent, bg, dirty, newFills, layers, source, replace)
            assertArrayEquals("tick=$tick translucent=$translucent bg=$bg", old, new)
            for (y in 0 until H) for (x in W until STRIDE) {
                assertEquals(before[y * STRIDE + x], new[y * STRIDE + x])
            }
        }
    }

    private companion object {
        const val W = 61
        const val H = 41
        const val STRIDE = W + 7
        const val PAD = 0x5A5A5A5A
    }
}
