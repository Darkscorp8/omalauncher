package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FontRequestQueueTest {
    @Test fun reservesOnlyEightDistinctSourcesBeforeDispatchAndLimitsGlobalWork() = runTest {
        val entered = mutableListOf<String>()
        val completed = mutableListOf<String>()
        val releases = (0..7).associate { "$it" to CompletableDeferred<Unit>() }
        var warned = 0
        val queue = FontRequestQueue(
            work = FontWorkGate(2),
            maxSources = 8,
            load = { src -> entered += src; releases.getValue(src).await(); src },
            settled = { src, result -> completed += result.getOrThrow(); assertEquals(src, result.getOrThrow()) },
            exhausted = { warned++ },
        ).apply { scope = this@runTest }
        try {
            repeat(500) { queue.request("0") }
            for (i in 1..100) queue.request("$i")
            assertTrue(entered.isEmpty())
            runCurrent()
            assertEquals(listOf("0", "1"), entered)
            assertEquals(1, warned)
            for (i in 0..7) {
                releases.getValue("$i").complete(Unit)
                runCurrent()
            }
            assertEquals((0..7).map(Int::toString), entered)
            assertEquals(entered, completed)
            repeat(100) { queue.request("8"); queue.request("0") }
            runCurrent()
            assertEquals(1, warned)
            assertEquals(8, entered.size)
        } finally {
            queue.close()
            runCurrent()
        }
    }

    @Test fun invalidatingPendingSourceDiscardsOldResultEvenWhenWorkCannotStopImmediately() = runTest {
        val gate = FontWorkGate(1)
        val oldFinished = CompletableDeferred<Unit>()
        var starts = 0
        val completed = mutableListOf<String>()
        val queue = FontRequestQueue(
            work = gate,
            maxSources = 1,
            load = {
                starts++
                if (starts == 1) withContext(NonCancellable) { oldFinished.await() }
                "generation-$starts"
            },
            settled = { _, result -> completed += result.getOrThrow() },
            exhausted = { error("unexpected limit") },
        ).apply { scope = this@runTest }
        try {
            queue.request("https://font")
            runCurrent()
            assertEquals(1, starts)
            queue.invalidate { it.startsWith("https://") }
            queue.request("https://font")
            runCurrent()
            assertEquals(1, starts)
            assertTrue(completed.isEmpty())
            oldFinished.complete(Unit)
            runCurrent()
            assertEquals(2, starts)
            assertEquals(listOf("generation-2"), completed)
        } finally {
            queue.close()
            oldFinished.complete(Unit)
            runCurrent()
        }
    }

    @Test fun closingOwnerCancelsPendingWorkAndDoesNotAffectOtherOwner() = runTest {
        val gate = FontWorkGate(1)
        val started = mutableListOf<String>()
        val completed = mutableListOf<String>()
        val oldHold = CompletableDeferred<Unit>()
        val first = FontRequestQueue(
            work = gate,
            maxSources = 2,
            load = { src -> started += src; if (src == "a") oldHold.await(); src },
            settled = { _, result -> completed += result.getOrThrow() },
            exhausted = {},
        ).apply { scope = this@runTest }
        val second = FontRequestQueue(
            work = gate,
            maxSources = 2,
            load = { src -> started += src; src },
            settled = { _, result -> completed += result.getOrThrow() },
            exhausted = {},
        ).apply { scope = this@runTest }
        try {
            first.request("a")
            first.request("queued-old")
            second.request("new-owner")
            runCurrent()
            assertEquals(listOf("a"), started)
            first.close()
            runCurrent()
            assertEquals(listOf("a", "new-owner"), started)
            assertEquals(listOf("new-owner"), completed)
            first.request("never")
            runCurrent()
            assertEquals(2, started.size)
        } finally {
            first.close()
            second.close()
            oldHold.complete(Unit)
            runCurrent()
        }
    }

    @Test fun transientFailureRetriesSameSourceAtCapacityWithoutPolling() = runTest {
        var now = 0L
        var attempts = 0
        var warned = 0
        val results = mutableListOf<Result<String>>()
        val queue = FontRequestQueue(
            work = FontWorkGate(1),
            maxSources = 1,
            load = { src -> if (++attempts == 1) error("not ready"); src },
            settled = { _, result -> results += result },
            exhausted = { warned++ },
            retryDelay = { 60L },
            clock = { now },
        ).apply { scope = this@runTest }
        try {
            queue.request("font")
            runCurrent()
            assertEquals(1, attempts)
            assertTrue(results.single().isFailure)
            now = 59
            repeat(10) { queue.request("font") }
            queue.request("other")
            runCurrent()
            assertEquals(1, attempts)
            assertEquals(1, warned)
            now = 61
            runCurrent()
            assertEquals(1, attempts)
            queue.request("font")
            runCurrent()
            assertEquals(2, attempts)
            assertEquals("font", results.last().getOrThrow())
            queue.request("font")
            runCurrent()
            assertEquals(2, attempts)
        } finally {
            queue.close()
            runCurrent()
        }
    }

    @Test fun cancelledLoadIsNotSettledOrCountedAsPermanentFailure() = runTest {
        val completed = mutableListOf<String>()
        var attempts = 0
        val queue = FontRequestQueue(
            work = FontWorkGate(1),
            maxSources = 1,
            load = { src -> if (++attempts == 1) throw CancellationException(); src },
            settled = { _, result -> completed += result.getOrThrow() },
            exhausted = {},
        ).apply { scope = this@runTest }
        try {
            queue.request("font")
            runCurrent()
            assertTrue(completed.isEmpty())
            queue.request("font")
            runCurrent()
            assertEquals(listOf("font"), completed)
            assertEquals(2, attempts)
        } finally {
            queue.close()
            runCurrent()
        }
    }

    @Test fun selectiveInvalidationKeepsOtherFontsAndReopensBoundedCapacity() = runTest {
        val started = mutableListOf<String>()
        var warned = 0
        val queue = FontRequestQueue(
            work = FontWorkGate(2),
            maxSources = 2,
            load = { src -> started += src; src },
            settled = { _, result -> assertTrue(result.isSuccess) },
            exhausted = { warned++ },
        ).apply { scope = this@runTest }
        try {
            queue.request("https://old")
            queue.request("asset:local")
            queue.request("third")
            runCurrent()
            assertEquals(1, warned)
            assertFalse(queue.invalidate { it == "unknown" })
            assertTrue(queue.invalidate { it.startsWith("https://") })
            queue.request("asset:local")
            queue.request("third")
            runCurrent()
            assertEquals(listOf("https://old", "asset:local", "third"), started)
            queue.request("fourth")
            runCurrent()
            assertEquals(2, warned)
        } finally {
            queue.close()
            runCurrent()
        }
    }
}
