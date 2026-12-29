package dev.omalauncher.widgets.runtime

import dev.omalauncher.linux.ShellResult
import dev.omalauncher.system.Owner
import dev.omalauncher.system.ResourceKind
import dev.omalauncher.system.ResourceLedger
import dev.omalauncher.widgets.render.EmbeddedBrowser
import dev.omalauncher.widgets.render.EmbeddedTerminal
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.FileModuleResolver
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Program
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicInteger

class HotReloadTest {
    @get:Rule val dir = TemporaryFolder()

    private val base =
        Proxy.newProxyInstance(Services::class.java.classLoader, arrayOf(Services::class.java)) { _, _, _ -> null } as Services

    private fun testInstance(
        program: Program,
        services: Services = base,
        ledger: ResourceLedger = ResourceLedger(),
        ownerId: String = "w-1",
        savedFile: File? = null,
        fence: PersistenceFence = PersistenceFence(),
        gen: Long = fence.current(),
    ) = WidgetInstance(
        program = program,
        services = services,
        onError = {},
        savedFile = savedFile,
        resources = ledger,
        owner = ledger.owner(ownerId),
        persistenceFence = fence,
        persistenceGen = gen,
    )

    @Test fun labelEditPreservesSubscriptionBrowserScrollInputAndFocus() =
        runBlocking {
            val ledger = ResourceLedger()
            val fetches = AtomicInteger(0)
            val pages = ArrayList<EmbeddedBrowser>()
            val services =
                object : Services by base {
                    override suspend fun http(
                        url: String,
                        headers: Map<String, String>,
                        timeoutSeconds: Int,
                        body: ByteArray?,
                        method: String,
                        pin: String?,
                    ): ShellResult {
                        fetches.incrementAndGet()
                        return ShellResult("ok", "", 200)
                    }

                    override fun browser(
                        url: String?,
                        js: Boolean,
                        zoom: Double,
                    ): EmbeddedBrowser = EmbeddedBrowser(null, url, js, zoom).also { pages += it }
                }
            val src1 =
                """
                widget "live" {
                  meta { owl: 32; mix: 1 }
                  source data = http("https://example.com/a") every 60s
                  Column {
                    scroll: true
                    Text { text: "v1" }
                    Input { placeholder: "type" }
                    Browser { url: "https://example.com/page" }
                  }
                }
                """.trimIndent()
            val src2 = src1.replace("\"v1\"", "\"v2\"")
            val p1 = Compiler.compile(src1)
            val p2 = Compiler.compile(src2)

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val timer = DueTimer(scope)
            val fence = PersistenceFence()
            val old = testInstance(p1, services, ledger, "w-1", fence = fence, gen = fence.current())
            old.start(scope, timer, active = { true }, refreshing = { true })
            try {
                withTimeout(5_000) {
                    while (fetches.get() == 0) delay(20)
                }
                val bKey1 = p1.root.filterIsInstance<dev.omalauncher.widgets.lang.WNode.Element>().first().children[2]
                val b1 = old.browser(old.browserKey(bKey1), "https://example.com/page", false, 1.0)!!
                val colKey1 = old.nodeKey(p1.root.first())!!
                val scroll1 = old.scrollState(colKey1, initial = 42)
                val inputKey1 = old.nodeKey(p1.root.filterIsInstance<dev.omalauncher.widgets.lang.WNode.Element>().first().children[1])!!
                val input1 = old.inputState(inputKey1, "")
                input1.value = androidx.compose.ui.text.input.TextFieldValue("hello")

                var focusTransferred = false
                val plan = planHotReload(old, p2, "w-1") as HotReloadPlan.Hot
                val nextGen = fence.advance()
                val next = testInstance(p2, services, ledger, "w-1", fence = fence, gen = nextGen)
                next.commitHotReload(old, plan) { _, _ -> focusTransferred = true }
                old.stop()
                next.start(scope, timer, active = { true }, refreshing = { true })
                delay(50)

                assertEquals(1, fetches.get())
                assertTrue(focusTransferred)
                assertEquals(old.focusGeneration, next.focusGeneration)
                val bKey2 = p2.root.filterIsInstance<dev.omalauncher.widgets.lang.WNode.Element>().first().children[2]
                assertSame(b1, next.browser(next.browserKey(bKey2), "https://example.com/page", false, 1.0))
                val colKey2 = next.nodeKey(p2.root.first())!!
                assertSame(scroll1, next.scrollState(colKey2))
                assertEquals(42, next.scrollState(colKey2).value)
                val inputKey2 = next.nodeKey(p2.root.filterIsInstance<dev.omalauncher.widgets.lang.WNode.Element>().first().children[1])!!
                assertEquals("hello", next.inputState(inputKey2, "").value.text)

                val snap = ledger.snapshot()
                assertEquals(1, snap.open[ResourceKind.SOURCE])
                assertEquals(1L, snap.acquired)
                assertEquals(0L, snap.released)
                next.stop()()
            } finally {
                scope.cancel()
            }
        }

    @Test fun sharedComponentHelperEditPreservesLiveSubscription() =
        runBlocking {
            val componentsDir = File(dir.root, "components").apply { mkdirs() }
            val helper = File(componentsDir, "badge.owl")
            helper.writeText(
                """
                export component Badge(label) {
                  Text { text: label }
                }
                """.trimIndent(),
            )
            val widgetSrc =
                """
                widget "comp" {
                  meta { owl: 32; mix: 1 }
                  import Badge from "badge"
                  source feed = http("https://example.com/feed") every 60s
                  Badge { label: "one" }
                }
                """.trimIndent()
            val resolver = FileModuleResolver(componentsDir)
            val p1 = Compiler.compile(widgetSrc, modules = resolver)
            helper.writeText(
                """
                export component Badge(label) {
                  Text { text: "prefix: " + label }
                }
                """.trimIndent(),
            )
            val p2 = Compiler.compile(widgetSrc, modules = resolver)

            val fetches = AtomicInteger(0)
            val services =
                object : Services by base {
                    override suspend fun http(
                        url: String,
                        headers: Map<String, String>,
                        timeoutSeconds: Int,
                        body: ByteArray?,
                        method: String,
                        pin: String?,
                    ): ShellResult {
                        fetches.incrementAndGet()
                        return ShellResult("ok", "", 200)
                    }
                }
            val ledger = ResourceLedger()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val timer = DueTimer(scope)
            val old = testInstance(p1, services, ledger, "w-comp")
            old.start(scope, timer, active = { true }, refreshing = { true })
            try {
                withTimeout(5_000) { while (fetches.get() == 0) delay(20) }
                val plan = planHotReload(old, p2, "w-comp") as HotReloadPlan.Hot
                val next = testInstance(p2, services, ledger, "w-comp")
                next.commitHotReload(old, plan)
                old.stop()
                next.start(scope, timer, active = { true }, refreshing = { true })
                delay(50)
                assertEquals(1, fetches.get())
                assertEquals(1, ledger.snapshot().open[ResourceKind.SOURCE])
                next.stop()()
            } finally {
                scope.cancel()
            }
        }

    @Test fun changingOneUrlReplacesOnlyThatSourceAndFencesOldCallback() =
        runBlocking {
            val oldStarted = CompletableDeferred<Unit>()
            val releaseOld = CompletableDeferred<Unit>()
            val oldReturned = CompletableDeferred<Unit>()
            val newBCount = AtomicInteger(0)
            val aCount = AtomicInteger(0)
            val services =
                object : Services by base {
                    override suspend fun http(
                        url: String,
                        headers: Map<String, String>,
                        timeoutSeconds: Int,
                        body: ByteArray?,
                        method: String,
                        pin: String?,
                    ): ShellResult =
                        when (url) {
                            "https://example.com/a" -> {
                                aCount.incrementAndGet()
                                ShellResult("a-val", "", 200)
                            }
                            "https://example.com/b1" -> {
                                oldStarted.complete(Unit)
                                withContext(NonCancellable) { releaseOld.await() }
                                oldReturned.complete(Unit)
                                ShellResult("stale-b1", "", 200)
                            }
                            else -> {
                                newBCount.incrementAndGet()
                                ShellResult("fresh-b2", "", 200)
                            }
                        }
                }
            val p1 =
                Compiler.compile(
                    """
                    widget "urls" {
                      meta { owl: 32; mix: 1 }
                      source a = http("https://example.com/a") every 60s
                      source b = http("https://example.com/b1") every 60s
                      Text { text: a + b }
                    }
                    """.trimIndent(),
                )
            val p2 =
                Compiler.compile(
                    """
                    widget "urls" {
                      meta { owl: 32; mix: 1 }
                      source b = http("https://example.com/b2") every 60s
                      source a = http("https://example.com/a") every 60s
                      Text { text: a + b }
                    }
                    """.trimIndent(),
                )

            val ledger = ResourceLedger()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val timer = DueTimer(scope)
            val old = testInstance(p1, services, ledger, "w-urls")
            old.start(scope, timer, active = { true }, refreshing = { true })
            try {
                val oldASlot = p1.globals.indexOfFirst { it.name == "a" }
                withTimeout(5_000) {
                    oldStarted.await()
                    while (old.read(oldASlot) != Str("a-val")) delay(5)
                }
                val plan = planHotReload(old, p2, "w-urls") as HotReloadPlan.Hot
                val next = testInstance(p2, services, ledger, "w-urls")
                next.commitHotReload(old, plan)
                old.stop()
                next.start(scope, timer, active = { true }, refreshing = { true })

                withTimeout(5_000) { while (newBCount.get() == 0) delay(20) }
                releaseOld.complete(Unit)
                withTimeout(5_000) { oldReturned.await() }
                delay(100)

                val aSlot = p2.globals.indexOfFirst { it.name == "a" }
                val bSlot = p2.globals.indexOfFirst { it.name == "b" }
                assertEquals(1, aCount.get())
                assertEquals(Str("a-val"), next.read(aSlot))
                assertEquals(Str("fresh-b2"), next.read(bSlot))
                next.stop()()
            } finally {
                scope.cancel()
            }
        }

    @Test fun reorderedTriggersKeepHistoryAndDoNotReplay() =
        runBlocking {
            val actions = ArrayList<String>()
            val updates = MutableSharedFlow<Value>(replay = 1, extraBufferCapacity = 4)
            val services =
                object : Services by base {
                    override fun androidUpdates(
                        name: String,
                        arg: Value?,
                    ): Flow<Value> = updates

                    override fun notifyPublish(
                        widgetId: String,
                        args: List<Value>,
                    ): Value {
                        actions += "notify:${args.joinToString(",")}"
                        return dev.omalauncher.widgets.lang.Null
                    }
                }
            val p1 =
                Compiler.compile(
                    """
                    widget "trig" {
                      meta { owl: 32; mix: 1 }
                      source s = android.battery every 60s
                      when s > 50 { notify("high") }
                      Text { text: s }
                    }
                    """.trimIndent(),
                )
            val p2 =
                Compiler.compile(
                    """
                    widget "trig" {
                      meta { owl: 32; mix: 1 }
                      source s = android.battery every 60s
                      when s < 10 { notify("low") }
                      when s > 50 { notify("high") }
                      when s > 70 { notify("ready") }
                      Text { text: s }
                    }
                    """.trimIndent(),
                )

            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val timer = DueTimer(scope)
            val old = testInstance(p1, services, ownerId = "w-trig")
            old.start(scope, timer, active = { true }, refreshing = { true })
            try {
                assertTrue(updates.tryEmit(dev.omalauncher.widgets.lang.Num(80.0)))
                withTimeout(5_000) {
                    while (actions.isEmpty()) {
                        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                        delay(20)
                    }
                }
                assertEquals(listOf("notify:high"), actions)

                val plan = planHotReload(old, p2, "w-trig") as HotReloadPlan.Hot
                val next = testInstance(p2, services, ownerId = "w-trig")
                next.commitHotReload(old, plan)
                old.stop()
                next.start(scope, timer, active = { true }, refreshing = { true })
                withTimeout(5_000) {
                    while ("notify:ready" !in actions) {
                        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                        delay(20)
                    }
                }
                assertEquals(listOf("notify:high", "notify:ready"), actions)

                assertTrue(updates.tryEmit(dev.omalauncher.widgets.lang.Num(5.0)))
                withTimeout(5_000) {
                    while ("notify:low" !in actions) {
                        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                        delay(20)
                    }
                }
                assertEquals(listOf("notify:high", "notify:ready", "notify:low"), actions)

                assertTrue(updates.tryEmit(dev.omalauncher.widgets.lang.Num(60.0)))
                withTimeout(5_000) {
                    while (actions.size < 4) {
                        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                        delay(20)
                    }
                }
                assertEquals(listOf("notify:high", "notify:ready", "notify:low", "notify:high"), actions)
                next.stop()()
            } finally {
                scope.cancel()
            }
        }

    @Test fun ambiguousNodeAndTriggerMatchesAreRejected() {
        val p1 =
            Compiler.compile(
                """
                widget "ambig" {
                  meta { owl: 32; mix: 1 }
                  state x = 1
                  when x > 0 { notify("a") }
                  when x > 0 { notify("b") }
                  Column {
                    Browser { url: "https://a.example" }
                    Browser { url: "https://b.example" }
                  }
                }
                """.trimIndent(),
            )
        val p2 =
            Compiler.compile(
                """
                widget "ambig" {
                  meta { owl: 32; mix: 1 }
                  state x = 1
                  when x > 0 { notify("a") }
                  when x > 0 { notify("b") }
                  Column {
                    Browser { url: "https://b.example" }
                  }
                }
                """.trimIndent(),
            )
        val old = testInstance(p1, ownerId = "w-ambig")
        val plan = planHotReload(old, p2, "w-ambig") as HotReloadPlan.Hot
        assertTrue(plan.triggerMatches.isEmpty())
        val bKey2 = p2.root.filterIsInstance<dev.omalauncher.widgets.lang.WNode.Element>().first().children[0]
        assertFalse(plan.nodeMatches.containsKey(indexProgramNodes(p2).keys[bKey2]))
    }

    @Test fun coldReloadAndChangedSecretHostsDoNotCarrySessionOrSecret() {
        val p1 =
            Compiler.compile(
                """
                widget "sec" {
                  meta { owl: 32; mix: 1 }
                  state token = "" secret
                  source api = http("https://one.example", { "Authorization": token }) every 60s
                  Text { text: api }
                }
                """.trimIndent(),
            )
        val p2 =
            Compiler.compile(
                """
                widget "sec" {
                  meta { owl: 32; mix: 1 }
                  state token = "" secret
                  source api = http("https://two.example", { "Authorization": token }) every 60s
                  Text { text: api }
                }
                """.trimIndent(),
            )
        val ledger = ResourceLedger()
        val old = testInstance(p1, ledger = ledger, ownerId = "w-sec")
        val tokenSlot1 = p1.globals.indexOfFirst { it.name == "token" }
        old.write(tokenSlot1, Str("secret-123"))

        val cold = planHotReload(old, p1, "w-sec", cold = true)
        assertTrue(cold is HotReloadPlan.Cold)
        val nextCold = testInstance(p1, ledger = ledger, ownerId = "w-sec")
        assertNotEquals(old.focusGeneration, nextCold.focusGeneration)

        val hotSecretChange = planHotReload(old, p2, "w-sec") as HotReloadPlan.Hot
        val tokenSlot2 = p2.globals.indexOfFirst { it.name == "token" }
        assertFalse(hotSecretChange.stateMatches.containsKey(tokenSlot2))
        assertTrue(hotSecretChange.sourceKeepLive.isEmpty())
    }

    @Test fun transferFencesOldPersistenceAndSavesOnImmediateRestart() {
        val saved = File(dir.root, "state.json")
        val p1 = Compiler.compile("widget \"p\" {\n meta { owl: 32; mix: 1 }\n state count = 0 persist\n Text { text: count } }")
        val p2 = Compiler.compile("widget \"p\" {\n meta { owl: 32; mix: 1 }\n state count = 0 persist\n Text { text: \"v2 \" + count } }")
        val fence = PersistenceFence()

        val old = testInstance(p1, ownerId = "w-p", savedFile = saved, fence = fence, gen = fence.current())
        old.setState("count", dev.omalauncher.widgets.lang.Num(7.0))

        val plan = planHotReload(old, p2, "w-p") as HotReloadPlan.Hot
        val gen2 = fence.advance()
        val next = testInstance(p2, ownerId = "w-p", savedFile = saved, fence = fence, gen = gen2)
        next.commitHotReload(old, plan)
        old.stop()()
        assertFalse(saved.exists())

        next.stop()()
        assertTrue(saved.exists())
        assertTrue(saved.readText().contains("7"))
    }
}
