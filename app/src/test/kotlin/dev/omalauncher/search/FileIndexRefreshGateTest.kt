package dev.omalauncher.search

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FileIndexRefreshGateTest {
    private class Index(val generation: Int, val scan: Int)

    private class Fixture {
        val gate = FileIndexRefreshGate<Index>()
        var generation = 0
        var current = Index(-1, 0)
        var now = 100L
        var lastBuild = 0L
        var scans = 0
        var saves = 0
        var saved = 0
        var beforeScan: suspend () -> Unit = {}
        var duringSave: suspend () -> Unit = {}

        private fun fresh(index: Index, age: Long) =
            index.generation == generation && now - lastBuild in 0 until age

        suspend fun refresh(age: Long = 300L) {
            val initial = current
            if (fresh(initial, age)) return
            gate.refresh(initial, { current }, { fresh(it, age) }, ::rebuild)
        }

        suspend fun force() = gate.force(::rebuild)

        private suspend fun rebuild(): Index? {
            val captured = generation
            val scan = ++scans
            beforeScan()
            if (captured != generation) return null
            val built = Index(captured, scan)
            current = built
            lastBuild = now
            saves++
            duringSave()
            saved++
            return built
        }
    }

    @Test fun simultaneousStaleRequestsShareOneCompletedScanAndOneSave() = runTest {
        val fixture = Fixture()
        val release = CompletableDeferred<Unit>()
        fixture.beforeScan = { if (fixture.scans == 1) release.await() }
        val requests = List(20) { async { fixture.refresh() } }
        runCurrent()
        assertEquals(1, fixture.scans)
        assertEquals(0, fixture.saves)
        release.complete(Unit)
        requests.awaitAll()
        assertEquals(1, fixture.scans)
        assertEquals(1, fixture.saves)
        assertEquals(1, fixture.saved)
        assertEquals(0, fixture.current.generation)
        fixture.refresh()
        assertEquals(1, fixture.scans)
    }

    @Test fun explicitForcedRefreshesAlwaysRunEvenWhenAnotherRefreshMadeIndexFresh() = runTest {
        val fixture = Fixture()
        val release = CompletableDeferred<Unit>()
        fixture.beforeScan = { if (fixture.scans == 1) release.await() }
        val first = async { fixture.refresh() }
        runCurrent()
        val second = async { fixture.force() }
        val third = async { fixture.force() }
        runCurrent()
        release.complete(Unit)
        listOf(first, second, third).awaitAll()
        assertEquals(3, fixture.scans)
        assertEquals(3, fixture.saved)
        assertEquals(3, fixture.current.scan)
    }

    @Test fun discardedGenerationDoesNotCountAsCompletedAndWaitingRequestRetries() = runTest {
        val fixture = Fixture()
        val release = CompletableDeferred<Unit>()
        fixture.beforeScan = { if (fixture.scans == 1) release.await() }
        val first = async { fixture.refresh() }
        runCurrent()
        val second = async { fixture.refresh() }
        runCurrent()
        fixture.generation++
        release.complete(Unit)
        listOf(first, second).awaitAll()
        assertEquals(2, fixture.scans)
        assertEquals(1, fixture.saves)
        assertEquals(1, fixture.saved)
        assertEquals(1, fixture.current.generation)
    }

    @Test fun generationChangeAfterPublicationStillMakesWaitingRequestStale() = runTest {
        val fixture = Fixture()
        val scan = CompletableDeferred<Unit>()
        val save = CompletableDeferred<Unit>()
        fixture.beforeScan = { if (fixture.scans == 1) scan.await() }
        fixture.duringSave = { if (fixture.saves == 1) save.await() }
        val first = async { fixture.refresh() }
        runCurrent()
        val second = async { fixture.refresh() }
        runCurrent()
        scan.complete(Unit)
        runCurrent()
        assertEquals(1, fixture.saves)
        fixture.generation++
        save.complete(Unit)
        listOf(first, second).awaitAll()
        assertEquals(2, fixture.scans)
        assertEquals(2, fixture.saved)
        assertEquals(1, fixture.current.generation)
    }

    @Test fun canceledScanDoesNotSatisfyWaitingStaleRequest() = runTest {
        val fixture = Fixture()
        val wait = CompletableDeferred<Unit>()
        fixture.beforeScan = { if (fixture.scans == 1) wait.await() }
        val first = async { fixture.refresh() }
        runCurrent()
        val second = async { fixture.refresh() }
        runCurrent()
        first.cancelAndJoin()
        second.await()
        assertEquals(2, fixture.scans)
        assertEquals(1, fixture.saved)
        assertEquals(2, fixture.current.scan)
    }

    @Test fun canceledSaveAfterPublicationDoesNotSatisfyAlreadyWaitingStaleRequest() = runTest {
        val fixture = Fixture()
        val scan = CompletableDeferred<Unit>()
        val save = CompletableDeferred<Unit>()
        fixture.beforeScan = { if (fixture.scans == 1) scan.await() }
        fixture.duringSave = { if (fixture.saves == 1) save.await() }
        val first = async { fixture.refresh() }
        runCurrent()
        val second = async { fixture.refresh() }
        runCurrent()
        scan.complete(Unit)
        runCurrent()
        assertEquals(1, fixture.current.scan)
        assertEquals(1, fixture.saves)
        assertEquals(0, fixture.saved)
        first.cancelAndJoin()
        second.await()
        assertEquals(2, fixture.scans)
        assertEquals(2, fixture.saves)
        assertEquals(1, fixture.saved)
        assertEquals(2, fixture.current.scan)
    }

    @Test fun canceledQueuedRequestNeverStartsAnotherScan() = runTest {
        val fixture = Fixture()
        val release = CompletableDeferred<Unit>()
        fixture.beforeScan = { if (fixture.scans == 1) release.await() }
        val first = async { fixture.refresh() }
        runCurrent()
        val second = async { fixture.refresh() }
        runCurrent()
        second.cancelAndJoin()
        release.complete(Unit)
        first.await()
        assertEquals(1, fixture.scans)
        assertEquals(1, fixture.saved)
    }

    @Test fun clockRollbackAndZeroMaxAgeDoNotCoalesce() = runTest {
        val fixture = Fixture()
        fixture.refresh()
        fixture.now = 50
        fixture.refresh()
        assertEquals(2, fixture.scans)
        val release = CompletableDeferred<Unit>()
        fixture.beforeScan = { if (fixture.scans == 3) release.await() }
        val first = async { fixture.refresh(0) }
        runCurrent()
        val second = async { fixture.refresh(0) }
        runCurrent()
        release.complete(Unit)
        listOf(first, second).awaitAll()
        assertEquals(4, fixture.scans)
        assertEquals(4, fixture.saved)
    }

    @Test fun staleCheckThatBecomesFreshByClockAloneWithoutNewBuildStillRuns() = runTest {
        val fixture = Fixture()
        fixture.refresh()
        val initial = fixture.current
        val release = CompletableDeferred<Unit>()
        val lock = async { fixture.gate.locked { release.await() } }
        runCurrent()
        fixture.now = 500
        val waiting = async { fixture.refresh() }
        runCurrent()
        fixture.now = 110
        release.complete(Unit)
        lock.await()
        waiting.await()
        assertFalse(initial === fixture.current)
        assertEquals(2, fixture.scans)
    }

    @Test fun loadLockAndRefreshUseSameMutex() = runTest {
        val fixture = Fixture()
        val release = CompletableDeferred<Unit>()
        var loaded = false
        val load = async { fixture.gate.locked { release.await(); loaded = true } }
        runCurrent()
        val force = async { fixture.force() }
        runCurrent()
        assertFalse(loaded)
        assertEquals(0, fixture.scans)
        release.complete(Unit)
        load.await()
        force.await()
        assertTrue(loaded)
        assertEquals(1, fixture.scans)
    }
}
