package dev.omalauncher.widgets.lang

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HashFastPathTest {
    private fun oldHash(values: List<Value>): Long {
        var h = 0x811c9dc5.toInt()
        values.forEachIndexed { i, v ->
            if (i > 0) h *= 0x01000193
            for (c in v.toString()) h = (h xor c.code) * 0x01000193
        }
        h = h xor (h ushr 16)
        h *= 0x85ebca6b.toInt()
        h = h xor (h ushr 13)
        h *= 0xc2b2ae35.toInt()
        h = h xor (h ushr 16)
        return ((h.toLong() and 0xffffffffL) / 4294967296.0).toRawBits()
    }

    private fun verify(values: List<Value>) {
        val expected = oldHash(values)
        assertEquals(expected, (Builtins.all.getValue("hash").impl(Args(values, null)) as Num).v.toRawBits())
        val direct = when (values.size) {
            1 -> Builtins.hashOne(values[0])
            2 -> Builtins.hashTwo(values[0], values[1])
            3 -> Builtins.hashThree(values[0], values[1], values[2])
            else -> return
        }
        assertEquals(expected, (direct as Num).v.toRawBits())
    }

    @Test fun allSmallIntegersAndMixedValuesMatchOriginalTextAlgorithm() {
        for (i in -1001..1001) {
            verify(listOf(Num(i.toDouble())))
            verify(listOf(Num(i.toDouble()), Num((i + 1).toDouble())))
        }
        val values = listOf<Value>(
            Num(-0.0), Num(Double.NaN), Num(Double.POSITIVE_INFINITY), Num(Double.NEGATIVE_INFINITY),
            Num(1e-7), Num(1e-6), Num(1e21), Num(1e15), Num(999.25), Num(-999.25),
            Num(1792231445.5), Num(Double.MIN_VALUE), Num(Double.MAX_VALUE),
            Null, TRUE, FALSE, Str(""), Str("0"), Str("-0"), Str("日本語😺"), Str("\u0000\uD800"),
            Lst(listOf(Num(1.0), Num(2.5))), Obj(linkedMapOf("a" to Num(1.0), "b" to Null)),
            Col(null, 0xff112233.toInt()), Col("accent", 0xff112233.toInt()),
            Gradient(false, listOf(0f, 1f), listOf(Col("accent", 0))),
            Fn { Null },
        )
        for (a in values) for (b in values) verify(listOf(a, b, Num(123.0)))
        val rng = Random(84281)
        repeat(20_000) {
            val args = List(rng.nextInt(1, 17)) {
                when (rng.nextInt(4)) {
                    0 -> Num(rng.nextInt(-1002, 1003).toDouble())
                    1 -> Num(Double.fromBits(rng.nextLong()))
                    2 -> values[rng.nextInt(values.size)]
                    else -> Num(rng.nextDouble(-1000.0, 1000.0))
                }
            }
            verify(args)
        }
    }

    private class ReadingHost(
        private val values: List<Value>,
        budgetLimit: Int = 200_000,
        private val failAt: Int? = null,
    ) : Host {
        val reads = mutableListOf<Int>()
        override val budget = Budget(limit = budgetLimit)
        override fun read(slot: Int): Value {
            reads += slot
            if (slot == failAt) throw IllegalStateException("read failed")
            return values[slot]
        }
        override fun write(slot: Int, value: Value) = error("unexpected write")
        override fun theme(name: String): Int? = null
        override fun time() = 0.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) = Unit
    }

    private fun compiled(count: Int): Ev {
        val states = (0 until count).joinToString("\n") { "state s$it = 0" }
        val args = (0 until count).joinToString(",") { "s$it" }
        val program = Compiler.compile("widget {\nmeta { owl: 35 }\n$states\nText { text: hash($args) }\n}")
        return (program.root.single() as WNode.Element).props.getValue("text")
    }

    @Test fun compiledSmallAndGenericCallsReadArgumentsOnceInOrderAndSpendOneTick() {
        for (count in 1..16) {
            val values = List<Value>(count) { if (it % 2 == 0) Num(it.toDouble()) else Str("arg$it") }
            val ev = compiled(count)
            val host = ReadingHost(values, budgetLimit = 1)
            val env = Env.root(host)
            assertEquals(oldHash(values), (host.budget.eval(ev, env) as Num).v.toRawBits())
            assertEquals((0 until count).toList(), host.reads)
            host.reads.clear()
            val failure = runCatching {
                host.budget.run {
                    ev(env)
                    ev(env)
                }
            }.exceptionOrNull()
            assertTrue(failure is WidgetError && failure.message.orEmpty().contains("too much work"))
            assertEquals((0 until count).toList(), host.reads)
        }
    }

    @Test fun compiledHashKeepsReadFailureOrderAndWrapper() {
        for (count in 2..4) {
            val host = ReadingHost(List(count) { Num(it.toDouble()) }, failAt = 1)
            val failure = runCatching { host.budget.eval(compiled(count), Env.root(host)) }.exceptionOrNull()
            assertTrue(failure is WidgetError)
            assertEquals("hash: read failed", failure?.message)
            assertEquals(listOf(0, 1), host.reads)
        }
    }
}
