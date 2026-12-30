package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReasoningTest {
    @Test
    fun showsTheLastSentenceOnceItEnds() {
        val r = Reasoning(everyMs = 0)
        assertNull(r.append("Looking at the hugging", 0))
        assertEquals("Looking at the hugging face list.", r.append(" face list.", 1))
        assertEquals("Now narrowing by language.", r.append(" Now narrowing by language.", 2))
    }

    @Test
    fun publishesAtMostOncePerInterval() {
        val r = Reasoning(everyMs = 1_000)
        assertEquals("One.", r.append("One.", 5_000))
        assertNull(r.append(" Two.", 5_500))
        assertEquals("Three.", r.append(" Three.", 6_000))
    }

    @Test
    fun longSentencesKeepTheirEnd() {
        val r = Reasoning(everyMs = 0, shownChars = 10)
        assertEquals("…123456789.", r.append("a".repeat(30) + "0123456789.", 0))
    }

    @Test
    fun takeReturnsEverythingAndStartsOver() {
        val r = Reasoning(everyMs = 0)
        r.append("First thought.\nSecond thought.", 0)
        assertEquals("First thought.\nSecond thought.", r.take())
        assertNull(r.take())
        assertNull(r.latest())
    }

    @Test
    fun incrementalPreviewMatchesFullSplitAcrossChunksAndResets() {
        val random = kotlin.random.Random(928417)
        val pieces = listOf("a", "word", ".", "!", "?", ":", "\n", "\r", " ", "\t", "\u000b", "\u000c", "\u0085", "\u00a0", "\u2003", "\u2028", "\u2029", "\u3000", "猫", "🙂", "")
        val boundary = ".!?:\n"
        val separator = Regex("(?<=[.!?])\\s+|\\n+")
        repeat(40) { sample ->
            val shown = random.nextInt(0, 35)
            val every = random.nextLong(0, 10)
            val r = Reasoning(everyMs = every, shownChars = shown)
            val full = StringBuilder()
            var published: Long? = null
            fun latest(): String? {
                val s = separator.split(full.toString()).lastOrNull { it.isNotBlank() }?.trim() ?: return null
                return if (s.length > shown) "…" + s.takeLast(shown) else s
            }
            var now = 0L
            repeat(250) { step ->
                if (random.nextInt(12) == 0) {
                    assertEquals(full.toString().trim().ifEmpty { null }, r.take())
                    full.clear()
                } else {
                    val delta = List(random.nextInt(1, 12)) { pieces[random.nextInt(pieces.size)] }.joinToString("")
                    full.append(delta)
                    now += random.nextLong(-2, 7)
                    val expected = if (delta.none { it in boundary } || published?.let { now - it < every } == true) null else latest()?.also { published = now }
                    assertEquals("append $sample/$step", expected, r.append(delta, now))
                }
                assertEquals("latest $sample/$step", latest(), r.latest())
                assertEquals("repeat $sample/$step", latest(), r.latest())
            }
        }
    }

    @Test
    fun pendingSeparatorMayGrowAndPreservesThePreviousSentence() {
        val r = Reasoning(everyMs = 0)
        r.append("One. ", 0)
        assertEquals("One.", r.latest())
        r.append("\t", 1)
        r.append("\n", 2)
        assertEquals("One.", r.latest())
        r.append("Two!\n", 3)
        r.append("\n  ", 4)
        assertEquals("Two!", r.latest())
        assertEquals("One. \t\nTwo!", r.take())
        assertNull(r.latest())
    }
}
