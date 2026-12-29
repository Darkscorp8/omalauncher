package dev.omalauncher.widgets

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import kotlin.random.Random

class HomeShortcutRowsTest {
    private data class Row(val id: Int, val folder: String? = null, val stack: String? = null)

    @Test fun matchesOldGridGroupingForEmptyMissingDuplicateAndStackedFolders() {
        val random = Random(31)
        repeat(120) {
            val rows = List(random.nextInt(0, 200)) { id ->
                Row(id, if (random.nextBoolean()) "f${random.nextInt(40)}" else null, if (random.nextInt(4) == 0) "s" else null)
            }
            val state = mutableStateListOf<Row>().apply { addAll(rows) }
            var reads = 0
            val index = HomeShortcutRows(state, { reads++; it.folder }, Row::stack)
            val folders = List(random.nextInt(50)) { "f${random.nextInt(45)}" }
            assertEquals(rows.filter { it.folder == null && it.stack == null }, index.loose())
            for (folder in folders) assertEquals(rows.filter { it.folder == folder }, index.inFolder(folder))
            assertEquals(rows.size, reads)
        }
    }

    @Test fun observesEditsAndReordersWithoutLeakingDiscardedSnapshot() {
        val a = Row(1)
        val b = Row(2, "folder")
        val c = Row(3, "folder", "stack")
        val rows = mutableStateListOf(a, b, c)
        val index = HomeShortcutRows(rows, Row::folder, Row::stack)
        assertEquals(listOf(a), index.loose())
        assertEquals(listOf(b, c), index.inFolder("folder"))
        assertSame(index.inFolder("folder"), index.inFolder("folder"))
        val snapshot = Snapshot.takeMutableSnapshot()
        try {
            snapshot.enter {
                rows.remove(b)
                rows[0] = a.copy(folder = "folder")
                assertEquals(emptyList<Row>(), index.loose())
                assertEquals(listOf(a.copy(folder = "folder"), c), index.inFolder("folder"))
            }
        } finally {
            snapshot.dispose()
        }
        assertEquals(listOf(a), index.loose())
        assertEquals(listOf(b, c), index.inFolder("folder"))
        Snapshot.withMutableSnapshot {
            rows.remove(c)
            rows.add(1, c)
            rows[0] = a.copy(stack = "stack")
        }
        assertEquals(emptyList<Row>(), index.loose())
        assertEquals(listOf(c, b), index.inFolder("folder"))
        assertEquals(emptyList<Row>(), index.inFolder("missing"))
    }
}
