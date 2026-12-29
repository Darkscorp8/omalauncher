package dev.omalauncher.widgets.lang

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Test

class AppSearchEditDistanceTest {
    @Test fun boundedSearchAgreesWithEditDistanceForAllShortPairs() {
        val words = (0..6).flatMap { length ->
            (0 until (1 shl length)).map { bits ->
                buildString { repeat(length) { bit -> append(if ((bits and (1 shl bit)) == 0) 'a' else 'b') } }
            }
        }
        for (a in words) for (b in words) {
            val distance = editDistance(a, b)
            for (limit in 0..2) assertEquals("$a / $b at $limit", distance <= limit, withinEditDistance(a, b, limit))
        }
    }

    @Test fun boundedSearchAgreesWithReferenceForUnicodeAndMixedEdits() {
        val random = Random(1977)
        val alphabet = "abЯйé😀123"
        repeat(15_000) {
            val a = buildString { repeat(random.nextInt(60)) { append(alphabet[random.nextInt(alphabet.length)]) } }
            val b = StringBuilder(a)
            repeat(random.nextInt(5)) {
                when (random.nextInt(3)) {
                    0 -> if (b.isNotEmpty()) b.deleteCharAt(random.nextInt(b.length))
                    1 -> b.insert(random.nextInt(b.length + 1), 'я')
                    else -> if (b.isNotEmpty()) b.setCharAt(random.nextInt(b.length), '₁')
                }
            }
            val target = b.toString()
            val limit = random.nextInt(3)
            assertEquals(editDistance(a, target) <= limit, withinEditDistance(a, target, limit))
        }
    }

    private fun editDistance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val row = IntArray(b.length + 1)
            row[0] = i + 1
            for (j in b.indices) row[j + 1] = minOf(prev[j + 1] + 1, row[j] + 1, prev[j] + if (a[i] == b[j]) 0 else 1)
            prev = row
        }
        return prev.last()
    }
}
