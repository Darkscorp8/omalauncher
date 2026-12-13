package dev.omalauncher.system

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CoalescedTest {
    @Test
    fun requestsThatArriveWhileRunningBecomeOneMoreRun() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runs = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val coalesced =
            Coalesced(scope) {
                if (runs.incrementAndGet() == 1) {
                    started.complete(Unit)
                    release.await()
                }
            }
        coalesced.request()
        withTimeout(5_000) { started.await() }
        repeat(5) { coalesced.request() }
        release.complete(Unit)
        val deadline = System.currentTimeMillis() + 5_000
        while (runs.get() < 2 && System.currentTimeMillis() < deadline) delay(5)
        delay(100)
        assertEquals(2, runs.get())
        scope.cancel()
    }

    @Test
    fun anIdleRequestRunsAtOnce() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val runs = AtomicInteger()
        val done = CompletableDeferred<Unit>()
        Coalesced(scope) {
            runs.incrementAndGet()
            done.complete(Unit)
        }.request()
        withTimeout(5_000) { done.await() }
        assertEquals(1, runs.get())
        scope.cancel()
    }
}
