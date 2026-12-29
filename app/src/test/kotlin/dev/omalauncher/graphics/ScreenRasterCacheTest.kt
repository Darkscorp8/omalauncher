package dev.omalauncher.graphics

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ScreenRasterCacheTest {
    private class Raster(val side: Int, val revision: Int) {
        var discarded = false
    }

    private fun barrier(latch: CountDownLatch) {
        check(latch.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun liveBorrowersReuseExactKeyAndSide() = runBlocking {
        val decodes = AtomicInteger()
        val cache = ScreenRasterCache(
            probe = { 17 },
            decode = { _, revision, side -> decodes.incrementAndGet(); Raster(side, revision) },
            usable = { !it.discarded },
            discard = { it.discarded = true },
        )
        val file = File("background.png")
        val first = cache.get(file, 1080)!!
        repeat(5) { assertSame(first, cache.get(file.absoluteFile, 1080)) }
        val bigger = cache.get(file, 1440)!!
        val different = cache.get(File("another.png"), 1080)!!
        assertNotSame(first, bigger)
        assertNotSame(first, different)
        assertEquals(1440, bigger.side)
        assertEquals(3, decodes.get())
        assertEquals(0, cache.trackedSlots())
    }

    @Test
    fun simultaneousSameKeyDecodesOnce() = runBlocking {
        val decodes = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cache = ScreenRasterCache(
            probe = { 17 },
            decode = { _, revision, side ->
                decodes.incrementAndGet()
                started.countDown()
                barrier(release)
                Raster(side, revision)
            },
            usable = { !it.discarded },
            discard = { it.discarded = true },
        )
        val requests = (1..12).map { async(Dispatchers.IO) { cache.get(File("same"), 1080) } }
        withContext(Dispatchers.IO) { barrier(started) }
        release.countDown()
        val values = withTimeout(5000) { requests.awaitAll() }
        assertTrue(values.all { it != null && it === values.first() })
        assertEquals(1, decodes.get())
        assertEquals(0, cache.trackedSlots())
    }

    @Test
    fun revisionAndReadPermissionRecheckedWithoutRecyclingHeldRaster() = runBlocking {
        var revision: Int? = 1
        var decodes = 0
        val cache = ScreenRasterCache(
            probe = { revision },
            decode = { _, r, side -> decodes++; Raster(side, r) },
            usable = { !it.discarded },
            discard = { it.discarded = true },
        )
        val file = File("background")
        val old = cache.get(file, 1080)!!
        revision = 2
        val new = cache.get(file, 1080)!!
        assertEquals(2, new.revision)
        assertNotSame(old, new)
        assertFalse(old.discarded)
        revision = null
        assertNull(cache.get(file, 1080))
        assertEquals(0, cache.trackedEntries())
        assertFalse(new.discarded)
        revision = 2
        assertNotSame(new, cache.get(file, 1080))
        assertEquals(3, decodes)
    }

    @Test
    fun staleUnpublishedRasterDiscardedAndFailedDecodeCanRetry() = runBlocking {
        var revision = 1
        var attempts = 0
        val made = mutableListOf<Raster>()
        val cache = ScreenRasterCache(
            probe = { revision },
            decode = { _, r, side ->
                attempts++
                if (attempts == 2) null
                else Raster(side, r).also { made += it; if (attempts == 1) revision++ }
            },
            usable = { !it.discarded },
            discard = { it.discarded = true },
        )
        val file = File("background")
        assertNull(cache.get(file, 1080))
        assertTrue(made.single().discarded)
        assertEquals(0, cache.trackedEntries())
        assertNull(cache.get(file, 1080))
        val current = cache.get(file, 1080)
        assertSame(made.last(), current)
        assertEquals(2, current!!.revision)
        assertFalse(current.discarded)
        assertEquals(3, attempts)
    }

    @Test
    fun cancelledUnpublishedDecodeIsDiscardedAndSlotReleased() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val decodes = AtomicInteger()
        val discarded = AtomicInteger()
        val cache = ScreenRasterCache(
            probe = { 1 },
            decode = { _, revision, side ->
                if (decodes.incrementAndGet() == 1) {
                    started.countDown()
                    barrier(release)
                }
                Raster(side, revision)
            },
            usable = { !it.discarded },
            discard = { it.discarded = true; discarded.incrementAndGet() },
        )
        val job = launch(Dispatchers.IO) { cache.get(File("wallpaper"), 1080) }
        withContext(Dispatchers.IO) { barrier(started) }
        job.cancel()
        release.countDown()
        job.join()
        assertEquals(1, discarded.get())
        assertEquals(0, cache.trackedEntries())
        assertEquals(0, cache.trackedSlots())
        assertFalse(cache.get(File("wallpaper"), 1080)!!.discarded)
        assertEquals(2, decodes.get())
    }

    @Test
    fun cancellationOfWaitingBorrowerDoesNotDestroyCurrentOwners() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val decodes = AtomicInteger()
        val cache = ScreenRasterCache(
            probe = { 1 },
            decode = { _, revision, side ->
                decodes.incrementAndGet()
                started.countDown()
                barrier(release)
                Raster(side, revision)
            },
            usable = { !it.discarded },
            discard = { it.discarded = true },
        )
        val file = File("wallpaper")
        val first = async(Dispatchers.IO) { cache.get(file, 1080) }
        withContext(Dispatchers.IO) { barrier(started) }
        val cancelled = launch(Dispatchers.IO, start = CoroutineStart.UNDISPATCHED) { cache.get(file, 1080) }
        cancelled.cancelAndJoin()
        release.countDown()
        val live = first.await()!!
        assertSame(live, cache.get(file, 1080))
        assertFalse(live.discarded)
        assertEquals(1, decodes.get())
        assertEquals(0, cache.trackedSlots())
    }

    @Test
    fun indexHasEntryLimitButCannotRecycleHeldRaster() = runBlocking {
        val cache = ScreenRasterCache(
            probe = { 1 },
            decode = { _, revision, side -> Raster(side, revision) },
            usable = { !it.discarded },
            discard = { it.discarded = true },
            maxEntries = 2,
        )
        val first = cache.get(File("a"), 1000)!!
        val second = cache.get(File("b"), 1000)!!
        assertSame(first, cache.get(File("a"), 1000))
        val third = cache.get(File("c"), 1000)!!
        assertEquals(2, cache.trackedEntries())
        assertSame(first, cache.get(File("a"), 1000))
        assertNotSame(second, cache.get(File("b"), 1000))
        assertFalse(listOf(first, second, third).any { it.discarded })
    }

    @Test
    fun unusablePublishedRasterIsNeverReusedOrRecycledByCache() = runBlocking {
        var discards = 0
        val cache = ScreenRasterCache(
            probe = { 1 },
            decode = { _, revision, side -> Raster(side, revision) },
            usable = { !it.discarded },
            discard = { it.discarded = true; discards++ },
        )
        val file = File("a")
        val old = cache.get(file, 1000)!!
        old.discarded = true
        assertNotSame(old, cache.get(file, 1000))
        assertEquals(0, discards)
    }

    @Test
    fun differentKeysBoundSimultaneousDecodes() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val started = CountDownLatch(2)
        val release = CountDownLatch(1)
        val cache = ScreenRasterCache(
            probe = { 1 },
            decode = { _, revision, side ->
                val now = active.incrementAndGet()
                peak.updateAndGet { maxOf(now, it) }
                started.countDown()
                barrier(release)
                active.decrementAndGet()
                Raster(side, revision)
            },
            usable = { !it.discarded },
            discard = { it.discarded = true },
        )
        val requests = (0..8).map { async(Dispatchers.IO) { cache.get(File("wallpaper-$it"), 1200) } }
        withContext(Dispatchers.IO) { barrier(started) }
        assertEquals(2, active.get())
        release.countDown()
        assertTrue(requests.awaitAll().all { it != null })
        assertEquals(2, peak.get())
        assertEquals(0, cache.trackedSlots())
    }
}
