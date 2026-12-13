package dev.omalauncher.widgets

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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

    private companion object {
        const val TEST_MS = 10_000L
        const val RETRY_MS = 60_000L
        const val FRESH_MS = 24 * 3600_000L
    }
}
