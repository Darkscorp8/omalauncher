package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceSentenceBufferTest {
    private class Reference {
        private var text = ""
        private val sentence = Regex("[.!?:;](\\s|$)|\\n")

        fun append(delta: String) {
            text += delta
        }

        fun drain(final: Boolean, emit: (String) -> Unit) {
            while (true) {
                val m = sentence.find(text) ?: break
                if (m.range.last + 1 == text.length && !final && !text.endsWith("\n")) break
                emit(text.substring(0, m.range.last + 1))
                text = text.substring(m.range.last + 1)
            }
            if (final && text.isNotBlank()) emit(text)
            if (final) text = ""
        }
    }

    @Test fun streamingMatchesThePreviousBufferForRandomChunks() {
        val random = kotlin.random.Random(81621)
        val parts = listOf("word", "a", ".", "!", "?", ":", ";", "\r", "\n", "\r\n", "\t", " ", "\u000b", "\u000c", "\u0085", "\u00a0", "\u2003", "\u2028", "\u2029", "猫", "🙂", "")
        repeat(100) { sample ->
            val old = Reference()
            val new = VoiceSentenceBuffer()
            repeat(200) { step ->
                val delta = List(random.nextInt(1, 12)) { parts[random.nextInt(parts.size)] }.joinToString("")
                old.append(delta)
                new.append(delta)
                val final = random.nextInt(16) == 0
                val expected = ArrayList<String>()
                val actual = ArrayList<String>()
                old.drain(final, expected::add)
                new.drain(final, actual::add)
                assertEquals("sample $sample/$step", expected, actual)
            }
            val expected = ArrayList<String>()
            val actual = ArrayList<String>()
            old.drain(true, expected::add)
            new.drain(true, actual::add)
            assertEquals(expected, actual)
        }
    }

    @Test fun retainsTheTrailingPunctuationUntilMoreTextOrFinal() {
        val b = VoiceSentenceBuffer()
        val out = ArrayList<String>()
        b.append("One.")
        b.drain(false, out::add)
        assertTrue(out.isEmpty())
        b.append(" ")
        b.drain(false, out::add)
        assertTrue(out.isEmpty())
        b.append("Two!\nThree")
        b.drain(false, out::add)
        assertEquals(listOf("One. ", "Two!\n"), out)
        b.drain(true, out::add)
        assertEquals(listOf("One. ", "Two!\n", "Three"), out)
        b.drain(true, out::add)
        assertEquals(3, out.size)
    }

    @Test fun aFailedEmissionDoesNotLoseOrRepeatSuccessfulSentences() {
        val b = VoiceSentenceBuffer()
        b.append("One. Two. Three.")
        val first = ArrayList<String>()
        val failure = runCatching {
            b.drain(false) {
                if (first.isNotEmpty()) error("speaker failed")
                first += it
            }
        }
        assertTrue(failure.isFailure)
        assertEquals(listOf("One. "), first)
        val rest = ArrayList<String>()
        b.drain(true, rest::add)
        assertEquals(listOf("Two. ", "Three."), rest)
    }
}
