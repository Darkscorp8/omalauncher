package dev.omalauncher.theme

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class ThemeColorsFastPathTest {
    @Test
    fun paletteScannerMatchesReferenceRegexIncludingMalformedAndDuplicateLines() {
        val regex = Regex("""^\s*([A-Za-z0-9_]+)\s*=\s*"([^"]*)"""")
        val random = Random(381)
        val chars = "aAzZ09_-= \t\r\n\u000b\u000c\u2003\u00a0\u0000\uD800\"#é"
        repeat(4000) {
            val text = buildString {
                repeat(random.nextInt(1, 14)) {
                    if (random.nextBoolean()) {
                        append(listOf("", " ", "\t", "\u000b", "\u000c", "\u00a0").random(random))
                        append(listOf("background", "red", "_", "123", "A", "bad-key").random(random))
                        append(listOf("=", " = ", "\u000b=\u000c", "\u2003= ", ":").random(random))
                        append('"')
                    }
                    repeat(random.nextInt(0, 28)) { append(chars.random(random)) }
                    if (random.nextBoolean()) append('"')
                    append(listOf("\n", "\r", "\r\n").random(random))
                }
            }
            val expected = text.lineSequence().mapNotNull { regex.find(it)?.destructured?.let { (k, v) -> k to v } }.toMap()
            assertEquals(expected.entries.toList(), ThemeColors.parse(text).entries.toList())
        }
    }

    @Test
    fun integerHexFastPathAndFallbackMatchFormatter() {
        val rnd = Random(857)
        val amounts = listOf(-100.0, -1.0, -0.001, 0.0, 0.2, 0.25, 0.5, 0.999, 1.0, 1.001, 2.0, 1e100, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)
        repeat(400) {
            val a = "#%06x".format(rnd.nextInt(1 shl 24))
            val b = "#%06x".format(rnd.nextInt(1 shl 24))
            val x = ThemeColors.rgb(a)
            val y = ThemeColors.rgb(b)
            for (t in amounts) {
                val channels = IntArray(3) { i -> (x[i] * (1 - t) + y[i] * t + 0.5).toInt() }
                val expected = "#%02x%02x%02x".format(channels[0], channels[1], channels[2])
                assertEquals(expected, ThemeColors.mix(a, b, t))
            }
        }
    }
}
