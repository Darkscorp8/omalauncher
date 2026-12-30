package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CompilerDecisionTest {
    private class TestHost(private val input: List<Value>, limit: Int = 200_000) : Host {
        override val budget = Budget(limit)
        val reads = mutableListOf<Int>()

        override fun read(slot: Int): Value = input[slot].also { reads += slot }

        override fun write(slot: Int, value: Value) = Unit

        override fun theme(name: String): Int? = null

        override fun time() = 0.0

        override fun atomic(statements: () -> Unit) = statements()

        override fun act(name: String, args: List<Value>) = Unit
    }

    private fun ev(text: String): Ev {
        val p = Compiler.compile("widget { meta { owl: 35; mix: 7 }\n state x = 0\n state y = 0\n Text { text: $text } }")
        return (p.root.single() as WNode.Element).props.getValue("text")
    }

    @Test
    fun foldsSinglePairAndCollectionOperandsAndKeepsDynamicReads() {
        val expr = ev("[-2, !false, 1+2, {a:3}.a, [4,5][1]]")
        assertEquals(Lst(listOf(Num(-2.0), TRUE, Num(3.0), Num(3.0), Num(5.0))), expr.const)
        val dynamic = ev("[-x, !x, x+y, {a:x}.a, [x,y][1]]")
        assertNull(dynamic.const)
        val host = TestHost(listOf(Num(2.0), Num(7.0)))
        assertEquals(Lst(listOf(Num(-2.0), FALSE, Num(9.0), Num(2.0), Num(7.0))), host.budget.eval(dynamic, Env.root(host)))
    }

    @Test
    fun dynamicFastArgumentsAreReadOnlyWhenEvaluatedAndFallbackIsPreserved() {
        val a = Ev(null) { env -> env.host.read(0) }
        val b = Ev(null) { env -> env.host.read(1) }
        val slow = Ev(null) { Num(93.0) }
        assertSame(slow, numericCall("hash", listOf(a, b), slow))
        assertSame(slow, numericCall("clamp", listOf(a, b), slow))
        assertSame(slow, numericCall("floor", listOf(Ev.of(Str("2"))), slow))
        val host = TestHost(listOf(Num(2.0), Num(3.0)))
        val fast = numericCall("pow", listOf(a, b), slow)
        assertTrue(fast.fast != null)
        assertTrue(host.reads.isEmpty())
        assertEquals(Num(8.0), host.budget.eval(fast, Env.root(host)))
        assertEquals(listOf(0, 1), host.reads)
        val invalid = TestHost(listOf(Str("not numeric"), Num(3.0)))
        assertEquals(Num(93.0), invalid.budget.eval(fast, Env.root(invalid)))
        assertEquals(listOf(0, 1), invalid.reads)
    }

    @Test
    fun diagnosticPriorityAndUnreachableConstantRemainIntact() {
        val samples = mapOf(
            "history(1)" to "history(...) keeps samples over time",
            "prev(1)" to "prev(...) keeps samples over time",
            "cmd(\"x\")" to "cmd(...) is a source",
            "stream(\"x\")" to "stream(...) is a source",
            "http(\"x\")" to "http(...) is a source",
            "file(\"x\")" to "file(...) is a source",
        )
        for ((source, message) in samples) {
            val error = runCatching { ev(source) }.exceptionOrNull()
            assertTrue(error is CompileError)
            assertTrue(error?.message.orEmpty().contains(message))
        }
        assertEquals(Str("ok"), ev("false ? toJson(#ffffff) : \"ok\"").const)
    }
}
