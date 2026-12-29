package dev.omalauncher.linux

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogRefreshGateTest {
    @Test
    fun everySerialRequestGetsAFreshScan() = runBlocking {
        val gate = CatalogRefreshGate()
        var scans = 0
        repeat(10) { gate.refresh { scans++ } }
        assertEquals(10, scans)
    }

    @Test
    fun concurrentRequestsAfterTheScanStartsShareOneNewerScan() = runBlocking {
        val gate = CatalogRefreshGate()
        val firstDone = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val secondDone = CompletableDeferred<Unit>()
        val observed = mutableListOf<Int>()
        var version = 1
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.refresh {
                observed += version
                firstDone.await()
            }
        }
        version = 2
        val waiters = List(100) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                gate.refresh {
                    observed += version
                    secondStarted.complete(Unit)
                    secondDone.await()
                }
                assertEquals(listOf(1, 2), observed)
            }
        }
        assertEquals(listOf(1), observed)
        firstDone.complete(Unit)
        first.join()
        secondStarted.await()
        assertEquals(listOf(1, 2), observed)
        version = 3
        val later = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.refresh { observed += version }
        }
        secondDone.complete(Unit)
        (waiters + later).joinAll()
        assertEquals(listOf(1, 2, 3), observed)
    }

    @Test
    fun cancellationCannotMarkAnIncompleteScanAsFresh() = runBlocking {
        val gate = CatalogRefreshGate()
        var scans = 0
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.refresh {
                scans++
                CompletableDeferred<Unit>().await()
            }
        }
        val next = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.refresh { scans++ }
        }
        first.cancelAndJoin()
        next.join()
        assertEquals(2, scans)
    }

    @Test
    fun exceptionDoesNotCompleteARequest() = runBlocking {
        val gate = CatalogRefreshGate()
        assertEquals("failed", runCatching { gate.refresh { error("failed") } }.exceptionOrNull()?.message)
        var scans = 0
        gate.refresh { scans++ }
        assertEquals(1, scans)
    }

    @Test
    fun clearingRetiresQueuedRequestsFromTheRemovedInstallation() = runBlocking {
        val gate = CatalogRefreshGate()
        val unblock = CompletableDeferred<Unit>()
        val values = mutableListOf<Int>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            gate.refresh { values += 1; unblock.await() }
        }
        val clear = launch(start = CoroutineStart.UNDISPATCHED) { gate.clear { values.clear() } }
        val stale = launch(start = CoroutineStart.UNDISPATCHED) { gate.refresh { values += 2 } }
        unblock.complete(Unit)
        listOf(first, clear, stale).joinAll()
        assertEquals(emptyList<Int>(), values)
        gate.refresh { values += 3 }
        assertEquals(listOf(3), values)
    }
}
