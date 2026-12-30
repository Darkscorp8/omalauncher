package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class AppSelectionTest {
    private data class Row(val id: String, val version: Int)

    @Test
    fun familiarSelectionKeepsFirstDuplicatesAndAvoidsUnnecessaryCatalogRows() {
        val random = Random(824)
        repeat(5000) {
            val recent = List(random.nextInt(0, 30)) { Row(random.nextInt(0, 30).toString(), it) }
            val catalog = List(random.nextInt(0, 100)) { Row(random.nextInt(0, 50).toString(), -it) }
            val limit = random.nextInt(0, 60)
            var read = 0
            val actual = familiarSelection(recent, { catalog.asSequence().onEach { read++ } }, limit, Row::id)
            assertEquals((recent + catalog).distinctBy(Row::id).take(limit), actual)
            if (recent.distinctBy(Row::id).size >= limit) assertEquals(0, read)
            else if (actual.size == limit) assertEquals(catalog.take(read).distinctBy(Row::id).last().id, actual.last().id)
        }
    }

    @Test
    fun snapshotLookupKeepsLastDuplicateAndRebuildsOnEveryNewSnapshot() {
        val random = Random(263)
        val lookup = RecentSnapshotLookup<Row>(Row::id)
        repeat(300) { revision ->
            val rows = List(random.nextInt(0, 200)) { Row(random.nextInt(0, 100).toString(), revision * 1000 + it) }
            repeat(random.nextInt(1, 400)) {
                val id = random.nextInt(0, 150).toString()
                assertEquals(rows.lastOrNull { it.id == id }, lookup.last(rows, id))
            }
        }
    }
}
