package dev.omalauncher.widgets.runtime

import dev.omalauncher.system.Admission
import dev.omalauncher.system.AdmissionRefused
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.system.MemoryBudget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecodedImagesTest {
    private fun cache(
        budget: Long = 1_000L,
        admission: Admission = Admission("test", slots = 2, reserved = 1, maxDeferred = 16, agingNanos = 5_000_000_000L),
    ) = DecodedImages<String>(budgetBytes = budget, admission = admission)

    private suspend fun DecodedImages<String>.fetch(
        key: String,
        bytes: Long = 60L,
    ): String? =
        load(key, WorkPriority.NEARBY) {
            Decoded(key, bytes)
        }

    @Test
    fun aKeyIsDecodedOnceAndLaterAsksAreHits() =
        runBlocking {
            val images = cache()
            var calls = 0
            repeat(2) {
                images.load("a", WorkPriority.NEARBY) {
                    calls++
                    Decoded("a", 10)
                }
            }
            assertEquals(1, calls)
            assertEquals(1L, images.stats().decodes)
            assertEquals(1L, images.stats().hits)
        }

    @Test
    fun askersWhileAKeyIsPendingWaitForOneDecode() =
        runBlocking {
            withTimeout(10_000) {
                val images = cache()
                val started = CompletableDeferred<Unit>()
                val gate = CompletableDeferred<Unit>()
                var calls = 0
                val first =
                    async {
                        images.load("a", WorkPriority.NEARBY) {
                            calls++
                            started.complete(Unit)
                            gate.await()
                            Decoded("a", 10)
                        }
                    }
                started.await()
                val others =
                    List(2) {
                        async {
                            images.load("a", WorkPriority.NEARBY) {
                                calls++
                                Decoded("a", 10)
                            }
                        }
                    }
                while (images.stats().joins < 2) delay(1)
                gate.complete(Unit)
                assertEquals("a", first.await())
                others.forEach { assertEquals("a", it.await()) }
                assertEquals(1, calls)
                assertEquals(2L, images.stats().joins)
            }
        }

    @Test
    fun overBudgetTheLeastRecentlyUsedUnheldEntryGoes() =
        runBlocking {
            val images = cache(budget = 100)
            images.fetch("a", 40)
            images.fetch("b", 40)
            assertNotNull(images.peek("a"))
            images.fetch("c", 40)
            assertNull(images.peek("b"))
            assertNotNull(images.peek("a"))
            assertNotNull(images.peek("c"))
        }

    @Test
    fun aHeldEntryIsNotEvictedEvenOverBudget() =
        runBlocking {
            val images = cache(budget = 100)
            images.fetch("a", 60)
            images.hold("a")
            images.fetch("b", 60)
            assertNotNull(images.peek("a"))
            assertNull(images.peek("b"))
        }

    @Test
    fun aSupersededHeldEntryGoesWhenItsLastHolderLetsGo() =
        runBlocking {
            val images = cache()
            images.fetch("a")
            images.hold("a")
            images.hold("a")
            images.release("a", obsolete = true)
            assertNotNull(images.peek("a"))
            images.release("a", obsolete = true)
            assertNull(images.peek("a"))
        }

    @Test
    fun discardWaitsForHoldersAndDropsAtOnceWhenNoneHold() =
        runBlocking {
            val images = cache()
            images.fetch("a")
            images.fetch("b")
            images.hold("a")
            images.discard("a")
            images.discard("b")
            assertNotNull(images.peek("a"))
            assertNull(images.peek("b"))
            images.release("a", obsolete = false)
            assertNull(images.peek("a"))
        }

    @Test
    fun aFailedDecodeIsRememberedSoItIsNotTriedAgain() =
        runBlocking {
            val images = cache()
            var calls = 0
            val first =
                images.load("bad", WorkPriority.NEARBY) {
                    calls++
                    null
                }
            val second =
                images.load("bad", WorkPriority.NEARBY) {
                    calls++
                    Decoded("bad", 1)
                }
            assertNull(first)
            assertNull(second)
            assertEquals(1, calls)
            assertEquals(1L, images.stats().hits)
        }

    @Test
    fun aDecodeRefusedByAFullQueueFailsWithAdmissionRefused() =
        runBlocking {
            withTimeout(10_000) {
                val images = cache(admission = Admission("test", slots = 1, reserved = 0, maxDeferred = 0, agingNanos = 5_000_000_000L))
                val started = CompletableDeferred<Unit>()
                val gate = CompletableDeferred<Unit>()
                val holder =
                    async {
                        images.load("a", WorkPriority.INTERACTIVE) {
                            started.complete(Unit)
                            gate.await()
                            Decoded("a", 1)
                        }
                    }
                started.await()
                val failure =
                    runCatching {
                        images.load("b", WorkPriority.DEFERRABLE) { Decoded("b", 1) }
                    }.exceptionOrNull()
                assertTrue(failure is AdmissionRefused)
                assertEquals(1L, images.stats().refused)
                gate.complete(Unit)
                assertEquals("a", holder.await())
                assertNull(images.peek("b"))
                assertNotNull(images.peek("a"))
            }
        }

    @Test
    fun trimMemoryDropsEveryUnheldEntry() =
        runBlocking {
            val images = cache()
            images.fetch("a", 10)
            images.fetch("b", 10)
            images.fetch("c", 10)
            images.hold("a")
            images.trimMemory()
            assertNotNull(images.peek("a"))
            assertNull(images.peek("b"))
            assertNull(images.peek("c"))
        }

    @Test
    fun statsReportRetainedAndPeakBytes() =
        runBlocking {
            val images = cache(budget = 1_000)
            images.fetch("a", 300)
            images.fetch("b", 200)
            images.trimMemory()
            val stats = images.stats()
            assertEquals(0L, stats.retainedBytes)
            assertEquals(500L, stats.peakBytes)
            assertEquals(0, stats.entries)
        }
    @Test
    fun failedEntriesAreBoundedByRecentUseAndEvictedFailureMayRecover() =
        runBlocking {
            val images = DecodedImages<String>(budgetBytes = 100, failedLimit = 2)
            images.fetch("held", 90)
            images.hold("held")
            images.load("a", WorkPriority.NEARBY) { null }
            images.load("b", WorkPriority.NEARBY) { null }
            assertNotNull(images.peek("a"))
            images.load("c", WorkPriority.NEARBY) { null }
            assertNull(images.peek("b"))
            assertNotNull(images.peek("a"))
            assertNotNull(images.peek("c"))
            repeat(100) { images.load("broken-$it", WorkPriority.NEARBY) { null } }
            assertEquals(3, images.stats().entries)
            assertEquals(90L, images.stats().retainedBytes)
            assertEquals("held", images.peek("held")?.value)
            assertNull(images.peek("a"))
            assertEquals("a", images.fetch("a", 5))
            assertEquals(95L, images.stats().retainedBytes)
        }

    @Test
    fun trimMemoryClearsFailedKeysWithoutDroppingHeldImages() =
        runBlocking {
            val images = cache()
            images.fetch("held", 100)
            images.hold("held")
            images.load("bad", WorkPriority.NEARBY) { null }
            assertEquals(2, images.stats().entries)
            images.trimMemory()
            assertNull(images.peek("bad"))
            assertEquals("held", images.peek("held")?.value)
            assertEquals(100L, images.stats().retainedBytes)
            assertEquals("bad", images.fetch("bad"))
        }

    @Test
    fun aggressiveCentralReclaimClearsZeroByteFailedEntries() =
        runBlocking {
            val memory = MemoryBudget()
            val images = DecodedImages<String>(memoryBudget = memory, failedLimit = 3)
            repeat(3) { images.load("bad-$it", WorkPriority.INTERACTIVE) { null } }
            assertEquals(3, images.stats().entries)
            assertEquals(0L, memory.reclaimToTarget(0L, aggressive = true))
            assertEquals(0, images.stats().entries)
            assertEquals("bad-0", images.fetch("bad-0"))
        }

    @Test
    fun explicitDiscardRemovesFailureAndZeroFailedCapacityRetainsNoNegativeEntries() =
        runBlocking {
            val images = cache()
            images.load("bad", WorkPriority.NEARBY) { null }
            images.discard("bad")
            assertNull(images.peek("bad"))
            assertEquals("bad", images.fetch("bad"))
            val none = DecodedImages<String>(failedLimit = 0)
            none.load("bad", WorkPriority.NEARBY) { null }
            assertEquals(0, none.stats().entries)
            assertEquals("bad", none.fetch("bad"))
        }
}
