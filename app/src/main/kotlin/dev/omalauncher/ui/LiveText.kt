package dev.omalauncher.ui

import java.text.BreakIterator

internal class LiveText(
    private val backspace: () -> Unit,
    private val type: (CharSequence) -> Unit,
) {
    var shown = ""
        private set

    fun show(text: CharSequence) {
        val before = characters(shown)
        val after = characters(text.toString())
        val kept = before.zip(after).takeWhile { (old, new) -> old == new }.size
        repeat(before.size - kept) { backspace() }
        val added = after.drop(kept).joinToString("")
        if (added.isNotEmpty()) type(added)
        shown = text.toString()
    }

    fun settle() {
        shown = ""
    }

    private fun characters(text: String): List<String> {
        val breaks = BreakIterator.getCharacterInstance().apply { setText(text) }
        return generateSequence(breaks.first()) { breaks.next().takeIf { it != BreakIterator.DONE } }
            .zipWithNext { start, end -> text.substring(start, end) }
            .toList()
    }
}
