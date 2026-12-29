package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScopeLookupTest {
    private fun widget(body: String, level: Int = 32) =
        "widget {\n meta { owl: $level; mix: 7 }\n$body\n}"

    private fun error(src: String): CompileError =
        runCatching { Compiler.compile(src, "en") }.exceptionOrNull() as CompileError

    @Test
    fun localsShadowAndroidSourcesOnlyWhenVisible() {
        val source = "source m = android.motion\n"
        val direct = widget(source + "Text { text: m.spin }")
        assertTrue(error(direct).message.orEmpty().contains("android.motion.spin needs owl 33"))

        val forShadow = widget(source + "Column { for m in [{spin: 7}] { Text { text: m.spin } } }")
        val componentShadow = widget(source + "component C(m) { Text { text: m.spin } }\n C { m: {spin: 8} }")
        val letShadow = widget(source + "Column { let m = {spin: 9}\n Text { text: m.spin } }")
        for (src in listOf(forShadow, componentShadow, letShadow)) {
            val p = Compiler.compile(src, "en")
            assertTrue(p.needs.owl < 33)
            assertEquals(p.needs, CompileCache().compile(src, "en").needs)
        }

        val beforeShadow = widget(source + "Column { let a = m.spin\n let m = {spin: 9}\n Text { text: a } }")
        val e = error(beforeShadow)
        assertTrue(e.message.orEmpty().contains("android.motion.spin needs owl 33"))
        assertEquals(beforeShadow.indexOf("m.spin") + 2, e.pos)
        assertTrue(error(widget("Column { let a = b\n let b = 2\n Text { text: a } }")).message.orEmpty().contains("it's declared below"))
    }

    @Test
    fun watchedSourceDoesNotLeakIntoOtherTriggersOrRootValues() {
        val src = widget(
            """
            source m = android.motion
            state a = { spin: 1 }
            state n = 0
            on m { n = value.spin }
            on a { n = value.spin }
            Text { text: n }
            """.trimIndent(),
        )
        assertTrue(error(src).message.orEmpty().contains("android.motion.spin needs owl 33"))
        val ordinary = src.replace("on m { n = value.spin }", "on m { n = value.roll }")
        assertTrue(Compiler.compile(ordinary, "en").needs.owl < 33)
        val old = src.replace("value.spin", "old.spin")
        assertTrue(error(old).message.orEmpty().contains("android.motion.spin needs owl 33"))
        val nonAndroidSource = widget("source s = http(\"https://example.test\") json\n Text { text: s.spin }")
        assertTrue(Compiler.compile(nonAndroidSource, "en").needs.owl < 33)
    }

    @Test
    fun reverseLocalLookupPreservesTheInnermostValue() {
        val src = widget(
            """
            state x = 1
            component C(x) {
                Column {
                    let outer = x
                    let x = 3
                    Text { text: outer * 10 + x }
                }
            }
            C { x: 2 }
            """.trimIndent(),
        )
        val p = Compiler.compile(src, "en")
        val host = object : Host {
            override fun read(slot: Int): Value = Num(1.0)
            override fun write(slot: Int, value: Value) = Unit
            override fun theme(name: String): Int? = null
            override fun time() = 0.0
            override fun atomic(statements: () -> Unit) = statements()
            override fun act(name: String, args: List<Value>) = Unit
            override val budget = Budget()
        }
        val use = p.root.single() as WNode.Use
        val root = Env.root(host)
        val env = Env(host, root, Array<Any?>(use.args.size) { use.args[it](root) }, use.callSite)
        val column = use.body.single() as WNode.Element
        val lets = column.children.single() as WNode.Lets
        val text = lets.children.single() as WNode.Element
        assertEquals(Num(23.0), host.budget.eval(text.props.getValue("text"), env.lets(lets.values)))
    }
}
