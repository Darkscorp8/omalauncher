package dev.omalauncher.widgets.render

import dev.omalauncher.widgets.lang.Budget
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.Env
import dev.omalauncher.widgets.lang.EvalTrace
import dev.omalauncher.widgets.lang.Ev
import dev.omalauncher.widgets.lang.Host
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Null
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.TRUE
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.WNode
import dev.omalauncher.widgets.lang.WidgetError
import dev.omalauncher.widgets.runtime.OwlProfiler
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CancellationException

class LiteralPathPointsTest {
    private class H(
        private val values: List<Value>,
        limit: Int = 200_000,
        var fail: Int = -1,
    ) : Host {
        override val budget = Budget(limit)
        val reads = ArrayList<Int>()

        override fun read(slot: Int): Value {
            reads += slot
            if (slot == fail) throw CancellationException("read $slot")
            return values[slot]
        }

        override fun write(slot: Int, value: Value) = Unit
        override fun theme(name: String): Int? = null
        override fun time() = 0.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) = Unit
    }

    private fun path(expr: String): WNode.Draw {
        val p = Compiler.compile(
            "widget { meta { owl: ${Compiler.LEVEL}; mix: ${Compiler.MIX_LEVEL} }\n state x=0\n state y=0\n state z=0\n state w=0\n state closePath=false\n Canvas { path($expr, closed: closePath) } }",
        )
        return (p.root.single() as WNode.Element).children.single() as WNode.Draw
    }

    private fun old(ev: Ev, h: H): IntArray =
        ((h.budget.eval(ev, Env.root(h)) as Lst).items.flatMap { (it as Lst).items }
            .map { pathCoordinate(it).toRawBits() }).toIntArray()

    private fun projected(ev: Ev, h: H, scratch: LiteralPathPoints = LiteralPathPoints()): IntArray {
        scratch.read(checkNotNull(LiteralPathPoints.pairs(ev)), Env.root(h))
        return try {
            FloatArray(scratch.size).also { scratch.coordinates(it) }.map { it.toRawBits() }.toIntArray()
        } finally {
            scratch.clear()
        }
    }

    @Test fun eagerRowMajorReadOrderAndRawCoordinateConversion() {
        val ev = path("[[x,y],[z,w]]").args.single()
        val values = listOf<Value>(Null, Num(-0.0), Num(Double.NaN), Num(Double.POSITIVE_INFINITY), Num(Double.NEGATIVE_INFINITY),
            Str(" 20% "), Str("-0.0"), Str("NaN"), Str("not numeric"), TRUE, Lst(listOf(Num(2.0))))
        for (i in values.indices) for (j in values.indices) {
            val inputs = listOf(values[i], values[j], values[(i+j)%values.size], values[(i*7+j)%values.size])
            val a = H(inputs)
            val b = H(inputs)
            assertArrayEquals(old(ev,a), projected(ev,b))
            assertEquals(listOf(0,1,2,3),a.reads)
            assertEquals(a.reads,b.reads)
        }
    }

    @Test fun allPointExpressionsEvaluatedBeforeNamedClosedAndCoordinateConversion() {
        val node = path("[[x,y],[z,w]]")
        val h = H(listOf(Num(1.0), Num(2.0), Num(3.0), Num(4.0), TRUE))
        val root = Env.root(h)
        val scratch = LiteralPathPoints()
        scratch.read(checkNotNull(LiteralPathPoints.pairs(node.args.single())),root)
        assertEquals(listOf(0,1,2,3),h.reads)
        assertEquals(TRUE,h.budget.eval(node.named.getValue("closed"),root))
        val coords=FloatArray(scratch.size)
        scratch.coordinates(coords)
        assertArrayEquals(floatArrayOf(1f,2f,3f,4f),coords,0f)
        assertEquals(listOf(0,1,2,3,4),h.reads)
        scratch.clear()
        assertEquals(0,scratch.size)
    }

    @Test fun budgetAndCancellationMatchNormalLiteralAndScratchCanBeReused() {
        val ev = path("[[len(x),len(y)],[len(z),len(w)]]").args.single()
        val vals = List<Value>(4) { Str("x") }
        for(limit in 0..4){
            val a=H(vals,limit)
            val b=H(vals,limit)
            val scratch=LiteralPathPoints()
            val baseline=runCatching{old(ev,a)}
            val changed=runCatching{projected(ev,b,scratch)}
            if(baseline.isSuccess)assertArrayEquals(baseline.getOrThrow(),changed.getOrThrow())else{
                assertEquals(baseline.exceptionOrNull()!!::class.java,changed.exceptionOrNull()!!::class.java)
                assertEquals(baseline.exceptionOrNull()!!.message,changed.exceptionOrNull()!!.message)
            }
            assertEquals(a.reads,b.reads)
            scratch.clear()
            assertEquals(0,scratch.size)
        }
        val a=H(vals,fail=2)
        val b=H(vals,fail=2)
        val scratch=LiteralPathPoints()
        val plain=assertThrows(WidgetError::class.java){old(ev,a)}
        val direct=assertThrows(WidgetError::class.java){projected(ev,b,scratch)}
        assertEquals(plain.message,direct.message)
        assertEquals(a.reads,b.reads)
        scratch.clear()
        b.fail=-1
        assertArrayEquals(intArrayOf(1f.toRawBits(),1f.toRawBits(),1f.toRawBits(),1f.toRawBits()),projected(ev,b,scratch))
    }

    @Test fun onlyExactDynamicTwoCoordinateLiteralPairsEligible() {
        val eligible=path("[[x,y],[z,w]]").args.single()
        assertNotNull(LiteralPathPoints.pairs(eligible))
        for(expr in listOf("x","[x,y]","[[x,y]]","[[x,y],[1,2]]","[[1,2],[3,4]]","[[x,y,z],[z,w]]","[[x],[z,w]]","[{x:x,y:y},{x:z,y:w}]",
            "["+List(65){"[x,y]"}.joinToString(",")+"]")) {
            assertNull(expr,LiteralPathPoints.pairs(path(expr).args.single()))
        }
    }

    @Test fun tracingAndProfilerUseOriginalLiteralPathEvaluation() {
        val ev=path("[[x,y],[z,w]]").args.single()
        val wasTrace=EvalTrace.enabled
        try{
            EvalTrace.enabled=true
            assertNull(LiteralPathPoints.pairs(ev))
        }finally{EvalTrace.enabled=wasTrace}
        OwlProfiler.start()
        try{assertNull(LiteralPathPoints.pairs(ev))}finally{OwlProfiler.resetAll()}
        assertNotNull(LiteralPathPoints.pairs(ev))
    }

    @Test fun projectedCacheHasExactMovedAndGeometryAcrossFallbackTransitions() {
        val baseline=KeptPath(Any())
        val candidate=KeptPath(Any())
        val frames=listOf(
            floatArrayOf(0f,0f,10f,10f),
            floatArrayOf(-0.0f,0f,10f,10f),
            floatArrayOf(0f,0f,11f,10f),
            floatArrayOf(0f,0f,11f,10f),
            floatArrayOf(Float.NaN,0f,11f,10f),
            floatArrayOf(Float.NaN,0f,11f,10f),
            floatArrayOf(0f,0f,10f,10f,12f,12f),
        )
        for((i,coords)in frames.withIndex()){
            val closed=i==3||i==4
            val points=Any()
            val a=baseline.take(points,closed,coords,coords.size)
            val b=if(i%2==0)candidate.takeProjected(closed,coords,coords.size)else candidate.take(points,closed,coords,coords.size)
            assertEquals(a,b)
            assertEquals(baseline.moved,candidate.moved)
            assertEquals(baseline.size,candidate.size)
            assertArrayEquals(baseline.coords.copyOf(baseline.size).map{it.toRawBits()}.toIntArray(),
                candidate.coords.copyOf(candidate.size).map{it.toRawBits()}.toIntArray())
            assertEquals(i%2!=0,candidate.isFor(points,closed))
        }
        val point=Any()
        val coords=floatArrayOf(0f,0f,1f,1f)
        candidate.take(point,false,coords,coords.size)
        assertTrue(candidate.isFor(point,false))
        candidate.unchanged()
        assertFalse(candidate.moved)
        candidate.takeProjected(false,coords,coords.size)
        assertFalse(candidate.isFor(point,false))
        assertFalse(candidate.moved)
    }
}
