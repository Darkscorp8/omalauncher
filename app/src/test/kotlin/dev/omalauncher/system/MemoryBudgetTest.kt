package dev.omalauncher.system

import android.content.ComponentCallbacks2
import dev.omalauncher.widgets.runtime.Decoded
import dev.omalauncher.widgets.runtime.DecodedImages
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class MemoryBudgetTest {
    private class FakePool(
        override val id: String,
        override val role: PoolRole,
        override val accuracy: AccountingAccuracy,
        override val stage: ReclaimStage,
        initialBytes: Long,
        initialEntries: Int = 1,
    ) : MemoryPool {
        var currentBytes = initialBytes
        var currentEntries = initialEntries
        var reclaimCalls = 0
        val aggressiveCalls = mutableListOf<Boolean>()

        override fun bytes(): Long = currentBytes

        override fun entries(): Int = currentEntries

        override fun reclaim(
            targetBytes: Long,
            aggressive: Boolean,
        ): Long {
            reclaimCalls++
            aggressiveCalls += aggressive
            if (role != PoolRole.CACHE) return 0L
            val next = if (aggressive) 0L else minOf(currentBytes, targetBytes)
            val freed = currentBytes - next
            currentBytes = next
            if (next == 0L) currentEntries = 0
            return freed
        }
    }

    @Test
    fun sharedReferencesAreCountedOnceAcrossBorrowers() {
        val budget = MemoryBudget(totalLimitBytes = 10_000L, headroomBytes = 2_000L)
        budget.acquireShared("shared-textures", "tex-a", 1_024L, borrower = "widget-1")
        budget.acquireShared("shared-textures", "tex-a", 1_024L, borrower = "widget-2")
        budget.acquireShared("shared-textures", "tex-a", 1_024L, borrower = "widget-3")

        assertEquals(1_024L, budget.sharedBytes("shared-textures"))
        assertEquals(3, budget.borrowerCount("shared-textures", "tex-a"))
        assertEquals(1_024L, budget.snapshot().exactBytes)

        assertEquals(false, budget.releaseShared("shared-textures", "tex-a", "widget-1"))
        assertEquals(1_024L, budget.sharedBytes("shared-textures"))

        assertEquals(false, budget.releaseShared("shared-textures", "tex-a", "widget-2"))
        assertEquals(true, budget.releaseShared("shared-textures", "tex-a", "widget-3"))
        assertEquals(0L, budget.sharedBytes("shared-textures"))
    }

    @Test
    fun displayDetachReleasesOnlyThatDisplaysBorrowers() {
        val budget = MemoryBudget()
        budget.acquireShared("glyph-atlases", "mono-14", 4_096L, borrower = "display:1:term-1")
        budget.acquireShared("glyph-atlases", "mono-14", 4_096L, borrower = "display:0:term-0")

        val released = budget.releaseBorrowersWithPrefix("display:1:")
        assertEquals(0, released)
        assertEquals(1, budget.borrowerCount("glyph-atlases", "mono-14"))

        val releasedMain = budget.releaseBorrowersWithPrefix("display:0:")
        assertEquals(1, releasedMain)
        assertEquals(0L, budget.sharedBytes("glyph-atlases"))
    }

    @Test
    fun stagedReclaimDropsStage1BeforeStage2AndPreservesLiveAndPersistent() {
        val budget = MemoryBudget(totalLimitBytes = 1_000L, headroomBytes = 200L)
        val stage1 = FakePool("previews", PoolRole.CACHE, AccountingAccuracy.EXACT, ReclaimStage.STAGE_1_OBSOLETE_AND_UNUSED, 400L)
        val stage2 = FakePool("cold-programs", PoolRole.CACHE, AccountingAccuracy.ESTIMATED, ReclaimStage.STAGE_2_COLD_ARTIFACTS, 400L)
        val live = FakePool("live-terminal", PoolRole.LIVE, AccountingAccuracy.EXACT, ReclaimStage.NONE, 500L)
        val persistent = FakePool("user-history", PoolRole.PERSISTENT, AccountingAccuracy.ESTIMATED, ReclaimStage.NONE, 300L)

        budget.registerPool(stage2)
        budget.registerPool(stage1)
        budget.registerPool(live)
        budget.registerPool(persistent)

        val freedModerate = budget.reclaimToTarget(targetCacheBytes = 500L, aggressive = false)
        assertEquals(300L, freedModerate)
        assertEquals(100L, stage1.currentBytes)
        assertEquals(400L, stage2.currentBytes)
        assertEquals(0, stage2.reclaimCalls)
        assertEquals(500L, live.currentBytes)
        assertEquals(300L, persistent.currentBytes)

        val freedCritical = budget.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
        assertEquals(500L, freedCritical)
        assertEquals(0L, stage1.currentBytes)
        assertEquals(0L, stage2.currentBytes)
        assertEquals(500L, live.currentBytes)
        assertEquals(300L, persistent.currentBytes)
    }

    @Test
    fun eachTrimLevelKeepsTheDocumentedCacheFractionAndProtectsLivePools() {
        val cases = listOf(
            Triple(0, 800L, false),
            Triple(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE, 800L, false),
            Triple(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW, 400L, false),
            Triple(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, 0L, true),
            Triple(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, 400L, false),
            Triple(ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, 200L, false),
            Triple(ComponentCallbacks2.TRIM_MEMORY_MODERATE, 200L, false),
            Triple(ComponentCallbacks2.TRIM_MEMORY_COMPLETE, 0L, true),
            Triple(14, 400L, false), Triple(19, 0L, true), Triple(39, 400L, false), Triple(79, 200L, false), Triple(81, 0L, true),
        )
        for ((level, retained, aggressive) in cases) {
            val budget = MemoryBudget(totalLimitBytes = 1_000L, headroomBytes = 200L)
            val early = FakePool("early", PoolRole.CACHE, AccountingAccuracy.EXACT, ReclaimStage.STAGE_1_OBSOLETE_AND_UNUSED, 100L)
            val late = FakePool("late", PoolRole.CACHE, AccountingAccuracy.EXACT, ReclaimStage.STAGE_2_COLD_ARTIFACTS, 700L)
            val live = FakePool("live", PoolRole.LIVE, AccountingAccuracy.EXACT, ReclaimStage.NONE, 500L)
            val persistent = FakePool("state", PoolRole.PERSISTENT, AccountingAccuracy.EXACT, ReclaimStage.NONE, 300L)
            listOf(late, early, live, persistent).forEach(budget::registerPool)
            assertEquals("level $level freed", 800L - retained, budget.onTrimMemory(level))
            assertEquals("level $level retained", retained, early.currentBytes + late.currentBytes)
            assertEquals("level $level stage1", if (retained == 800L) 100L else 0L, early.currentBytes)
            assertTrue((early.aggressiveCalls + late.aggressiveCalls).all { it == aggressive })
            assertEquals(500L, live.currentBytes)
            assertEquals(300L, persistent.currentBytes)
            assertEquals(0, live.reclaimCalls)
            assertEquals(0, persistent.reclaimCalls)
            assertEquals(level, budget.snapshot().pressureLevel)
        }
    }

    @Test
    fun visibleReturnReenablesOptionalAllocationsWithoutIgnoringActivePressure() {
        val levels = listOf(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, ComponentCallbacks2.TRIM_MEMORY_BACKGROUND, ComponentCallbacks2.TRIM_MEMORY_MODERATE, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        for (level in levels) {
            val budget = MemoryBudget(totalLimitBytes = 1_000L, headroomBytes = 200L)
            budget.onTrimMemory(level)
            assertNull(budget.tryReserve("img", 1L, WorkPriority.NEARBY))
            budget.tryReserve("img", 1L, WorkPriority.INTERACTIVE)!!.close()
            budget.onUiVisible()
            assertEquals(0, budget.snapshot().pressureLevel)
            budget.tryReserve("img", 1L, WorkPriority.NEARBY)!!.close()
            budget.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)
            budget.onUiVisible()
            assertEquals(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, budget.snapshot().pressureLevel)
            assertNull(budget.tryReserve("img", 1L, WorkPriority.NEARBY))
        }
    }

    @Test
    fun repeatedPressureSignalsAndCacheChurnStabilize() {
        val budget = MemoryBudget(totalLimitBytes = 1_000L, headroomBytes = 200L)
        val cache = FakePool("compiled-churn", PoolRole.CACHE, AccountingAccuracy.ESTIMATED, ReclaimStage.STAGE_2_COLD_ARTIFACTS, 0L)
        budget.registerPool(cache)

        repeat(10) { cycle ->
            cache.currentBytes += 300L
            cache.currentEntries += 3
            budget.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertTrue("cycle $cycle exceeded target", cache.currentBytes <= 400L)
        }
        budget.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(0L, cache.currentBytes)
        budget.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_COMPLETE)
        assertEquals(0L, cache.currentBytes)
    }

    @Test
    fun headroomReservesCapacityForInteractiveOverOptionalAndReleasesOnFailure() {
        val budget = MemoryBudget(totalLimitBytes = 1_000L, headroomBytes = 300L, throttleRatio = 0.85)
        val cache = FakePool("cache", PoolRole.CACHE, AccountingAccuracy.EXACT, ReclaimStage.STAGE_1_OBSOLETE_AND_UNUSED, 550L)
        budget.registerPool(cache)

        val refusedOptional = budget.tryReserve("cache", 100L, WorkPriority.DEFERRABLE, optional = true)
        assertNull(refusedOptional)
        assertEquals(1L, budget.snapshot().throttledAllocations)

        val allowedInteractive = budget.tryReserve("live", 200L, WorkPriority.INTERACTIVE, optional = false)
        assertNotNull(allowedInteractive)
        assertEquals(200L, budget.snapshot().reservedBytes)

        try {
            error("simulated allocation failure")
        } catch (_: IllegalStateException) {
            allowedInteractive!!.close()
        }
        assertEquals(0L, budget.snapshot().reservedBytes)
    }

    @Test
    fun concurrentReservationsRespectLimitAndReleaseCleanly() =
        runBlocking {
            val budget = MemoryBudget(totalLimitBytes = 1_000L, headroomBytes = 0L, throttleRatio = 1.0)
            val granted = AtomicInteger(0)
            val jobs =
                (1..20).map {
                    async {
                        val r = budget.tryReserve("pool", 100L, WorkPriority.NEARBY, optional = true)
                        if (r != null) {
                            granted.incrementAndGet()
                            r.close()
                        }
                    }
                }
            jobs.awaitAll()
            assertTrue(granted.get() > 0)
            assertEquals(0L, budget.snapshot().reservedBytes)
        }

    @Test
    fun decodedImagesDoesNotDoubleCountAndPreservesHeldImagesOnTrim() =
        runBlocking {
            val budget = MemoryBudget(totalLimitBytes = 10_000L, headroomBytes = 2_000L)
            val decoded = DecodedImages<String>(budgetBytes = 10_000L, memoryBudget = budget)

            decoded.load("img-visible", WorkPriority.INTERACTIVE) { Decoded("bmp1", 1_000L) }
            decoded.hold("img-visible")
            decoded.load("img-offscreen", WorkPriority.INTERACTIVE) { Decoded("bmp2", 1_500L) }

            val snapBefore = budget.snapshot()
            assertEquals(1, snapBefore.pools.count { it.id == "widget-images" })
            assertEquals(2_500L, snapBefore.exactBytes)

            budget.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL)

            val snapAfter = budget.snapshot()
            assertEquals(1_000L, snapAfter.exactBytes)
            assertNotNull(decoded.peek("img-visible"))
            assertNull(decoded.peek("img-offscreen"))

            val throttled =
                runCatching {
                    decoded.load("img-optional", WorkPriority.DEFERRABLE) { Decoded("bmp3", 500L) }
                }.exceptionOrNull()
            assertTrue(throttled is AdmissionRefused)
        }
}
