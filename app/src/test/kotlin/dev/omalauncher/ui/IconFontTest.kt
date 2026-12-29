package dev.omalauncher.ui

import dev.omalauncher.Sources
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Font

class IconFontTest {
    private val fonts = listOf("nerd_symbols", "nerd_symbols_pixel").associateWith { Font.createFont(Font.TRUETYPE_FONT, Sources.file("res/font/$it.ttf")) }

    private fun signs(text: String) = text.codePoints().toArray().filter { it in 0xE000..0xF8FF || it >= 0xF0000 }

    @Test fun bothFontsHaveTheWeatherAndEverySignTheDocsName() {
        val docs = Sources.file("assets/widgets/docs").walk().filter { it.extension == "md" }.flatMap { signs(it.readText()) }.toSet()
        assertTrue(docs.size > 5)
        for ((name, font) in fonts) assertEquals(name, emptyList<String>(), (docs + (0xE300..0xE3E3)).filterNot(font::canDisplay).map { it.toString(16) })
    }
}
