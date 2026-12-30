package dev.omalauncher.widgets.lang

import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectBuiltinTest {
    private class H(
        val values: List<Value>,
        limit: Int = 200_000,
        val cancel: String? = null,
    ) : Host {
        override val budget = Budget(limit)
        val seen = ArrayList<String>()

        override fun read(slot: Int): Value {
            seen += "read:$slot"
            if (cancel == "read:$slot") throw CancellationException("read cancelled")
            return values[slot]
        }

        override fun write(slot: Int, value: Value) = error("write")
        override fun theme(name: String): Int? {
            seen += "theme:$name"
            if (cancel == "theme:$name") throw CancellationException("theme cancelled")
            return when (name) {
                "accent" -> 0xff010203.toInt()
                "custom" -> 0xff112233.toInt()
                else -> null
            }
        }

        override fun time() = 0.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) = error("action")
    }

    private fun compile(expr: String) =
        Compiler.compile("widget { meta { owl: ${Compiler.LEVEL}; mix: ${Compiler.MIX_LEVEL} }\n state x=0\n state y=0\n state z=0\n Text { text: $expr } }")

    private fun run(expr: String, h: H): Value =
        h.budget.eval((compile(expr).root.single() as WNode.Element).props.getValue("text"), Env.root(h))

    @Test fun lenTypesAndBudget() {
        for ((value, size) in listOf(Null to 0, TRUE to 0, Num(3.0) to 0, Str("🙂") to 2,
            Lst(listOf(Null, TRUE)) to 2, Obj(mapOf("a" to TRUE)) to 1)) {
            val h = H(listOf(value), limit = 1)
            assertEquals(Num(size.toDouble()), run("len(x)", h))
            assertEquals(listOf("read:0"), h.seen)
        }
        val h = H(listOf(Null), limit = 0)
        assertTrue(assertThrows(WidgetError::class.java) { run("len(x)", h) }.message.orEmpty().contains("over 0 steps"))
        assertEquals(emptyList<String>(), h.seen)
    }

    @Test fun alphaConversionAndThemeIdentity() {
        val src = Col("accent", 0xff888888.toInt(), 0.4f)
        for (opacity in listOf(Null, TRUE, FALSE, Str(" 50% "), Str("bad"), Num(-0.0), Num(Double.NaN), Num(Double.POSITIVE_INFINITY), Num(-2.0))) {
            val h = H(listOf(src, opacity))
            val expected = Builtins.all.getValue("alpha").impl(Args(listOf(src, opacity), null)) as Col
            val actual = run("alpha(x,y)", h) as Col
            assertEquals(expected.theme, actual.theme)
            assertEquals(expected.argb, actual.argb)
            assertEquals(expected.alpha.toRawBits(), actual.alpha.toRawBits())
            assertEquals(listOf("read:0", "read:1"), h.seen)
        }
        val h = H(listOf(Str("accent"), Num(0.5)))
        assertEquals(Col("accent", 0xff888888.toInt(), 0.5f), run("alpha(x,y)", h))
        assertEquals(listOf("read:0", "read:1"), h.seen)
    }

    @Test fun mixReadsAllExpressionsBeforeThemeResolution() {
        val values = listOf(Str("custom"), Str("accent"), Num(0.5))
        val h = H(values, limit = 1)
        assertEquals(Col(null, 0xff09121b.toInt()), run("mix(x,y,z)", h))
        assertEquals(listOf("read:0", "read:1", "read:2", "theme:custom", "theme:accent"), h.seen)
        val invalid = H(listOf(Null, Str("accent"), Num(0.5)))
        assertEquals("mix() needs colors", assertThrows(WidgetError::class.java) { run("mix(x,y,z)", invalid) }.message)
        assertEquals(listOf("read:0", "read:1", "read:2"), invalid.seen)
        val cancel = H(values, cancel = "theme:custom")
        assertEquals("mix: theme cancelled", assertThrows(WidgetError::class.java) { run("mix(x,y,z)", cancel) }.message)
        assertEquals(listOf("read:0", "read:1", "read:2", "theme:custom"), cancel.seen)
        val readCancel = H(values, cancel = "read:2")
        assertEquals("mix: read cancelled", assertThrows(WidgetError::class.java) { run("mix(x,y,z)", readCancel) }.message)
        assertEquals(listOf("read:0", "read:1", "read:2"), readCancel.seen)
    }

    @Test fun publicArgsDoNotReadPastInvalidColor() {
        val reads = ArrayList<Int>()
        val list = object : AbstractList<Value>() {
            override val size = 3
            override fun get(index: Int): Value {
                reads += index
                if (index != 0) error("no later read")
                return Null
            }
        }
        for (name in listOf("alpha", "mix")) {
            reads.clear()
            assertEquals("$name() needs ${if (name == "mix") "colors" else "a color"}",
                assertThrows(WidgetError::class.java) { Builtins.all.getValue(name).impl(Args(list, null)) }.message)
            assertEquals(listOf(0), reads)
        }
    }

    @Test fun constantFoldArityAndNestedBudget() {
        assertEquals(Num(2.0), run("len([1,2])", H(emptyList(), limit = 0)))
        assertEquals(Col(null, 0xffabcdef.toInt(), 0.5f), run("alpha(#abcdef,0.5)", H(emptyList(), limit = 0)))
        assertEquals(Num(1.0), run("len([alpha(x,y)])", H(listOf(Str("accent"), Num(0.5)), limit = 2)))
        assertThrows(WidgetError::class.java) { run("len([alpha(x,y)])", H(listOf(Str("accent"), Num(0.5)), limit = 1)) }
        for (expr in listOf("len()", "len(x,y)", "alpha(x)", "alpha(123,0.5)", "mix(x,y)", "mix(x,y,z,extra:x)")) {
            assertThrows(CompileError::class.java) { compile(expr) }
        }
    }

    @Test fun builtinIdentityGuardRetainsReplacementDispatch() {
        @Suppress("UNCHECKED_CAST")
        val table = Builtins.all as MutableMap<String, Builtin>
        synchronized(table) {
            val original = listOf("len", "alpha", "mix", "hash").associateWith(table::getValue)
            try {
                for ((name, arity, expr) in listOf(Triple("len",1,"len(x)"), Triple("alpha",2,"alpha(x,y)"), Triple("mix",3,"mix(x,y,z)"))) {
                    table[name] = Builtin(arity, arity) { Str("custom:$name:${it.size}") }
                    assertEquals(Str("custom:$name:$arity"), run(expr, H(listOf(Null, Null, Null))))
                }
                table["hash"] = original.getValue("len")
                assertEquals(Builtins.hashOne(Num(8.0)), run("hash(x)", H(listOf(Num(8.0)))))
            } finally {
                table.putAll(original)
            }
        }
    }
}
