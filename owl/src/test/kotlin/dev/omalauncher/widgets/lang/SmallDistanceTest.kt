package dev.omalauncher.widgets.lang

import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Test
import org.junit.Assert.assertEquals

class SmallDistanceTest {
    private val dist = Meshes.builtins.getValue("dist").impl
    private fun reference(a: Args): Value {
        val x = Meshes.numbers(a[0])
        val y = if (a.size > 1) Meshes.numbers(a[1]) else emptyList()
        val k = maxOf(x.size, y.size)
        return Num(sqrt((0 until k).sumOf { i -> ((x.getOrNull(i) ?: 0.0) - (y.getOrNull(i) ?: 0.0)).let { d -> d * d } }))
    }
    private fun assertExact(args: List<Value>) {
        val a = Args(ArrayList(args), null)
        val expected = (reference(a) as Num).v
        val actual = (dist(a) as Num).v
        assertEquals(expected.toBits(), actual.toBits())
    }
    @Test fun emptyAndMissingAxes() {
        val shapes = listOf<Value>(Null, FALSE, Num(Double.NaN), Str("4"), Lst(emptyList()),
            Lst(listOf(Num(4.0))), Lst(arrayListOf(Num(-0.0), Num(2.0))),
            Lst(arrayListOf(Num(Double.POSITIVE_INFINITY), Num(Double.NaN))),
            Obj(linkedMapOf("x" to Num(2.0), "z" to Num(4.0))),
            Obj(linkedMapOf("y" to Num(4.0))), Obj(linkedMapOf("x" to Null, "y" to Num(4.0))),
            Obj(mapOf("z" to Str(" 3% "))), Lst(listOf(Null, TRUE, Str("x"), Str(" -0.0% "))))
        for(x in shapes) {
            assertExact(listOf(x))
            for(y in shapes) assertExact(listOf(x,y))
        }
    }
    @Test fun randomValuesExact() {
        val r=Random(77)
        val unusual=listOf<Value>(Null, TRUE, FALSE, Str("garbage"), Str(" -0.0% "), Str(" Infinity "), Str(" 1.5% "),
            Num(-0.0), Num(0.0), Num(Double.POSITIVE_INFINITY), Num(Double.NEGATIVE_INFINITY), Num(Double.NaN), Num(Double.MAX_VALUE),
            Num(Double.MIN_VALUE), Num(1.0e-308), Num(1.0e308))
        fun item():Value= if(r.nextInt(3)==0) unusual[r.nextInt(unusual.size)] else Num(Double.fromBits(r.nextLong()))
        fun value():Value=when(r.nextInt(6)) {
            0 -> item()
            1 -> Lst(List(r.nextInt(12)){item()})
            2 -> Lst(java.util.LinkedList(List(r.nextInt(12)){item()}))
            3 -> Obj(linkedMapOf<String,Value>().apply{ for(k in listOf("z","x","y","unknown")) if(r.nextBoolean())put(k,item()) })
            else -> Lst(ArrayList(List(r.nextInt(12)){item()}))
        }
        repeat(20000) {
            val x=value()
            assertExact(if(r.nextBoolean())listOf(x)else listOf(x,value()))
        }
    }
    @Test fun fastSmallVectorsSpecialValues() {
        val vals = listOf<Value>(Num(0.0), Num(-0.0), Num(Double.POSITIVE_INFINITY), Num(Double.NEGATIVE_INFINITY),
            Num(Double.NaN), Num(Double.fromBits(0x7ff8000000000012L)), Num(Double.fromBits(-0x0007fffffffffff0L)),
            Num(Double.MAX_VALUE), Num(Double.MIN_VALUE), Num(1e-300), Num(2.0), Num(-1e100),
            Str(" -0% "), Str(" NaN "), Str(" Infinity "), Null, TRUE, Str("bad"))
        val r = Random(392)
        repeat(20000) {
            val a = Lst(ArrayList(List(2 + r.nextInt(2)) { vals[r.nextInt(vals.size)] }))
            val b = Lst(ArrayList(List(2 + r.nextInt(2)) { vals[r.nextInt(vals.size)] }))
            assertExact(listOf(a,b))
            assertExact(listOf(a))
        }
    }
    @Test fun fastFiniteRawBits() {
        val r = Random(983)
        fun finite(): Double {
            while (true) {
                val d = Double.fromBits(r.nextLong())
                if (d.isFinite()) return d
            }
        }
        repeat(30000) {
            val x = Lst(ArrayList(List(2 + r.nextInt(2)) { Num(finite()) }))
            val y = Lst(ArrayList(List(2 + r.nextInt(2)) { Num(finite()) }))
            assertExact(listOf(x,y))
            assertExact(listOf(x))
        }
    }
    @Test fun leftReadBeforeRight() {
        val trace=ArrayList<String>()
        fun seq(tag:String, source:List<Value>)=Lst(object:AbstractList<Value>() {
            override val size:Int get() = source.size
            override fun get(index:Int):Value { trace.add("$tag$index");return source[index] }
        })
        val args=Args(arrayListOf(seq("x",listOf(Num(1.0),Num(2.0))),seq("y",listOf(Num(3.0),Num(4.0)))),null)
        val expected=reference(args);val old=trace.toList();trace.clear()
        assertEquals(expected,dist(args));assertEquals(old,trace)
    }
}
