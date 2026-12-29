package dev.omalauncher.widgets.runtime

import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.linux.ShellResult
import dev.omalauncher.widgets.HTTP_TOO_BIG
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** An answer that comes late doesn't land in a source or a state after what it was asked for changed (#327). */
class WidgetInstanceHttpTest {
    private val calls = Collections.synchronizedList(ArrayList<String>())

    private val base =
        Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services

    private val services =
        object : Services by base {
            override suspend fun http(
                url: String,
                headers: Map<String, String>,
                timeoutSeconds: Int,
                body: ByteArray?,
                method: String,
                pin: String?,
            ): ShellResult {
                val auth = headers["Authorization"].orEmpty()
                calls += "$url [$auth]"
                if ("slow" in url || "slow" in auth) delay(600)
                return ShellResult("$url [$auth]", "", 200)
            }
        }

    private fun run(
        src: String,
        body: suspend (WidgetInstance, (String) -> Int, List<Value>) -> Unit,
    ) = runBlocking {
        val program = Compiler.compile("widget \"t\" {\n meta { owl: 12 }\n$src\n Text { text: \"x\" } }")
        val w = WidgetInstance(program, services, { })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val slot = { name: String -> program.globals.indexOfFirst { it.name == name } }
        val seen = Collections.synchronizedList(ArrayList<Value>())
        // What Compose does on a phone: state written outside a composition reaches the sources' snapshotFlows.
        scope.launch {
            while (isActive) {
                Snapshot.sendApplyNotifications()
                delay(5)
            }
        }
        scope.launch {
            while (isActive) {
                val v = w.read(slot("s"))
                if (seen.lastOrNull() != v) seen += v
                delay(2)
            }
        }
        w.start(scope, DueTimer(scope), active = { true }, refreshing = { true })
        try {
            body(w, slot, seen)
        } finally {
            w.stop().invoke()
            scope.cancel()
        }
    }

    @Test fun lateAnswerForAnOldUrlIsDropped() =
        run(" state acct = \"slow-a\"\n source s = http(\"https://x.test/${'$'}{acct}\") every 30m") { w, slot, seen ->
            delay(100)
            w.write(slot("acct"), Str("b"))
            delay(2000)
            assertEquals(listOf("https://x.test/slow-a []", "https://x.test/b []"), calls.toList())
            assertEquals(listOf(Null, Str("https://x.test/b []")), seen.toList())
        }

    @Test fun changedHeadersFetchAgain() =
        run(" state tok = \"a\"\n source s = http(\"https://x.test/items\", {Authorization: tok}) every 30m") { w, slot, seen ->
            delay(300)
            w.write(slot("tok"), Str("b"))
            delay(2000)
            assertEquals(listOf("https://x.test/items [a]", "https://x.test/items [b]"), calls.toList())
            assertEquals(Str("https://x.test/items [b]"), seen.last())
        }

    @Test fun lateAnswerForOldHeadersIsDropped() =
        run(" state tok = \"slow-a\"\n source s = http(\"https://x.test/items\", {Authorization: tok}) every 30m") { w, slot, seen ->
            delay(100)
            w.write(slot("tok"), Str("b"))
            delay(2000)
            assertEquals(listOf(Null, Str("https://x.test/items [b]")), seen.toList())
        }

    @Test fun aConstantNullUrlPausesTheSource() =
        run(" let off = false\n source s = http(off ? \"https://x.test/a\" : null) every 30m") { w, _, seen ->
            delay(500)
            assertEquals(emptyList<String>(), calls.toList())
            assertEquals(listOf(Null), seen.toList())
            assertTrue(w.loaded())
        }

    @Test fun lastPostSentWins() =
        run(" state s = null") { w, slot, seen ->
            w.post("https://x.test/slow-first", Null, emptyMap(), slot("s"), "POST", null)
            delay(50)
            w.post("https://x.test/second", Null, emptyMap(), slot("s"), "POST", null)
            delay(1200)
            assertEquals(2, calls.size)
            assertTrue(seen.toString(), seen.none { "slow-first" in it.toString() })
            assertTrue(seen.last().toString(), "second" in seen.last().toString())
        }

    private fun sharedTestServices(
        scope: CoroutineScope,
        stats: SharedSourceStats = SharedSourceStats(),
        networkGen: AtomicLong = AtomicLong(1L),
        transport: suspend (url: String, headers: Map<String, String>, timeout: Int, body: ByteArray?, method: String, pin: String?, recordHop: (String) -> Unit) -> ShellResult,
    ): Pair<Services, SharedSourceRegistry> {
        val registry = SharedSourceRegistry(scope, stats)
        val batch = PolledBatchCache(stats)
        val svc =
            object : Services by base, SharedServices {
                override suspend fun http(
                    url: String,
                    headers: Map<String, String>,
                    timeoutSeconds: Int,
                    body: ByteArray?,
                    method: String,
                    pin: String?,
                ): ShellResult = transport(url, headers, timeoutSeconds, body, method, pin) {}

                override suspend fun httpSource(
                    url: String,
                    headers: Map<String, String>,
                    timeoutSeconds: Int,
                    pin: String?,
                    shareable: Boolean,
                    secretHosts: Set<String>,
                    permissionScope: String,
                    allowUrl: (String) -> Boolean,
                ): ShellResult {
                    if (!shareable || !SourceSharingPolicy.isEligibleHttpSource(url, headers, "GET", null, pin, secretHosts)) {
                        return transport(url, headers, timeoutSeconds, null, "GET", pin) {}
                    }
                    val key = SharedHttpKey.of(url, headers, pin, timeoutSeconds, "http", 0L, permissionScope, networkGen.get())
                    return registry.run(key, allowUrl) { recordHop ->
                        transport(url, headers, timeoutSeconds, null, "GET", pin, recordHop)
                    }
                }

                override fun androidBatch(
                    name: String,
                    arg: Value?,
                    batchId: Long,
                ): Value = batch.getOrSample(batchId, name, arg) { android(name, arg) }
            }
        return svc to registry
    }

    @Test fun fiveEquivalentReadersShareOnTwoDomainsAndManualRefreshIsIndependent() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val stats = SharedSourceStats()
            val upstream = AtomicInteger()
            val completed = AtomicInteger()
            val weatherGate = CompletableDeferred<Unit>()
            val statusGate = CompletableDeferred<Unit>()
            suspend fun awaitReady(ready: () -> Boolean) = withTimeout(5_000L) {
                while (!ready()) delay(5)
            }
            val weatherPayload = """{"current":{"temperature_2m":21.5,"weather_code":1}}"""
            val statusPayload = """{"items":[{"id":"build-1","ok":true}]}"""
            val (svc, registry) =
                sharedTestServices(scope, stats) { url, _, _, _, _, _, _ ->
                    upstream.incrementAndGet()
                    val weather = "open-meteo" in url
                    if (weather) weatherGate.await() else statusGate.await()
                    completed.incrementAndGet()
                    ShellResult(if (weather) weatherPayload else statusPayload, "", 200)
                }

            val weatherProg =
                Compiler.compile(
                    "widget \"today\" {\n meta { owl: 27 }\n" +
                        " state city = \"SyntheticCity\"\n" +
                        " source wx = http(\"https://api.open-meteo.test/forecast?city=\${city}&units=c\") every 30m timeout 10s json\n" +
                        " Text { text: wx == null ? \"\" : \"ok\" } }",
                )
            val statusProg =
                Compiler.compile(
                    "widget \"status\" {\n meta { owl: 27 }\n" +
                        " source feed = http(\"https://status.example.test/v2/items?env=prod\") every 10m timeout 10s json\n" +
                        " Text { text: feed == null ? \"\" : \"ok\" } }",
                )

            val timer = DueTimer(scope)
            val wxSlot = weatherProg.globals.indexOfFirst { it.name == "wx" }
            val feedSlot = statusProg.globals.indexOfFirst { it.name == "feed" }
            val weatherWidgets = List(5) { WidgetInstance(weatherProg, svc, { }) }
            val statusWidgets = List(5) { WidgetInstance(statusProg, svc, { }) }

            try {
                weatherWidgets.forEach { it.start(scope, timer, active = { true }, refreshing = { true }) }
                awaitReady { upstream.get() >= 1 && stats.snapshot().duplicatesAvoided >= 4 }
                assertEquals(1, upstream.get())
                assertEquals(4L, stats.snapshot().duplicatesAvoided)
                weatherGate.complete(Unit)
                awaitReady { weatherWidgets.all { it.read(wxSlot) != Null } }

                statusWidgets.forEachIndexed { idx, w ->
                    delay(idx * 10L)
                    w.start(scope, timer, active = { true }, refreshing = { true })
                }
                awaitReady { upstream.get() >= 2 && stats.snapshot().duplicatesAvoided >= 8 }
                assertEquals(2, upstream.get())
                assertEquals(8L, stats.snapshot().duplicatesAvoided)
                statusGate.complete(Unit)
                awaitReady { statusWidgets.all { it.read(feedSlot) != Null } && registry.activeCount() == 0 }

                weatherWidgets.forEach { it.refreshNow() }
                awaitReady { completed.get() >= 7 }
                assertEquals(7, upstream.get())

                val snap = stats.snapshot()
                assertEquals(2L, snap.requestsMade)
                assertEquals(8L, snap.duplicatesAvoided)
                assertEquals(10L, snap.deliveries)
                assertEquals(
                    (weatherPayload.toByteArray().size + statusPayload.toByteArray().size).toLong(),
                    snap.sharedBytes,
                )
            } finally {
                (weatherWidgets + statusWidgets).forEach { it.stop() }
                scope.cancel()
            }
        }

    @Test fun differingContextInactiveWidgetsAndPostActionsStayIndependent() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val calls = Collections.synchronizedList(ArrayList<String>())
            val (svc, _) =
                sharedTestServices(scope) { url, _, _, body, method, _, _ ->
                    calls += "$method:$url:${body != null}"
                    delay(50)
                    ShellResult("""{"ok":true}""", "", 200)
                }
            val prog =
                Compiler.compile(
                    "widget \"t\" {\n meta { owl: 27 }\n" +
                        " state city = \"A\"\n state s = null\n" +
                        " source wx = http(\"https://api.example.test/wx?city=\${city}\") every 30m json\n" +
                        " Text { text: \"x\" } }",
                )
            val timer = DueTimer(scope)
            val citySlot = prog.globals.indexOfFirst { it.name == "city" }
            val stateSlot = prog.globals.indexOfFirst { it.name == "s" }
            val w1 = WidgetInstance(prog, svc, { })
            val w2 = WidgetInstance(prog, svc, { })
            val inactive = WidgetInstance(prog, svc, { })
            w2.write(citySlot, Str("B"))

            w1.start(scope, timer, active = { true }, refreshing = { true })
            w2.start(scope, timer, active = { true }, refreshing = { true })
            inactive.start(scope, timer, active = { false }, refreshing = { false })
            delay(250)

            assertEquals(2, calls.size)
            assertTrue(calls.any { "city=A" in it })
            assertTrue(calls.any { "city=B" in it })

            w1.post("https://api.example.test/act", Str("1"), emptyMap(), stateSlot, "POST", null)
            w2.post("https://api.example.test/act", Str("1"), emptyMap(), stateSlot, "POST", null)
            delay(200)
            assertEquals(2, calls.count { it.startsWith("POST:") })

            listOf(w1, w2, inactive).forEach { it.stop() }
            scope.cancel()
        }

    @Test fun midFlightRevocationMalformedJsonAndOversizedReplyAreHandledPerWidget() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val gate = CompletableDeferred<Unit>()
            val (svc, registry) =
                sharedTestServices(scope) { url, _, _, _, _, _, _ ->
                    gate.await()
                    if ("big" in url) {
                        ShellResult("", HTTP_TOO_BIG, -1)
                    } else {
                        ShellResult("not-json", "", 200)
                    }
                }
            val jsonProg =
                Compiler.compile(
                    "widget \"j\" {\n meta { owl: 27 }\n" +
                        " source s = http(\"https://api.example.test/raw\") every 30m json\n" +
                        " Text { text: \"x\" } }",
                )
            val textProg =
                Compiler.compile(
                    "widget \"t\" {\n meta { owl: 27 }\n" +
                        " source s = http(\"https://api.example.test/raw\") every 30m\n" +
                        " Text { text: \"x\" } }",
                )
            val timer = DueTimer(scope)
            val wJson = WidgetInstance(jsonProg, svc, { })
            val wRevoked = WidgetInstance(textProg, svc, { })
            wJson.start(scope, timer, active = { true }, refreshing = { true })
            wRevoked.start(scope, timer, active = { true }, refreshing = { true })
            delay(50)
            wRevoked.revoke(setOf(dev.omalauncher.widgets.WidgetPermission.NETWORK))
            gate.complete(Unit)
            delay(200)

            assertEquals(Str("not-json"), wJson.read(jsonProg.globals.indexOfFirst { it.name == "s" }))
            assertEquals(Null, wRevoked.read(textProg.globals.indexOfFirst { it.name == "s" }))
            assertEquals(0, registry.activeCount())

            wJson.stop()
            wRevoked.stop()
            scope.cancel()
        }
}
