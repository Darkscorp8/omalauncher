package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MapLiteralCapacityTest {
    private class TestHost(private val data: List<Value>, limit: Int = 200_000) : Host {
        val reads = ArrayList<Int>()
        override val budget = Budget(limit)
        override fun read(slot: Int): Value = data[slot].also { reads += slot }
        override fun write(slot: Int, value: Value) = Unit
        override fun theme(name: String): Int? = null
        override fun time() = 0.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) = Unit
    }

    private fun expr(body: String): Ev {
        val p = Compiler.compile("widget { meta { owl: 35; mix: 7 }\n state a = 0\n state b = 0\n state c = 0\n Text { text: $body } }")
        return (p.root.single() as WNode.Element).props.getValue("text")
    }

    @Test
    fun duplicateKeysStillEvaluateEveryExpressionAndKeepFirstInsertionOrder() {
        val host = TestHost(listOf(Num(10.0), Null, Str("last")))
        val ev = expr("{first:a, second:b, first:c}")
        val record = host.budget.eval(ev, Env.root(host)) as Obj
        assertEquals(listOf(0, 1, 2), host.reads)
        assertEquals(listOf("first", "second"), record.fields.keys.toList())
        assertEquals(Str("last"), record.fields["first"])
        assertEquals(Null, record.fields["second"])
        assertEquals(null, record.fields["missing"])
        assertEquals("{\"first\":\"last\",\"second\":null}", Json.write(record))
        assertEquals("{first: last, second: null}", record.toString())
        val limited = TestHost(listOf(Num(10.0), Num(20.0), Num(30.0)), 1)
        val fail = runCatching { limited.budget.eval(expr("{x:floor(a), x:floor(b), y:c}"), Env.root(limited)) }.exceptionOrNull()
        assertTrue(fail is WidgetError)
        assertEquals(listOf(0), limited.reads)
    }

    @Test
    fun smallLargeAndCollidingKeysRetainExactLinkedHashMapContract() {
        val colliders = List(32) { i -> (0..4).joinToString("") { bit -> if ((i shr bit and 1) == 0) "Aa" else "BB" } }
        assertEquals(1, colliders.map(String::hashCode).toSet().size)
        for (keys in listOf(listOf("one"), listOf("one", "two", "三"), colliders.take(8), colliders, List(80) { "f$it" })) {
            val body = keys.mapIndexed { i, key -> "\"$key\": a + $i" }.plus("\"${keys.first()}\": b").joinToString(",", "{", "}")
            val host = TestHost(listOf(Num(10.0), Num(-42.0), Null))
            val ev = expr(body)
            val expected = LinkedHashMap<String, Value>()
            keys.forEachIndexed { i, key -> expected[key] = Num(10.0 + i) }
            expected[keys.first()] = Num(-42.0)
            val one = host.budget.eval(ev, Env.root(host)) as Obj
            val two = host.budget.eval(ev, Env.root(host)) as Obj
            assertTrue(one.fields is LinkedHashMap<*, *>)
            assertEquals(keys.toList(), one.fields.keys.toList())
            assertEquals(Obj(expected), one)
            assertEquals(one, Obj(expected))
            assertEquals(Obj(expected).hashCode(), one.hashCode())
            assertEquals(Json.write(Obj(expected)), Json.write(one))
            assertEquals(Obj(expected).toString(), one.toString())
            assertNotSame(one.fields, two.fields)
            val map = one.fields as LinkedHashMap<String, Value>
            val expectedIterator = expected.entries.iterator()
            val actualIterator = map.entries.iterator()
            assertEquals(expectedIterator.next().setValue(Num(3.5)), actualIterator.next().setValue(Num(3.5)))
            expectedIterator.remove()
            actualIterator.remove()
            expected["new"] = Null
            map["new"] = Null
            map.compute("new") { _, _ -> Str("computed") }
            expected.compute("new") { _, _ -> Str("computed") }
            assertEquals(expected.entries.toList(), map.entries.toList())
            assertEquals(Num(-42.0), two.fields[keys.first()])
        }
    }
}
