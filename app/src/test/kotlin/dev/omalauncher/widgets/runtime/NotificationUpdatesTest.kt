package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NotificationUpdatesTest {
    @Test
    fun queuedInvalidationsProduceOneFreshSnapshotAfterASlowRead() = runTest {
        suspend fun exercise(latest: Boolean): Pair<Int, List<Int>> {
            val state = MutableStateFlow(0)
            val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 256)
            val sources: List<Flow<Any>> = listOf(state, changes)
            val initial = CompletableDeferred<Unit>()
            val finish = CompletableDeferred<Unit>()
            var reads = 0
            var revision = 0
            val values = ArrayList<Int>()
            val read: suspend () -> Int = {
                val observed = revision
                if (++reads == 1) {
                    initial.complete(Unit)
                    finish.await()
                }
                observed
            }
            val flow =
                if (latest) notificationSnapshots(sources, read)
                else sources.merge().map { read() }.distinctUntilChanged()
            val collecting = launch { flow.collect { values += it } }
            runCurrent()
            initial.await()
            repeat(200) {
                revision++
                assertTrue(changes.tryEmit(Unit))
                runCurrent()
            }
            finish.complete(Unit)
            runCurrent()
            assertEquals(listOf(0, 200), values)
            collecting.cancelAndJoin()
            assertEquals(0, state.subscriptionCount.value)
            assertEquals(0, changes.subscriptionCount.value)
            return reads to values
        }
        assertEquals(201, exercise(false).first)
        assertEquals(2, exercise(true).first)
    }

    @Test
    fun everyColdReaderGetsFreshStateAndReleasesItsSignalSubscriptions() = runTest {
        val state = MutableStateFlow(0)
        val connections = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val changes: List<Flow<Any>> = listOf(state, connections)
        var privateRevision = 0
        var reads = 0
        val source = notificationSnapshots(changes) { reads++; privateRevision }
        assertEquals(0, state.subscriptionCount.value)
        assertEquals(0, connections.subscriptionCount.value)
        repeat(100) {
            privateRevision++
            val values = mutableListOf<Int>()
            val collector = launch { source.collect { values += it } }
            runCurrent()
            assertEquals(listOf(privateRevision), values)
            collector.cancelAndJoin()
            assertEquals(0, state.subscriptionCount.value)
            assertEquals(0, connections.subscriptionCount.value)
        }
        assertEquals(100, reads)
    }
}
