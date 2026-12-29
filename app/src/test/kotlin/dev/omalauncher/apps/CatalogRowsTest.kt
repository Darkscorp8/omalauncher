package dev.omalauncher.apps

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogRowsTest {
    private data class Package(val name: String, val profile: Long?)
    private data class Row(val id: String, val group: Package, val label: String) {
        val sortLabel = label.lowercase()
    }

    private val oldOrder = compareBy<Row>({ it.label.lowercase() }, { it.group.profile != null })
    private val newOrder = compareBy<Row>({ it.sortLabel }, { it.group.profile != null })

    @Test
    fun partitionAndMergeMatchOldStableSortAcrossPartialLists() {
        val random = Random(230919)
        val packages = List(28) { i -> Package("package${i / 3}", listOf(null, 3L, 10L)[i % 3]) }
        val labels = listOf("A", "a", "B", "İ", "i", "Café", "CAFÉ", "Ä", "ä", "Б", "б", "猫")
        repeat(300) { round ->
            val existing = List(random.nextInt(0, 160)) { Row("old:$it", packages.random(random), labels.random(random)) }
            val current = if (round % 4 == 0) existing else existing.sortedWith(oldOrder)
            val query = packages.shuffled(random).take(random.nextInt(packages.size + 1)).map { group ->
                group to if (random.nextBoolean()) null else List(random.nextInt(5)) { Row("new:${group.name}:${group.profile}:$it", group, labels.random(random)) }
            }
            val successful = query.filter { it.second != null }
            val removed = current.filter { row -> successful.any { it.first == row.group } }
            val old = (current.filterNot { row -> successful.any { it.first == row.group } } + successful.flatMap { it.second.orEmpty() }).sortedWith(oldOrder)
            val result = replaceCatalogRows(current, successful.mapTo(HashSet()) { it.first }, successful.flatMap { it.second.orEmpty() }, Row::group, newOrder)
            assertEquals("rows round $round", old, result.rows)
            assertEquals("removed round $round", removed, result.removed)
        }
    }

    @Test
    fun successfulEmptyRemovesOnlyThatProfileAndFailedListingRetainsRows() {
        val own = Package("example", null)
        val work = Package("example", 7L)
        val other = Package("other", null)
        val current = listOf(Row("own", own, "A"), Row("work", work, "A"), Row("other", other, "B"))
        val result = replaceCatalogRows(current, setOf(own), emptyList(), Row::group, newOrder)
        assertEquals(listOf("work", "other"), result.rows.map { it.id })
        assertEquals(listOf("own"), result.removed.map { it.id })
        val failed = replaceCatalogRows(current, emptySet(), emptyList(), Row::group, newOrder)
        assertEquals(current, failed.rows)
        assertTrue(failed.removed.isEmpty())
    }

    @Test
    fun equalRanksKeepOldAndIncomingOrderAndUnsortedInputFallsBack() {
        val old = Package("old", null)
        val new = Package("new", null)
        val current = listOf(Row("b", old, "B"), Row("old1", old, "A"), Row("old2", old, "a"))
        val incoming = listOf(Row("new1", new, "a"), Row("new2", new, "A"))
        val desired = listOf("old1", "old2", "new1", "new2", "b")
        assertEquals(desired, replaceCatalogRows(current, setOf(new), incoming, Row::group, newOrder).rows.map { it.id })
        assertEquals(desired, replaceCatalogRows(current.sortedWith(oldOrder), setOf(new), incoming, Row::group, newOrder).rows.map { it.id })
    }

    @Test
    fun oneKeyReadPerExistingRowAndNoQuadraticPackageQueries() {
        val current = List(1000) { Row("old:$it", Package("pkg$it", null), "A") }
        val replacing = current.take(120).mapTo(HashSet()) { it.group }
        var keyReads = 0
        val result = replaceCatalogRows(current, replacing, emptyList(), { row -> keyReads++; row.group }, newOrder)
        assertEquals(1000, keyReads)
        assertEquals(880, result.rows.size)
        assertEquals(120, result.removed.size)
    }
}
