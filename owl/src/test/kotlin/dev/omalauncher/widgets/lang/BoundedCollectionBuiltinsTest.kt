package dev.omalauncher.widgets.lang

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedCollectionBuiltinsTest {
    private fun call(name: String, vararg values: Value, host: Host? = null): List<Value> =
        (Builtins.all.getValue(name).impl(Args(values.toList(), host)) as Lst).items

    private fun originalFlatten(values: List<Value>, depth: Int): List<Value> =
        if (depth <= 0) values else values.flatMap { if (it is Lst) originalFlatten(it.items, depth - 1) else listOf(it) }

    @Test fun flattenMatchesOriginalDepthAndPrefixForMixedNestedInputs() {
        val rng = Random(62651)
        fun tree(depth: Int): Value = when {
            depth <= 0 || rng.nextInt(4) == 0 -> if (rng.nextBoolean()) Num(rng.nextInt(4).toDouble()) else Null
            rng.nextInt(3) == 0 -> Obj(mapOf("key" to tree(depth - 1)))
            else -> Lst(List(rng.nextInt(7)) { tree(depth - 1) })
        }
        repeat(1_500) {
            val values = List(rng.nextInt(12)) { tree(5) }
            val depth = rng.nextInt(-3, 70)
            val expected = originalFlatten(values, depth.coerceAtMost(64)).take(Builtins.MAX_LIST)
            assertEquals(expected, call("flatten", Lst(values), Num(depth.toDouble())))
        }
        val nested = List<Value>(100) { i -> Lst(List(101) { j -> Num((i * 101 + j).toDouble()) }) }
        assertEquals(originalFlatten(nested, 1).take(Builtins.MAX_LIST), call("flatten", Lst(nested)))
        val large = List<Value>(2500) { Num(it.toDouble()) }
        assertEquals(large.take(Builtins.MAX_LIST), call("flatten", Lst(large), Num(0.0)))
    }

    @Test fun flattenStopsAfterTheObservablePrefixAndDoesNotRetainTheTail() {
        var reads = 0
        val inner = object : AbstractList<Value>() {
            override val size = 1000
            override fun get(index: Int): Value { reads++; return Num(index.toDouble()) }
        }
        val outer = Lst(List(1000) { Lst(inner) })
        val result = call("flatten", outer)
        assertEquals(1000, reads)
        assertEquals(List(1000) { Num(it.toDouble()) }, result)
        assertTrue(!result.javaClass.name.contains("SubList"))
        var shared: Value = Num(7.0)
        repeat(64) { shared = Lst(List(10) { shared }) }
        val deep = call("flatten", shared, Num(64.0))
        assertEquals(List(1000) { Num(7.0) }, deep)
    }

    private class FixedHost(override val budget: Budget) : Host {
        override fun read(slot: Int): Value = Null
        override fun write(slot: Int, value: Value) = Unit
        override fun theme(name: String): Int? = null
        override fun time() = 0.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) = Unit
    }

    @Test fun flattenKeepsOriginalTopLevelBudgetCharge() {
        val input = Lst(List(10) { Lst(List(1000) { Num(it.toDouble()) }) })
        val host = FixedHost(Budget(limit = 10))
        host.budget.run {
            assertEquals(1000, call("flatten", input, host = host).size)
            val failed = runCatching { host.budget.tick() }.exceptionOrNull()
            assertTrue(failed is WidgetError)
        }
        val failed = runCatching {
            val tooSmall = FixedHost(Budget(limit = 9))
            tooSmall.budget.run { call("flatten", input, host = tooSmall) }
        }.exceptionOrNull()
        assertTrue(failed is WidgetError)
    }

    private fun verifyString(text: String, delimiter: String) {
        assertEquals(text.lines().filter { it.isNotBlank() }.take(1000).map(::Str), call("lines", Str(text)))
        assertEquals(text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(1000).map(::Str), call("words", Str(text)))
        assertEquals(text.split(delimiter).take(1000).map(::Str), call("split", Str(text), Str(delimiter)))
    }

    @Test fun stringsMatchOriginalKotlinSplitsAcrossWhitespaceAndDelimiterEdges() {
        val texts = listOf("", " ", "one", "\n\r\n\r", "a\r\nb\rc\nd\n", "a\u00a0b\u2003c\t\u000bd", ",a,,b,",
            "a,".repeat(499), "a,".repeat(500), "a,".repeat(501), "a\r\n \r\n".repeat(1400),
            "\u2003".repeat(2000) + "x", "日本😺".repeat(300), "x".repeat(3000), "a\u0000b\uD800".repeat(400))
        for (text in texts) for (delimiter in listOf("", ",", ":", "\r\n", "\n", "a", "😺", "\uD800", "not-found")) {
            verifyString(text, delimiter)
        }
        val rng = Random(8807)
        val alphabet = listOf("a", "b", " ", "\n", "\r", "\t", "\u2003", "\u00a0", ",", "😺", "\u0000", "\uD800")
        repeat(800) {
            val len = if (rng.nextBoolean()) rng.nextInt(120) else rng.nextInt(1000, 2600)
            val text = buildString { repeat(len) { append(alphabet[rng.nextInt(alphabet.size)]) } }
            val delimiter = buildString { repeat(rng.nextInt(4)) { append(alphabet[rng.nextInt(alphabet.size)]) } }
            verifyString(text, delimiter)
        }
    }
}
