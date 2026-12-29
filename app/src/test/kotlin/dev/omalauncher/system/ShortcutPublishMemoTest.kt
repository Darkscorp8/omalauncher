package dev.omalauncher.system

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutPublishMemoTest {
    private data class Desired(val label: String, val iconRevision: Int)

    private val memo = ShortcutPublishMemo<Desired>()
    private val desired = Desired("App", 1)
    private val shortcuts = listOf(PublishedShortcut("activity", "Activity", 0), PublishedShortcut("app", "App", 1))
    private val expected = shortcuts.map { it.id to it.label }

    @Test
    fun acceptedIdenticalPublicationSkipsOnlyAfterSystemConfirmation() {
        assertFalse(memo.unchanged(desired) { error("No previous publication") })
        memo.remember(desired, expected, true) { shortcuts }
        assertTrue(memo.unchanged(desired) { shortcuts.reversed() })
        assertFalse(memo.unchanged(desired) { shortcuts.dropLast(1) })
        assertFalse(memo.unchanged(desired) { shortcuts + PublishedShortcut("extra", "Extra", 2) })
        assertFalse(memo.unchanged(desired) { shortcuts.map { it.copy(rank = 0) } })
        assertFalse(memo.unchanged(desired) { shortcuts.map { it.copy(label = "Changed") } })
        assertFalse(memo.unchanged(desired) { null })
    }

    @Test
    fun rejectedAndIncompleteWritesDoNotSuppressRetry() {
        memo.remember(desired, expected, true) { shortcuts }
        assertTrue(memo.unchanged(desired) { shortcuts })
        memo.remember(desired, expected, false) { error("No observation after failed write") }
        assertFalse(memo.unchanged(desired) { shortcuts })
        memo.remember(desired, expected, true) { shortcuts.dropLast(1) }
        assertFalse(memo.unchanged(desired) { shortcuts })
        memo.remember(desired, expected, true) { null }
        assertFalse(memo.unchanged(desired) { shortcuts })
        memo.remember(desired, expected + expected.last(), true) { shortcuts + shortcuts.last() }
        assertFalse(memo.unchanged(desired) { shortcuts })
    }

    @Test
    fun labelsIconGenerationsAndOtherShortcutChangesPublishAgain() {
        memo.remember(desired, expected, true) { shortcuts }
        assertFalse(memo.unchanged(desired.copy(label = "Renamed")) { error("Desired label differs") })
        assertFalse(memo.unchanged(desired.copy(iconRevision = 2)) { error("Desired icon differs") })
        memo.invalidate()
        assertFalse(memo.unchanged(desired) { error("Conversations or shares changed") })
    }
}
