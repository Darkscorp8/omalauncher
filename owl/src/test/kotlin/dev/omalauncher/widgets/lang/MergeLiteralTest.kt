package dev.omalauncher.widgets.lang

import org.junit.Assert.*
import org.junit.Test

class MergeLiteralTest {
    private class MergeHost(
        private val input: List<Value>,
        limit: Int = 200_000,
        private val onRead: (Int) -> Unit = {},
    ) : Host {
        override val budget = Budget(limit)
        val reads = mutableListOf<Int>()

        override fun read(slot: Int): Value {
            reads += slot
            onRead(slot)
            return input[slot]
        }

        override fun write(slot: Int, value: Value) = Unit

        override fun theme(name: String): Int? = null

        override fun time() = 0.0

        override fun atomic(statements: () -> Unit) = statements()

        override fun act(name: String, args: List<Value>) = Unit
    }

    private fun expression(text: String): Ev {
        val p = Compiler.compile("widget { meta { owl: 35; mix: 7 }\n state base = 0\n state x = 0\n state y = 0\n state z = 0\n Text { text: $text } }")
        return (p.root.single() as WNode.Element).props.getValue("text")
    }

    private fun evaluate(text: String, host: MergeHost): Value =
        host.budget.eval(expression(text), Env.root(host))

    @Test fun evaluatesEveryPatchValueInOrderAndOverwritesInPlace() {
        val input = listOf(Obj(linkedMapOf("a" to Num(1.0), "keep" to Null)), Num(2.0), Num(3.0), Num(4.0))
        val host = MergeHost(input)
        val result = evaluate("merge(base,{k:x,a:y,k:z})", host) as Obj
        assertEquals(listOf(0, 1, 2, 3), host.reads)
        assertEquals(listOf("a", "keep", "k"), result.fields.keys.toList())
        assertEquals(linkedMapOf("a" to Num(3.0), "keep" to Null, "k" to Num(4.0)), result.fields)
    }

    @Test fun snapshotsBaseOnlyAfterArgumentEvaluation() {
        val base = linkedMapOf<String, Value>("a" to Num(1.0), "k" to Num(2.0))
        val host = MergeHost(listOf(Obj(base), Num(4.0), Num(5.0), Num(6.0))) { slot ->
            if (slot == 2) {
                base["new"] = Num(7.0)
                base.remove("a")
            }
        }
        val result = evaluate("merge(base,{k:x,a:y,k:z})", host) as Obj
        assertEquals(listOf("k", "new", "a"), result.fields.keys.toList())
        assertEquals(linkedMapOf("k" to Num(6.0), "new" to Num(7.0), "a" to Num(5.0)), result.fields)
        base["new"] = Num(8.0)
        assertEquals(Num(7.0), result.fields["new"])
    }

    @Test fun propagatesBudgetBeforeReadingAndWrapsHostFailure() {
        val input = listOf(Null, Null, Null, Null)
        val budget = MergeHost(input, 0)
        try {
            evaluate("merge(base,{k:len(x),a:y})", budget)
            fail("expected exhausted budget")
        } catch (e: WidgetError) {
            assertTrue(e.message.orEmpty().contains("too much work"))
        }
        assertTrue(budget.reads.isEmpty())
        val failure = MergeHost(input) { slot -> if (slot == 2) throw IllegalStateException("host failed") }
        try {
            evaluate("merge(base,{k:x,a:y,k:z})", failure)
            fail("expected host failure")
        } catch (e: WidgetError) {
            assertEquals("merge: host failed", e.message)
        }
        assertEquals(listOf(0, 1, 2), failure.reads)
    }

    @Test fun acceptsNonObjectBaseAndKeepsConstantAndVariadicBehavior() {
        val host = MergeHost(listOf(Num(4.0), Num(5.0), Obj(mapOf("b" to Num(8.0))), Null))
        assertEquals(Obj(mapOf("k" to Num(5.0))), evaluate("merge(base,{k:x})", host))
        val constant = expression("merge({a:1},{a:2,k:3})").const as Obj
        assertEquals(listOf("a", "k"), constant.fields.keys.toList())
        assertEquals(Obj(mapOf("a" to Num(2.0), "k" to Num(3.0))), constant)
        assertEquals(Obj(linkedMapOf("b" to Num(8.0), "k" to Num(5.0))), evaluate("merge(base,y,{k:x})", host))
    }

    @Test fun evaluatesRepeatedKeysInLargeLiteralFallback() {
        val count = 257
        val patch = (0 until count).joinToString(",") { "k:" + listOf("x", "y", "z")[it % 3] }
        val host = MergeHost(listOf(Obj(mapOf("old" to Null)), Num(7.0), Num(8.0), Num(9.0)))
        val value = evaluate("merge(base,{$patch})", host) as Obj
        assertEquals(listOf("old", "k"), value.fields.keys.toList())
        assertEquals(Num(8.0), value.fields["k"])
        assertEquals(listOf(0) + (0 until count).map { 1 + it % 3 }, host.reads)
    }

    @Test fun mergesLargeMapsWithoutTruncation() {
        val base = (0 until 3000).associate { "k$it" to Num(it.toDouble()) }
        val host = MergeHost(listOf(Obj(base), Num(12.0), Num(13.0), Null))
        val value = evaluate("merge(base,{k0:x,new:y})", host) as Obj
        assertEquals(3001, value.fields.size)
        assertEquals("new", value.fields.keys.last())
        assertEquals(Num(12.0), value.fields["k0"])
        assertEquals(Num(13.0), value.fields["new"])
        assertEquals(Num(0.0), base["k0"])
    }
}
