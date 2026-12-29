package dev.omalauncher.widgets

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class RemoteFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private val url = "https://x.test/file"
    private var wall = System.currentTimeMillis()
    private val monotonic = AtomicLong(0)
    private val calls = AtomicInteger(0)

    private fun files(fetch: suspend (String) -> ByteArray?) =
        RemoteFiles(
            dir = folder.root.resolve("owl-files"),
            wallMillis = { wall },
            monotonicMillis = { monotonic.get() },
            fetch = fetch,
        )

    @Test fun aCancelledDownloadIsFetchedAgainInsteadOfBackingOff() =
        runBlocking {
            withTimeout(TEST_MS) {
                val started = CompletableDeferred<Unit>()
                val files =
                    files {
                        if (calls.incrementAndGet() == 1) {
                            started.complete(Unit)
                            CompletableDeferred<ByteArray?>().await()
                        } else {
                            "data".toByteArray()
                        }
                    }
                val caller = launch { files.get(url) }
                started.await()
                caller.cancelAndJoin()
                assertEquals("data", files.get(url)?.readText())
                assertEquals(2, calls.get())
            }
        }

    @Test fun aDownloadThatFinishesAfterItsCallerLeftIsDiscarded() =
        runBlocking {
            withTimeout(TEST_MS) {
                lateinit var caller: Job
                val files =
                    files {
                        if (calls.incrementAndGet() == 1) {
                            caller.cancel()
                            null
                        } else {
                            "data".toByteArray()
                        }
                    }
                caller = launch { files.get(url) }
                caller.join()
                assertEquals("data", files.get(url)?.readText())
                assertEquals(2, calls.get())
            }
        }

    @Test fun aFailedDownloadWaitsForTheRetryWindowBeforeItIsTriedAgain() =
        runBlocking {
            withTimeout(TEST_MS) {
                val files = files { if (calls.incrementAndGet() == 1) null else "data".toByteArray() }
                assertNull(files.get(url))
                monotonic.set(RETRY_MS - 1)
                assertNull(files.get(url))
                assertEquals(1, calls.get())
                monotonic.set(RETRY_MS)
                assertEquals("data", files.get(url)?.readText())
                assertEquals(2, calls.get())
            }
        }

    @Test fun aFreshFileIsServedWithoutFetchingAndAStaleOneIsFetchedAgain() =
        runBlocking {
            withTimeout(TEST_MS) {
                val files = files { calls.incrementAndGet(); "data".toByteArray() }
                assertEquals("data", files.get(url)?.readText())
                assertEquals("data", files.get(url)?.readText())
                assertEquals(1, calls.get())
                wall = System.currentTimeMillis() + FRESH_MS
                assertEquals("data", files.get(url)?.readText())
                assertEquals(2, calls.get())
            }
        }

    @Test fun underBudgetWritesDoNotWalkTheGrowingCacheTreeAgain() = runBlocking {
        val files = files { "bytes".toByteArray() }
        repeat(100) { assertTrue(files.get("https://x.test/$it", "scope-${it % 7}")?.isFile == true) }
        val result = files.stats()
        assertEquals(1L, result.scans)
        assertEquals(1L, result.inspectedFiles)
        assertEquals(100, result.entries)
        assertEquals(500L, result.bytes)
        assertEquals(0, result.locks)
        assertEquals(0, result.scopes)
        files.invalidate("scope-0")
        assertEquals(85, files.stats().entries)
        assertEquals(425L, files.stats().bytes)
        assertFalse(folder.root.resolve("owl-files/scope-0").exists())
    }

    @Test fun pressureReconcilesCacheDeletionsBeforeEvictingAnExistingFile() = runBlocking {
        val files = RemoteFiles(folder.root.resolve("owl-files"), { wall }, { monotonic.get() }, cacheBytes = 9) {
            "abc".toByteArray()
        }
        val a = files.get("https://x.test/a")!!
        val b = files.get("https://x.test/b")!!
        val c = files.get("https://x.test/c")!!
        assertTrue(b.delete())
        val d = files.get("https://x.test/d")!!
        assertTrue(a.isFile)
        assertTrue(c.isFile)
        assertTrue(d.isFile)
        assertEquals(2L, files.stats().scans)
        assertEquals(9L, files.stats().bytes)
        assertEquals(3, files.stats().entries)
    }

    @Test fun pressureEvictsOldestActualFilesAcrossScopesAndTracksReplacementBytes() = runBlocking {
        var payload = "abcd"
        val files = RemoteFiles(folder.root.resolve("owl-files"), { wall }, { monotonic.get() }, cacheBytes = 9) {
            payload.toByteArray()
        }
        val a = files.get("https://x.test/a", "a")!!
        val b = files.get("https://x.test/b", "b")!!
        assertTrue(a.setLastModified(1L))
        assertTrue(b.setLastModified(2L))
        val c = files.get("https://x.test/c", "c")!!
        assertFalse(a.exists())
        assertTrue(b.isFile)
        assertTrue(c.isFile)
        assertEquals(8L, files.stats().bytes)
        payload = "z"
        assertTrue(b.setLastModified(1L))
        val replacement = files.get("https://x.test/b", "b")!!
        assertEquals(b, replacement)
        assertEquals("z", replacement.readText())
        assertTrue(c.isFile)
        assertEquals(5L, files.stats().bytes)
        assertEquals(2, files.stats().entries)
    }

    @Test fun zeroLengthResourcesAndFailedUrlsAreBoundedSeparately() = runBlocking {
        val files = RemoteFiles(folder.root.resolve("owl-files"), { wall }, { monotonic.get() }, cacheEntries = 3, failureEntries = 4) {
            if (it.contains("miss")) { calls.incrementAndGet(); null } else ByteArray(0)
        }
        repeat(12) { files.get("https://x.test/empty$it") }
        assertEquals(3, files.stats().entries)
        assertEquals(0L, files.stats().bytes)
        repeat(12) { assertNull(files.get("https://x.test/miss$it")) }
        assertEquals(4, files.stats().failures)
        assertEquals(0, files.stats().locks)
        assertEquals(0, files.stats().scopes)
        assertNull(files.get("https://x.test/miss11"))
        assertEquals(12, calls.get())
        assertNull(files.get("https://x.test/miss0"))
        assertEquals(13, calls.get())
        files.invalidate("shared")
        assertEquals(0, files.stats().failures)
        assertEquals(0, files.stats().entries)
    }

    @Test fun invalidationFencesACompletingFetchAndItsQueuedPeerEvenAfterRegrant() = runBlocking {
        withTimeout(TEST_MS) {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val files = files {
                if (calls.incrementAndGet() == 1) {
                    started.complete(Unit)
                    finish.await()
                    "stale".toByteArray()
                } else {
                    "fresh".toByteArray()
                }
            }
            val original = async { files.get(url, "one") }
            started.await()
            val peer = async(start = CoroutineStart.UNDISPATCHED) { files.get(url, "one") }
            assertEquals(1, files.stats().locks)
            files.invalidate("one")
            val fresh = files.get(url, "one")!!
            assertEquals("fresh", fresh.readText())
            finish.complete(Unit)
            assertNull(original.await())
            assertNull(peer.await())
            assertEquals("fresh", fresh.readText())
            assertEquals(2, calls.get())
            assertEquals(0, files.stats().locks)
            assertEquals(0, files.stats().scopes)
            assertEquals(listOf(fresh), fresh.parentFile.listFiles()!!.toList())
        }
    }

    @Test fun permissionIsCheckedOnAdmissionAndAfterFetchBeforePublication() = runBlocking {
        withTimeout(TEST_MS) {
            val allowed = AtomicBoolean(false)
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val files = files {
                calls.incrementAndGet()
                started.complete(Unit)
                finish.await()
                "data".toByteArray()
            }
            assertNull(files.get(url, "one", allowed::get))
            assertEquals(0, calls.get())
            allowed.set(true)
            val original = async { files.get(url, "one", allowed::get) }
            started.await()
            allowed.set(false)
            finish.complete(Unit)
            assertNull(original.await())
            assertFalse(folder.root.resolve("owl-files/one").exists())
            assertEquals(0, files.stats().locks)
            assertEquals(0, files.stats().failures)
            allowed.set(true)
            val fresh = files.get(url, "one", allowed::get)!!
            allowed.set(false)
            assertNull(files.get(url, "one", allowed::get))
            assertEquals(2, calls.get())
            assertTrue(fresh.isFile)
            files.invalidate("one")
            assertFalse(fresh.exists())
        }
    }

    @Test fun sameScopeConcurrentReadersShareFetchWhileOtherScopesRemainSeparate() = runBlocking {
        withTimeout(TEST_MS) {
            val started = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            val files = files {
                if (calls.incrementAndGet() == 1) {
                    started.complete(Unit)
                    finish.await()
                    "first".toByteArray()
                } else "second".toByteArray()
            }
            val original = async { files.get(url, "first") }
            started.await()
            val peer = async(start = CoroutineStart.UNDISPATCHED) { files.get(url, "first") }
            val other = files.get(url, "second")!!
            assertEquals("second", other.readText())
            finish.complete(Unit)
            assertEquals(original.await(), peer.await())
            assertEquals(2, calls.get())
            assertEquals(0, files.stats().locks)
            assertEquals(0, files.stats().scopes)
            assertEquals(2, files.stats().entries)
            files.invalidate("first")
            assertTrue(other.isFile)
        }
    }

    @Test fun failedAtomicReplacementLeavesNoTemporaryFilesAndDoesNotBlockRetry() = runBlocking {
        val dir = folder.root.resolve("owl-files")
        val kept = File(File(dir, "one"), dev.omalauncher.widgets.lang.sha256Hex(url.toByteArray()))
        assertTrue(kept.mkdirs())
        val occupant = File(kept, "child").apply { writeText("preserve") }
        val files = RemoteFiles(dir, { wall }, { monotonic.get() }) {
            calls.incrementAndGet()
            "bytes".toByteArray()
        }
        assertNull(files.get(url, "one"))
        assertEquals("preserve", occupant.readText())
        assertEquals(listOf(kept), kept.parentFile.listFiles()!!.toList())
        assertTrue(kept.deleteRecursively())
        assertEquals("bytes", files.get(url, "one")?.readText())
        assertEquals(2, calls.get())
    }

    private companion object {
        const val TEST_MS = 10_000L
        const val RETRY_MS = 60_000L
        const val FRESH_MS = 24 * 3600_000L
    }
}
