package dev.omalauncher.widgets.lang

import dev.omalauncher.widgets.market.Review
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class IncrementalCompilerTest {
    private class StubHost(
        private val initialSlots: Map<Int, Value> = emptyMap(),
    ) : Host {
        val values = HashMap<Int, Value>(initialSlots)
        val actions = ArrayList<Pair<String, List<Value>>>()
        override val budget = Budget()

        override fun read(slot: Int): Value = values[slot] ?: Null

        override fun write(
            slot: Int,
            value: Value,
        ) {
            values[slot] = value
        }

        override fun theme(name: String): Int? = null

        override fun time(): Double = 1.0

        override fun atomic(statements: () -> Unit) = statements()

        override fun act(
            name: String,
            args: List<Value>,
        ) {
            actions += name to args
        }
    }

    private fun evalTree(
        nodes: List<WNode>,
        host: StubHost,
    ): List<String> {
        val out = ArrayList<String>()
        val env = Env.root(host)

        fun walk(
            list: List<WNode>,
            curEnv: Env,
        ) {
            for (n in list) {
                when (n) {
                    is WNode.Element -> {
                        val props = n.props.entries.sortedBy { it.key }.joinToString(",") { "${it.key}=${it.value(curEnv)}" }
                        out += "${n.kind}($props)"
                        walk(n.children, curEnv)
                    }
                    is WNode.If -> if (n.cond(curEnv).truthy) walk(n.then, curEnv) else walk(n.orElse, curEnv)
                    is WNode.For -> {
                        val items = (n.list(curEnv) as? Lst)?.items.orEmpty()
                        for ((idx, item) in items.withIndex()) {
                            walk(n.body, Env(host, curEnv, arrayOf(item, Num(idx.toDouble()))))
                        }
                    }
                    is WNode.Lets -> walk(n.children, curEnv.lets(n.values))
                    is WNode.Use -> {
                        val childEnv = Env(host, Env.root(host), Array<Any?>(n.args.size) { n.args[it](curEnv) }, n.callSite)
                        walk(n.body, childEnv)
                    }
                    is WNode.Draw -> out += "draw:${n.op}"
                }
            }
        }
        walk(nodes, env)
        return out
    }

    private fun assertProgramsEquivalent(
        cold: Program,
        warm: Program,
    ) {
        assertEquals(cold.name, warm.name)
        assertEquals(cold.kind, warm.kind)
        assertEquals(cold.level, warm.level)
        assertEquals(cold.rtl, warm.rtl)
        assertEquals(cold.size, warm.size)
        assertEquals(cold.minSize, warm.minSize)
        assertEquals(cold.page, warm.page)
        assertEquals(cold.order, warm.order)
        assertEquals(cold.padding, warm.padding, 0.0001)
        assertEquals(cold.nodeCount, warm.nodeCount)
        assertEquals(cold.needsLinux, warm.needsLinux)
        assertEquals(cold.animated, warm.animated)
        assertEquals(cold.terminal, warm.terminal)
        assertEquals(cold.browser, warm.browser)
        assertEquals(cold.commands, warm.commands)
        assertEquals(cold.warnings, warm.warnings)
        assertEquals(cold.secretHosts, warm.secretHosts)
        assertEquals(cold.dependencies, warm.dependencies)
        assertEquals(cold.requires, warm.requires)
        assertEquals(cold.programs, warm.programs)
        assertEquals(cold.sourceDigest, warm.sourceDigest)
        assertEquals(cold.globals.size, warm.globals.size)
        assertEquals(cold.inputs.map { it.name to it.slot }, warm.inputs.map { it.name to it.slot })
        assertEquals(cold.outputs.map { it.name to it.requires }, warm.outputs.map { it.name to it.requires })

        val coldHost = StubHost()
        val warmHost = StubHost()
        for ((i, g) in cold.globals.withIndex()) {
            if (g is Global.State) coldHost.values[i] = g.init(Env.root(coldHost))
        }
        for ((i, g) in warm.globals.withIndex()) {
            if (g is Global.State) warmHost.values[i] = g.init(Env.root(warmHost))
        }
        assertEquals(evalTree(cold.root, coldHost), evalTree(warm.root, warmHost))

        cold.onTap?.run?.invoke(Env.root(coldHost), emptyList())
        warm.onTap?.run?.invoke(Env.root(warmHost), emptyList())
        assertEquals(coldHost.actions, warmHost.actions)
    }

    private fun assertCompileMatchesCold(
        src: String,
        language: String,
        resolver: ModuleResolver?,
        cache: CompileCache,
    ) {
        val coldResult = runCatching { Compiler.compile(src, language, resolver) }
        val warmResult = runCatching { cache.compile(src, language, resolver) }
        assertEquals(coldResult.isSuccess, warmResult.isSuccess)
        if (coldResult.isSuccess) {
            assertProgramsEquivalent(coldResult.getOrThrow(), warmResult.getOrThrow())
        } else {
            val ce = coldResult.exceptionOrNull() as CompileError
            val we = warmResult.exceptionOrNull() as CompileError
            assertEquals(ce.message, we.message)
            assertEquals(ce.pos, we.pos)
            assertEquals(ce.file, we.file)
            assertEquals(ce.chain, we.chain)
        }
    }

    @Test
    fun cachedStringsKeepLocalizedFunctionsAfterAnEdit() {
        val src =
            """
            widget "drawer" {
              meta { owl: 32; mix: 1 }
              strings {
                en { searchWeb: q => "Search " + q }
                ru { searchWeb: q => "Искать " + q }
              }
              Text { text: str.searchWeb("one") }
            }
            """.trimIndent()
        val cache = CompileCache()
        cache.compile(src, "ru")
        val edited = src.replace("one", "two")
        assertProgramsEquivalent(Compiler.compile(edited, "ru"), cache.compile(edited, "ru"))
        assertTrue(cache.declHits > 0)
    }

    @Test
    fun editSequenceMatchesColdCompilationAndReusesUnchangedWork() {
        val cache = CompileCache()
        val mods =
            mutableMapOf(
                "a" to
                    """
                    export fn helperA(x) = x + 1
                    export component Badge(label: text) { Text { text: label } }
                    """.trimIndent(),
                "b" to
                    """
                    export fn helperB(x) = x * 2
                    export component Card(title: text) { Column { Text { text: title } } }
                    """.trimIndent(),
            )
        val resolver =
            ModuleResolver { name ->
                mods[name]?.let { ResolvedModule(name, "components/$name.owl", it) }
            }

        val v1 =
            """
            widget "inc" {
                meta { owl: 32; mix: 1 }
                import helperA, Badge from "a"
                import helperB, Card from "b"
                state count = 2
                state label = "ok"
                fn doubleSum(x) = helperA(x) + helperB(x)
                component Summary(v: number) {
                    Row {
                        Badge { label: "sum=" + doubleSum(v) }
                        Card { title: label }
                    }
                }
                onTap: count = count + 1
                Column {
                    Summary { v: count }
                }
            }
            """.trimIndent()

        assertCompileMatchesCold(v1, "en", resolver, cache)
        assertTrue(cache.usedBytes() > 0)

        val prevDeclHits = cache.declHits
        val prevModHits = cache.moduleHits
        val v2 = v1.replace("\"ok\"", "\"updated\"")
        assertCompileMatchesCold(v2, "en", resolver, cache)
        assertTrue(cache.declHits > prevDeclHits)
        assertTrue(cache.moduleHits > prevModHits)

        val prevModHits2 = cache.moduleHits
        mods["a"] = mods["a"]!!.replace("x + 1", "x + 10")
        assertCompileMatchesCold(v2, "en", resolver, cache)
        assertTrue(cache.moduleHits > prevModHits2)

        val v4 =
            v2.replace(
                "    state count = 2\n    state label = \"updated\"",
                "    state label = \"updated\"\n    state count = 2",
            )
        assertCompileMatchesCold(v4, "en", resolver, cache)

        val v5 = "\n\n\n" + v4
        val p5Cold = Compiler.compile(v5, "en", resolver)
        val p5Warm = cache.compile(v5, "en", resolver)
        assertProgramsEquivalent(p5Cold, p5Warm)
        val coldUse = (p5Cold.root.first() as WNode.Element).children.first() as WNode.Use
        val warmUse = (p5Warm.root.first() as WNode.Element).children.first() as WNode.Use
        assertEquals(coldUse.defSite, warmUse.defSite)

        val vInvalid = v5.replace("doubleSum(v)", "unknownFn(v)")
        assertCompileMatchesCold(vInvalid, "en", resolver, cache)
        assertCompileMatchesCold(v5, "en", resolver, cache)

        mods["a"] = "import helperB from \"b\"\n" + mods["a"]!!
        mods["b"] = "import helperA from \"a\"\n" + mods["b"]!!
        assertCompileMatchesCold(v5, "en", resolver, cache)
    }

    @Test
    fun todayWidgetLabelEditReusesDeclarationsAndMatchesReview() {
        val todayFile = File("../app/src/main/assets/widgets/10-today.owl")
        val src1 = todayFile.readText()
        val src2 = src1.replaceFirst("\"weather\"", "\"weather2\"")
        val cache = CompileCache()

        val cold1 = Compiler.compile(src1, "en")
        val warm1 = cache.compile(src1, "en")
        assertProgramsEquivalent(cold1, warm1)

        val declHitsBefore = cache.declHits
        val cold2 = Compiler.compile(src2, "en")
        val warm2 = cache.compile(src2, "en")
        assertProgramsEquivalent(cold2, warm2)
        assertTrue("expected declaration cache hits on label edit", cache.declHits > declHitsBefore)

        val coldDe = Compiler.compile(src2, "de")
        val warmDe = cache.compile(src2, "de")
        assertProgramsEquivalent(coldDe, warmDe)

        val revCold = Review("widgets/test/today/widget.owl", src2)
        val revWarm = Review("widgets/test/today/widget.owl", src2, cache = cache)
        assertEquals(revCold.errors, revWarm.errors)
        assertEquals(revCold.warnings, revWarm.warnings)
        assertEquals(revCold.sha256, revWarm.sha256)
    }

    @Test
    fun addedSecretAndInsecureHostValidationMatchesCold() {
        val cache = CompileCache()
        val okSrc =
            """
            widget "sec" {
                meta { owl: 32; mix: 1 }
                state tok = "abc" secret
                source s = http("https://api.example.com/v1?k=" + tok)
                Text { text: "ok" }
            }
            """.trimIndent()
        val badSrc = okSrc.replace("https://", "http://")

        assertCompileMatchesCold(okSrc, "en", null, cache)
        assertCompileMatchesCold(badSrc, "en", null, cache)
    }

    @Test
    fun memoryBudgetEvictsColdEntries() {
        val cache = CompileCache(maxBytes = 4096L)
        for (i in 0 until 15) {
            val src = "widget \"w$i\" { Text { text: \"hello $i\" } }"
            cache.compile(src, "en")
        }
        assertTrue(cache.usedBytes() <= 4096L)
        val freed = cache.evictTo(512L)
        assertTrue(freed >= 0L)
        assertTrue(cache.usedBytes() <= 512L)
        cache.clear()
        assertEquals(0L, cache.usedBytes())
        assertEquals(0, cache.entryCount())
    }

    @Test
    fun revisionGateCancelsSupersededRevision() {
        val gate = RevisionGate()
        val cache = CompileCache()
        val src1 = "widget \"r\" { fn f(x) = x + 1\n Text { text: f(1) } }"
        val d1 = sha256Hex(src1.toByteArray())
        val d2 = sha256Hex("widget \"r\" { Text { text: 2 } }".toByteArray())

        val isCancelled1 = gate.begin("r.owl", d1)
        assertTrue(gate.isCurrent("r.owl", d1))

        gate.begin("r.owl", d2)
        assertFalse(gate.isCurrent("r.owl", d1))
        assertTrue(gate.isCurrent("r.owl", d2))

        var threw = false
        try {
            cache.compile(src1, "en", null, isCancelled1)
        } catch (_: CompileCancelledException) {
            threw = true
        }
        assertTrue(threw)
    }
}
