package dev.omalauncher.widgets.lang

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class CompactLambdaFrameTest {
    private class H(limit: Int = 200000, turn: TurnLimit? = null) : Host {
        override val budget = Budget(limit, turn = turn)
        val reads = ArrayList<Int>()
        val data = arrayOf<Value>(Num(2.0), Num(3.0))
        override fun read(slot: Int) = data[slot].also { reads += slot }
        override fun write(slot: Int, value: Value) {}
        override fun theme(name: String): Int? = null
        override fun time() = 1.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) {}
    }

    @Test fun publicFramesAndLazyLetSemantics() {
        val h = H()
        val s = SourceSite("x", 3, 4, "y")
        val root = Env.root(h)
        val arr = arrayOf<Any?>(Str("initial"))
        val e = Env(h, root, arr, s)
        assertSame(arr, e.slots)
        val constructor = Env::class.java.getConstructor(
            Host::class.java, Env::class.java, Array<Any?>::class.java, SourceSite::class.java,
        )
        assertSame(arr, constructor.newInstance(h, root, arr, s).slots)
        assertSame(Array<Any?>::class.java, Env::class.java.getMethod("getSlots").returnType)
        assertSame(root, e.parent)
        assertSame(s, e.callSite)
        arr[0] = Null
        assertSame(Null, e.local(0, 0))
        assertSame(root.slots, Env.root(h).slots)
        var calls = 0
        val lets = e.lets(listOf(Ev(null) { ++calls; Num(calls.toDouble()) }))
        assertEquals(Num(1.0), lets.local(0, 0))
        assertEquals(Num(1.0), lets.local(0, 0))
        assertEquals(1, calls)
        val lazy = e.childLazy(arrayOf({ ++calls; Num(calls.toDouble()) }))
        assertEquals(Num(2.0), lazy.local(0, 0))
        assertEquals(Num(3.0), lazy.local(0, 0))
        assertEquals(s, lazy.callSite)
        assertSame(Null, lazy.local(1, 0))
    }

    @Test fun everyLambdaEntryAndArity() {
        val h = H()
        val root = Env.root(h)
        val value = Obj(mapOf("name" to Str("A")))
        for (arity in 0..6) {
            val body = Ev(null) { e ->
                assertSame(root, e.parent)
                assertSame(h, e.host)
                assertNull(e.callSite)
                Lst(List(arity) { e.local(0, it) })
            }
            val f = LambdaCall(root, body, arity)
            fun expect(args: List<Value>) = Lst(List(arity) { args.getOrElse(it) { Null } })
            assertEquals(expect(emptyList()), h.budget.run { f(emptyList()) })
            assertEquals(expect(listOf(value, TRUE, FALSE, Num(-2.0))), h.budget.run { f(listOf(value, TRUE, FALSE, Num(-2.0))) })
            assertEquals(expect(listOf(value)), h.budget.run { f.one(value) })
            assertEquals(expect(listOf(value, Num(23.0))), h.budget.run { f.indexed(value, 23) })
            assertEquals(expect(listOf(TRUE, value, Num(23.0))), h.budget.run { f.fold(TRUE, value, 23) })
        }
    }

    @Test fun escapedFrameIdentityValueArrayAndMutation() {
        val h = H()
        val root = Env.root(h)
        val frames = ArrayList<Env>()
        val f = LambdaCall(root, Ev(null) { e ->
            frames += e
            Fn { e.local(0, 0) }
        }, 1)
        val a = Obj(mapOf("k" to Str("a")))
        val b = Obj(mapOf("k" to Str("b")))
        val fa = h.budget.run { f.indexed(a, 0) } as Fn
        val fb = h.budget.run { f.indexed(b, 1) } as Fn
        assertSame(a, fa.call(emptyList()))
        assertSame(b, fb.call(emptyList()))
        assertNotSame(frames[0], frames[1])
        val sa = frames[0].slots
        assertSame(sa, frames[0].slots)
        assertNotSame(sa, frames[1].slots)
        assertEquals(Value::class.java, sa.javaClass.componentType)
        @Suppress("UNCHECKED_CAST")
        (sa as Array<Value>)[0] = Null
        assertSame(Null, fa.call(emptyList()))
        assertSame(b, fb.call(emptyList()))
        assertThrows(IndexOutOfBoundsException::class.java) { frames[1].local(0, -1) }
        assertThrows(IndexOutOfBoundsException::class.java) { frames[1].local(0, 1) }
    }

    @Test fun synchronizedPublicationAndConcurrentArrayMaterialization() {
        val h = H()
        lateinit var frame: Env
        val f = LambdaCall(Env.root(h), Ev(null) { e -> frame = e; e.local(0, 0) }, 1)
        val value = Obj(mapOf("x" to Num(1.0)))
        assertSame(value, h.budget.run { f.indexed(value, 0) })
        val ready = CountDownLatch(2)
        val go = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        try {
            fun requestSlots() = workers.submit<Array<out Any?>> {
                ready.countDown()
                assertTrue(go.await(5, TimeUnit.SECONDS))
                frame.slots
            }
            val first = requestSlots()
            val second = requestSlots()
            assertTrue(ready.await(5, TimeUnit.SECONDS))
            go.countDown()
            val a = first.get(5, TimeUnit.SECONDS)
            val b = second.get(5, TimeUnit.SECONDS)
            assertSame(a, b)
            assertSame(value, a[0])
            workers.submit {
                synchronized(frame) {
                    @Suppress("UNCHECKED_CAST")
                    (frame.slots as Array<Value>)[0] = Null
                }
            }.get(5, TimeUnit.SECONDS)
            assertSame(Null, workers.submit<Value> {
                synchronized(frame) { frame.local(0, 0) }
            }.get(5, TimeUnit.SECONDS))
        } finally {
            go.countDown()
            workers.shutdownNow()
        }
    }

    @Test fun nestedClosureAndTraceBudgetDifferential() {
        val expression = "map([x,y], a => map([0,1], b => f(a + b)))"
        val p = Compiler.compile("widget { meta { owl: 35; mix: 7 }\n state x=0\n state y=0\n fn f(v)=v+1\n Text { text: $expression } }")
        val ev = (p.root.single() as WNode.Element).props.getValue("text")
        val h = H()
        val calls = ArrayList<String>()
        EvalTrace.enabled = true
        EvalTrace.listener = object : EvalTrace.Listener {
            override fun <T> call(host: Host, defSite: SourceSite?, callSite: SourceSite?, block: () -> T): T {
                assertSame(h, host)
                calls += "enter:${defSite?.symbol}:${callSite?.symbol}"
                return try { block() } finally { calls += "exit" }
            }
        }
        try {
            assertEquals(Lst(listOf(Lst(listOf(Num(3.0), Num(4.0))), Lst(listOf(Num(4.0), Num(5.0))))), h.budget.eval(ev, Env.root(h)))
            assertEquals(listOf(0, 1), h.reads)
            assertEquals(8, calls.size)
        } finally {
            EvalTrace.enabled = false
            EvalTrace.listener = null
        }
        assertThrows(WidgetError::class.java) {
            H(1).let { it.budget.eval(ev, Env.root(it)) }
        }
    }

    @Test fun cancelledBodyAndTickReleaseTurn() {
        val events = ArrayList<String>()
        val h = H(1, object : TurnLimit {
            override fun enter() { events += "enter" }
            override fun leave() { events += "leave" }
        })
        var bodyCalls = 0
        val f = LambdaCall(Env.root(h), Ev(null) { ++bodyCalls; if (bodyCalls == 1) throw CancellationException("stop"); it.local(0, 0) }, 1)
        assertThrows(CancellationException::class.java) { h.budget.run { f.indexed(TRUE, 0) } }
        assertThrows(WidgetError::class.java) {
            h.budget.run { f.indexed(TRUE, 0); f.indexed(FALSE, 1) }
        }
        assertEquals(2, bodyCalls)
        assertEquals(FALSE, h.budget.run { f.one(FALSE) })
        assertEquals(listOf("enter", "leave", "enter", "leave", "enter", "leave"), events)
    }
}
