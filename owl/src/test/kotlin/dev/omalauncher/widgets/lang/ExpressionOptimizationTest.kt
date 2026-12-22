package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.random.Random

class ExpressionOptimizationTest {
    private class TestHost(
        limit: Int = 200_000,
    ) : Host {
        val slots = HashMap<Int, Value>()
        var now = 1.0
        var accentArgb = 0xff112233.toInt()
        val commands = ArrayList<Pair<String, List<Value>>>()

        override fun read(slot: Int): Value = slots[slot] ?: Null

        override fun write(
            slot: Int,
            value: Value,
        ) {
            slots[slot] = value
        }

        override fun theme(name: String): Int? = if (name == "accent") accentArgb else 0xff445566.toInt()

        override fun time(): Double = now

        override fun atomic(statements: () -> Unit) = statements()

        override fun act(
            name: String,
            args: List<Value>,
        ) {
            commands += name to args
        }

        override val budget = Budget(limit = limit)
    }

    @Test
    fun impureUserFunctionsNeverFoldAtCompileTimeOrMemoize() {
        val src =
            """
            widget {
              meta { owl: 32; mix: 1 }
              state s = 10
              fn readTime(x) = time + x
              fn readTheme(x) = mix(accent, background, x)
              fn readState(x) = s + x
              fn readLocale(x) = upper(x)
              Text { text: "${'$'}{readTime(1)}|${'$'}{readTheme(0.5)}|${'$'}{readState(2)}|${'$'}{readLocale("ab")}" }
            }
            """.trimIndent()
        val p = Compiler.compile(src)
        val el = p.root.single() as WNode.Element
        val ev = el.props.getValue("text")
        assertNull(ev.const)

        val host = TestHost()
        host.slots[0] = Num(10.0)
        val r1 = host.budget.run { ev(Env.root(host)) }

        host.now = 5.0
        host.accentArgb = 0xffabcdef.toInt()
        host.slots[0] = Num(25.0)
        val r2 = host.budget.run { ev(Env.root(host)) }

        assertTrue(r1 != r2)
        assertTrue(r1.toString().startsWith("2|"))
        assertTrue(r2.toString().startsWith("6|"))
        assertTrue(r2.toString().contains("|27|AB"))

        val prevLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("de"))
            val pLoc = Compiler.compile("widget {\n meta { owl: 32; mix: 1 }\n fn dayName(t) = fmtTime(t, \"EEEE\")\n Text { text: dayName(${3 * 86400 + 43200}) }\n}")
            val evLoc = (pLoc.root.single() as WNode.Element).props.getValue("text")
            assertEquals("Sonntag", host.budget.run { evLoc(Env.root(host)).toString() })
            Locale.setDefault(Locale.forLanguageTag("en"))
            assertEquals("Sunday", host.budget.run { evLoc(Env.root(host)).toString() })
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun shortCircuitFoldingPreservesLazyBranchesAndUnreachableErrors() {
        val src =
            """
            widget {
              meta { owl: 32; mix: 1 }
              state dyn = 5
              let a = false && round("nan")
              let b = true || fmtTime(0, "HH", "Mars/Olympus")
              let c = 7 ?? round("nan")
              let d = null ?? (dyn + 1)
              let e = false ? round("nan") : 9
              let f = true && (dyn * 2)
              Text { text: "${'$'}{a}|${'$'}{b}|${'$'}{c}|${'$'}{d}|${'$'}{e}|${'$'}{f}" }
            }
            """.trimIndent()
        val p = Compiler.compile(src)
        val host = TestHost()
        host.slots[0] = Num(5.0)
        for ((i, g) in p.globals.withIndex()) {
            if (g is Global.Let) host.slots[i] = host.budget.run { g.value(Env.root(host)) }
        }
        val ev = (p.root.single() as WNode.Element).props.getValue("text")
        assertEquals("false|true|7|6|9|10", host.budget.run { ev(Env.root(host)).toString() })

        val reachableErr =
            runCatching {
                Compiler.compile("widget {\n meta { owl: 32; mix: 1 }\n Text { text: fmtTime(0, \"HH\", \"Mars/Olympus\") }\n}")
            }.exceptionOrNull()
        assertTrue(reachableErr is CompileError)

        val secretLeak =
            runCatching {
                Compiler.compile("widget {\n meta { owl: 32; mix: 1 }\n state tok = \"x\" secret\n Text { text: false && tok }\n}")
            }.exceptionOrNull()
        assertTrue(secretLeak is CompileError)
    }

    @Test
    fun divisionEdgeCasesHugeListsAndBudgetLimitsPreserved() {
        val src =
            """
            widget {
              meta { owl: 32; mix: 1 }
              state z = 0
              fn work(n) = sum(range(0, 60), i => sin(i + n))
              let d0 = 10 / z
              let m0 = 10 % z
              let big = len(range(0, 1500))
              let repeated = map(range(0, 100), x => work(x % 3))
              Text { text: "${'$'}{d0}|${'$'}{m0}|${'$'}{big}|${'$'}{len(repeated)}" }
            }
            """.trimIndent()
        val p = Compiler.compile(src)
        val okHost = TestHost(limit = 200_000)
        okHost.slots[0] = Num(0.0)
        for ((i, g) in p.globals.withIndex()) {
            if (g is Global.Let) okHost.slots[i] = okHost.budget.run { g.value(Env.root(okHost)) }
        }
        val ev = (p.root.single() as WNode.Element).props.getValue("text")
        assertEquals("0|0|1000|100", okHost.budget.run { ev(Env.root(okHost)).toString() })

        val tightHost = TestHost(limit = 50)
        tightHost.slots[0] = Num(0.0)
        val repeatedLet = p.globals.first { it is Global.Let && it.name == "repeated" } as Global.Let
        val err = runCatching { tightHost.budget.run { repeatedLet.value(Env.root(tightHost)) } }.exceptionOrNull()
        assertTrue(err is WidgetError)
    }

    @Test
    fun memoizationIsBoundedAndPreservesEvalTraceAttribution() {
        val resolver =
            ModuleResolver { name ->
                if (name == "ops") {
                    ResolvedModule(
                        name = "ops",
                        path = "components/ops.owl",
                        text = "export fn heavy(n) = sum(range(0, 20), i => i + n)",
                    )
                } else {
                    null
                }
            }
        val src =
            """
            widget {
              meta { owl: 32; mix: 1 }
              import heavy from "ops"
              state items = range(0, 600)
              let res = map(items, x => heavy(x % 4))
              let many = map(items, x => heavy(x))
              Text { text: "${'$'}{len(res)}|${'$'}{len(many)}" }
            }
            """.trimIndent()
        val p = Compiler.compile(src, modules = resolver)
        val host = TestHost(limit = 1_000_000)
        host.slots[0] = (p.globals[0] as Global.State).init(Env.root(host))
        val resEv = (p.globals.first { it is Global.Let && it.name == "res" } as Global.Let).value
        val manyEv = (p.globals.first { it is Global.Let && it.name == "many" } as Global.Let).value

        val unmemoized = resEv(Env.root(host))
        val memoized = host.budget.run { resEv(Env.root(host)) }
        assertEquals(unmemoized, memoized)

        val manyUnmemoized = manyEv(Env.root(host))
        val manyMemoized = host.budget.run { manyEv(Env.root(host)) }
        assertEquals(manyUnmemoized, manyMemoized)

        val calls = ArrayList<Pair<SourceSite?, SourceSite?>>()
        val prevEnabled = EvalTrace.enabled
        val prevListener = EvalTrace.listener
        try {
            EvalTrace.listener =
                object : EvalTrace.Listener {
                    override fun <T> call(
                        host: Host,
                        defSite: SourceSite?,
                        callSite: SourceSite?,
                        block: () -> T,
                    ): T {
                        calls += defSite to callSite
                        return block()
                    }
                }
            EvalTrace.enabled = true
            host.budget.run { resEv(Env.root(host)) }
            assertEquals(600, calls.size)
            assertEquals("components/ops.owl", calls[0].first?.file)
            assertEquals("heavy", calls[0].first?.symbol)
        } finally {
            EvalTrace.enabled = prevEnabled
            EvalTrace.listener = prevListener
        }
    }

    @Test
    fun generatedExpressionTreesMatchReferenceEvaluation() {
        val rng = Random(42)
        val ops = listOf("+", "-", "*", "/", "%", "&&", "||", "??", "==", "!=", "<", ">")
        fun genExpr(depth: Int): String {
            if (depth <= 0) {
                return when (rng.nextInt(5)) {
                    0 -> rng.nextInt(-5, 6).toString()
                    1 -> "s"
                    2 -> if (rng.nextBoolean()) "true" else "false"
                    3 -> "null"
                    else -> "helper(s % 3)"
                }
            }
            return when (rng.nextInt(4)) {
                0 -> "(${genExpr(depth - 1)} ${ops[rng.nextInt(ops.size)]} ${genExpr(depth - 1)})"
                1 -> "(${genExpr(depth - 1)} ? ${genExpr(depth - 1)} : ${genExpr(depth - 1)})"
                2 -> "(!${genExpr(depth - 1)})"
                else -> "helper(${genExpr(depth - 1)})"
            }
        }

        repeat(30) { idx ->
            val expr = genExpr(3)
            val src =
                """
                widget {
                  meta { owl: 32; mix: 1 }
                  state s = ${idx % 7}
                  fn helper(x) = sum(range(0, 5), i => (x ?? 0) + i)
                  let out = $expr
                  Text { text: "${'$'}{out}" }
                }
                """.trimIndent()
            val p = Compiler.compile(src)
            val host = TestHost()
            host.slots[0] = Num((idx % 7).toDouble())
            val outEv = (p.globals.first { it is Global.Let && it.name == "out" } as Global.Let).value
            val refVal = outEv(Env.root(host))
            val optVal = host.budget.run { outEv(Env.root(host)) }
            assertEquals("Mismatch on generated expr #$idx: $expr", refVal, optVal)
        }
    }

    @Test
    fun stockWidgetsProduceIdenticalResultsInAndOutOfBudgetScope() {
        val dir = File("../app/src/main/assets/widgets")
        val files = dir.listFiles { f -> f.extension == "owl" }?.sortedBy { it.name }.orEmpty()
        assertTrue(files.isNotEmpty())
        for (f in files) {
            val p = Compiler.compile(f.readText(), "en", stockModules)
            val h1 = TestHost(limit = 10_000_000)
            val h2 = TestHost(limit = 10_000_000)
            for ((i, g) in p.globals.withIndex()) {
                when (g) {
                    is Global.State -> {
                        h1.slots[i] = g.init(Env.root(h1))
                        h2.slots[i] = g.init(Env.root(h2))
                    }
                    is Global.Let -> {
                        val v1 = g.value(Env.root(h1))
                        val v2 = h2.budget.run { g.value(Env.root(h2)) }
                        h1.slots[i] = v1
                        h2.slots[i] = v2
                        if (v1 is Fn) assertTrue("${f.name} global ${g.name}", v2 is Fn) else assertEquals("${f.name} global ${g.name}", v1, v2)
                    }
                    else -> {}
                }
            }
        }
    }
}
