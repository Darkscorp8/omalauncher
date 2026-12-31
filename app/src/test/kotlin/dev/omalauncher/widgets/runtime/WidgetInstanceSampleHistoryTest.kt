package dev.omalauncher.widgets.runtime

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Global
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetInstanceSampleHistoryTest {
    private class Fixture(text: String) {
        val program = Compiler.compile(text)
        val errors = ArrayList<String>()
        val instance = WidgetInstance(program, NoServices(), { errors += it })
        private val sample = WidgetInstance::class.java.getDeclaredMethod("sample", Global.Source::class.java).apply { isAccessible = true }
        fun slot(name: String): Int = program.globals.indexOfFirst { it.name == name }.also { require(it >= 0) }
        fun value(name: String): Value = instance.read(slot(name))
        fun update(name: String, value: Value) {
            val i = slot(name)
            instance.write(i, value)
            sample.invoke(instance, program.globals[i] as Global.Source)
        }
    }

    private fun script(keep: Int) = """
        widget "history" {
          meta { owl: 32; mix: 1 }
          source a = android.battery
          source b = android.device
          let h = history(a, $keep)
          let lengths = history(len(h), 4)
          let p = prev(a)
          let other = history(b, 2)
          Text { text: len(h) }
        }
    """.trimIndent()

    @Test fun allSampledSlotsEvaluateInOrderOnEverySourceUpdateIncludingNullAndDuplicates() {
        val f = Fixture(script(3))
        var a: Value = Null
        var b: Value = Null
        var hist = emptyList<Value>()
        var lengths = emptyList<Value>()
        var other = emptyList<Value>()
        var last: Value? = null
        var prev: Value = Null
        val events = listOf("a" to Num(1.0), "b" to Num(9.0), "a" to Null, "a" to Num(2.0), "a" to Num(2.0), "b" to Null, "b" to Num(8.0), "a" to Num(3.0))
        for ((i, event) in events.withIndex()) {
            val (name, value) = event
            if (name == "a") a = value else b = value
            if (a != Null) hist = (hist + a).takeLast(3)
            lengths = (lengths + Num(hist.size.toDouble())).takeLast(4)
            if (a != Null && last != a) { prev = last ?: Null; last = a }
            if (b != Null) other = (other + b).takeLast(2)
            f.update(name, value)
            assertEquals(Lst(hist), f.value("h"))
            assertEquals(Lst(lengths), f.value("lengths"))
            assertEquals(prev, f.value("p"))
            assertEquals(Lst(other), f.value("other"))
            assertEquals(i + 1, f.instance.updates.intValue)
        }
        assertTrue(f.errors.toString(), f.errors.isEmpty())
    }

    @Test fun adoptedLargerHistoryIsTrimmedOnlyOnNextSampleWithoutMutatingOldInstance() {
        val old = Fixture(script(8))
        repeat(8) { old.update("a", Num(it.toDouble())) }
        val prior = old.value("h")
        val next = Fixture(script(3))
        next.instance.adopt(old.instance)
        assertEquals(prior, next.value("h"))
        next.update("a", Num(99.0))
        assertEquals(Lst(listOf(Num(6.0), Num(7.0), Num(99.0))), next.value("h"))
        assertEquals(Lst(List(8) { Num(it.toDouble()) }), old.value("h"))
        assertTrue(old.errors.toString(), old.errors.isEmpty())
        assertTrue(next.errors.toString(), next.errors.isEmpty())
    }

    @Test fun maximumHistoryAndEmptySampledProgramKeepUpdateSemantics() {
        val f = Fixture(script(1000))
        var expected = emptyList<Value>()
        repeat(1200) {
            val v = Num((it % 100).toDouble())
            f.update("a", v)
            expected = (expected + v).takeLast(1000)
            assertEquals(Lst(expected), f.value("h"))
        }
        assertEquals(1200, f.instance.updates.intValue)
        assertTrue(f.errors.toString(), f.errors.isEmpty())
        val noSampled = Fixture("widget \"empty history\" {\n meta { owl: 32; mix: 1 }\n source a = android.battery\n Text { text: a }\n }")
        repeat(200) {
            val v = Num(it.toDouble())
            noSampled.update("a", v)
            assertEquals(v, noSampled.value("a"))
        }
        assertEquals(200, noSampled.instance.updates.intValue)
        assertTrue(noSampled.errors.toString(), noSampled.errors.isEmpty())
    }

    @Test fun stockTickerHistorySamplesPreviousPriceBeforeEachTriggerAndKeepsDuplicates() {
        val file = File("src/main/assets/widgets/examples/75-live-price.owl").let { if (it.isFile) it else File("app/src/main/assets/widgets/examples/75-live-price.owl") }
        val f = Fixture(file.readText())
        val trigger = f.program.triggers.single { it.each == f.slot("feed") }
        var expected = emptyList<Value>()
        var price: Value = Null
        repeat(420) { i ->
            val ticker = i % 10 != 0
            val next = Num((100 + i % 17).toDouble())
            val event = Obj(mapOf("type" to Str(if (ticker) "ticker" else "subscriptions"), "price" to Str(next.v.toString())))
            f.update("feed", Obj(mapOf("out" to event, "open" to TRUE, "err" to Str(""))))
            if (price != Null) expected = (expected + price).takeLast(80)
            assertEquals(Lst(expected), f.value("hist"))
            trigger.action.run(f.instance.root, listOf(event, Null))
            if (ticker) price = next
            assertEquals(price, f.value("price"))
        }
        assertEquals(420, f.instance.updates.intValue)
        assertTrue(f.errors.toString(), f.errors.isEmpty())
    }
}
