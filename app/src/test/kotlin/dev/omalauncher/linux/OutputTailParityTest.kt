package dev.omalauncher.linux

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class OutputTailParityTest {
    @Test fun allBlockCharactersAndUnicodeWhitespaceMatchOriginal() {
        val lines = buildList {
            for (c in '\u2500'..'\u25ff') {
                add("prefix ${c.toString().repeat(4)} trailing")
                add("  child\r")
                add(c.toString().repeat(3))
                add("   end")
            }
            for (c in charArrayOf('\u0009', '\u000a', '\u000b', '\u000c', '\u000d', '\u0020',
                '\u0085', '\u00a0', '\u1680', '\u2000', '\u2007', '\u2028', '\u2029',
                '\u202f', '\u205f', '\u3000', '\ufeff')) {
                add("${c}██▒░${c}\r\r")
                add("${c}child${c}")
                add("${c}\roverwritten\r${c}")
            }
        }
        compare(lines, 200)
    }

    @Test fun randomizedFrameAndRedrawSequencesMatchOriginal() {
        val r = Random(8817)
        val glyphs = "abc \t\n\r\u00a0\u2007\u2028\u3000░▒▓█▏▎▍▌▋▊▉━▐▕─я🙂"
        for (cap in listOf(0, 1, 3, 17, 200, 1000)) {
            val lines = List(2500) { i ->
                when (i % 11) {
                    0 -> "old\rmise ████ $i\r"
                    1 -> "   progress item $i"
                    2 -> "\r\r\r"
                    3 -> " "
                    else -> buildString { repeat(r.nextInt(120)) { append(glyphs[r.nextInt(glyphs.length)]) } }
                }
            }
            compare(lines, cap)
        }
    }

    private fun compare(lines: List<String>, cap: Int) {
        val old = ReferenceOutputTail(cap)
        val actual = OutputTail(cap)
        for ((i, raw) in lines.withIndex()) {
            if (i % 677 == 0) {
                old.clear()
                actual.clear()
            }
            assertEquals("line $i", old.add(raw), actual.add(raw))
            assertEquals("line $i", old.toList(), actual.toList())
            if (i % 17 == 0) assertEquals(old.toString(), actual.toString())
        }
    }
}

class ReferenceOutputTail(
    private val max: Int = 200,
) {
    private val lines = ArrayDeque<String>()

    private var dropped = 0

    private var frame: IntRange? = null

    private var inFrame = false

    private var redrawing = false

    fun add(raw: String): Boolean {
        val redraw = raw.endsWith('\r')
        val drawn = raw.trimEnd('\r').substringAfterLast('\r')
        val text = drawn.trim()
        if (text.isEmpty()) {
            if (!redraw) redrawing = false
            return false
        }
        if (redrawing) {
            lines.removeLastOrNull()
            frame = frame?.let { it.first..minOf(it.last, end - 1) }?.takeUnless { it.isEmpty() }
        }
        redrawing = redraw
        when {
            PROGRESS_BAR.containsMatchIn(text) -> {
                frame?.let { removeRange(it) }
                frame = end..end
                inFrame = true
            }
            inFrame && drawn.first().isWhitespace() -> frame = frame?.let { it.first..end }
            else -> inFrame = false
        }
        lines.addLast(text)
        while (lines.size > max) {
            lines.removeFirst()
            dropped++
        }
        return true
    }

    private val end get() = dropped + lines.size

    private fun removeRange(range: IntRange) {
        val from = (range.first - dropped).coerceAtLeast(0)
        val to = (range.last - dropped).coerceAtMost(lines.size - 1)
        for (i in to downTo from) lines.removeAt(i)
    }

    fun toList() = lines.toList()

    fun clear() {
        lines.clear()
        dropped = 0
        frame = null
        inFrame = false
        redrawing = false
    }

    override fun toString() = lines.joinToString("\n")

    private companion object {
        val PROGRESS_BAR = Regex("[░▒▓█▏▎▍▌▋▊▉━]{4,}")
    }
}
