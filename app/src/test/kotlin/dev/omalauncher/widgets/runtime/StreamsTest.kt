package dev.omalauncher.widgets.runtime

import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.system.Owner
import dev.omalauncher.system.Producer
import dev.omalauncher.system.ResourceKind
import dev.omalauncher.system.ResourceLedger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class StreamsTest {
    private lateinit var scope: CoroutineScope
    private val ledger = ResourceLedger()
    private val pipe = PipedOutputStream()
    private val output = PipedInputStream(pipe)
    private val starts = AtomicInteger()
    private val owners = Collections.synchronizedList(ArrayList<GuestOwner>())
    private val kills = AtomicInteger()

    @Before fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }

    @After fun tearDown() {
        pipe.close()
        scope.cancel()
    }

    private fun streams() =
        Streams(
            scope,
            ledger,
            LINGER_MS,
            { _, owner ->
                owners += owner
                starts.incrementAndGet()
                FakeProcess(output)
            },
            { kills.incrementAndGet() },
        )

    private fun open(kind: ResourceKind) = ledger.snapshot().open.getValue(kind)

    private suspend fun eventually(check: () -> Boolean) =
        withTimeout(5_000) {
            while (!check()) delay(10)
        }

    @Test fun aSharedProducerSurvivesItsFirstSubscriberAndClosesAfterTheLast() =
        within {
            val streams = streams()
            val first = Collections.synchronizedList(ArrayList<String>())
            val second = Collections.synchronizedList(ArrayList<String>())
            val a = launch(Dispatchers.Default) { streams.collect("w1", "feed") { first += it } }
            val b = launch(Dispatchers.Default) { streams.collect("w2", "feed") { second += it } }
            eventually { ledger.snapshot().shared == listOf(Producer(ResourceKind.STREAM_PROCESS, Owner.SHARED, 2)) }
            pipe.write("one\n".toByteArray())
            eventually { "one" in first && "one" in second }
            assertEquals(1, starts.get())

            a.cancelAndJoin()
            delay(LINGER_MS * 4)
            assertEquals(0, kills.get())
            assertEquals(1, open(ResourceKind.STREAM_PROCESS))
            assertEquals(listOf(Producer(ResourceKind.STREAM_PROCESS, Owner.SHARED, 1)), ledger.snapshot().shared)

            pipe.write("two\n".toByteArray())
            eventually { "two" in second }
            b.cancelAndJoin()
            eventually { kills.get() == 1 }
            eventually { open(ResourceKind.STREAM_PROCESS) == 0 }
            assertEquals(1, starts.get())
            assertEquals(0, ledger.snapshot().overdueCount)
        }

    @Test fun aFailedStartLeavesNothingOpen() =
        within {
            val failing = Streams(scope, ledger, LINGER_MS, { _, _ -> error("no guest") }, { kills.incrementAndGet() })
            failing.collect("w1", "feed") {}
            assertEquals(0, open(ResourceKind.STREAM_PROCESS))
            assertEquals(0, kills.get())
        }

    @Test fun aStreamIsOwnedByTheWidgetThatOpenedItAndAWidgetSharingItDoesNotChangeTheOwner() =
        within {
            val streams = streams()
            val a = launch(Dispatchers.Default) { streams.collect("w1", "feed") {} }
            eventually { starts.get() == 1 }
            val b = launch(Dispatchers.Default) { streams.collect("w2", "feed") {} }
            eventually { ledger.snapshot().shared == listOf(Producer(ResourceKind.STREAM_PROCESS, Owner.SHARED, 2)) }
            val c = launch(Dispatchers.Default) { streams.collect("w2", "other") {} }
            eventually { starts.get() == 2 }
            assertEquals(listOf(GuestOwner.WidgetStream("w1"), GuestOwner.WidgetStream("w2")), owners.toList())
            a.cancelAndJoin()
            b.cancelAndJoin()
            c.cancelAndJoin()
        }


    @Test fun finiteCommandsRetireTheirSharingJobsRatherThanRetainingAnIdleFlowPerCommand() =
        within {
            val finite = Streams(scope, ledger, LINGER_MS, { _, _ ->
                starts.incrementAndGet()
                FakeProcess(ByteArrayInputStream("line\n".toByteArray()))
            }, { kills.incrementAndGet() })
            repeat(100) { i ->
                val lines = ArrayList<String>()
                finite.collect("w1", "feed-$i") { lines += it }
                assertEquals(listOf("line"), lines)
            }
            eventually { scope.coroutineContext[Job]!!.children.count() == 0 }
            assertEquals(100, starts.get())
            assertEquals(100, kills.get())
            assertEquals(0, open(ResourceKind.STREAM_PROCESS))
        }

    @Test fun rejoiningAndLeavingAgainRestartsOnlyTheLatestLingerDeadline() =
        within {
            val pipes = ConcurrentHashMap<Process, PipedOutputStream>()
            val live = Streams(scope, ledger, 1_000L, { _, _ ->
                val writer = PipedOutputStream()
                starts.incrementAndGet()
                FakeProcess(PipedInputStream(writer)).also { pipes[it] = writer }
            }, { process ->
                pipes.remove(process)?.close()
                kills.incrementAndGet()
            })
            try {
                val first = launch(Dispatchers.Default) { live.collect("w1", "feed") {} }
                eventually { open(ResourceKind.STREAM_PROCESS) == 1 }
                first.cancelAndJoin()
                delay(600L)
                val second = launch(Dispatchers.Default) { live.collect("w2", "feed") {} }
                eventually { ledger.snapshot().shared.single().claimants == 1 }
                second.cancelAndJoin()
                delay(500L)
                val third = launch(Dispatchers.Default) { live.collect("w3", "feed") {} }
                eventually { ledger.snapshot().shared.single().claimants == 1 }
                assertEquals(1, starts.get())
                assertEquals(0, kills.get())
                third.cancelAndJoin()
                eventually { kills.get() == 1 && open(ResourceKind.STREAM_PROCESS) == 0 }
                eventually { scope.coroutineContext[Job]!!.children.count() == 0 }
            } finally {
                pipes.values.forEach { it.close() }
            }
        }

    @Test fun aReplacementWaitsForTheOldProcessReaderAndKillToComplete() =
        within {
            val pipes = ConcurrentHashMap<Process, PipedOutputStream>()
            val killEntered = CompletableDeferred<Unit>()
            val allowKill = CountDownLatch(1)
            val live = Streams(scope, ledger, LINGER_MS, { _, _ ->
                val writer = PipedOutputStream()
                starts.incrementAndGet()
                FakeProcess(PipedInputStream(writer)).also { pipes[it] = writer }
            }, { process ->
                if (kills.incrementAndGet() == 1) {
                    killEntered.complete(Unit)
                    check(allowKill.await(5, TimeUnit.SECONDS))
                }
                pipes.remove(process)?.close()
            })
            try {
                val first = launch(Dispatchers.Default) { live.collect("w1", "feed") {} }
                eventually { starts.get() == 1 && open(ResourceKind.STREAM_PROCESS) == 1 }
                first.cancelAndJoin()
                killEntered.await()
                val replacement = launch(Dispatchers.Default) { live.collect("w2", "feed") {} }
                delay(100L)
                assertEquals(1, starts.get())
                assertEquals(1, open(ResourceKind.STREAM_PROCESS))
                allowKill.countDown()
                eventually { starts.get() == 2 && open(ResourceKind.STREAM_PROCESS) == 1 }
                replacement.cancelAndJoin()
                eventually { scope.coroutineContext[Job]!!.children.count() == 0 }
                assertEquals(2, kills.get())
                assertEquals(0, open(ResourceKind.STREAM_PROCESS))
            } finally {
                allowKill.countDown()
                pipes.values.forEach { it.close() }
            }
        }

    @Test fun anOpenProcessIsReleasedIfRegisteringItsResourceFails() =
        within {
            val values = runCatching {
                processLines(
                    kill = { kills.incrementAndGet() },
                    started = { error("registration failed") },
                    start = { FakeProcess(ByteArrayInputStream("".toByteArray())) },
                ).toList()
            }
            assertTrue(values.isFailure)
            assertEquals("registration failed", values.exceptionOrNull()?.message)
            assertEquals(1, kills.get())
        }

    private class FakeProcess(
        private val out: InputStream,
    ) : Process() {
        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()

        override fun getInputStream(): InputStream = out

        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))

        override fun waitFor(): Int = 0

        override fun exitValue(): Int = 0

        override fun destroy() {}
    }

    private companion object {
        const val LINGER_MS = 50L
        const val TEST_MS = 20_000L
    }

    private fun within(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(TEST_MS) { block() } }

    private fun lines(
        script: String,
        readerMs: Long,
    ) = runBlocking { withTimeout(10_000) { processLines { ProcessBuilder("bash", "-c", script).start() }.onEach { delay(readerMs) }.toList() } }

    @Test
    fun `a slow reader still gets the newest line of a burst and its end`() {
        assertEquals(listOf("5000", null), lines("seq 1 5000", readerMs = 2).takeLast(2))
    }

    @Test
    fun `a few lines all arrive in order`() {
        assertEquals(listOf("1", "2", "3", null), lines("seq 1 3", readerMs = 0))
    }
}
