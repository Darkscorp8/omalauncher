package dev.omalauncher.upgrade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class ProvisioningQueueTest {
    @Test fun simultaneousRequestsWaitForOneNewerScan() {
        val queue = ProvisioningQueue()
        val scans = AtomicInteger()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = FutureTask(Callable {
            queue.sync({ true }) {
                scans.incrementAndGet()
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                true
            }
        })
        val firstThread = thread(isDaemon = true) { first.run() }
        val waiting = mutableListOf<Pair<FutureTask<Boolean>, Thread>>()
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            repeat(24) {
                val request = FutureTask(Callable { queue.sync({ true }) { scans.incrementAndGet(); true } })
                val worker = thread(isDaemon = true) { request.run() }
                waiting += request to worker
                waitBlocked(worker)
            }
            assertEquals(1, scans.get())
            release.countDown()
            assertTrue(first.get(5, TimeUnit.SECONDS))
            waiting.forEach { (task, _) -> assertTrue(task.get(5, TimeUnit.SECONDS)) }
            assertEquals(2, scans.get())
            assertTrue(queue.sync({ true }) { scans.incrementAndGet(); true })
            assertEquals(3, scans.get())
        } finally {
            release.countDown()
            first.cancel(true)
            firstThread.join(5_000)
            waiting.forEach { (task, worker) -> task.cancel(true); worker.join(5_000) }
        }
    }

    @Test fun aFailedCoalescedScanDoesNotAcknowledgeOtherWaitingRequests() {
        val queue = ProvisioningQueue()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val scans = AtomicInteger()
        val first = FutureTask(Callable {
            queue.sync({ true }) {
                scans.incrementAndGet()
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                true
            }
        })
        val a = thread(isDaemon = true) { first.run() }
        val waiting = List(2) {
            val task = FutureTask(Callable { queue.sync({ true }) { scans.incrementAndGet() != 2 } })
            task to thread(start = false, isDaemon = true) { task.run() }
        }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            waiting.forEach { (_, worker) -> worker.start(); waitBlocked(worker) }
            release.countDown()
            assertTrue(first.get(5, TimeUnit.SECONDS))
            val results = waiting.map { (task, _) -> task.get(5, TimeUnit.SECONDS) }
            assertEquals(1, results.count { it })
            assertEquals(3, scans.get())
        } finally {
            release.countDown()
            first.cancel(true)
            a.join(5_000)
            waiting.forEach { (task, worker) -> task.cancel(true); worker.join(5_000) }
        }
    }

    @Test fun staleRequestsCannotWriteAfterStopAndRestartAndDrainWaitsForActiveWriter() {
        val queue = ProvisioningQueue()
        val generation = GuestProvisioningEpoch()
        assertEquals(null, generation.token())
        generation.linuxChanged(true)
        val token = generation.token()!!
        generation.linuxChanged(true)
        assertEquals(token, generation.token())
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val first = FutureTask(Callable {
            queue.sync({ generation.isCurrent(token) }) {
                entered.countDown()
                check(release.await(5, TimeUnit.SECONDS))
                true
            }
        })
        val a = thread(isDaemon = true) { first.run() }
        val stale = FutureTask(Callable { queue.sync({ generation.isCurrent(token) }) { error("stale write") } })
        val b = thread(start = false, isDaemon = true) { stale.run() }
        val drain = FutureTask(Callable { queue.awaitIdle() })
        val c = thread(start = false, isDaemon = true) { drain.run() }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            b.start()
            waitBlocked(b)
            generation.linuxChanged(false)
            assertEquals(null, generation.token())
            c.start()
            waitBlocked(c)
            assertFalse(drain.isDone)
            release.countDown()
            assertTrue(first.get(5, TimeUnit.SECONDS))
            drain.get(5, TimeUnit.SECONDS)
            generation.linuxChanged(true)
            assertFalse(stale.get(5, TimeUnit.SECONDS))
            assertFalse(generation.isCurrent(token))
            assertTrue(queue.sync({ generation.isCurrent(generation.token()!!) }) { true })
        } finally {
            release.countDown()
            listOf(first, stale, drain).forEach { it.cancel(true) }
            listOf(a, b, c).forEach { it.join(5_000) }
        }
    }

    private fun waitBlocked(worker: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (worker.state != Thread.State.BLOCKED && System.nanoTime() < deadline) Thread.sleep(1)
        assertEquals(Thread.State.BLOCKED, worker.state)
    }
}
