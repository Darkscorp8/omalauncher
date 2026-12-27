package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GlanceTest {
    private val stock = File("../app/src/main/assets/widget-modules/glance.owl")

    private val modules =
        ModuleResolver { name ->
            if (name.removeSuffix(".owl") != "launcher/glance") return@ModuleResolver null
            ResolvedModule(name, stock.path, stock.readText(), "stock", fromLauncher = true)
        }

    private fun widget(body: String) = "widget \"w\" {\n meta { owl: ${Compiler.LEVEL}; mix: 6 }\n $body\n}"

    private fun error(src: String): String =
        try {
            Compiler.compile(src, "en", modules)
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
