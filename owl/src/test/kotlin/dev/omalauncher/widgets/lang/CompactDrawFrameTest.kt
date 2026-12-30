package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CancellationException

class CompactDrawFrameTest {
    private class H(limit: Int = 200_000) : Host {
        override val budget = Budget(limit)
        val reads = ArrayList<Int>()
        var input: Value = Lst(listOf(Num(1.0), Num(3.0), Num(5.0)))
        var cancel = false
        override fun read(slot: Int): Value {
            reads += slot
            if (cancel) throw CancellationException("stop")
            return input
        }
        override fun write(slot: Int, value: Value) {}
        override fun theme(name: String): Int? = null
        override fun time() = 1.0
        override fun atomic(statements: () -> Unit) = statements()
        override fun act(name: String, args: List<Value>) {}
    }

    private fun fors(nodes: List<WNode>): List<WNode.For> =
        buildList {
            for (node in nodes) {
                when (node) {
                    is WNode.For -> { add(node); addAll(fors(node.body)) }
                    is WNode.Element -> addAll(fors(node.children))
                    is WNode.If -> { addAll(fors(node.then)); addAll(fors(node.orElse)) }
                    is WNode.Lets -> addAll(fors(node.children))
                    is WNode.Use -> addAll(fors(node.body))
                    is WNode.Draw -> addAll(fors(node.children.orEmpty()))
                }
            }
        }

    private val source =
        """
        widget {
          meta { owl: 35 }
          state items = [1, 3, 5]
          Column {
            for item in items { Text { text: item } }
            Canvas {
              for a in items {
                let held = a * 2
                for b, i in [a, held] {
                  let m = map([b, a], q => q + held + i)
                  for c in m {
                    if c > 0 {
                      rect(c, a, width, height, fill: foreground)
                    }
                  }
                }
              }
            }
          }
        }
        """.trimIndent()

    @Test fun metadataOnlyOnUnnamedDrawingLoopsAndSurvivesRebase() {
        val p = Compiler.compile(source)
        val loops = fors(p.root)
        assertEquals(listOf(false, true, false, true), loops.map { it.compactDrawFrame })
        assertEquals(loops.map { it.compactDrawFrame }, fors(p.root.map { it.rebaseLines(3) }).map { it.compactDrawFrame })
        val manuallyConstructed = WNode.For(Ev.of(Lst(emptyList())), null, emptyList(), 0)
        assertFalse(manuallyConstructed.compactDrawFrame)
        val cache = CompileCache()
        Compiler.compile(source, "en", null, cache)
        val shifted = Compiler.compile("\n" + source, "en", null, cache)
        assertEquals(loops.map { it.compactDrawFrame }, fors(shifted.root).map { it.compactDrawFrame })
    }

    @Test fun childOnePreservesParentCallSiteAndArrayView() {
        val h = H()
        val site = SourceSite("component.owl", 3, 4, "node")
        val parent = Env(h, Env.root(h), arrayOf<Any?>(TRUE), site)
        val a = Obj(mapOf("id" to Num(1.0)))
        val b = parent.childOne(a)
        val c = parent.childOne(a)
        assertSame(h, b.host)
        assertSame(parent, b.parent)
        assertSame(site, b.callSite)
        assertSame(a, b.local(0, 0))
        assertEquals(TRUE, b.local(1, 0))
        val slots = b.slots
        assertEquals(listOf(a), slots.toList())
        assertSame(slots, b.slots)
        assertNotSame(slots, c.slots)
        @Suppress("UNCHECKED_CAST")
        (slots as Array<Value>)[0] = Null
        assertSame(Null, b.local(0, 0))
        assertSame(a, c.local(0, 0))
        assertThrows(IndexOutOfBoundsException::class.java) { b.local(0, 1) }
    }

    @Test fun capturedUnnamedFramesRemainIndependentAfterIteration() {
        val h = H()
        val root = Env.root(h)
        val items = listOf<Value>(Null, Num(1.0), Str("x"), Obj(mapOf("a" to TRUE)))
        fun closures(compact: Boolean): List<Fn> =
            items.mapIndexed { i, value ->
                val frame = if (compact) root.childOne(value) else root.child(value, Num(i.toDouble()))
                val let = frame.lets(listOf(Ev(null) { it.local(1, 0) }))
                Fn(LambdaCall(let, Ev(null) { it.local(1, 0) }, 1))
            }
        val old = closures(false)
        val fast = closures(true)
        for (i in items.indices.reversed()) {
            assertSame(items[i], h.budget.run { old[i].call(emptyList()) })
            assertSame(items[i], h.budget.run { fast[i].call(emptyList()) })
        }
    }

    private data class Result(val values: List<Value>, val reads: List<Int>, val failure: String?)
    private fun walk(p: Program, host: H, compact: Boolean): Result {
        val out = ArrayList<Value>()
        val canvas = (p.root.single() as WNode.Element).children.last() as WNode.Element
        fun paint(nodes: List<WNode>, env: Env) {
            for (n in nodes) when (n) {
                is WNode.For -> {
                    val list = Builtins.iterable(host.budget.eval(n.list,env))
                    if (compact && n.compactDrawFrame) {
                        for (i in list.indices) paint(n.body,env.childOne(list[i]))
                    } else {
                        for (i in list.indices) paint(n.body,env.child(list[i],Num(i.toDouble())))
                    }
                }
                is WNode.If -> paint(if (host.budget.eval(n.cond,env).truthy) n.then else n.orElse,env)
                is WNode.Lets -> paint(n.children,env.lets(n.values))
                is WNode.Draw -> {
                    for (a in n.args) out += Num(a.num(env,0.0))
                    n.named.values.forEach { out += host.budget.eval(it,env) }
                    n.children?.let { paint(it,env) }
                }
                else -> error("invalid draw node")
            }
        }
        val failure = try {
            host.budget.run { paint(canvas.children,Env.root(host).child(Num(320.0),Num(480.0))) };null
        } catch(e:RuntimeException) {
            e.javaClass.name+":"+e.message
        }
        return Result(out,host.reads.toList(),failure)
    }

    @Test fun nestedCompiledLocalsAndExplicitIndicesMatchFullFrames() {
        val p = Compiler.compile(source)
        val old = walk(p,H(),false)
        val compact = walk(p,H(),true)
        assertEquals(old,compact)
        assertNull(compact.failure)
        assertTrue(compact.values.isNotEmpty())
        assertEquals(listOf(0),compact.reads)
    }

    @Test fun nullEmptyObjectListsAndBudgetFailuresRemainExact() {
        val p = Compiler.compile(source)
        val values = listOf<Value>(
            Null,
            Lst(emptyList()),
            Lst(listOf(Num(1.0),Num(2.0),Num(3.0))),
            Lst(List(1000) { Num(it.toDouble()) }),
            Obj(linkedMapOf("a" to Num(1.0),"b" to Num(2.0))),
        )
        for (v in values) {
            for(limit in listOf(0,1,7,100,200_000)) {
                val old = H(limit).also { it.input=v }
                val fast = H(limit).also { it.input=v }
                assertEquals(walk(p,old,false),walk(p,fast,true))
            }
        }
        val old = H().also { it.cancel=true }
        val fast = H().also { it.cancel=true }
        val fail = walk(p,old,false)
        assertEquals(fail,walk(p,fast,true))
        assertTrue(fail.failure.orEmpty().contains("CancellationException"))
    }
}
