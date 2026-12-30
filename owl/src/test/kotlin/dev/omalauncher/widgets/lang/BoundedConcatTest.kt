package dev.omalauncher.widgets.lang

import org.junit.Assert.*
import org.junit.Test
import java.util.LinkedList
import java.util.RandomAccess

class BoundedConcatTest {
    private val plus = Builtins.operator("+")
    private fun concat(a: List<Value>, b: List<Value>) = (plus(Lst(a), Lst(b)) as Lst).items
    private fun original(a: List<Value>, b: List<Value>): List<Value> =
        (a + b).let { if (it.size > Builtins.MAX_LIST) it.subList(0, Builtins.MAX_LIST) else it }

    @Test fun exactPrefixClassesAndAliasing() {
        for (aSize in listOf(0,1,400,999,1000,1001,3999,4000)) for (bSize in listOf(0,1,400,999,1000,1001,3999,4000)) {
            val a = ArrayList<Value>(List(aSize) { Num(it.toDouble()) })
            val b = ArrayList<Value>(List(bSize) { Str("value:$it") })
            val expected = original(a,b)
            val actual = concat(a,b)
            assertEquals(expected,actual)
            assertEquals(expected.javaClass,actual.javaClass)
            assertNotSame(a,actual)
            assertNotSame(b,actual)
            actual.forEachIndexed { i, v -> assertSame(expected[i],v) }
            if (aSize > 0) a[0] = Null
            if (bSize > 0) b[0] = Null
            assertEquals(expected,actual)
            if (actual.isNotEmpty()) {
                val mutable = actual as MutableList<Value>
                val oracle = expected as MutableList<Value>
                mutable[0] = Str("changed")
                oracle[0] = Str("changed")
                mutable.add(Num(7.0))
                oracle.add(Num(7.0))
                mutable.removeAt(0)
                oracle.removeAt(0)
                assertEquals(oracle,mutable)
            }
        }
    }

    @Test fun genericListReadsAndFailuresStayOnOriginalPath() {
        val trace = ArrayList<String>()
        val raw = List<Value>(1200) { Num(it.toDouble()) }
        val custom = object : AbstractList<Value>(), RandomAccess {
            override val size: Int get() {trace += "size";return raw.size}
            override fun get(index: Int): Value {trace += "get:$index";return raw[index]}
        }
        val other = ArrayList(raw)
        for ((a,b) in listOf(custom to other, other to custom, other.subList(0,1000) to other, LinkedList(other) to other)) {
            trace.clear()
            val expected = original(a,b)
            val expectedTrace = trace.toList()
            trace.clear()
            assertEquals(expected,concat(a,b))
            assertEquals(expectedTrace,trace)
        }
        val failure = object : AbstractList<Value>() {
            override val size = 1200
            override fun get(index: Int): Value = if(index==1199) throw IllegalStateException("tail") else Null
        }
        assertEquals("tail",runCatching { concat(failure,other) }.exceptionOrNull()?.message)
        assertEquals("tail",runCatching { concat(other,failure) }.exceptionOrNull()?.message)
    }
}
