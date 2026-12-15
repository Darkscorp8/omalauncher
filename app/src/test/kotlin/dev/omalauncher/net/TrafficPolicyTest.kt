package dev.omalauncher.net

import dev.omalauncher.linux.ShellResult
import dev.omalauncher.system.Admission
import dev.omalauncher.widgets.runtime.ConnectivitySnapshot
import dev.omalauncher.widgets.runtime.ConnectivityState
import dev.omalauncher.widgets.runtime.SharedHttpKey
import dev.omalauncher.widgets.runtime.SharedSourceRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class TrafficPolicyTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun snapshot(
        state: ConnectivityState = ConnectivityState.VALIDATED,
        transport: String? = "wifi",
        metered: Boolean? = false,
        vpn: Boolean = false,
    ): ConnectivitySnapshot =
        ConnectivitySnapshot(
            available = state != ConnectivityState.UNKNOWN,
            state = state,
            connected = state == ConnectivityState.REACHABLE || state == ConnectivityState.VALIDATED,
            validated = state == ConnectivityState.VALIDATED,
            captivePortal = false,
            transports = listOfNotNull(transport, if (vpn && transport != "vpn") "vpn" else null),
            transport = transport,
            vpn = vpn,
            metered = metered,
            wifi = null,
        )

    @Test
    fun defaultPolicyIsUnrestrictedAndAllowsMeteredAndUnknown() {
        val policyStore = TrafficPolicyStore(File(tmp.root, TrafficPolicyStore.FILE_NAME))
        val usageStore = TrafficUsageStore(File(tmp.root, TrafficUsageStore.FILE_NAME), zoneId = ZoneOffset.UTC)
        val engine = TrafficPolicyEngine(policyStore, usageStore)

        assertTrue(engine.evaluate(TrafficCategory.WIDGETS, snapshot(transport = "cellular", metered = true)) is TrafficDecision.Allowed)
        assertTrue(engine.evaluate(TrafficCategory.UPDATES, ConnectivitySnapshot.UNKNOWN) is TrafficDecision.Allowed)
        val offline = engine.evaluate(TrafficCategory.AGENTS, ConnectivitySnapshot.NONE)
        assertEquals(TrafficDecision.Deferred(DeferReason.OFFLINE, NextOpportunity.WHEN_ONLINE), offline)
    }

    @Test
    fun meteringBearerAndUnknownAreIndependent() {
        val policyStore = TrafficPolicyStore(File(tmp.root, TrafficPolicyStore.FILE_NAME))
        val usageStore = TrafficUsageStore(File(tmp.root, TrafficUsageStore.FILE_NAME), zoneId = ZoneOffset.UTC)
        val engine = TrafficPolicyEngine(policyStore, usageStore)

        policyStore.setCategoryPolicy(TrafficCategory.WIDGETS, CategoryPolicy(mode = TrafficMode.UNMETERED_ONLY))
        assertEquals(
            TrafficDecision.Deferred(DeferReason.METERED_NETWORK, NextOpportunity.WHEN_UNMETERED),
            engine.evaluate(TrafficCategory.WIDGETS, snapshot(transport = "wifi", metered = true)),
        )
        assertTrue(
            engine.evaluate(TrafficCategory.WIDGETS, snapshot(transport = "cellular", metered = false)) is TrafficDecision.Allowed,
        )
        assertEquals(
            TrafficDecision.Deferred(DeferReason.UNKNOWN_NETWORK, NextOpportunity.WHEN_UNMETERED),
            engine.evaluate(TrafficCategory.WIDGETS, ConnectivitySnapshot.UNKNOWN),
        )

        policyStore.setAllowUnknownOnRestricted(true)
        assertTrue(engine.evaluate(TrafficCategory.WIDGETS, ConnectivitySnapshot.UNKNOWN) is TrafficDecision.Allowed)

        policyStore.setAllowUnknownOnRestricted(false)
        policyStore.setCategoryPolicy(TrafficCategory.WIDGETS, CategoryPolicy(mode = TrafficMode.WIFI_ONLY))
        assertEquals(
            TrafficDecision.Deferred(DeferReason.NOT_WIFI, NextOpportunity.WHEN_WIFI),
            engine.evaluate(TrafficCategory.WIDGETS, snapshot(transport = "vpn", metered = false, vpn = true)),
        )
        assertTrue(
            engine.evaluate(TrafficCategory.WIDGETS, snapshot(transport = "wifi", metered = true, vpn = true)) is TrafficDecision.Allowed,
        )
    }

    @Test
    fun sourceOverrideAppliesIndependentlyOfCategoryPolicy() {
        val policyStore = TrafficPolicyStore(File(tmp.root, TrafficPolicyStore.FILE_NAME))
        val usageStore = TrafficUsageStore(File(tmp.root, TrafficUsageStore.FILE_NAME), zoneId = ZoneOffset.UTC)
        val engine = TrafficPolicyEngine(policyStore, usageStore)

        policyStore.setSourceOverride("weather.owl", TrafficMode.WIFI_ONLY)
        val cellular = snapshot(transport = "cellular", metered = true)
        assertTrue(engine.evaluate(TrafficCategory.WIDGETS, cellular, sourceKey = "news.owl") is TrafficDecision.Allowed)
        assertEquals(
            TrafficDecision.Deferred(DeferReason.NOT_WIFI, NextOpportunity.WHEN_WIFI),
            engine.evaluate(TrafficCategory.WIDGETS, cellular, sourceKey = "weather.owl"),
        )
    }

    @Test
    fun budgetsWarnCapResetAcrossClockChangesAndPersist() {
        val now = AtomicLong(1_700_000_000_000L)
        val policyFile = File(tmp.root, TrafficPolicyStore.FILE_NAME)
        val usageFile = File(tmp.root, TrafficUsageStore.FILE_NAME)
        val policyStore = TrafficPolicyStore(policyFile)
        val usageStore = TrafficUsageStore(usageFile, clock = now::get, zoneId = ZoneOffset.UTC)
        val engine = TrafficPolicyEngine(policyStore, usageStore)

        policyStore.setCategoryPolicy(
            TrafficCategory.UPDATES,
            CategoryPolicy(
                mode = TrafficMode.UNRESTRICTED,
                warnBytes = 100L,
                capBytes = 200L,
                resetPeriod = BudgetResetPeriod.DAILY,
            ),
        )
        engine.recordBytes(TrafficCategory.UPDATES, 120L)
        assertEquals(TrafficDecision.Allowed(warningExceeded = true), engine.evaluate(TrafficCategory.UPDATES, snapshot()))

        engine.recordBytes(TrafficCategory.UPDATES, 80L)
        assertEquals(
            TrafficDecision.Deferred(DeferReason.CAP_REACHED, NextOpportunity.NEXT_BUDGET_RESET),
            engine.evaluate(TrafficCategory.UPDATES, snapshot()),
        )
        assertTrue(engine.evaluate(TrafficCategory.UPDATES, snapshot(), overrideOnce = true) is TrafficDecision.Allowed)

        val reloadedPolicy = TrafficPolicyStore(policyFile)
        val reloadedUsage = TrafficUsageStore(usageFile, clock = now::get, zoneId = ZoneOffset.UTC)
        assertEquals(200L, reloadedUsage.snapshot(TrafficCategory.UPDATES, BudgetResetPeriod.DAILY).usedBytes)
        assertEquals(200L, reloadedPolicy.snapshot().policyFor(TrafficCategory.UPDATES).capBytes)
        val rawUsageJson = usageFile.readText()
        assertFalse(rawUsageJson.contains("http"))

        now.addAndGet(25 * 60 * 60 * 1000L)
        assertEquals(0L, reloadedUsage.snapshot(TrafficCategory.UPDATES, BudgetResetPeriod.DAILY).usedBytes)

        now.addAndGet(-48 * 60 * 60 * 1000L)
        reloadedUsage.recordBytes(TrafficCategory.UPDATES, 50L, BudgetResetPeriod.DAILY)
        assertEquals(50L, reloadedUsage.snapshot(TrafficCategory.UPDATES, BudgetResetPeriod.DAILY).usedBytes)
    }

    @Test
    fun sharedSourceChargesOnceAndChecksEverySubscriber() =
        runBlocking {
            val policyStore = TrafficPolicyStore(File(tmp.root, TrafficPolicyStore.FILE_NAME))
            val usageStore = TrafficUsageStore(File(tmp.root, TrafficUsageStore.FILE_NAME), zoneId = ZoneOffset.UTC)
            val engine = TrafficPolicyEngine(policyStore, usageStore)
            policyStore.setSourceOverride("restricted.owl", TrafficMode.WIFI_ONLY)

            val registry = SharedSourceRegistry(this)
            val gate = CompletableDeferred<Unit>()
            val fetchCalls = AtomicInteger(0)
            val key = SharedHttpKey.of("https://example.com/data", emptyMap(), null, 10, "http", 0L, "", 1L)

            suspend fun call(scope: String): ShellResult =
                registry.run(
                    key,
                    allowUrl = { true },
                    checkEligibility = {
                        when (val d = engine.evaluate(TrafficCategory.WIDGETS, snapshot(transport = "cellular", metered = true), sourceKey = scope)) {
                            is TrafficDecision.Allowed -> null
                            is TrafficDecision.Deferred -> ShellResult("", "deferred (${d.reason.wire})", -1)
                        }
                    },
                    onSharedDelivery = { bytes ->
                        engine.recordSharedAvoided(TrafficCategory.WIDGETS, bytes.toLong())
                    },
                ) {
                    fetchCalls.incrementAndGet()
                    gate.await()
                    val body = "hello-world"
                    engine.recordBytes(TrafficCategory.WIDGETS, body.toByteArray().size.toLong())
                    ShellResult(body, "", 200)
                }

            val first = async { call("allowed-a.owl") }
            val second = async { call("allowed-b.owl") }
            val blocked = call("restricted.owl")
            assertEquals(-1, blocked.code)
            assertTrue(blocked.err.contains("not_wifi"))

            gate.complete(Unit)
            assertEquals(200, first.await().code)
            assertEquals(200, second.await().code)
            assertEquals(1, fetchCalls.get())

            val u = usageStore.snapshot(TrafficCategory.WIDGETS, BudgetResetPeriod.MONTHLY)
            assertEquals(11L, u.usedBytes)
            assertEquals(1L, u.requests)
            assertEquals(1L, u.sharedAvoidedRequests)
            assertEquals(11L, u.sharedAvoidedBytes)
        }

    @Test
    fun deferredQueueRetriesSafeTransfersThroughAdmissionAndNeverReplaysWrites() =
        runBlocking {
            val policyStore = TrafficPolicyStore(File(tmp.root, TrafficPolicyStore.FILE_NAME))
            val usageStore = TrafficUsageStore(File(tmp.root, TrafficUsageStore.FILE_NAME), zoneId = ZoneOffset.UTC)
            val admission = Admission("traffic-test", slots = 2, reserved = 1, maxDeferred = 8, agingNanos = 1_000_000_000L)
            val queue = DeferredTransferQueue(admission = admission, scope = this)
            var currentNet = snapshot(transport = "cellular", metered = true)
            val engine = TrafficPolicyEngine(policyStore, usageStore, queue) { currentNet }
            policyStore.setCategoryPolicy(TrafficCategory.UPDATES, CategoryPolicy(mode = TrafficMode.WIFI_ONLY))

            val decision = engine.evaluate(TrafficCategory.UPDATES) as TrafficDecision.Deferred
            assertFalse(
                queue.enqueue("write-1", TrafficCategory.UPDATES, "post", null, decision, isWrite = true, onRun = {}),
            )

            val ran = CompletableDeferred<Boolean>()
            assertTrue(
                queue.enqueue(
                    "read-1",
                    TrafficCategory.UPDATES,
                    "themes",
                    null,
                    decision,
                    isWrite = false,
                    onRun = { override -> ran.complete(override) },
                ),
            )
            assertEquals(1, queue.list().size)

            currentNet = snapshot(transport = "wifi", metered = false)
            assertEquals(1, engine.onConnectivityChanged(currentNet))
            assertFalse(ran.await())
            assertTrue(queue.list().isEmpty())

            val cancelled = AtomicInteger(0)
            queue.enqueue("read-2", TrafficCategory.UPDATES, "rootfs", null, decision, isWrite = false, onRun = {}, onCancel = { cancelled.incrementAndGet() })
            assertTrue(queue.cancel("read-2"))
            assertEquals(1, cancelled.get())

            val forced = CompletableDeferred<Boolean>()
            queue.enqueue("read-3", TrafficCategory.UPDATES, "models", null, decision, isWrite = false, onRun = { override -> forced.complete(override) })
            assertTrue(queue.overrideOnce("read-3"))
            assertTrue(forced.await())
        }
}
