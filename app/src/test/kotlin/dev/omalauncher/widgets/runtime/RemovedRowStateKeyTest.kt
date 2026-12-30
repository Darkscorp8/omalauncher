package dev.omalauncher.widgets.runtime

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class RemovedRowStateKeyTest {
    private fun old(k: String, forKeyPrefix: String, removedRowKeys: Set<String>): Boolean {
        if (!k.startsWith(forKeyPrefix)) return false
        val start = k.indexOf('[', forKeyPrefix.length)
        if (start < 0) return false
        val end = k.indexOf(']', start + 1)
        if (end < 0) return false
        val rowKey = k.substring(start + 1, end)
        if (rowKey in removedRowKeys) return true
        for (rk in removedRowKeys) {
            if (rowKey.startsWith("$rk/")) return true
        }
        return false
    }

    @Test
    fun exactStateKeysIncludingNestedScopesAndMalformedKeys() {
        val prefixes = listOf("", "parent", "p[", "p/]")
        val keys = listOf("", "parent", "parent[]", "parent[/]", "parent[//]", "parent[foo/bar]", "parent[foo/bar/baz]", "parent[a][b]", "parent[foo", "parentfoo]", "parent[/foo]", "parent[foo/]", "parent[😀/👁]", "parent[[a/b]]", "p[/][abc]", "p[/]]", "p/][a]", "p/][a/b]")
        val removed = listOf("", "/", "//", "foo", "foo/", "bar", "foo/bar", "a", "[a", "abc", "😀", "😀/👁")
        for (mask in 0 until (1 shl removed.size)) {
            val rows = removed.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.toSet()
            for (prefix in prefixes) for (key in keys) assertEquals(old(key, prefix, rows), removedRowStateKey(key, prefix, rows))
        }
        val longRow = "a/".repeat(1000)
        val deep = (0..20).joinToString("/") { "nested$it" }
        for (row in listOf(longRow, deep)) {
            val rows = (0..100).map { "missing$it" }.toSet()
            for (removed in listOf(rows, rows + row.substringBeforeLast('/'), rows + row, setOf("a"), setOf("nested0"))) {
                val k = "parent/input[$row]"
                assertEquals(old(k, "parent", removed), removedRowStateKey(k, "parent", removed))
            }
        }
    }

    @Test
    fun randomizedStateRemovalParity() {
        val random = Random(0x524f57)
        val parts = listOf("", "app", "😺", "α", "x", "xy", "x/y", "/", "[", "]", "#", "app#2", "0:", "\u0000")
        fun row() = List(random.nextInt(1, 8)) { parts[random.nextInt(parts.size)] }.joinToString("/")
        repeat(10000) {
            val prefix = "p${random.nextInt(4)}"
            val rows = List(random.nextInt(1, 70)) { row() }.toSet()
            val keys = List(random.nextInt(1, 60)) {
                val text = row()
                when (random.nextInt(5)) {
                    0 -> "$prefix/input[$text]"
                    1 -> "$prefix/input[$text]/scroll"
                    2 -> "other[$text]"
                    3 -> "$prefix/input[$text"
                    else -> "$prefix$prefix[$text]"
                }
            }
            val expected = keys.filterNot { old(it, prefix, rows) }
            val candidate = keys.filterNot { removedRowStateKey(it, prefix, rows) }
            assertEquals(expected, candidate)
        }
    }
}
