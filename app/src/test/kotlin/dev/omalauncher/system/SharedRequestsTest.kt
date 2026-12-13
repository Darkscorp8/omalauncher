package dev.omalauncher.system

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SharedRequestsTest {
    @Test fun callersOfOneKeyShareOneRun() =
        runBlocking {
            withTimeout(TEST_MS) {
                val requests = SharedRequests<String, Int>(this, windowMillis = WINDOW_MS, now = { 0L })
                val runs = AtomicInteger(0)
                val gate = CompletableDeferred<Unit>()
                val first =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        requests.run("k") {
                            runs.incrementAndGet()
                            gate.await()
                            7
                        }
                    }
                val second = async(start = CoroutineStart.UNDISPATCHED) { requests.run("k") { 8 } }
                gate.complete(Unit)
                assertEquals(7, first.await())
                assertEquals(7, second.await())
                assertEquals(1, runs.get())
            }
        }

    @Test fun aCancelledCallerLeavesTheRunForTheOthers() =
        runBlocking {
            withTimeout(TEST_MS) {
                val requests = SharedRequests<String, Int>(this, windowMillis = WINDOW_MS, now = { 0L })
                val started = CompletableDeferred<Unit>()
                val gate = CompletableDeferred<Unit>()
                val leaving =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        requests.run("k") {
                            started.complete(Unit)
                            gate.await()
                            1
                        }
                    }
                val staying = async(start = CoroutineStart.UNDISPATCHED) { requests.run("k") { 2 } }
                started.await()
                leaving.cancelAndJoin()
                gate.complete(Unit)
                assertEquals(1, staying.await())
            }
        }

    @Test fun theLastCallerLeavingCancelsTheRun() =
        runBlocking {
            withTimeout(TEST_MS) {
                val requests = SharedRequests<String, Int>(this, windowMillis = WINDOW_MS, now = { 0L })
                val started = CompletableDeferred<Unit>()
                val workCancelled = CompletableDeferred<Unit>()
                val only =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        requests.run("k") {
                            started.complete(Unit)
                            try {
                                CompletableDeferred<Int>().await()
                            } catch (e: CancellationException) {
                                workCancelled.complete(Unit)
                                throw e
                            }
                        }
                    }
                started.await()
                only.cancelAndJoin()
                workCancelled.await()
            }
        }

    @Test fun aRequestAfterTheLastCallerLeftStartsNewWork() =
        runBlocking {
            withTimeout(TEST_MS) {
                val requests = SharedRequests<String, Int>(this, windowMillis = WINDOW_MS, now = { 0L })
                val started = CompletableDeferred<Unit>()
                val only =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        requests.run("k") {
                            started.complete(Unit)
                            CompletableDeferred<Int>().await()
                        }
                    }
                started.await()
                only.cancelAndJoin()
                assertEquals(2, requests.run("k") { 2 })
            }
        }

    @Test fun aFinishedResultIsReusedOnlyWithinTheWindow() =
        runBlocking {
            withTimeout(TEST_MS) {
                var clock = 0L
                val requests = SharedRequests<String, Int>(this, windowMillis = WINDOW_MS, now = { clock })
                assertEquals(1, requests.run("k") { 1 })
                clock = WINDOW_MS - 1
                assertEquals(1, requests.run("k") { 2 })
                clock = WINDOW_MS
                assertEquals(3, requests.run("k") { 3 })
            }
        }

    private companion object {
        const val TEST_MS = 10_000L
        const val WINDOW_MS = 1000L
    }
}
