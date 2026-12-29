package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GlanceTest {
    private fun widget(body: String) = "widget \"w\" {\n meta { owl: ${Compiler.LEVEL}; mix: 6 }\n $body\n}"

    private fun error(src: String): String =
        try {
            Compiler.compile(src, "en", stockModules)
            ""
        } catch (e: CompileError) {
            e.message.orEmpty()
        }

    @Test
    fun aWidgetOfGlanceCompiles() {
        val src =
            widget(
                """
                meta { forms: ["dial", "tile"] }
                import Glance from "launcher/glance"
                state level = 5
                Glance { label: "Lamp"; value: "${'$'}{level}"; share: level / 100; action: "off"; onTap: level = 0; onTurn: level = level + value }
                """,
            )
        assertEquals("", error(src))
    }

    @Test
    fun aWidgetOfEveryPartOfTheModulesCompiles() {
        val src =
            widget(
                """
                import Glance, Story, Foot, Key, Head, Numeral from "launcher/glance"
                import Menu from "launcher/menu"
                state on = false
                Column {
                  Glance { icon: "x"; label: "Lamp"; value: "off"; facts: [{label: "min", value: "1"}]; action: "on"; actionIcon: "x"; careful: true; turns: on; onTap: on = true; onTurn: on = value > 0 }
                  Story { label: "Mail"; title: "Hello"; text: "words"; action: "close"; onTap: on = false }
                  Foot { text: "ok"; onTap: on = true }
                  Key { text: "ok"; height: 40; main: true; onTap: on = true }
                  Head { label: "Lamp" }
                  Numeral { value: "12"; unit: "%"; room: 200; most: 100 }
                  Menu { title: "Lamps"; rows: [{id: "a", icon: "x", label: "Kitchen", on: on}]; empty: "none"; onTap: on = value.id == "a" }
                }
                """,
            )
        assertEquals("", error(src))
    }

    @Test
    fun theDocumentedExampleCompiles() {
        val docs = File("../app/src/main/assets/widgets/docs/declarations.md").readText().replace("\r\n", "\n")
        val example = docs.substringAfter("## Widgets for more than the phone").substringAfter("```owl\n").substringBefore("```")
        assertEquals("", error(example))
    }

    @Test
    fun actNeedsMix7AndATap() {
        fun tap(mix: Int, handler: String) = "widget \"w\" {\n meta { owl: ${Compiler.LEVEL}; mix: $mix }\n Text { text: \"x\"; $handler: act(\"node/answer\", {id: 1}) }\n}"
        assertTrue(error(tap(6, "onTap")).contains("needs mix 7"))
        assertEquals("", error(tap(7, "onTap")))
        assertTrue(error(tap(7, "onPress")).contains("only in onTap or onLongPress"))
    }

    @Test
    fun screensAreNamed() {
        assertEquals("", error(widget("Text { text: form; onTurn: launcher(\"done\") }\n if knob { Text { text: \"k\" } }")))
        assertTrue(error(widget("meta { forms: [\"watch\"] }\n Text { text: \"x\" }")).contains("list of the screens"))
    }

    @Test
    fun theNewNamesNeedTheMix() {
        val src = "widget \"w\" {\n meta { owl: ${Compiler.LEVEL}; mix: 5 }\n Text { text: form }\n}"
        assertTrue(error(src), error(src).contains("form needs mix 6"))
    }
}
