package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.concurrent.CancellationException

class SingletonMapFirstTest {
    private class H(limit: Int = 200_000) : Host {
        override val budget = Budget(limit)
        val reads = ArrayList<Int>()
        val values = arrayOf<Value>(Num(3.0), Num(8.0), Null)
        var cancelSlot: Int? = null
        override fun read(slot: Int): Value {
            reads += slot
            if (slot == cancelSlot) throw CancellationException("stopped")
            return values[slot]
        }
        override fun write(slot: Int, value: Value) { values[slot] = value }
        override fun theme(name: String): Int? = null
        override fun time() = 0.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) {}
    }

    private fun compile(expr: String, prefix: String = "") =
        Compiler.compile("widget {\n meta { owl: ${Compiler.LEVEL}; mix: ${Compiler.MIX_LEVEL} }\n state x=0\n state y=0\n state f=0\n$prefix\n Text { text: $expr }\n}", "en")

    private fun run(p: Program, h: H): Value =
        h.budget.eval((p.root.single() as WNode.Element).props.getValue("text"), Env.root(h))

    @Test fun exactSingletonShapeAndLambdaArity() {
        for ((expr, expected) in linkedMapOf(
            "[x].map(v => v * 2)[0]" to "6",
            "map([x], (v,i,unused) => [v,i,unused])[0]" to "[3, 0, null]",
            "[x].map(() => y)[0]" to "8",
            "map([x], v => [v].map(q => q + y)[0])[0]" to "11",
            "[x].map(v => v)[0.0]" to "3",
            "[x].map(v => v)[1]" to "null",
            "[x,y].map(v => v)[0]" to "3",
            "[x].map(v => v)[-0]" to "3",
            "[x].map(v => v)" to "[3]",
            "[].map(v => v)[0]" to "null",
        )) {
            assertEquals(expr, expected, run(compile(expr),H()).toString())
        }
        val value = Obj(mapOf("key" to Num(4.0)))
        val h = H().also { it.values[0] = value }
        assertSame(value, run(compile("[x].map(v => v)[0]"),h))
    }

    @Test fun externalFunctionArgumentListAndEagerReadOrder() {
        val value = Obj(mapOf("id" to Num(1.0)))
        val out = Lst(listOf(Num(7.0)))
        val seen = ArrayList<List<Value>>()
        val h = H(2).also {
            it.values[0] = value
            it.values[2] = Fn { args -> seen += args; out }
        }
        assertSame(out, run(compile("map([x], f)[0]"),h))
        assertEquals(listOf(0,2),h.reads)
        assertEquals(1,seen.size)
        assertSame(value,seen[0][0])
        assertEquals(Num(0.0),seen[0][1])
        assertEquals(2,seen[0].size)
        for (limit in listOf(0,1)) {
            val t = H(limit).also { it.values[2] = Fn { error("must not run") } }
            assertTrue(assertThrows(WidgetError::class.java){run(compile("[x].map(f)[0]"),t)}.message.orEmpty().contains("over $limit steps"))
            assertEquals(if(limit==0)emptyList() else listOf(0,2),t.reads)
        }
    }

    @Test fun exactBudgetAndTypeFailure() {
        val p = compile("[x].map(v => v)[0]")
        assertEquals(Num(3.0),run(p,H(3)))
        for(limit in 0..2) {
            assertEquals("too much work in one update (over $limit steps)",assertThrows(WidgetError::class.java){run(p,H(limit))}.message)
        }
        val wrong=H().also { it.values[2]=Str("not a function") }
        assertEquals("argument 2 must be a function like x => x.name",assertThrows(WidgetError::class.java){run(compile("[x].map(f)[0]"),wrong)}.message)
        assertEquals(listOf(0,2),wrong.reads)
    }

    @Test fun exceptionWrappingAndCancellationOrder() {
        val p=compile("[x].map(f)[0]")
        val wrong=H().also { it.values[2]=Fn { throw IllegalStateException("external") } }
        assertEquals("map: external",assertThrows(WidgetError::class.java){run(p,wrong)}.message)
        val cancelled=H().also { it.values[2]=Fn { throw CancellationException("inside") } }
        assertEquals("map: inside",assertThrows(WidgetError::class.java){run(p,cancelled)}.message)
        val early=H().also { it.cancelSlot=0 }
        assertEquals("map: stopped",assertThrows(WidgetError::class.java){run(p,early)}.message)
        assertEquals(listOf(0),early.reads)
        val late=H().also { it.cancelSlot=2 }
        assertEquals("map: stopped",assertThrows(WidgetError::class.java){run(p,late)}.message)
        assertEquals(listOf(0,2),late.reads)
    }

    @Test fun escapingClosuresAndFunctionTrace() {
        val p=compile("[x].map(v => (q,rest) => [v,q,rest])[0]")
        val h=H()
        val first=run(p,h) as Fn
        h.values[0]=Num(19.0)
        val second=run(p,h) as Fn
        assertEquals("[3, 2, null]",h.budget.run{first.call(listOf(Num(2.0)))}.toString())
        assertEquals("[19, 4, 5]",h.budget.run{second.call(listOf(Num(4.0),Num(5.0)))}.toString())
        val previous=EvalTrace.listener
        val enabled=EvalTrace.enabled
        val sites=ArrayList<Pair<SourceSite?,SourceSite?>>()
        try {
            EvalTrace.listener=object:EvalTrace.Listener {
                override fun <T> call(host:Host,defSite:SourceSite?,callSite:SourceSite?,block:()->T):T {
                    sites += defSite to callSite
                    return block()
                }
            }
            EvalTrace.enabled=true
            assertEquals(Num(4.0),run(compile("[x].map(v => inc(v))[0]","fn inc(v) = v + 1"),H()))
            assertEquals(1,sites.size)
            assertEquals("inc",sites.single().first?.symbol)
            assertEquals("inc",sites.single().second?.symbol)
            assertEquals(6,sites.single().first?.line)
            assertEquals(7,sites.single().second?.line)
        } finally {
            EvalTrace.listener=previous
            EvalTrace.enabled=enabled
        }
    }

    @Test fun alteredBuiltinDispatchDoesNotUseSingletonFusion() {
        @Suppress("UNCHECKED_CAST")
        val table=Builtins.all as MutableMap<String,Builtin>
        synchronized(table) {
            val original=table.getValue("map")
            try {
                assertSame(Builtins.mapBuiltin,original)
                table["map"]=Builtin(2,2){ a -> Lst(listOf(a[0],a[1])) }
                val h=H().also { it.values[2]=Str("marker") }
                assertEquals("[3]",run(compile("[x].map(f)[0]"),h).toString())
            } finally {
                table["map"]=original
            }
        }
    }
}
