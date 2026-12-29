package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class AudioRunGateTest {
    @Test
    fun startsStoppedAndWakesBothWorkers() {
        val gate = AudioRunGate()
        val workers = List(2) {
            val task = FutureTask(Callable { gate.awaitRunning() })
            val worker = thread(isDaemon = true) { task.run() }
            task to worker
        }
        try {
            workers.forEach { (_, worker) -> waitForState(worker, Thread.State.WAITING) }
            gate.start()
            val generations = workers.map { (task, _) -> task.get(2, TimeUnit.SECONDS) }
            assertEquals(generations[0], generations[1])
            assertTrue(gate.isCurrent(generations[0]))
        } finally {
            workers.forEach { (task, worker) -> task.cancel(true); worker.interrupt() }
        }
    }

    @Test
    fun stopCancelsRetryAndRestartDoesNotReviveAnOldGeneration() {
        val gate = AudioRunGate()
        gate.start()
        val original = gate.awaitRunning()
        val task = FutureTask(Callable { gate.retryAfter(original, 60_000) })
        val worker = thread(isDaemon = true) { task.run() }
        try {
            waitForState(worker, Thread.State.TIMED_WAITING)
            gate.stop()
            gate.start()
            assertFalse(task.get(2, TimeUnit.SECONDS))
            assertFalse(gate.isCurrent(original))
            assertFalse(gate.retryAfter(original, 60_000))
            assertNotEquals(original, gate.awaitRunning())
        } finally {
            task.cancel(true)
            worker.interrupt()
        }
    }

    @Test
    fun repeatedStartAndStopDoNotInventGenerations() {
        val gate = AudioRunGate()
        gate.start()
        val original = gate.awaitRunning()
        gate.start()
        assertEquals(original, gate.awaitRunning())
        gate.stop()
        gate.stop()
        assertFalse(gate.isCurrent(original))
        gate.start()
        assertEquals(original + 2, gate.awaitRunning())
    }

    @Test
    fun retryCanCompleteWhileRunning() {
        val gate = AudioRunGate()
        gate.start()
        assertTrue(gate.retryAfter(gate.awaitRunning(), 1))
    }

    @Test
    fun missingFifoWorkerParksIndefinitelyWhenLinuxStops() {
        val gate = AudioRunGate()
        val firstAttempt = CountDownLatch(1)
        val secondAttempt = CountDownLatch(1)
        val task = FutureTask(
            Callable {
                val original = gate.awaitRunning()
                firstAttempt.countDown()
                gate.retryAfter(original, 60_000)
                val restarted = gate.awaitRunning()
                secondAttempt.countDown()
                restarted
            },
        )
        val worker = thread(isDaemon = true) { task.run() }
        try {
            gate.start()
            assertTrue(firstAttempt.await(2, TimeUnit.SECONDS))
            waitForState(worker, Thread.State.TIMED_WAITING)
            gate.stop()
            waitForState(worker, Thread.State.WAITING)
            assertEquals(1L, secondAttempt.count)
            gate.start()
            assertTrue(secondAttempt.await(2, TimeUnit.SECONDS))
            assertTrue(gate.isCurrent(task.get(2, TimeUnit.SECONDS)))
        } finally {
            task.cancel(true)
            worker.interrupt()
        }
    }

    private fun waitForState(worker: Thread, state: Thread.State) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        while (worker.state != state && System.nanoTime() < deadline) {
            Thread.sleep(1)
        }
        assertEquals(state, worker.state)
    }
}
