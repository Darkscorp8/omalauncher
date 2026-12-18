package dev.omalauncher.widgets.runtime

import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SharedSourceRegistryTest {
    @Test fun policyAllowsPublicGetAndBypassesPrivateAuthCookieAndMutations() {
        assertTrue(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/forecast?city=Berlin&units=c", emptyMap()))
        assertTrue(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/data", mapOf("Accept" to "application/json")))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/data", emptyMap(), method = "POST"))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/data", emptyMap(), body = ByteArray(0)))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/data", mapOf("Authorization" to "Bearer x")))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/data", mapOf("Cookie" to "sid=1")))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/data", mapOf("X-Api-Key" to "k")))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("https://user:pass@api.example.test/data", emptyMap()))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("http://localhost:8080/data", emptyMap()))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("http://192.168.1.50/data", emptyMap()))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("http://127.0.0.1/data", emptyMap()))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/data?token=abc", emptyMap()))
        assertFalse(SourceSharingPolicy.isEligibleHttpSource("https://api.example.test/data?api_key=abc", emptyMap()))
        assertFalse(
            SourceSharingPolicy.isEligibleHttpSource(
                "https://api.example.test/data",
                emptyMap(),
                secretHosts = setOf("api.example.test"),
            ),
        )
    }

    @Test fun redirectPolicyChecksSchemePinAndPrivateTargets() {
        assertTrue(SourceSharingPolicy.isEligibleRedirect("https://a.test/1", "https://b.test/2", null))
        assertFalse(SourceSharingPolicy.isEligibleRedirect("https://a.test/1", "http://b.test/2", null))
        assertFalse(SourceSharingPolicy.isEligibleRedirect("https://a.test/1", "https://b.test/2", "abcd"))
        assertFalse(SourceSharingPolicy.isEligibleRedirect("https://a.test/1", "http://127.0.0.1/2", null))
        assertFalse(SourceSharingPolicy.isEligibleRedirect("https://a.test/1", "https://b.test/2?token=secret", null))
    }

    @Test fun fiveConcurrentSubscribersShareOneRequestAndCountBytesOnce() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stats = SharedSourceStats()
            val registry = SharedSourceRegistry(scope, stats)
            val upstream = AtomicInteger()
            val payload = """{"ok":true}"""
            val key = SharedHttpKey.of("https://api.example.test/v1", emptyMap(), null, 10, "http", 0L, "*", 1L)
            val results =
                (1..5).map {
                    async {
                        registry.run(key, { true }) {
                            upstream.incrementAndGet()
                            delay(100)
                            ShellResult(payload, "", 200)
                        }
                    }
                }.map { it.await() }
            assertEquals(1, upstream.get())
            assertEquals(5, results.size)
            assertTrue(results.all { it.out == payload && it.code == 200 })
            assertEquals(0, registry.activeCount())
            val snap = stats.snapshot()
            assertEquals(1L, snap.requestsMade)
            assertEquals(4L, snap.duplicatesAvoided)
            assertEquals(5L, snap.deliveries)
            assertEquals(payload.toByteArray().size.toLong(), snap.sharedBytes)
            scope.cancel()
        }

    @Test fun cancellingOneLeavesOthersActiveAndFinalCancelAbortsWork() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stats = SharedSourceStats()
            val registry = SharedSourceRegistry(scope, stats)
            val started = CompletableDeferred<Unit>()
            val aborted = CompletableDeferred<Boolean>()
            val key = SharedHttpKey.of("https://api.example.test/slow", emptyMap(), null, 10, "http", 0L, "*", 1L)

            val j1 =
                scope.launch {
                    registry.run(key, { true }) {
                        started.complete(Unit)
                        try {
                            delay(5_000)
                            ShellResult("late", "", 200)
                        } catch (e: CancellationException) {
                            aborted.complete(true)
                            throw e
                        }
                    }
                }
            started.await()
            val j2 =
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    registry.run(key, { true }) { ShellResult("unexpected", "", 200) }
                }
            assertEquals(1L, stats.snapshot().duplicatesAvoided)
            j1.cancel()
            j1.join()
            assertEquals(1, registry.activeCount())
            assertFalse(aborted.isCompleted)
            j2.cancel()
            j2.join()
            assertTrue(aborted.await())
            assertEquals(0, registry.activeCount())
            scope.cancel()
        }

    @Test fun failuresAreNeverCachedAndCachePressureBypassesSafely() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stats = SharedSourceStats()
            val registry = SharedSourceRegistry(scope, stats, maxEntries = 1)
            val k1 = SharedHttpKey.of("https://api.example.test/1", emptyMap(), null, 10, "http", 0L, "*", 1L)
            val k2 = SharedHttpKey.of("https://api.example.test/2", emptyMap(), null, 10, "http", 0L, "*", 1L)
            val attempts = AtomicInteger()

            val r1 =
                registry.run(k1, { true }) {
                    attempts.incrementAndGet()
                    ShellResult("", "offline", -1)
                }
            assertEquals(-1, r1.code)
            assertEquals(0, registry.activeCount())

            val r2 =
                registry.run(k1, { true }) {
                    attempts.incrementAndGet()
                    ShellResult("recovered", "", 200)
                }
            assertEquals(200, r2.code)
            assertEquals(2, attempts.get())

            val gate = CompletableDeferred<Unit>()
            val hold =
                async {
                    registry.run(k1, { true }) {
                        gate.await()
                        ShellResult("one", "", 200)
                    }
                }
            delay(30)
            val overflow = registry.run(k2, { true }) { ShellResult("two", "", 200) }
            assertEquals("two", overflow.out)
            gate.complete(Unit)
            assertEquals("one", hold.await().out)
            assertEquals(0, registry.activeCount())
            scope.cancel()
        }

    @Test fun polledBatchCacheSharesWithinOneBatchAndExpiresOnNextBatch() {
        val stats = SharedSourceStats()
        val cache = PolledBatchCache(stats)
        val calls = AtomicInteger()
        val sample = {
            val n = calls.incrementAndGet()
            Obj(mapOf("uptime" to Num(n.toDouble())))
        }
        val a = cache.getOrSample(1L, "system", null, sample = sample)
        val b = cache.getOrSample(1L, "system", null, sample = sample)
        val c = cache.getOrSample(2L, "system", null, sample = sample)
        val manual = cache.getOrSample(0L, "system", null, sample = sample)
        assertEquals(a, b)
        assertEquals(Num(1.0), (a as Obj).fields["uptime"])
        assertEquals(Num(2.0), (c as Obj).fields["uptime"])
        assertEquals(Num(3.0), (manual as Obj).fields["uptime"])
        assertEquals(3, calls.get())
        assertEquals(1L, stats.snapshot().duplicatesAvoided)
    }
}
