package dev.omalauncher.system

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BlockingIoTest {
    @Test fun returnsTheBlocksValueWhenNothingCancelsIt() =
        runBlocking {
            var aborts = 0
            val value = withTimeout(TEST_MS) { blockingIo(abort = { aborts++ }) { 42 } }
            assertEquals(42, value)
            assertEquals(0, aborts)
        }

    @Test fun cancellingAbortsTheBlockAndTheCallerSeesACancellation() =
        runBlocking {
            withTimeout(TEST_MS) {
                val entered = CompletableDeferred<Unit>()
                val released = CountDownLatch(1)
                val job =
                    launch {
                        blockingIo(abort = { released.countDown() }) {
                            entered.complete(Unit)
                            check(released.await(5, TimeUnit.SECONDS)) { "the block was never aborted" }
                            throw IOException("connection closed")
                        }
                    }
                entered.await()
                job.cancel()
                job.join()
                assertTrue(job.isCancelled)
                assertEquals(0L, released.count)
            }
        }

    @Test fun aFailureWithoutCancellationStaysAFailure() =
        runBlocking {
            var aborts = 0
            val failure =
                try {
                    withTimeout(TEST_MS) { blockingIo(abort = { aborts++ }) { throw IOException("unreachable") } }
                    fail("the block should have failed")
                    null
                } catch (e: IOException) {
                    e
                }
            assertEquals("unreachable", failure?.message)
            assertEquals(0, aborts)
        }

    private companion object {
        const val TEST_MS = 10_000L
    }
}
