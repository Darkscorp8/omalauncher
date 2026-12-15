package dev.omalauncher.system

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections

class AdmissionTest {
    private var now = 0L
    private val aging = 1_000L

    private fun admission(
        slots: Int = 3,
        reserved: Int = 1,
        maxDeferred: Int = 8,
    ) = Admission("test", slots, reserved, maxDeferred, aging, clock = { now })

    private suspend fun until(check: () -> Boolean) {
        repeat(10_000) {
            if (check()) return
            yield()
        }
        fail("the condition never held")
    }

    @Test fun returnsTheBlocksValue() =
        runBlocking {
            assertEquals(42, admission().run(WorkPriority.INTERACTIVE) { 42 })
        }

    @Test fun neverRunsMoreBlocksThanSlots() =
        runBlocking {
            val a = admission(slots = 2, reserved = 0)
            var running = 0
            var most = 0
            val jobs =
                (1..10).map {
                    launch {
                        a.run(WorkPriority.INTERACTIVE) {
                            running++
                            most = maxOf(most, running)
                            yield()
                            yield()
                            running--
                        }
                    }
                }
            jobs.forEach { it.join() }
            assertEquals(2, most)
            assertEquals(0, a.stats().active)
            assertEquals(10L, a.stats().admitted)
        }

    @Test fun deferredWorkLeavesTheReservedSlotsForInteractiveWork() =
        runBlocking {
            val a = admission(slots = 3, reserved = 1)
            val gate = CompletableDeferred<Unit>()
            val holders = (1..2).map { launch { a.run(WorkPriority.DEFERRABLE) { gate.await() } } }
            val queued = launch { a.run(WorkPriority.DEFERRABLE) {} }
            until { a.stats().waiting[WorkPriority.DEFERRABLE] == 1 && a.stats().active == 2 }
            var interactiveRan = false
            a.run(WorkPriority.INTERACTIVE) { interactiveRan = true }
            assertTrue(interactiveRan)
            gate.complete(Unit)
            holders.forEach { it.join() }
            queued.join()
            assertEquals(0, a.stats().active)
        }

    @Test fun interactiveWorkJumpsQueuedNearbyAndDeferredWork() =
        runBlocking {
            val a = admission(slots = 1, reserved = 0)
            val gate = CompletableDeferred<Unit>()
            val order = Collections.synchronizedList(ArrayList<String>())
            val holder = launch { a.run(WorkPriority.INTERACTIVE) { gate.await() } }
            until { a.stats().active == 1 }
            val deferred = launch { a.run(WorkPriority.DEFERRABLE) { order += "deferred" } }
            until { a.stats().waiting[WorkPriority.DEFERRABLE] == 1 }
            val nearby = launch { a.run(WorkPriority.NEARBY) { order += "nearby" } }
            until { a.stats().waiting[WorkPriority.NEARBY] == 1 }
            val interactive = launch { a.run(WorkPriority.INTERACTIVE) { order += "interactive" } }
            until { a.stats().waiting.values.sum() == 3 }
            gate.complete(Unit)
            listOf(holder, deferred, nearby, interactive).forEach { it.join() }
            assertEquals(listOf("interactive", "nearby", "deferred"), order)
        }

    @Test fun waitersOfOnePriorityRunInArrivalOrder() =
        runBlocking {
            val a = admission(slots = 1, reserved = 0)
            val gate = CompletableDeferred<Unit>()
            val order = Collections.synchronizedList(ArrayList<Int>())
            val holder = launch { a.run(WorkPriority.INTERACTIVE) { gate.await() } }
            until { a.stats().active == 1 }
            val waiters =
                (1..4).map { n ->
                    launch { a.run(WorkPriority.NEARBY) { order += n } }.also { until { a.stats().waiting.getValue(WorkPriority.NEARBY) == n } }
                }
            gate.complete(Unit)
            (listOf(holder) + waiters).forEach { it.join() }
            assertEquals(listOf(1, 2, 3, 4), order)
        }

    @Test fun deferredWorkThatAgedTwoStepsRunsBeforeLaterInteractiveWork() =
        runBlocking {
            val a = admission(slots = 1, reserved = 0)
            val gate = CompletableDeferred<Unit>()
            val order = Collections.synchronizedList(ArrayList<String>())
            val holder = launch { a.run(WorkPriority.INTERACTIVE) { gate.await() } }
            until { a.stats().active == 1 }
            val deferred = launch { a.run(WorkPriority.DEFERRABLE) { order += "deferred" } }
            until { a.stats().waiting[WorkPriority.DEFERRABLE] == 1 }
            now += 2 * aging
            val interactive = launch { a.run(WorkPriority.INTERACTIVE) { order += "interactive" } }
            until { a.stats().waiting[WorkPriority.INTERACTIVE] == 1 }
            gate.complete(Unit)
            listOf(holder, deferred, interactive).forEach { it.join() }
            assertEquals(listOf("deferred", "interactive"), order)
        }

    @Test fun deferredWorkIsNotStarvedByASustainedInteractiveQueue() =
        runBlocking {
            val a = admission(slots = 1, reserved = 0)
            val gate = CompletableDeferred<Unit>()
            val holder = launch { a.run(WorkPriority.INTERACTIVE) { gate.await() } }
            until { a.stats().active == 1 }
            val deferred = async { a.run(WorkPriority.DEFERRABLE) { "deferred" } }
            until { a.stats().waiting[WorkPriority.DEFERRABLE] == 1 }
            now += 2 * aging
            val flood = (1..5).map { launch { a.run(WorkPriority.INTERACTIVE) { yield() } } }
            until { a.stats().waiting[WorkPriority.INTERACTIVE] == 5 }
            gate.complete(Unit)
            assertEquals("deferred", deferred.await())
            (listOf(holder) + flood).forEach { it.join() }
        }

    @Test fun cancelledWaiterLeavesTheQueueWithoutTakingAPermit() =
        runBlocking {
            val a = admission(slots = 1, reserved = 0)
            val gate = CompletableDeferred<Unit>()
            val holder = launch { a.run(WorkPriority.INTERACTIVE) { gate.await() } }
            until { a.stats().active == 1 }
            var ran = false
            val waiter = launch { a.run(WorkPriority.DEFERRABLE) { ran = true } }
            until { a.stats().waiting[WorkPriority.DEFERRABLE] == 1 }
            waiter.cancel()
            waiter.join()
            assertEquals(0, a.stats().waiting.getValue(WorkPriority.DEFERRABLE))
            assertEquals(1L, a.stats().cancelled)
            gate.complete(Unit)
            holder.join()
            assertFalse(ran)
            a.run(WorkPriority.INTERACTIVE) {}
            assertEquals(0, a.stats().active)
        }

    @Test fun waiterCancelledAfterItWasGrantedGivesBackItsPermit() =
        runBlocking {
            val a = admission(slots = 1, reserved = 0)
            val gate = CompletableDeferred<Unit>()
            val holder = launch { a.run(WorkPriority.INTERACTIVE) { gate.await() } }
            until { a.stats().active == 1 }
            val waiter = launch { a.run(WorkPriority.NEARBY) { fail("a cancelled waiter must not run") } }
            until { a.stats().waiting[WorkPriority.NEARBY] == 1 }
            gate.complete(Unit)
            yield()
            waiter.cancel()
            holder.join()
            waiter.join()
            assertEquals(0, a.stats().active)
            assertEquals("next", a.run(WorkPriority.NEARBY) { "next" })
        }

    @Test fun aFailingBlockGivesBackItsPermit() =
        runBlocking {
            val a = admission(slots = 1, reserved = 0)
            val failed = runCatching { a.run(WorkPriority.INTERACTIVE) { error("broken") } }
            assertTrue(failed.isFailure)
            assertEquals(0, a.stats().active)
            assertEquals(1, a.run(WorkPriority.INTERACTIVE) { 1 })
        }

    @Test fun deferredQueueIsBoundedAndRefusesWithoutBlockingInteractiveWork() =
        runBlocking {
            val a = admission(slots = 2, reserved = 1, maxDeferred = 1)
            val gate = CompletableDeferred<Unit>()
            val holder = launch { a.run(WorkPriority.DEFERRABLE) { gate.await() } }
            until { a.stats().active == 1 }
            val queued = launch { a.run(WorkPriority.DEFERRABLE) {} }
            until { a.stats().waiting[WorkPriority.DEFERRABLE] == 1 }
            val refused = runCatching { a.run(WorkPriority.DEFERRABLE) {} }.exceptionOrNull()
            assertTrue(refused is AdmissionRefused)
            assertEquals(1L, a.stats().refused)
            assertEquals(1, a.run(WorkPriority.INTERACTIVE) { 1 })
            gate.complete(Unit)
            holder.join()
            queued.join()
            assertEquals(0, a.stats().active)
        }

    @Test fun holdingOneAdmissionWhileWaitingForAnotherIsRejected() =
        runBlocking {
            val outer = admission(slots = 2, reserved = 0)
            val inner = Admission("inner", 1, 0, 0, aging, clock = { now })
            val failure =
                runCatching {
                    outer.run(WorkPriority.INTERACTIVE) { inner.run(WorkPriority.INTERACTIVE) {} }
                }.exceptionOrNull()
            assertTrue(failure is IllegalStateException)
            assertEquals(0, outer.stats().active)
            assertEquals(0, inner.stats().active)
        }

    @Test fun statsReportQueueDelayFromTheClock() =
        runBlocking {
            val a = admission(slots = 1, reserved = 0)
            val gate = CompletableDeferred<Unit>()
            val holder = launch { a.run(WorkPriority.INTERACTIVE) { gate.await() } }
            until { a.stats().active == 1 }
            val waiter = launch { a.run(WorkPriority.DEFERRABLE) {} }
            until { a.stats().waiting[WorkPriority.DEFERRABLE] == 1 }
            now += 700
            gate.complete(Unit)
            holder.join()
            waiter.join()
            val stats = a.stats()
            assertEquals(2L, stats.admitted)
            assertEquals(700L, stats.queuedNanos)
            assertEquals(700L, stats.longestQueueNanos)
        }
}
