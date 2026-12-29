package dev.omalauncher.widgets

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DependencyProbeQueueTest {
    @Test
    fun identicalOverlappingReloadsShareOneProbeAndPublishLatestSnapshot() = runTest {
        var calls = 0
        val accepted = mutableListOf<Pair<Int, String>>()
        val queue = DependencyProbeQueue<String, Int, String>(
            backgroundScope,
            probe = { calls++; delay(100); "missing:$it" },
            accept = { snapshot, result -> accepted += snapshot to result },
        )
        queue.submit("jq", 0)
        runCurrent()
        repeat(100) { queue.submit("jq", it + 1) }
        advanceTimeBy(99)
        runCurrent()
        assertEquals(1, calls)
        assertTrue(accepted.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, calls)
        assertEquals(listOf(100 to "missing:jq"), accepted)
        queue.submit("jq", 101)
        runCurrent()
        advanceTimeBy(100)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(101 to "missing:jq", accepted.last())
    }

    @Test
    fun changedRequirementsSkipIntermediateAndRejectOldOutput() = runTest {
        val calls = mutableListOf<String>()
        val accepted = mutableListOf<Pair<String, String>>()
        val queue = DependencyProbeQueue<String, String, String>(
            backgroundScope,
            probe = { calls += it; delay(100); it },
            accept = { snapshot, result -> accepted += snapshot to result },
        )
        queue.submit("a", "old")
        runCurrent()
        queue.submit("b", "middle")
        queue.submit("c", "latest")
        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf("a", "c"), calls)
        assertTrue(accepted.isEmpty())
        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf("latest" to "c"), accepted)
    }

    @Test
    fun packageInvalidationForcesFreshProbeEvenForSameRequirements() = runTest {
        val calls = mutableListOf<Int>()
        val accepted = mutableListOf<Pair<Int, Int>>()
        val queue = DependencyProbeQueue<String, Int, Int>(
            backgroundScope,
            probe = {
                val version = calls.size + 1
                calls += version
                delay(100)
                version
            },
            accept = { snapshot, result -> accepted += snapshot to result },
        )
        queue.submit("jq", 1)
        runCurrent()
        queue.invalidate()
        queue.submit("jq", 2)
        advanceTimeBy(100)
        runCurrent()
        assertTrue(accepted.isEmpty())
        assertEquals(listOf(1, 2), calls)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf(2 to 2), accepted)
    }

    @Test
    fun linuxStopInvalidatesRunningResultAndDoesNotRestartProbe() = runTest {
        val finished = CompletableDeferred<String>()
        val accepted = mutableListOf<String>()
        var calls = 0
        val queue = DependencyProbeQueue<String, Unit, String>(
            backgroundScope,
            probe = { calls++; finished.await() },
            accept = { _, result -> accepted += result },
        )
        queue.submit("jq", Unit)
        runCurrent()
        queue.invalidate()
        finished.complete("stale")
        runCurrent()
        assertEquals(1, calls)
        assertTrue(accepted.isEmpty())
    }

    @Test
    fun failedProbeIsNotPublishedAndNewRequestRetries() = runTest {
        var calls = 0
        val accepted = mutableListOf<String>()
        val queue = DependencyProbeQueue<String, Unit, String>(
            backgroundScope,
            probe = { if (++calls == 1) error("failed shell"); "fresh" },
            accept = { _, result -> accepted += result },
        )
        queue.submit("jq", Unit)
        runCurrent()
        assertTrue(accepted.isEmpty())
        queue.submit("jq", Unit)
        runCurrent()
        assertEquals(2, calls)
        assertEquals(listOf("fresh"), accepted)
    }

    @Test
    fun reentrantRequestFromAcceptanceIsProcessedWithoutNewWorker() = runTest {
        val calls = mutableListOf<String>()
        val accepted = mutableListOf<String>()
        lateinit var queue: DependencyProbeQueue<String, Unit, String>
        queue = DependencyProbeQueue(
            backgroundScope,
            probe = { key: String -> calls += key; key },
            accept = { _, result ->
                accepted += result
                if (result == "a") queue.submit("b", Unit)
            },
        )
        queue.submit("a", Unit)
        runCurrent()
        assertEquals(listOf("a", "b"), calls)
        assertEquals(calls, accepted)
    }
}
