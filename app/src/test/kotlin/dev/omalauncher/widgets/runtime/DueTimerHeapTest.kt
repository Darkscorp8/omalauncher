package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.PriorityQueue
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class DueTimerHeapTest {
    @Test
    fun indexedHeapMatchesReferenceAcrossRandomCancellationAndEqualDueTimes() {
        val heap = DueWaitHeap()
        val reference = PriorityQueue<DueWait>(compareBy { it.dueNanos })
        val random = Random(7462)
        repeat(30000) {
            when {
                reference.isEmpty() || random.nextInt(4) < 2 -> {
                    val wait = DueWait(random.nextLong(100))
                    heap.add(wait)
                    reference.add(wait)
                }
                random.nextBoolean() -> {
                    val wait = reference.elementAt(random.nextInt(reference.size))
                    assertTrue(heap.remove(wait))
                    assertTrue(reference.remove(wait))
                    assertFalse(heap.remove(wait))
                    assertEquals(-1, wait.heapIndex)
                }
                else -> {
                    val due = reference.peek().dueNanos
                    val wait = checkNotNull(heap.poll())
                    assertEquals(due, wait.dueNanos)
                    assertTrue(reference.remove(wait))
                    assertEquals(-1, wait.heapIndex)
                }
            }
            assertEquals(reference.size, heap.size)
            assertEquals(reference.peek()?.dueNanos, heap.peek()?.dueNanos)
        }
        while (reference.isNotEmpty()) {
            val due = reference.peek().dueNanos
            val wait = checkNotNull(heap.poll())
            assertEquals(due, wait.dueNanos)
            assertTrue(reference.remove(wait))
        }
        assertEquals(0, heap.size)
    }

    @Test
    fun onlyEarliestDeadlineChangesWakeTheClockAndReleasedWaitsDoNotKick() = runTest {
        val timer = DueTimer(backgroundScope, now = { testScheduler.currentTime * 1_000_000 }, slackNanos = 0)
        val released = mutableListOf<Long>()
        val earliest = backgroundScope.launch { released += timer.until(1000L * 1_000_000) }
        runCurrent()
        val later = List(1000) { backgroundScope.launch { released += timer.until(2000L * 1_000_000) } }
        runCurrent()
        assertEquals(1001, timer.waiting)
        assertEquals(1L, timer.signals)
        later.take(500).forEach { it.cancel() }
        runCurrent()
        assertEquals(501, timer.waiting)
        assertEquals(1L, timer.signals)
        earliest.cancel()
        runCurrent()
        assertEquals(500, timer.waiting)
        assertEquals(2L, timer.signals)
        advanceTimeBy(1999)
        runCurrent()
        assertTrue(released.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(500, released.size)
        assertEquals(setOf(1L), released.toSet())
        assertEquals(1L, timer.wakeups)
        assertEquals(2L, timer.signals)
        assertEquals(0, timer.waiting)
    }

    @Test
    fun newEarlierWaitInterruptsOldDeadlineAndEqualEarliestCancellationDoesNotKick() = runTest {
        val timer = DueTimer(backgroundScope, now = { testScheduler.currentTime * 1_000_000 }, slackNanos = 0)
        val released = mutableListOf<String>()
        backgroundScope.launch { timer.until(1000L * 1_000_000); released += "later" }
        runCurrent()
        advanceTimeBy(100)
        val early = backgroundScope.launch { timer.until(200L * 1_000_000); released += "cancelled" }
        backgroundScope.launch { timer.until(200L * 1_000_000); released += "early" }
        runCurrent()
        assertEquals(2L, timer.signals)
        early.cancel()
        runCurrent()
        assertEquals(2L, timer.signals)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf("early"), released)
        advanceTimeBy(800)
        runCurrent()
        assertEquals(listOf("early", "later"), released)
        assertEquals(2L, timer.signals)
        assertEquals(2L, timer.wakeups)
    }
}
