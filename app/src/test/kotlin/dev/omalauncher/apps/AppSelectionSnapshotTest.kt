package dev.omalauncher.apps

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AppSelectionSnapshotTest {
    private data class Row(val id: String, val packageName: String, val profile: Long?, val version: Int)

    @Test
    fun actualComposeSnapshotsInvalidateLastWinsAndProfileVisibilityIndexes() {
        val rows = mutableStateListOf(
            Row("same", "pkg", null, 1),
            Row("same", "pkg", null, 2),
            Row("work", "pkg", 8, 3),
        )
        repeat(8) { rows += Row("other-$it", "other", null, it) }
        val old = rows.toList()
        assertSame(old, rows.toList())
        val lookup = RecentSnapshotLookup<Row>(Row::id)
        repeat(16) { assertEquals(2, lookup.last(rows.toList(), "same")?.version) }
        Snapshot.withMutableSnapshot { rows[1] = rows[1].copy(version = 4) }
        val updated = rows.toList()
        assertNotSame(old, updated)
        assertEquals(2, old[1].version)
        assertEquals(4, lookup.last(updated, "same")?.version)

        val hiddenProfiles = mutableStateOf(emptySet<Pair<String, Long?>>())
        val shown = derivedStateOf { rows.filter { (it.packageName to it.profile) !in hiddenProfiles.value } }
        val visible = RecentSnapshotLookup<Row>(Row::id)
        repeat(16) {
            assertEquals(4, visible.last(shown.value, "same")?.version)
            assertEquals(3, visible.last(shown.value, "work")?.version)
        }
        Snapshot.withMutableSnapshot { hiddenProfiles.value = setOf("pkg" to 8L) }
        assertNull(visible.last(shown.value, "work"))
        assertEquals(4, visible.last(shown.value, "same")?.version)
        Snapshot.withMutableSnapshot { hiddenProfiles.value = setOf("pkg" to null) }
        assertNull(visible.last(shown.value, "same"))
        assertEquals(3, visible.last(shown.value, "work")?.version)
    }
}
