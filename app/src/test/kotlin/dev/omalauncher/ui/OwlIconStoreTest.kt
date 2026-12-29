package dev.omalauncher.ui

import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshotFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class OwlIconStoreTest {
    private fun look(
        source: String = "art",
        accent: Int = 1,
        size: Int = 156,
    ) = OwlIconLook(source, accent, size)

    private fun store(
        slots: Int = 3,
        optionalSlots: Int = 1,
        maxPending: Int = 64,
        maxOptional: Int = 24,
        maxEntries: Int = 96,
        maxBytes: Long = 8L * 1024 * 1024,
    ) =
        OwlIconStore<String, Long>(
            slots = slots,
            optionalSlots = optionalSlots,
            maxPending = maxPending,
            maxOptional = maxOptional,
            maxEntries = maxEntries,
            maxBytes = maxBytes,
            sizeOf = { it },
        )

    @Test fun metadataPeekIsPassiveAndDemandCoalescesColorAndMask() {
        val queue = store()
        assertNull(queue.peek("x", look()))
        assertFalse(queue.available("x", look()))
        assertEquals(0, queue.pendingCount())
        assertTrue(queue.offer("x", look(), false, 0))
        assertTrue(queue.offer("x", look(), true, 0))
        repeat(100) {
            assertFalse(queue.offer("x", look(), true, 0))
            assertNull(queue.peek("x", look()))
        }
        val ticket = queue.take(0)!!
        assertTrue(ticket.demand)
        assertNull(queue.take(0))
        assertTrue(queue.finish(ticket, 50L, true, 0))
        assertEquals(50L, queue.peek("x", look()))
        assertTrue(queue.available("x", look()))
        assertFalse(queue.offer("x", look(), true, 0))
        assertEquals(50L, queue.bytes)
        assertEquals(1, queue.entries)
    }

    @Test fun queueCapsSpeculationAndVisibleDemandAlwaysWins() {
        val queue = store(maxPending = 6, maxOptional = 4)
        repeat(100) { queue.offer("warm$it", look(), false, 0) }
        assertEquals(4, queue.pendingCount())
        val optional = queue.take(0)!!
        assertFalse(optional.demand)
        assertNull(queue.take(0))
        repeat(20) { queue.offer("visible$it", look(), true, 0) }
        assertEquals(6, queue.pendingCount())
        val latest = queue.take(0)!!
        val second = queue.take(0)!!
        assertEquals("visible19", latest.name)
        assertEquals("visible18", second.name)
        assertEquals(3, queue.runningCount())
        assertNull(queue.take(0))
        assertTrue(queue.finish(optional, 10, true, 0))
        assertTrue(queue.take(0)!!.demand)
        assertEquals(3, queue.runningCount())
    }

    @Test fun latestVisibleRequestsDoNotStarveOldestWaitingDemand() {
        val queue = store(slots = 1)
        queue.offer("old", look(), true, 0)
        repeat(7) {
            queue.offer("new$it", look(), true, 0)
            val current = queue.take(0)!!
            assertEquals("new$it", current.name)
            queue.finish(current, 1, true, 0)
        }
        queue.offer("new7", look(), true, 0)
        assertEquals("old", queue.take(0)!!.name)
    }

    @Test fun oldSourceOrAccentCannotReplaceNewerAppearance() {
        val queue = store()
        val old = look("old", 1)
        val desired = look("new", 2)
        queue.retain(mapOf("x" to "old"))
        queue.offer("x", old, true, 0)
        val running = queue.take(0)!!
        queue.retain(mapOf("x" to "new"))
        assertFalse(queue.offer("x", old, false, 0))
        assertTrue(queue.offer("x", desired, true, 0))
        val replacement = queue.take(0)!!
        assertTrue(queue.finish(replacement, 30, true, 0))
        assertFalse(queue.finish(running, 100, true, 0))
        assertEquals(30L, queue.peek("x", desired))
        assertNull(queue.peek("x", old))
        val accent = look("new", 3)
        assertTrue(queue.offer("x", accent, true, 0))
        val recoloring = queue.take(0)!!
        assertEquals(30L, queue.peek("x", accent))
        assertFalse(queue.offer("x", desired.copy(accent = 4), false, 0))
        assertTrue(queue.finish(recoloring, 40, true, 0))
        assertEquals(40L, queue.peek("x", accent))
        queue.retain(emptyMap())
        assertNull(queue.peek("x", accent))
        assertEquals(0L, queue.bytes)
    }

    @Test fun supersededAppearanceAndRejectedCurrentSnapshotDropResults() {
        val queue = store()
        queue.offer("x", look(accent = 1), true, 0)
        val old = queue.take(0)!!
        queue.offer("x", look(accent = 2), true, 0)
        val newer = queue.take(0)!!
        assertFalse(queue.finish(old, 1L, true, 0))
        assertFalse(queue.finish(newer, 2L, false, 0))
        assertNull(queue.peek("x", look(accent = 2)))
        assertTrue(queue.offer("x", look(accent = 3), true, 0))
    }

    @Test fun failureRetriesOnceThenCoolsDownAndAChangedSourceCanTryImmediately() {
        val queue = store()
        queue.offer("x", look(), true, 0)
        assertTrue(queue.finish(queue.take(0)!!, null, true, 0))
        assertFalse(queue.available("x", look()))
        assertEquals(1_000L, queue.nextWake(0))
        assertNull(queue.take(999))
        val retry = queue.take(1_000)!!
        assertTrue(queue.finish(retry, null, true, 1_000))
        assertNull(queue.nextWake(1_000))
        assertFalse(queue.offer("x", look(), true, 15_999))
        assertTrue(queue.offer("x", look(), true, 16_000))
        assertTrue(queue.offer("x", look(source = "fixed"), true, 16_000))
        val fixed = queue.take(16_000)!!
        assertEquals("fixed", fixed.look.source)
        assertTrue(queue.finish(fixed, 20, true, 16_000))
        assertEquals(20L, queue.peek("x", look(source = "fixed")))
    }

    @Test fun optionalCompletionCannotRepopulateAfterPressureAndDemandStillWorks() {
        val queue = store()
        queue.offer("warm", look(), false, 0)
        val warm = queue.take(0)!!
        queue.offer("retry", look(), false, 0)
        queue.pauseOptional(1)
        assertEquals(0, queue.pendingCount())
        assertFalse(queue.finish(warm, 100, true, 2))
        assertEquals(0L, queue.bytes)
        assertFalse(queue.offer("retry", look(), false, 20_000))
        assertTrue(queue.offer("visible", look(), true, 20_000))
        assertTrue(queue.finish(queue.take(20_000)!!, 50, true, 20_000))
        assertEquals(50L, queue.trim(0, 20_001))
        assertEquals(0L, queue.bytes)
        assertNull(queue.peek("visible", look()))
        assertTrue(queue.available("visible", look()))
        assertFalse(queue.offer("visible", look(), false, 20_002))
        assertTrue(queue.offer("visible", look(), true, 20_002))
        assertTrue(queue.finish(queue.take(20_002)!!, 50, true, 20_002))
        assertEquals(50L, queue.peek("visible", look()))
    }

    @Test fun optionalWarmResultsNeverDisplaceDemandCacheEvenWithManyRows() {
        val queue = store(maxEntries = 2, maxBytes = 20)
        for (key in listOf("a", "b")) {
            queue.offer(key, look(), true, 0)
            queue.finish(queue.take(0)!!, 10, true, 0)
        }
        repeat(100) {
            val key = "optional$it"
            queue.offer(key, look(), false, 0)
            queue.finish(queue.take(0)!!, 10, true, 0)
            assertEquals(2, queue.entries)
            assertEquals(20L, queue.bytes)
            assertEquals(10L, queue.peek("a", look()))
            assertEquals(10L, queue.peek("b", look()))
            assertTrue(queue.available(key, look()))
            assertFalse(queue.offer(key, look(), false, 0))
        }
        queue.offer("a", look(), true, 0)
        queue.offer("c", look(), true, 0)
        queue.finish(queue.take(0)!!, 10, true, 0)
        assertEquals(10L, queue.peek("a", look()))
        assertNull(queue.peek("b", look()))
        assertEquals(10L, queue.peek("c", look()))
    }

    @Test fun publicationAtomicallyExposesIconAndAvailability() {
        val queue = store()
        queue.offer("x", look(), true, 0)
        val old = Snapshot.takeSnapshot()
        try {
            queue.finish(queue.take(0)!!, 10, true, 0)
            assertEquals(10L, queue.peek("x", look()))
            assertTrue(queue.available("x", look()))
            old.enter {
                assertNull(queue.peek("x", look()))
                assertFalse(queue.available("x", look()))
                assertFalse(queue.offer("x", look(), false, 0))
                assertFalse(queue.offer("x", look(), true, 0))
            }
        } finally {
            old.dispose()
        }
    }

    @Test fun metadataWarmRefillsBoundedQueueWithoutRedecodingEvictedKnownIcons() = runBlocking {
        for (n in listOf(65, 256)) {
            val queue = store(maxEntries = 8, maxBytes = 80)
            val names = (0 until n).map { "owl$it" }
            val progress = Channel<Int>(Channel.CONFLATED)
            val collected =
                launch(Dispatchers.Default) {
                    snapshotFlow {
                        names.count { name ->
                            val available = queue.available(name, look())
                            if (!available) queue.offer(name, look(), false, 0)
                            available
                        }
                    }.collect { progress.send(it) }
                }
            try {
                assertEquals(0, withTimeout(5_000) { progress.receive() })
                val decoded = HashSet<String>()
                withTimeout(8_000) {
                    repeat(n) {
                        var next = queue.take(0)
                        while (next == null) {
                            delay(1)
                            next = queue.take(0)
                        }
                        val ticket = next
                        assertFalse(ticket.demand)
                        assertTrue("duplicate ${ticket.name}", decoded.add(ticket.name))
                        assertTrue(queue.finish(ticket, 10, true, 0))
                        Snapshot.sendApplyNotifications()
                        assertTrue(queue.pendingCount() <= 24)
                        assertTrue(queue.bytes <= 80)
                    }
                    while (progress.receive() != n) {
                        }
                }
                assertEquals(n, decoded.size)
                assertNull(queue.take(0))
                assertEquals(8, queue.entries)
            } finally {
                collected.cancelAndJoin()
            }
        }
    }

    @Test fun pressureCooldownWakesConditionalMetadataEvenWithoutOtherUiChanges() = runBlocking {
        val queue = store()
        val first = Channel<Unit>(Channel.CONFLATED)
        val collected =
            launch(Dispatchers.Default) {
                snapshotFlow {
                    val available = queue.available("conditional", look())
                    if (!available) queue.offer("conditional", look(), false, clock)
                    first.trySend(Unit)
                    available
                }.collect { }
            }
        try {
            withTimeout(5_000) { first.receive() }
            queue.pauseOptional(1)
            assertEquals(0, queue.pendingCount())
            assertEquals(30_000L, queue.nextWake(1))
            assertFalse(queue.resumeOptional(30_000))
            clock = 30_001
            assertTrue(queue.resumeOptional(clock))
            Snapshot.sendApplyNotifications()
            withTimeout(5_000) { while (queue.pendingCount() == 0) delay(1) }
            assertEquals("conditional", queue.take(clock)!!.name)
        } finally {
            collected.cancelAndJoin()
        }
    }

    @Volatile
    private var clock = 0L

    @Test fun randomizedRapidScrollAndRecolorsStayInsideQueueAndByteCaps() {
        val queue = store(maxPending = 16, maxOptional = 8, maxEntries = 12, maxBytes = 120)
        val random = Random(381)
        val sources = (0 until 100).associate { "app$it" to "art$it" }
        queue.retain(sources)
        val active = ArrayList<OwlIconStore.Ticket<String>>()
        repeat(4_000) { i ->
            val key = "app${random.nextInt(100)}"
            val now = i.toLong() * 25
            val wanted = look(sources.getValue(key), random.nextInt(5))
            queue.offer(key, wanted, random.nextBoolean(), now)
            queue.take(now)?.let(active::add)
            if (active.isNotEmpty() && random.nextBoolean()) {
                val completed = active.removeAt(random.nextInt(active.size))
                queue.finish(completed, if (random.nextInt(8) == 0) null else 10L, true, now)
            }
            if (i % 199 == 0) queue.trim(40, now)
            assertTrue(queue.pendingCount() <= 16)
            assertTrue(queue.runningCount() <= 3)
            assertTrue(queue.bytes in 0..120L)
            assertTrue(queue.entries in 0..12)
        }
    }

    @Test fun concurrentDemandProducersNeverOverflowOrDuplicateTickets() {
        val queue = store(maxPending = 32)
        val pool = Executors.newFixedThreadPool(4)
        val gate = CountDownLatch(1)
        try {
            val work = (0 until 4).map { producer ->
                pool.submit {
                    gate.await()
                    repeat(2_000) {
                        queue.offer("app${(it + producer) % 60}", look(), true, it.toLong())
                    }
                }
            }
            gate.countDown()
            work.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
        assertEquals(32, queue.pendingCount())
        val seen = HashSet<String>()
        while (true) {
            val ticket = queue.take(10_000) ?: break
            assertTrue(seen.add(ticket.name))
            assertTrue(queue.finish(ticket, 1, true, 10_000))
        }
        assertEquals(32, seen.size)
        assertEquals(0, queue.runningCount())
    }
}
