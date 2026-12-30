package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceSpokenTextTest {
    private fun old(s: String): String =
        s
            .replace(Regex("```.*?```", RegexOption.DOT_MATCHES_ALL), " ")
            .replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")
            .replace(Regex("https?://\\S+"), "a link")
            .replace(Regex("[*_#`>|~]"), "")
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .joinToString(" ")

    @Test fun plainAndMarkdownUtterancesKeepTheirExactWords() {
        for (text in listOf("", "   ", "a  b\t\r\nc ", " Hello! ", "a ```code\nline``` b", "a ```unclosed", "[a](one) [b](two)", "http://example.com/path! https://x", "HTTP://X", "*_#`>|~", "猫  🙂", "\u00a0foo\u00a0", "\u0085bar\u2028")) {
            assertEquals(text, old(text), VoiceSpokenText.clean(text))
        }
    }

    @Test fun randomizedUnicodeMarkdownAndWhitespaceMatchTheOldCleaner() {
        val random = kotlin.random.Random(32847)
        val parts = listOf("word", "a", " ", "  ", "\r", "\n", "\r\n", "\t", "\u000b", "\u000c", "\u0085", "\u00a0", "\u2003", "\u2028", "\u2029", "猫", "🙂", "*", "_", "#", "`", "```", ">", "|", "~", "[", "]", "(", ")", "http://a", "https://b", "HTTP://X", "!")
        repeat(10000) { i ->
            val text = List(random.nextInt(100)) { parts[random.nextInt(parts.size)] }.joinToString("")
            assertEquals("sample $i", old(text), VoiceSpokenText.clean(text))
        }
    }
}
