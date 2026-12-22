package dev.omalauncher.ui.kit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ButtonRowUsageTest {
    @Test
    fun buttonsBesideEachOtherHaveAGap() {
        val sources = File("src/main/kotlin/dev/omalauncher").walkTopDown().filter { it.extension == "kt" }
        val touching = sources.flatMap { file -> touchingRows(file.readText()).map { "${file.path}:$it" } }.toList()
        assertTrue(
            "Buttons in a plain Row or FlowRow touch each other: use ButtonRow (ui/kit/Buttons.kt).\n" + touching.joinToString("\n"),
            touching.isEmpty(),
        )
    }

    @Test
    fun findsOnlyRowsWhoseButtonsTouch() {
        assertEquals(listOf(1), touchingRows("Row(Modifier.x()) {\n Button(a, {})\n Button(b, {})\n}"))
        assertEquals(listOf(1), touchingRows("FlowRow {\n for (x in y) Button(x, { z() })\n}"))
        assertEquals(emptyList<Int>(), touchingRows("Row {\n Text(a)\n Button(b, {})\n}"))
        assertEquals(emptyList<Int>(), touchingRows("ButtonRow {\n Button(a, {})\n Button(b, {})\n}"))
        assertEquals(emptyList<Int>(), touchingRows("Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {\n Button(a, {})\n Button(b, {})\n}"))
        assertEquals(emptyList<Int>(), touchingRows("Row {\n when (x) {\n a -> Button(a, {})\n b -> Button(b, {})\n }\n}"))
    }

    private fun touchingRows(text: String): List<Int> =
        ROW.findAll(text).filter { row ->
            val open = row.range.last
            val arguments = if (text[open] == '(') text.substring(open, end(text, open)) else ""
            val body = (open + arguments.length).let { if (arguments.isEmpty()) it else text.indexOfFirstFrom(it) }
            "orizontalArrangement" !in arguments && body in text.indices && text[body] == '{' && touches(text.substring(body + 1, end(text, body)))
        }.map { row -> 1 + text.substring(0, row.range.first).count { it == '\n' } }.toList()

    private fun touches(body: String): Boolean {
        val own = NESTED.find(body)?.let { body.substring(0, it.range.first) } ?: body
        val buttons = BUTTON.findAll(own).count()
        return buttons >= 2 || (buttons == 1 && LOOP.containsMatchIn(own))
    }

    private fun String.indexOfFirstFrom(start: Int): Int = (start until length).firstOrNull { !this[it].isWhitespace() } ?: length

    private fun end(text: String, open: Int): Int {
        var depth = 0
        for (i in open until text.length) {
            if (text[i] in "({") depth++
            if (text[i] in ")}" && --depth == 0) return i + 1
        }
        return text.length
    }

    private companion object {
        val ROW = Regex("""\b(?:Flow)?Row\s*[({]""")
        val BUTTON = Regex("""\bButton\(""")
        val LOOP = Regex("""\bfor \(|forEach""")
        val NESTED = Regex("""\b(?:FlowRow|Row|Column|Box|LazyColumn|LazyRow|ButtonRow)\s*[({]|\bwhen\b""")
    }
}
