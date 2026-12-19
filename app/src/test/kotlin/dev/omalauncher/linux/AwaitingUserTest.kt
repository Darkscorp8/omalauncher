package dev.omalauncher.linux

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.io.path.createTempDirectory

class AwaitingUserTest {
    private val inbox: File = createTempDirectory("awaiting").toFile()

    @After fun tearDown() {
        inbox.deleteRecursively()
    }

    @Test fun theMarkerIsStampedWhileWaitingAndRemovedAfterwards() =
        runBlocking {
            val answer = CompletableDeferred<Boolean>()
            val marker = File(inbox, "r1.wait")
            val waiting = async { awaitingUser(inbox, "r1", { false }) { answer.await() } }
            withTimeout(5_000) { while (!marker.exists()) delay(10) }
            val stamp = marker.readText().trim().toLong()
            assertTrue(System.currentTimeMillis() - stamp < 5_000)
            assertFalse(waiting.isCompleted)
            answer.complete(true)
            assertEquals(true, waiting.await())
            assertFalse(marker.exists())
        }

    @Test fun theMarkerIsRemovedWhenTheWaitIsCancelled() =
        runBlocking {
            val marker = File(inbox, "r2.wait")
            val waiting = launch { awaitingUser(inbox, "r2", { false }) { awaitCancellation() } }
            withTimeout(5_000) { while (!marker.exists()) delay(10) }
            waiting.cancelAndJoin()
            assertFalse(marker.exists())
        }

    @Test fun aWaitEndsWithoutAnAnswerWhenTheRequestIsWithdrawn() =
        runBlocking {
            val gone = AtomicBoolean(false)
            val cancelled = AtomicBoolean(false)
            val marker = File(inbox, "r3.wait")
            val waiting =
                async {
                    awaitingUser(inbox, "r3", { gone.get() }) {
                        try {
                            awaitCancellation()
                        } finally {
                            cancelled.set(true)
                        }
                    }
                }
            withTimeout(5_000) { while (!marker.exists()) delay(10) }
            gone.set(true)
            assertNull(withTimeout(5_000) { waiting.await() })
            assertTrue(cancelled.get())
            assertFalse(marker.exists())
        }

    @Test fun aRequestAlreadyWithdrawnEndsAtOnce() =
        runBlocking {
            assertNull(awaitingUser(inbox, "r4", { true }) { awaitCancellation() })
            assertFalse(File(inbox, "r4.wait").exists())
        }
}
