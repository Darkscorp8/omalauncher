package dev.omalauncher.widgets.lang

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BoundedObjectBuiltinsTest {
    private fun call(name: String, value: Value): List<Value> =
        (Builtins.all.getValue(name).impl(Args(listOf(value), null)) as Lst).items

    private fun verify(value: Obj) {
        val keys = value.fields.keys.map(::Str).take(1000)
        val values = value.fields.values.toList().take(1000)
        val entries = value.fields.map { (k,v) -> Obj(mapOf("key" to Str(k), "value" to v)) }.take(1000)
        assertEquals(keys, call("keys", value))
        assertEquals(values, call("values", value))
        assertEquals(entries, call("entries", value))
        assertEquals(entries, Builtins.iterable(value))
    }

    @Test fun exactInsertionOrderAcrossSmallBoundaryAndLargeJsonObjects() {
        for (size in listOf(0, 1, 999, 1000, 1001, 50_000)) {
            val json = (0 until size).joinToString(",", "{", "}") { i -> "\"k$i\":$i" }
            val o = Json.parse(json) as Obj
            verify(o)
            if (size > 1000) {
                for (name in listOf("keys", "values", "entries")) {
                    assertTrue(!call(name,o).javaClass.name.contains("SubList"))
                }
                assertTrue(!Builtins.iterable(o).javaClass.name.contains("SubList"))
            }
        }
        verify(Json.parse("{\"z\":1,\"a\":null,\"z\":3,\"😺\":[4],\"00\":{\"v\":2}}") as Obj)
    }

    @Test fun randomMixedObjectFieldsMatchOriginalAndNonObjectsStayEmpty() {
        val rng = Random(9472)
        repeat(200) {
            val fields = LinkedHashMap<String,Value>()
            repeat(rng.nextInt(1500)) {
                val key = "k${rng.nextInt(1800)}"
                fields[key] = when (rng.nextInt(4)) {
                    0 -> Null
                    1 -> Num(rng.nextInt().toDouble())
                    2 -> Str("v$it")
                    else -> Lst(listOf(TRUE, Num(it.toDouble())))
                }
            }
            verify(Obj(fields))
        }
        for (v in listOf<Value>(Null, Num(8.0), Str("text"), Lst(listOf(TRUE)))) {
            for (name in listOf("keys", "values", "entries")) assertEquals(emptyList<Value>(), call(name,v))
        }
    }
}
