package dev.omalauncher.apps

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.Snapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ArchiveEligibilitySnapshotTest {
    private data class Row(val key: String, val subject: ArchiveSubject, val archivable: Boolean = false)

    @Test
    fun enrichmentChangesActionsInOneSnapshotAndPreservesOtherRows() {
        val state = ArchiveEligibility()
        val app = ArchiveSubject("app", personal = true, system = false, archived = false)
        val system = ArchiveSubject("sys", personal = true, system = true, archived = false)
        val untouched = Row("sys", system)
        val rows = mutableStateListOf(Row("one", app), Row("two", app), untouched)
        val plan = state.plan(rows.map(Row::subject), true)
        Snapshot.sendApplyNotifications()
        var changes = 0
        val observer = Snapshot.registerApplyObserver { changed, _ -> if (rows in changed) changes++ }
        val before = Snapshot.takeSnapshot()
        try {
            assertTrue(state.complete(plan, mapOf("app" to true)))
            Snapshot.withMutableSnapshot {
                state.updateRows(rows, true, subjectOf = Row::subject, isAllowed = Row::archivable) { row, allowed -> row.copy(archivable = allowed) }
            }
            Snapshot.sendApplyNotifications()
            assertEquals(1, changes)
            assertEquals(listOf("one", "two", "sys"), rows.map(Row::key))
            assertEquals(listOf(true, true, false), rows.map(Row::archivable))
            assertSame(untouched, rows[2])
            before.enter { assertFalse(rows[0].archivable); assertFalse(rows[1].archivable) }
            Snapshot.withMutableSnapshot {
                state.updateRows(rows, true, subjectOf = Row::subject, isAllowed = Row::archivable) { row, allowed -> row.copy(archivable = allowed) }
            }
            Snapshot.sendApplyNotifications()
            assertEquals(1, changes)
            state.packageChanged("app")
            Snapshot.withMutableSnapshot {
                state.updateRows(rows, true, packageName = "app", subjectOf = Row::subject, isAllowed = Row::archivable) { row, allowed -> row.copy(archivable = allowed) }
            }
            Snapshot.sendApplyNotifications()
            assertEquals(2, changes)
            assertEquals(listOf(false, false, false), rows.map(Row::archivable))
        } finally {
            before.dispose()
            observer.dispose()
        }
    }
}
