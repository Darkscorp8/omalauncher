package dev.omalauncher.graphics

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThumbnailCacheTest {
    @get:Rule val temp = TemporaryFolder()

    private fun stamp(file: File): ImageFileRevision? =
        runCatching {
            val v = Files.readAttributes(file.toPath(), "unix:dev,ino,size,ctime,lastModifiedTime,isRegularFile")
            if (v["isRegularFile"] != true) return null
            val changed = (v.getValue("ctime") as FileTime).toInstant()
            val modified = (v.getValue("lastModifiedTime") as FileTime).toInstant()
            ImageFileRevision(
                (v.getValue("dev") as Number).toLong(),
                (v.getValue("ino") as Number).toLong(),
                (v.getValue("size") as Number).toLong(),
                changed.epochSecond, changed.nano.toLong(), modified.epochSecond, modified.nano.toLong(),
            )
        }.getOrNull()

    private fun file(name: String, contents: String = name) = File(temp.root, name).apply { writeText(contents) }

    @Test
    fun concurrentSamePathAndWidthShareOneDecodeEvenWithDistinctAliases() = runBlocking {
        val file = file("preview")
        val calls = AtomicInteger()
        val decoded = Any()
        val cache = ThumbnailCache(
            probe = ::stamp,
            decode = { _: File, _: ImageFileRevision, _: Int ->
                calls.incrementAndGet()
                Thread.sleep(40)
                ThumbnailPayload(decoded, 8)
            },
        )
        val results = List(32) { n -> async(Dispatchers.IO) { cache.load("alias$n", file, 400) } }.awaitAll()
        assertTrue(results.all { it === decoded })
        assertEquals(1, calls.get())
        assertEquals(8L, cache.retainedBytes())
        assertEquals(1, cache.retainedEntries())
        assertEquals(0, cache.trackedSlots())
        assertTrue((0 until 32).all { cache.cached("alias$it", 400) === decoded })
    }

    @Test
    fun workIsBoundedAcrossDistinctFiles() = runBlocking {
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val cache = ThumbnailCache(
            probe = ::stamp,
            decode = { file: File, _: ImageFileRevision, _: Int ->
                val n = active.incrementAndGet()
                peak.updateAndGet { old -> maxOf(n, old) }
                try {
                    Thread.sleep(20)
                    ThumbnailPayload(file.readText(), 4)
                } finally {
                    active.decrementAndGet()
                }
            },
            maxDecodes = 2,
        )
        val files = List(20) { file("img$it") }
        val results = files.map { file -> async(Dispatchers.IO) { cache.load(file.name, file, 400) } }.awaitAll()
        assertEquals(files.map { it.name }, results)
        assertEquals(2, peak.get())
        assertEquals(0, cache.trackedSlots())
    }

    @Test
    fun replacementWithRestoredMtimeInvalidatesAndWidthsStaySeparate() = runBlocking {
        val file = file("preview", "first")
        val decodes = AtomicInteger()
        val cache = ThumbnailCache(
            probe = ::stamp,
            decode = { f: File, _: ImageFileRevision, width: Int ->
                decodes.incrementAndGet()
                ThumbnailPayload("${f.readText()}:$width", 4)
            },
        )
        assertEquals("first:200", cache.load("x", file, 200))
        assertEquals("first:400", cache.load("x", file, 400))
        assertEquals("first:200", cache.load("x", file, 200))
        val mtime = Files.getLastModifiedTime(file.toPath())
        val other = file("tmp", "other")
        Files.setLastModifiedTime(other.toPath(), mtime)
        Files.move(other.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        assertEquals(mtime, Files.getLastModifiedTime(file.toPath()))
        assertEquals("other:200", cache.load("x", file, 200))
        assertEquals("other:400", cache.load("x", file, 400))
        assertEquals(4, decodes.get())
    }

    @Test
    fun missingOrUnreadableRevisionDoesNotReturnStaleBitmap() = runBlocking {
        val file = file("preview")
        var allowed = true
        val cache = ThumbnailCache(
            probe = { f -> if (allowed) stamp(f) else null },
            decode = { f: File, _: ImageFileRevision, _: Int -> ThumbnailPayload(f.readText(), 4) },
        )
        assertEquals("preview", cache.load("x", file, 200))
        allowed = false
        assertNull(cache.load("x", file, 200))
        assertNull(cache.cached("x", 200))
        allowed = true
        assertEquals("preview", cache.load("x", file, 200))
        file.delete()
        assertNull(cache.load("x", file, 200))
        assertEquals(0, cache.retainedEntries())
        assertEquals(0L, cache.retainedBytes())
    }

    @Test
    fun staleDecodeIsDiscardedAndNeverPublished() = runBlocking {
        val file = file("preview", "first")
        val disposed = ArrayList<String>()
        var edit = true
        val cache = ThumbnailCache(
            probe = ::stamp,
            decode = { f: File, _: ImageFileRevision, _: Int ->
                ThumbnailPayload(f.readText(), 4).also {
                    if (edit) {
                        edit = false
                        Files.move(file("tmp", "other").toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                }
            },
            discard = { disposed.add(it) },
        )
        assertNull(cache.load("x", file, 200))
        assertEquals(listOf("first"), disposed)
        assertNull(cache.cached("x", 200))
        assertEquals("other", cache.load("x", file, 200))
        assertEquals(listOf("first"), disposed)
    }

    @Test
    fun byteAndEntryBoundsEvictLruWithoutRecyclingPreviouslyDeliveredImages() = runBlocking {
        val disposed = ArrayList<String>()
        val cache = ThumbnailCache(
            probe = ::stamp,
            decode = { f: File, _: ImageFileRevision, _: Int -> ThumbnailPayload(f.name, 6) },
            discard = { disposed.add(it) },
            maxBytes = 12,
            maxEntries = 2,
            maxAliases = 2,
        )
        val a = file("a")
        val b = file("b")
        val c = file("c")
        assertEquals("a", cache.load("a", a, 200))
        assertEquals("b", cache.load("b", b, 200))
        assertEquals("a", cache.cached("a", 200))
        assertEquals("c", cache.load("c", c, 200))
        assertNull(cache.cached("b", 200))
        assertEquals("a", cache.cached("a", 200))
        assertEquals(12L, cache.retainedBytes())
        assertEquals(2, cache.retainedEntries())
        assertTrue(disposed.isEmpty())
        assertEquals("b", cache.load("b", b, 200))
        assertEquals(0, cache.trackedSlots())
    }

    @Test
    fun anOlderPathCannotOverwriteNewAliasEvenIfItsDecodeFinishesLater() = runBlocking {
        val a = file("a")
        val b = file("b")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cache = ThumbnailCache(
            probe = ::stamp,
            decode = { f: File, _: ImageFileRevision, _: Int ->
                if (f.name == "a") {
                    entered.countDown()
                    assertTrue(release.await(5, TimeUnit.SECONDS))
                }
                ThumbnailPayload(f.name, 8)
            },
        )
        val old = async(Dispatchers.IO) { cache.load("x", a, 300) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        assertEquals("b", cache.load("x", b, 300))
        release.countDown()
        assertEquals("a", old.await())
        assertEquals("b", cache.cached("x", 300))
    }

    @Test
    fun cancellingWaiterDoesNotLeakSlotOrCancelOwner() = runBlocking {
        val a = file("a")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger()
        val cache = ThumbnailCache(
            probe = ::stamp,
            decode = { f: File, _: ImageFileRevision, _: Int ->
                calls.incrementAndGet()
                entered.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                ThumbnailPayload(f.name, 4)
            },
        )
        val active = async(Dispatchers.IO) { cache.load("x", a, 400) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val waiting = async(Dispatchers.IO) { cache.load("y", a, 400) }
        delay(30)
        waiting.cancelAndJoin()
        release.countDown()
        assertEquals("a", active.await())
        assertEquals("a", cache.load("z", a, 400))
        assertEquals(1, calls.get())
        assertEquals(0, cache.trackedSlots())
    }

    @Test
    fun thumbnailSamplingMatchesExistingNormalWidthTargetsAndCapsTallImages() {
        val limit = 4L * 1024 * 1024
        for (width in listOf(200, 400, 480)) {
            for (size in listOf(Dimensions(1200, 700), Dimensions(1920, 1080), Dimensions(1024, 1600), Dimensions(40, 40))) {
                val old = sampleSize(size, width, 0)
                assertEquals(old, thumbnailSample(size, width, limit))
                val expectedW = (size.width + old - 1) / old
                val expectedH = (size.height + old - 1) / old
                assertTrue(4L * expectedW * expectedH <= limit)
            }
        }
        val tall = Dimensions(480, 40_000)
        val sample = requireNotNull(thumbnailSample(tall, 480, limit))
        assertTrue(sample > 1)
        assertTrue(4L * ((tall.width + sample - 1) / sample) * ((tall.height + sample - 1) / sample) <= limit)
        val extreme = Dimensions(Int.MAX_VALUE, Int.MAX_VALUE)
        val s = requireNotNull(thumbnailSample(extreme, 480, limit))
        assertTrue(4L * ((extreme.width.toLong() + s - 1) / s) * ((extreme.height.toLong() + s - 1) / s) <= limit)
        assertNull(thumbnailSample(Dimensions(0, 10), 480, limit))
    }
}
