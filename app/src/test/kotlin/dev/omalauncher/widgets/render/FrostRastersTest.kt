package dev.omalauncher.widgets.render

import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class FrostRastersTest {
    private fun pixels(w: Int = 12, h: Int = 17): FrostPixels {
        val random = Random(123)
        return FrostPixels(w, h, IntArray(w * h) { random.nextInt() })
    }

    private fun blur(value: FrostPixels, radius: Int): FrostValue<IntArray> {
        blurFrostPixels(value.pixels, value.width, value.height, radius)
        return FrostValue(value.pixels, value.bytes)
    }

    @Test
    fun manyRadiiDecodeBaseOnceAndKeepExactUnmodifiedSource() = runBlocking {
        val calls = AtomicInteger()
        val blurs = AtomicInteger()
        val base = pixels()
        val original = base.pixels.copyOf()
        val rasters = FrostRasters(
            decode = { _: String -> calls.incrementAndGet(); base },
            make = { value, radius -> blurs.incrementAndGet(); blur(value, radius) },
        )
        val radii = (1..24).toList() + (1..24)
        val output = radii.map { radius -> async(Dispatchers.Default) { rasters.get("same", radius) } }.awaitAll()
        output.forEachIndexed { i, actual ->
            val expected = original.copyOf()
            blurFrostPixels(expected, base.width, base.height, radii[i])
            assertArrayEquals(expected, actual)
        }
        assertEquals(1, calls.get())
        assertEquals(24, blurs.get())
        assertArrayEquals(original, base.pixels)
        assertEquals(base.bytes * 25, rasters.bytes())
        assertEquals(25, rasters.entries())
    }

    @Test
    fun eachExactSourceAndTargetHasItsOwnBase() = runBlocking {
        data class Key(val path: String, val revision: String, val side: Int)
        val calls = AtomicInteger()
        val rasters = FrostRasters(
            decode = { key: Key -> calls.incrementAndGet(); FrostPixels(key.side, 1, IntArray(key.side) { key.revision.hashCode() }) },
            make = ::blur,
        )
        val keys = listOf(Key("a", "1", 5), Key("a", "2", 5), Key("a", "2", 8), Key("b", "2", 8))
        for (key in keys) {
            assertEquals(key.side, rasters.get(key, 4)!!.size)
            assertEquals(key.side, rasters.get(key, 5)!!.size)
        }
        assertEquals(4, calls.get())
    }

    @Test
    fun limitsRetainWeightedLruAndDoNotRecyclePublishedValues() = runBlocking {
        val base = pixels()
        val discarded = AtomicInteger()
        val rasters = FrostRasters(
            decode = { _: String -> pixels() },
            make = ::blur,
            discard = { _: IntArray -> discarded.incrementAndGet() },
            baseEntries = 1,
            baseBytes = base.bytes,
            variantEntries = 2,
            variantBytes = 2 * base.bytes,
        )
        val a = rasters.get("a", 1)
        rasters.get("a", 2)
        assertSame(a, rasters.get("a", 1))
        rasters.get("b", 1)
        assertEquals(3, rasters.entries())
        assertEquals(3 * base.bytes, rasters.bytes())
        assertSame(a, rasters.get("a", 1))
        assertEquals(3 * base.bytes, rasters.trim())
        assertEquals(0L, rasters.bytes())
        assertEquals(0, rasters.entries())
        assertEquals(0, discarded.get())
        assertNotSame(a, rasters.get("a", 1))
    }

    @Test
    fun oversizedValuesStillRenderExactlyWithoutRetention() = runBlocking {
        val calls = AtomicInteger()
        val largest = pixels(16, 24)
        val rasters = FrostRasters(
            decode = { _: String -> calls.incrementAndGet(); pixels(16, 24) },
            make = ::blur,
            baseBytes = largest.bytes - 1,
            variantBytes = largest.bytes - 1,
        )
        val expected = blur(largest, 3).value
        repeat(2) { assertArrayEquals(expected, rasters.get("large", 3)) }
        assertEquals(2, calls.get())
        assertEquals(0L, rasters.bytes())
    }

    @Test
    fun trimWhileInFlightPreventsOldGenerationRepopulatingCache() = runBlocking {
        val calls = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val rasters = FrostRasters(
            decode = { _: String ->
                if (calls.incrementAndGet() == 1) {
                    entered.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                }
                pixels()
            },
            make = ::blur,
        )
        val job = async(Dispatchers.IO) { rasters.get("x", 3) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertEquals(0L, rasters.trim())
        release.countDown()
        assertNotNull(job.await())
        assertEquals(0L, rasters.bytes())
        assertNotNull(rasters.get("x", 3))
        assertEquals(2, calls.get())
        assertTrue(rasters.bytes() > 0)
    }

    @Test
    fun failedDecodeDoesNotPoisonFutureRequest() = runBlocking {
        val attempts = AtomicInteger()
        val rasters = FrostRasters(
            decode = { _: String -> if (attempts.incrementAndGet() == 1) null else pixels() },
            make = ::blur,
        )
        assertNull(rasters.get("x", 2))
        assertNotNull(rasters.get("x", 2))
        assertEquals(2, attempts.get())
    }

    @Test
    fun cancellingWaitingVariantDoesNotCancelSharedBase() = runBlocking {
        val calls = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val rasters = FrostRasters(
            decode = { _: String ->
                calls.incrementAndGet()
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                pixels()
            },
            make = ::blur,
        )
        val first = async(Dispatchers.IO) { rasters.get("x", 1) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val waiting = async(Dispatchers.IO) { rasters.get("x", 2) }
        delay(30)
        waiting.cancelAndJoin()
        release.countDown()
        assertNotNull(first.await())
        assertNotNull(rasters.get("x", 2))
        assertEquals(1, calls.get())
    }

    @Test
    fun activeWorkNeverExceedsWorkerLimit() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val rasters = FrostRasters(
            decode = { _: Int ->
                val count = active.incrementAndGet()
                peak.updateAndGet { old -> maxOf(count, old) }
                Thread.sleep(20)
                pixels()
            },
            make = { value, radius -> try { blur(value, radius) } finally { active.decrementAndGet() } },
            maxWorkers = 2,
        )
        val result = (1..20).map { n -> async(Dispatchers.IO) { rasters.get(n, 3) } }.awaitAll()
        assertTrue(result.all { it != null })
        assertEquals(2, peak.get())
        assertEquals(0, active.get())
    }

    @Test
    fun targetDimensionsMatchExistingFloatRoundingAndKeepLargeValidResults() {
        for (side in listOf(0, 1, 67, 135, 256, 512, 900)) {
            for ((w, h) in listOf(8000 to 4500, 1200 to 4000, 13 to 17, 10 to 100000)) {
                val factor = side.toFloat() / min(w, h)
                val expectedW = max(1, (w * factor).roundToInt())
                val expectedH = max(1, (h * factor).roundToInt())
                assertEquals((expectedW to expectedH).takeIf { expectedW.toLong() * expectedH <= Int.MAX_VALUE }, frostTarget(w, h, side))
            }
        }
        assertNull(frostTarget(0, 100, 100))
    }
}
