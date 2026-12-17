package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceAttributionTest {
    @Test
    fun aliasedComponentKeepsDefSiteAndCallSiteDistinct() {
        val resolver =
            ModuleResolver { name ->
                if (name == "cards") {
                    ResolvedModule(
                        name = "cards",
                        path = "components/cards.owl",
                        text =
                            """
                            export component Card(title: text) {
                              Text { text: title }
                            }
                            """.trimIndent(),
                    )
                } else {
                    null
                }
            }
        val widgetSrc =
            """
            widget {
              meta { owl: 32; mix: 1 }
              import Card as MyCard from "cards"
              state x = "hi"
              MyCard { title: x }
            }
            """.trimIndent()
        val program = Compiler.compile(widgetSrc, modules = resolver)
        val useNode = program.root.single() as WNode.Use
        assertEquals("MyCard", useNode.component)
        assertEquals(null, useNode.callSite?.file)
        assertEquals(5, useNode.callSite?.line)
        assertEquals("MyCard", useNode.callSite?.symbol)
        assertEquals("components/cards.owl", useNode.defSite?.file)
        assertEquals(1, useNode.defSite?.line)
        assertEquals("Card", useNode.defSite?.symbol)
        val innerText = useNode.body.single() as WNode.Element
        val innerExpr = innerText.props.getValue("text")
        assertEquals("components/cards.owl", innerExpr.site?.file)
        assertEquals(2, innerExpr.site?.line)
    }

    @Test
    fun exportedHelperRecordsDefAndCallSitesWhenTraceEnabled() {
        val resolver =
            ModuleResolver { name ->
                if (name == "math") {
                    ResolvedModule(
                        name = "math",
                        path = "components/math.owl",
                        text =
                            """
                            export fn doubleIt(v) = v * 2
                            """.trimIndent(),
                    )
                } else {
                    null
                }
            }
        val widgetSrc =
            """
            widget {
              meta { owl: 32; mix: 1 }
              import doubleIt from "math"
              state n = 7
              Text { text: "${'$'}{doubleIt(n)}" }
            }
            """.trimIndent()
        val program = Compiler.compile(widgetSrc, modules = resolver)
        val textEl = program.root.single() as WNode.Element
        val ev = textEl.props.getValue("text")
        val calls = ArrayList<Pair<SourceSite?, SourceSite?>>()
        val host =
            object : Host {
                override fun read(slot: Int): Value = Num(7.0)

                override fun write(
                    slot: Int,
                    value: Value,
                ) {}

                override fun theme(name: String): Int? = null

                override fun time(): Double = 0.0

                override fun atomic(statements: () -> Unit) = statements()

                override fun act(
                    name: String,
                    args: List<Value>,
                ) {}

                override val budget = Budget()
            }
        val prevEnabled = EvalTrace.enabled
        val prevListener = EvalTrace.listener
        try {
            EvalTrace.enabled = false
            assertEquals("14", ev(Env.root(host)).text())
            assertTrue(calls.isEmpty())

            EvalTrace.listener =
                object : EvalTrace.Listener {
                    override fun <T> call(
                        host: Host,
                        defSite: SourceSite?,
                        callSite: SourceSite?,
                        block: () -> T,
                    ): T {
                        calls += defSite to callSite
                        return block()
                    }
                }
            EvalTrace.enabled = true
            assertEquals("14", ev(Env.root(host)).text())
            assertEquals(1, calls.size)
            val (defSite, callSite) = calls.single()
            assertEquals("components/math.owl", defSite?.file)
            assertEquals(1, defSite?.line)
            assertEquals("doubleIt", defSite?.symbol)
            assertNull(callSite?.file)
            assertEquals(5, callSite?.line)
            assertEquals("doubleIt", callSite?.symbol)
        } finally {
            EvalTrace.enabled = prevEnabled
            EvalTrace.listener = prevListener
        }
    }

    @Test
    fun sourceDigestChangesOnWidgetOrModuleEdit() {
        fun compileWith(
            widgetLine: String,
            modLine: String,
        ): Program {
            val resolver =
                ModuleResolver { name ->
                    if (name == "m") ResolvedModule("m", "components/m.owl", modLine) else null
                }
            return Compiler.compile("widget {\n meta { owl: 32; mix: 1 }\n import C from \"m\"\n $widgetLine\n}", modules = resolver)
        }
        val p1 = compileWith("C { }", "export component C() { Text { text: \"a\" } }")
        val p2 = compileWith("C { }", "export component C() { Text { text: \"b\" } }")
        val p3 = compileWith("Box { C { } }", "export component C() { Text { text: \"a\" } }")
        assertNotNull(p1.sourceDigest)
        assertNotEquals(p1.sourceDigest, p2.sourceDigest)
        assertNotEquals(p1.sourceDigest, p3.sourceDigest)
    }
}
