package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class ModelLeaseCacheTest {
    private class Handle(val key: String) {
        var disposed = false
    }

    private class Fixture {
        data class Idle(val action: Runnable, var cancelled: Boolean = false)

        val scheduled = mutableListOf<Idle>()
        val disposed = mutableListOf<Handle>()
        val opened = mutableListOf<Handle>()
        val cache =
            ModelLeaseCache<String, Handle>(
                scheduleIdle = { action ->
                    val idle = Idle(action)
                    scheduled += idle
                    AutoCloseable { idle.cancelled = true }
                },
                dispose = {
                    check(!it.disposed)
                    it.disposed = true
                    disposed += it
                },
            )

        fun acquire(key: String) = cache.acquire(key) { Handle(key).also { opened += it } }
    }

    private fun awaitParked(worker: Thread) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (worker.state != Thread.State.WAITING && worker.isAlive && System.nanoTime() < deadline) {
            Thread.yield()
        }
        assertEquals(Thread.State.WAITING, worker.state)
    }

    @Test
    fun sameModelLeasesShareOneHandleAndOnlyLastCloseSchedulesUnload() {
        val f = Fixture()
        val a = f.acquire("a")
        val another = f.acquire("a")
        assertSame(a.value, another.value)
        a.close()
        a.close()
        assertTrue(f.scheduled.isEmpty())
        assertFalse(another.value.disposed)
        another.close()
        assertEquals(1, f.scheduled.size)
        f.scheduled.single().action.run()
        f.scheduled.single().action.run()
        assertEquals(listOf(another.value), f.disposed)
    }

    @Test
    fun staleIdleTaskCannotUnloadReacquiredHandleOrShortenNewDeadline() {
        val f = Fixture()
        val a = f.acquire("a")
        a.close()
        val stale = f.scheduled.single()
        val new = f.acquire("a")
        assertTrue(stale.cancelled)
        stale.action.run()
        assertFalse(new.value.disposed)
        new.close()
        stale.action.run()
        assertFalse(new.value.disposed)
        assertEquals(2, f.scheduled.size)
        f.scheduled.last().action.run()
        assertTrue(new.value.disposed)
    }

    @Test
    fun obsoleteIdleHandleIsReleasedBeforeAllocatingDifferentRevision() {
        val f = Fixture()
        val a = f.acquire("a:r1")
        a.close()
        val b = f.cache.acquire("a:r2") {
            assertTrue(a.value.disposed)
            Handle("a:r2")
        }
        f.scheduled.single().action.run()
        assertFalse(b.value.disposed)
        b.close()
        f.scheduled.last().action.run()
        assertEquals(listOf(a.value, b.value), f.disposed)
    }

    @Test
    fun switchingModelsWaitsForLastActiveLeaseBeforeNativeAllocation() {
        val f = Fixture()
        val first = f.acquire("a")
        val another = f.acquire("a")
        val enteredLoad = AtomicBoolean(false)
        val switch =
            FutureTask {
                f.cache.acquire("b") {
                    assertTrue(first.value.disposed)
                    enteredLoad.set(true)
                    Handle("b")
                }
            }
        val worker = thread(isDaemon = true) { switch.run() }
        try {
            awaitParked(worker)
            assertFalse(enteredLoad.get())
            first.close()
            assertFalse(first.value.disposed)
            assertFalse(enteredLoad.get())
            another.close()
            val b = switch.get(5, TimeUnit.SECONDS)
            assertTrue(enteredLoad.get())
            assertTrue(first.value.disposed)
            assertFalse(b.value.disposed)
            b.close()
            f.scheduled.last().action.run()
            assertTrue(b.value.disposed)
        } finally {
            first.close()
            another.close()
            worker.join(5000)
        }
    }

    @Test
    fun prewarmOfOldModelDoesNotPinItsMemoryAfterSelectionChanges() {
        val f = Fixture()
        val warm = requireNotNull(f.cache.warm("a") { Handle("a").also { f.opened += it } })
        assertTrue(f.scheduled.isEmpty())
        val a = f.opened.single()
        val b = f.cache.acquire("b") {
            assertTrue(a.disposed)
            Handle("b")
        }
        warm.close()
        assertFalse(b.value.disposed)
        b.close()
        f.scheduled.single().action.run()
        assertTrue(b.value.disposed)
    }

    @Test
    fun speculativeWarmCannotLoadWhileConflictingDecoderIsActive() {
        val f = Fixture()
        val active = f.acquire("a")
        val skipped = f.cache.warm("b") { error("would exceed model limit") }
        assertEquals(null, skipped)
        active.close()
        val warm = requireNotNull(f.cache.warm("b") { Handle("b") })
        assertTrue(active.value.disposed)
        warm.close()
        f.scheduled.last().action.run()
        assertEquals("b", f.disposed.last().key)
    }

    @Test
    fun cancelledWaitingRequestDoesNotLoadItsObsoleteModel() {
        val f = Fixture()
        val active = f.acquire("a")
        val request = ModelLoadRequest()
        val pending =
            FutureTask {
                f.cache.acquire("b", request) {
                    error("cancelled request allocated a model")
                }
            }
        val worker = thread(isDaemon = true) { pending.run() }
        try {
            awaitParked(worker)
            request.cancel()
            val failure = assertThrows(java.util.concurrent.ExecutionException::class.java) { pending.get(5, TimeUnit.SECONDS) }
            assertTrue(failure.cause is java.util.concurrent.CancellationException)
            assertFalse(active.value.disposed)
            assertTrue(f.scheduled.isEmpty())
            active.close()
            f.scheduled.single().action.run()
            assertTrue(active.value.disposed)
        } finally {
            request.cancel()
            active.close()
            worker.join(5000)
        }
    }

    @Test
    fun cancelSignalDoesNotWaitForCacheLockOrInterruptNativeLoad() {
        val f = Fixture()
        val request = ModelLoadRequest()
        val enteredLoad = CountDownLatch(1)
        val finishLoad = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        val pending =
            FutureTask {
                f.cache.acquire("a", request) {
                    enteredLoad.countDown()
                    check(finishLoad.await(5, TimeUnit.SECONDS))
                    check(!Thread.currentThread().isInterrupted)
                    Handle("a")
                }
            }
        val loader = thread(isDaemon = true) { pending.run() }
        try {
            assertTrue(enteredLoad.await(5, TimeUnit.SECONDS))
            val signal = thread(isDaemon = true) {
                request.cancel()
                cancelled.countDown()
            }
            assertTrue(cancelled.await(2, TimeUnit.SECONDS))
            signal.join(5000)
        } finally {
            finishLoad.countDown()
            pending.closeResult()
            loader.join(5000)
        }
        f.scheduled.single().action.run()
        assertEquals("a", f.disposed.single().key)
    }

    @Test
    fun failingReplacementLoadLeavesNoPhantomLease() {
        val f = Fixture()
        val a = f.acquire("a")
        assertFalse(a.value.disposed)
        a.close()
        assertThrows(IllegalStateException::class.java) { f.cache.acquire("bad") { error("native load failed") } }
        assertTrue(a.value.disposed)
        f.scheduled.single().action.run()
        val later = f.acquire("bad")
        later.close()
        f.scheduled.last().action.run()
        assertTrue(later.value.disposed)
    }

    @Test
    fun failedFutureCleanupDoesNotReleaseOtherUsers() {
        val f = Fixture()
        val active = f.acquire("a")
        val missing = FutureTask<ModelLease<Handle>> { error("revision is missing") }
        missing.run()
        missing.closeResult()
        assertFalse(active.value.disposed)
        assertTrue(f.scheduled.isEmpty())
        active.close()
        f.scheduled.single().action.run()
        assertTrue(active.value.disposed)
    }

    @Test
    fun cancelledListeningWaitsForItsLoadingLeaseAndClosesItEvenWhenInterrupted() {
        val f = Fixture()
        val entered = CountDownLatch(1)
        val continueLoading = CountDownLatch(1)
        val closing = CountDownLatch(1)
        val closed = CountDownLatch(1)
        val interruptPreserved = AtomicBoolean(false)
        val task =
            FutureTask {
                entered.countDown()
                check(continueLoading.await(5, TimeUnit.SECONDS))
                f.acquire("a")
            }
        val loader = thread(isDaemon = true) { task.run() }
        val cleaner =
            thread(isDaemon = true) {
                closing.countDown()
                task.closeResult()
                interruptPreserved.set(Thread.currentThread().isInterrupted)
                closed.countDown()
            }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertTrue(closing.await(5, TimeUnit.SECONDS))
            cleaner.interrupt()
            continueLoading.countDown()
            assertTrue(closed.await(5, TimeUnit.SECONDS))
            assertTrue(interruptPreserved.get())
            f.scheduled.single().action.run()
            assertTrue(f.opened.single().disposed)
        } finally {
            continueLoading.countDown()
            loader.join(5000)
            cleaner.join(5000)
        }
    }

    @Test
    fun repeatedWarmOfSameKeyDoesNotScheduleUnloadBetweenPins() {
        val f = Fixture()
        val first = requireNotNull(f.cache.warm("a") { Handle("a").also { f.opened += it } })
        val second = requireNotNull(f.cache.warm("a") { error("would reload same model") })
        first.close()
        assertTrue(f.scheduled.isEmpty())
        second.close()
        f.scheduled.single().action.run()
        assertTrue(f.opened.single().disposed)
    }

    @Test
    fun currentWarmKeepsIdleModelUntilReleased() {
        val f = Fixture()
        val warm = requireNotNull(f.cache.warm("a") { Handle("a") })
        val active = f.acquire("a")
        active.close()
        assertTrue(f.scheduled.isEmpty())
        assertFalse(active.value.disposed)
        warm.close()
        f.scheduled.single().action.run()
        assertTrue(active.value.disposed)
    }
}
