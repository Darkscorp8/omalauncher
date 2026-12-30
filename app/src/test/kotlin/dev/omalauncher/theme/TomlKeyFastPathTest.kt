package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class TomlKeyFastPathTest {
    @Test
    fun simpleKeysAndFallbackPreserveReferenceTrimAndErrorMessage() {
        val chars = "abcAZ09_- . \t\u00a0\u2007\u2003\u200béあ:/"
        val random = Random(8372)
        val bare = Regex("[A-Za-z0-9_-]+")
        for (raw in List(4000) { "a" + List(random.nextInt(0, 30)) { chars.random(random) }.joinToString("") }) {
            val expected = runCatching {
                raw.split('.').joinToString(".") { part ->
                    part.trim().takeIf { bare.matches(it) } ?: throw Toml.Error(1, "bad key \"${raw.trim()}\": use letters, digits, - and _")
                }
            }
            val got = runCatching { Toml.parse("$raw=1").keys.single() }
            assertEquals(raw, expected.getOrNull(), got.getOrNull())
            assertEquals(raw, expected.exceptionOrNull()?.message, got.exceptionOrNull()?.message)
        }
    }

    @Test
    fun allKeyContextsKeepWhitespaceAndMissingDelimiterErrors() {
        assertEquals(mapOf("a-0_" to 1.0, "box.inner" to mapOf("v" to 2.0)), Toml.parse("a-0_\u00a0=1\n[box]\ninner={ v\u2000=2 }"))
        assertEquals(mapOf("x.y" to listOf(mapOf("a" to 1.0))), Toml.parse("[[ x . y ]]\na=1"))
        for ((text, message) in listOf(
            "a\nb=1" to "line 1: expected key = value",
            "[ box\n]" to "line 1: missing ]",
            "[[abc\n]]" to "line 1: missing ]]",
            "x={ a\n=1 }" to "line 1: expected key = value, all on one line",
            "a. = 1" to "line 1: bad key \"a.\": use letters, digits, - and _",
        )) {
            assertEquals(text, message, runCatching { Toml.parse(text) }.exceptionOrNull()?.message)
        }
    }
}
