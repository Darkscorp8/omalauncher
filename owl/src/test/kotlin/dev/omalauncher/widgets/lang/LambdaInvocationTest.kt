package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LambdaInvocationTest {
    private class TestHost(limit: Int = 200_000) : Host {
        val slots = HashMap<Int, Value>()
        override fun read(slot: Int): Value = slots[slot] ?: Null
        override fun write(slot: Int, value: Value) {
            slots[slot] = value
        }
        override fun theme(name: String): Int? = null
        override fun time() = 0.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) = Unit
        override val budget = Budget(limit)
    }

    private fun compiled(expr: String, prefix: String = "") =
        Compiler.compile("widget {\n meta { owl: ${Compiler.LEVEL}; mix: ${Compiler.MIX_LEVEL} }\n state xs = [1,2,3]\n$prefix\nText { text: $expr }\n}", "en")

    private fun eval(program: Program, host: TestHost = TestHost()): Value {
        val env = Env.root(host)
        for ((i, global) in program.globals.withIndex()) {
            if (global is Global.State) host.write(i, host.budget.eval(global.init, env))
        }
        val text = (program.root.single() as WNode.Element).props.getValue("text")
        return host.budget.eval(text, env)
    }

    @Test
    fun builtinsKeepArityPaddingOrderAndStableResults() {
        val cases = linkedMapOf(
            "map(xs, x => x * 2)" to "[2, 4, 6]",
            "map(xs, (x, i, unused) => [x, i, unused])" to "[[1, 0, null], [2, 1, null], [3, 2, null]]",
            "map(xs, () => 7)" to "[7, 7, 7]",
            "filter(xs, (x, i) => i > 0)" to "[2, 3]",
            "find(xs, (x, i) => i == null && x > 1)" to "2",
            "any(xs, x => x > 2)" to "true",
            "all(xs, x => x < 3)" to "false",
            "count(xs, x => x > 1)" to "2",
            "sum(xs, x => x * 2)" to "12",
            "avg(xs, x => x + 1)" to "3",
            "sortBy(xs, x => x % 2)" to "[2, 1, 3]",
            "reduce(xs, (a, x, i) => a + x + i, 0)" to "9",
            "scan(xs, (a, x, i, unused) => unused == null ? a + x + i : 0, 0)" to "[1, 4, 9]",
            "groupBy(xs, x => x % 2)" to "{1: [1, 3], 0: [2]}",
        )
        for ((expr, expected) in cases) assertEquals(expr, expected, eval(compiled(expr)).toString())
    }

    @Test
    fun escapingNestedClosuresRetainSeparateCapturedSlotsAndPublicCall() {
        val callbacks = eval(compiled("map(xs, x => (arg, more) => [x, arg, more])")) as Lst
        for (i in callbacks.items.indices) {
            val fn = callbacks.items[i] as Fn
            assertEquals("[${i + 1}, 9, null]", fn.call(listOf(Num(9.0))).toString())
            assertEquals("[${i + 1}, 4, 5]", fn.call(listOf(Num(4.0), Num(5.0), Num(6.0))).toString())
        }
    }

    @Test
    fun externalFunctionsReceiveOriginalArgumentListsAndStopAtFirstMatch() {
        val items = Lst(listOf(Num(1.0), Num(2.0), Num(3.0)))
        val seen = ArrayList<List<Value>>()
        val indexed = Fn { args ->
            seen += args
            args[1]
        }
        assertEquals("[0, 1, 2]", Builtins.all.getValue("map").impl(Args(listOf(items, indexed), null)).toString())
        assertEquals("[[1, 0], [2, 1], [3, 2]]", seen.toString())
        seen.clear()
        val matching = Fn { args ->
            seen += args
            bool(args[0] == Num(2.0))
        }
        assertEquals(Num(2.0), Builtins.all.getValue("find").impl(Args(listOf(items, matching), null)))
        assertEquals("[[1], [2]]", seen.toString())
        seen.clear()
        val fold = Fn { args ->
            seen += args
            Num(args.sumOf { it.num() ?: 0.0 })
        }
        assertEquals(Num(9.0), Builtins.all.getValue("reduce").impl(Args(listOf(items, fold, Num(0.0)), null)))
        assertEquals("[[0, 1, 0], [1, 2, 1], [4, 3, 2]]", seen.toString())
    }

    @Test
    fun budgetAndFunctionTraceRemainExact() {
        val p = compiled("map(xs, (x, i) => x + i)")
        assertEquals("[1, 3, 5]", eval(p, TestHost(7)).toString())
        val error = runCatching { eval(p, TestHost(6)) }.exceptionOrNull()
        assertTrue(error is WidgetError)
        assertTrue(error?.message.orEmpty().contains("over 6 steps"))

        val calls = ArrayList<Pair<SourceSite?, SourceSite?>>()
        val previous = EvalTrace.listener
        val enabled = EvalTrace.enabled
        try {
            EvalTrace.listener = object : EvalTrace.Listener {
                override fun <T> call(host: Host, defSite: SourceSite?, callSite: SourceSite?, block: () -> T): T {
                    calls += defSite to callSite
                    return block()
                }
            }
            EvalTrace.enabled = true
            assertEquals("[2, 3, 4]", eval(compiled("map(xs, x => inc(x))", "fn inc(x) = x + 1")).toString())
            assertEquals(3, calls.size)
            for ((def, call) in calls) {
                assertEquals("inc", def?.symbol)
                assertEquals("inc", call?.symbol)
                assertEquals(4, def?.line)
                assertEquals(5, call?.line)
            }
        } finally {
            EvalTrace.enabled = enabled
            EvalTrace.listener = previous
        }
    }
}
