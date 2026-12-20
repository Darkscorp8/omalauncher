package dev.omalauncher.widgets

import android.content.ContextWrapper
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WidgetIdentityTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root by lazy { tmp.root }
    private val widgets by lazy { File(root, "widgets").apply { mkdirs() } }
    private val store by lazy { File(root, WidgetIdentity.FILE_NAME) }
    private val state by lazy { File(root, "widget-state").apply { mkdirs() } }
    private val revisions by lazy { File(root, "widget-revisions").apply { mkdirs() } }
    private var counter = 0
    private var now = 1_000L

    private fun identity() =
        WidgetIdentity(store, state, revisions, newId = { "id${++counter}" }, clock = { now })

    private fun owl(name: String) = File(widgets, name).apply { writeText("widget $name") }

    private fun layoutOf(vararg tiles: Pair<String, Cell>) =
        WidgetLayout(
            ContextWrapper(null),
            HomeSeed(cells = mapOf(Screen.MAIN to tiles.toMap()), pages = mapOf(Screen.MAIN to tiles.associate { (name, _) -> name to 1 })),
        )

    private fun listing() = widgets.list().orEmpty().filter { it.endsWith(".owl") }.toSet()

    private fun WidgetIdentity.Outcome.idOf(file: String) = ids.getValue(file)

    private class NameKeyed : FileKeyed {
        val entries = mutableMapOf<String, String>()
        val calls = mutableListOf<Pair<String, String>>()
        var failNext = false

        override fun renamed(
            from: String,
            to: String,
        ) {
            calls += from to to
            if (failNext) {
                failNext = false
                error("the store is unavailable")
            }
            entries.renameKey(from, to)
        }
    }

    @Test fun existingFilesGetIdentitiesOnceAndKeepThemOnLaterStarts() {
        owl("a.owl")
        owl("b.owl")
        val first = identity().reconcile(listing())
        val again = identity().reconcile(listing())
        val third = identity().reconcile(listing())
        assertEquals(first.ids, again.ids)
        assertEquals(first.ids, third.ids)
        assertEquals(2, identity().records().size)
        assertEquals(2, first.ids.values.toSet().size)
        assertTrue(again.renames.isEmpty() && again.orphaned.isEmpty())
    }

    @Test fun theStoreIsVersionedAndReadsBack() {
        owl("a.owl")
        identity().reconcile(listing())
        val data = Versioned.readFile(store, WidgetIdentity.VERSION)
        assertEquals(1, data?.optJSONArray("widgets")?.length())
    }

    @Test fun legacyValuesSecretsAndRevisionsMoveUnderTheIdentityOnce() {
        owl("clock.owl")
        File(state, "clock.owl.json").writeText("{\"v\":1}")
        File(state, "clock.owl.secret").writeText("sealed")
        File(revisions, "clock.owl").apply { mkdirs() }.let { dir ->
            File(dir, "index.json").writeText("[]")
            File(dir, "abc.owl").writeText("old source")
        }
        val id = identity().reconcile(listing()).idOf("clock.owl")

        assertEquals("{\"v\":1}", File(state, "$id.json").readText())
        assertEquals("sealed", File(state, "$id.secret").readText())
        assertFalse(File(state, "clock.owl.json").exists())
        assertFalse(File(state, "clock.owl.secret").exists())
        assertFalse(File(revisions, "clock.owl").exists())
        assertEquals("old source", File(revisions, "$id/abc.owl").readText())

        val second = identity().reconcile(listing())
        assertEquals(id, second.idOf("clock.owl"))
        assertEquals(listOf("$id.json", "$id.secret").sorted(), state.list()!!.sorted())
        assertEquals(listOf(id), revisions.list()!!.toList())
    }

    @Test fun aMigrationThatStoppedAfterTheCopyFinishesWithoutOverwritingTheCopy() {
        owl("clock.owl")
        val id = identity().reconcile(listing()).idOf("clock.owl")
        File(state, "$id.json").writeText("{\"newer\":true}")
        File(state, "clock.owl.json").writeText("{\"older\":true}")

        identity().reconcile(listing())

        assertEquals("{\"newer\":true}", File(state, "$id.json").readText())
        assertFalse(File(state, "clock.owl.json").exists())
    }

    @Test fun legacyDataOfAFileThatIsNotOnDiskIsDiscardedAsBefore() {
        owl("a.owl")
        identity().reconcile(listing())
        File(state, "gone.owl.json").writeText("{}")
        File(state, "gone.owl.secret").writeText("sealed")
        File(revisions, "gone.owl").mkdirs()

        identity().reconcile(listing())

        assertFalse(File(state, "gone.owl.json").exists())
        assertFalse(File(state, "gone.owl.secret").exists())
        assertFalse(File(revisions, "gone.owl").exists())
    }

    @Test fun aLauncherRenameKeepsOneIdentityAndItsDataAcrossARestart() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        File(state, "$a.json").writeText("{\"values\":1}")
        File(state, "$a.secret").writeText("sealed")

        identity().begin(a, "b.owl")
        assertTrue(File(widgets, "a.owl").renameTo(File(widgets, "b.owl")))
        val afterRename = identity().reconcile(listing())
        assertEquals(a, afterRename.idOf("b.owl"))
        assertEquals(listOf(WidgetIdentity.Move(a, "a.owl", "b.owl")), afterRename.renames)
        assertTrue(afterRename.orphaned.isEmpty())

        val restarted = identity().reconcile(listing())
        assertEquals(afterRename.renames, restarted.renames)

        identity().acknowledge(a)
        assertTrue(identity().reconcile(listing()).renames.isEmpty())
        assertEquals("{\"values\":1}", File(state, "$a.json").readText())
        assertEquals("sealed", File(state, "$a.secret").readText())
        assertEquals(1, identity().records().size)
    }

    @Test fun aCrashBeforeTheFileMovedCancelsTheRename() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        identity().begin(a, "b.owl")

        val outcome = identity().reconcile(listing())

        assertEquals(a, outcome.idOf("a.owl"))
        assertTrue(outcome.renames.isEmpty())
        assertTrue(outcome.orphaned.isEmpty())
    }

    @Test fun aCrashAfterTheFileMovedCompletesTheRenameOnTheNextStart() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        identity().begin(a, "b.owl")
        File(widgets, "a.owl").renameTo(File(widgets, "b.owl"))

        val outcome = identity().reconcile(listing())

        assertEquals(a, outcome.idOf("b.owl"))
        assertEquals(listOf(WidgetIdentity.Move(a, "a.owl", "b.owl")), outcome.renames)
    }

    @Test fun aRenameOntoANameThatIsStillTakenDoesNotMoveTheIdentity() {
        owl("a.owl")
        owl("b.owl")
        val ids = identity().reconcile(listing()).ids
        identity().begin(ids.getValue("a.owl"), "b.owl")

        val outcome = identity().reconcile(listing())

        assertEquals(ids.getValue("a.owl"), outcome.idOf("a.owl"))
        assertNotEquals(ids.getValue("a.owl"), outcome.idOf("b.owl"))
        assertTrue(outcome.renames.isEmpty())
    }

    @Test fun aFileRenamedOutsideTheLauncherInheritsNothingAndItsDataStaysWithTheOldIdentity() {
        owl("a.owl")
        owl("x.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        File(state, "$a.json").writeText("{\"values\":1}")
        File(state, "$a.secret").writeText("sealed")

        File(widgets, "a.owl").renameTo(File(widgets, "b.owl"))
        val outcome = identity().reconcile(listing())

        assertNotEquals(a, outcome.idOf("b.owl"))
        assertEquals(listOf(a), outcome.orphaned.map { it.id })
        assertEquals("a.owl", outcome.orphaned.single().file)
        assertTrue(outcome.renames.isEmpty())
        assertEquals("{\"values\":1}", File(state, "$a.json").readText())
        assertEquals("sealed", File(state, "$a.secret").readText())
    }

    @Test fun aCopyGetsItsOwnIdentityAndTheOriginalKeepsItsData() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        File(state, "$a.json").writeText("{\"values\":1}")
        File(state, "$a.secret").writeText("sealed")

        File(widgets, "a.owl").copyTo(File(widgets, "c.owl"))
        val outcome = identity().reconcile(listing())

        assertEquals(a, outcome.idOf("a.owl"))
        assertNotEquals(a, outcome.idOf("c.owl"))
        assertTrue(outcome.orphaned.isEmpty())
        assertEquals("{\"values\":1}", File(state, "$a.json").readText())
        assertFalse(File(state, "${outcome.idOf("c.owl")}.secret").exists())
    }

    @Test fun aFileReplacedInPlaceKeepsItsIdentity() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")

        File(widgets, "a.owl.tmp").writeText("widget a, saved again")
        File(widgets, "a.owl.tmp").renameTo(File(widgets, "a.owl"))
        val outcome = identity().reconcile(listing())

        assertEquals(a, outcome.idOf("a.owl"))
        assertTrue(outcome.orphaned.isEmpty())
    }

    @Test fun aDeletedFileKeepsItsDataAndARecreatedNameStartsFresh() {
        owl("a.owl")
        owl("x.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        File(state, "$a.json").writeText("{\"values\":1}")
        File(state, "$a.secret").writeText("sealed")

        File(widgets, "a.owl").delete()
        val gone = identity().reconcile(listing())
        assertEquals(listOf(a), gone.orphaned.map { it.id })
        assertTrue(File(state, "$a.json").exists())
        identity().applyOutcome(gone, emptyList()) {}

        owl("a.owl")
        val back = identity().reconcile(listing())
        assertNotEquals(a, back.idOf("a.owl"))
        assertTrue(back.orphaned.isEmpty())
        assertFalse(File(state, "${back.idOf("a.owl")}.secret").exists())
    }

    @Test fun anEmptyListingNeverOrphansAnything() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        File(widgets, "a.owl").delete()

        val outcome = identity().reconcile(emptySet())

        assertTrue(outcome.ids.isEmpty())
        assertTrue(outcome.orphaned.isEmpty())
        assertEquals(a, identity().linkedId("a.owl"))
    }

    @Test fun aRemovedWidgetLosesItsDataAndAReinstallStartsFresh() {
        owl("a.owl")
        owl("x.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        File(state, "$a.json").writeText("{\"values\":1}")
        File(state, "$a.secret").writeText("sealed")
        File(revisions, a).apply { mkdirs() }.let { File(it, "d.owl").writeText("rev") }

        identity().remove(a)

        assertFalse(File(state, "$a.json").exists())
        assertFalse(File(state, "$a.secret").exists())
        assertFalse(File(revisions, a).exists())
        val reinstalled = identity().reconcile(listing())
        assertNotEquals(a, reinstalled.idOf("a.owl"))
        assertTrue(reinstalled.orphaned.isEmpty())
    }

    @Test fun aRemovedWidgetIsNotBroughtBackByALaterStart() {
        owl("a.owl")
        owl("x.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        identity().remove(a)
        File(widgets, "a.owl").writeText("again")
        assertTrue(identity().reconcile(listing()).orphaned.isEmpty())
        assertTrue(identity().records().none { it.id == a })
    }

    @Test fun duplicateIdsInTheStoreClaimNothingTwice() {
        owl("a.owl")
        owl("b.owl")
        File(state, "dup.json").writeText("{\"values\":1}")
        store.writeText(
            Versioned.write(
                WidgetIdentity.VERSION,
                org.json.JSONObject().put(
                    "widgets",
                    org.json.JSONArray()
                        .put(org.json.JSONObject().put("id", "dup").put("file", "a.owl"))
                        .put(org.json.JSONObject().put("id", "dup").put("file", "b.owl")),
                ),
            ),
        )

        val outcome = identity().reconcile(listing())

        assertEquals("dup", outcome.idOf("a.owl"))
        assertNotEquals("dup", outcome.idOf("b.owl"))
        assertEquals(2, outcome.ids.values.toSet().size)
    }

    @Test fun aFilenameSwapMadeOutsideTheLauncherKeepsEachIdentityWithItsName() {
        owl("a.owl")
        owl("b.owl")
        val ids = identity().reconcile(listing()).ids
        File(widgets, "a.owl").renameTo(File(widgets, "tmp.owl"))
        File(widgets, "b.owl").renameTo(File(widgets, "a.owl"))
        File(widgets, "tmp.owl").renameTo(File(widgets, "b.owl"))

        val outcome = identity().reconcile(listing())

        assertEquals(ids, outcome.ids)
        assertTrue(outcome.orphaned.isEmpty())
    }

    @Test fun anUnreadableStoreIsKeptAsideAndTheWidgetsStartFresh() {
        owl("a.owl")
        store.writeText("{ not a document")

        val outcome = identity().reconcile(listing())

        assertTrue(File(root, "widget-identity.unreadable.json").isFile)
        assertEquals(setOf("a.owl"), outcome.ids.keys)
    }

    @Test fun aBackupOfAfterTheChangeRestoresTheSameIdentitiesAndValues() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        File(state, "$a.json").writeText("{\"values\":1}")
        val archiveStore = store.readText()
        val archiveState = File(state, "$a.json").readText()

        store.delete()
        File(state, "$a.json").delete()
        store.writeText(archiveStore)
        File(state, "$a.json").writeText(archiveState)
        val outcome = identity().reconcile(listing())

        assertEquals(a, outcome.idOf("a.owl"))
        assertEquals("{\"values\":1}", File(state, "$a.json").readText())
    }

    @Test fun aBackupOfBeforeTheChangeGetsIdentitiesAndKeepsItsValues() {
        owl("a.owl")
        owl("b.owl")
        File(state, "a.owl.json").writeText("{\"values\":\"a\"}")
        File(state, "b.owl.json").writeText("{\"values\":\"b\"}")
        assertFalse(store.exists())

        val outcome = identity().reconcile(listing())

        assertEquals("{\"values\":\"a\"}", File(state, "${outcome.idOf("a.owl")}.json").readText())
        assertEquals("{\"values\":\"b\"}", File(state, "${outcome.idOf("b.owl")}.json").readText())
    }

    @Test fun aRenameReachesEveryStoreOnceAndIsAcknowledged() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        identity().begin(a, "b.owl")
        assertTrue(File(widgets, "a.owl").renameTo(File(widgets, "b.owl")))
        val placements = NameKeyed().apply { entries["a.owl"] = "left" }
        val values = NameKeyed()

        val first = identity()
        val outcome = first.reconcile(listing())
        first.applyOutcome(outcome, listOf(placements, values)) {}

        assertEquals(listOf("a.owl" to "b.owl"), placements.calls)
        assertEquals(listOf("a.owl" to "b.owl"), values.calls)
        assertEquals(mapOf("b.owl" to "left"), placements.entries)
        assertTrue(identity().reconcile(listing()).renames.isEmpty())
    }

    @Test fun aStoreThatFailsLeavesTheRenamePendingUntilTheNextStart() {
        owl("a.owl")
        val a = identity().reconcile(listing()).idOf("a.owl")
        identity().begin(a, "b.owl")
        assertTrue(File(widgets, "a.owl").renameTo(File(widgets, "b.owl")))
        val placements = NameKeyed().apply { entries["a.owl"] = "left"; failNext = true }

        val crashed = identity()
        val outcome = crashed.reconcile(listing())
        assertThrows(IllegalStateException::class.java) { crashed.applyOutcome(outcome, listOf(placements)) {} }

        val next = identity()
        val retried = next.reconcile(listing())
        assertEquals(listOf(WidgetIdentity.Move(a, "a.owl", "b.owl")), retried.renames)
        next.applyOutcome(retried, listOf(placements)) {}

        assertEquals(listOf("a.owl" to "b.owl", "a.owl" to "b.owl"), placements.calls)
        assertEquals(mapOf("b.owl" to "left"), placements.entries)
        assertTrue(identity().reconcile(listing()).renames.isEmpty())
    }

    @Test fun identicalFilesKeepTheirOwnPlacementAndValuesThroughARename() {
        owl("a.owl")
        File(widgets, "c.owl").writeText(File(widgets, "a.owl").readText())
        val ids = identity().reconcile(listing()).ids
        val a = ids.getValue("a.owl")
        val c = ids.getValue("c.owl")
        File(state, "$a.json").writeText("{\"who\":\"a\"}")
        File(state, "$c.json").writeText("{\"who\":\"c\"}")
        identity().begin(a, "b.owl")
        assertTrue(File(widgets, "a.owl").renameTo(File(widgets, "b.owl")))
        val placements = NameKeyed().apply { entries.putAll(mapOf("a.owl" to "left", "c.owl" to "right")) }

        val next = identity()
        val outcome = next.reconcile(listing())
        next.applyOutcome(outcome, listOf(placements)) {}

        assertEquals(mapOf("b.owl" to "left", "c.owl" to "right"), placements.entries)
        assertEquals(a, outcome.idOf("b.owl"))
        assertEquals(c, outcome.idOf("c.owl"))
        assertTrue(outcome.orphaned.isEmpty())
        assertEquals("{\"who\":\"a\"}", File(state, "$a.json").readText())
        assertEquals("{\"who\":\"c\"}", File(state, "$c.json").readText())
        assertEquals(2, identity().records().size)
    }

    @Test fun aCrashAfterOrphaningIsFinishedAtTheNextStartWithoutTouchingLiveTiles() {
        owl("a.owl")
        owl("c.owl")
        val ids = identity().reconcile(listing()).ids
        val a = ids.getValue("a.owl")
        val layout = layoutOf("a.owl" to Cell(0, 0, 2, 2), "c.owl" to Cell(2, 0, 2, 2))
        File(state, "$a.json").writeText("{\"values\":1}")
        File(widgets, "a.owl").delete()

        identity().reconcile(listing())

        val next = identity().reconcile(listing())
        assertEquals(listOf("a.owl"), next.orphaned.map { it.file })
        identity().applyOutcome(next, listOf(layout)) { layout.remove(it) }

        assertNull(layout.cell("a.owl"))
        assertNull(layout.page("a.owl"))
        assertEquals(Cell(2, 0, 2, 2), layout.cell("c.owl"))
        assertEquals(1, layout.page("c.owl"))
        assertEquals("{\"values\":1}", File(state, "$a.json").readText())
        assertTrue(identity().reconcile(listing()).orphaned.isEmpty())
    }

    @Test fun aFileThatTakesAnOrphansNameStartsWithoutItsPlacement() {
        owl("a.owl")
        owl("x.owl")
        val old = identity().reconcile(listing()).idOf("a.owl")
        val layout = layoutOf("a.owl" to Cell(0, 0, 2, 2))
        File(widgets, "a.owl").delete()
        identity().reconcile(listing())

        owl("a.owl")
        val next = identity().reconcile(listing())
        assertEquals(listOf(old), next.orphaned.map { it.id })
        identity().applyOutcome(next, listOf(layout)) { layout.remove(it) }

        assertNotEquals(old, next.idOf("a.owl"))
        assertNull(layout.cell("a.owl"))
    }

    @Test fun aRenameOntoAFileDeletedAndReplacedInTheSameWindowTakesThePlacementAndOrphansTheOldIdentity() {
        owl("a.owl")
        owl("x.owl")
        val ids = identity().reconcile(listing()).ids
        val x = ids.getValue("x.owl")
        val layout = layoutOf("a.owl" to Cell(0, 0, 2, 2), "x.owl" to Cell(2, 0, 2, 2))
        File(state, "$x.json").writeText("{\"values\":\"x\"}")
        File(widgets, "x.owl").delete()
        identity().begin(ids.getValue("a.owl"), "x.owl")
        assertTrue(File(widgets, "a.owl").renameTo(File(widgets, "x.owl")))

        val outcome = identity().reconcile(listing())
        identity().applyOutcome(outcome, listOf(layout)) { layout.remove(it) }

        assertEquals(ids.getValue("a.owl"), outcome.idOf("x.owl"))
        assertEquals(listOf(x), outcome.orphaned.map { it.id })
        assertEquals(Cell(0, 0, 2, 2), layout.cell("x.owl"))
        assertNull(layout.cell("a.owl"))
        assertEquals("{\"values\":\"x\"}", File(state, "$x.json").readText())
        assertTrue(identity().reconcile(listing()).orphaned.isEmpty())
    }

    @Test
    fun aWidgetIsOfferedToHomeOnceAndARenameKeepsThat() {
        owl("a.owl")
        val identity = identity()
        identity.reconcile(listing())
        assertEquals(setOf("a.owl"), identity.unoffered())
        identity.markOffered(setOf("a.owl"))
        assertEquals(emptySet<String>(), identity().unoffered())
    }

    @Test
    fun widgetsKnownBeforeOfferingWasRecordedCountAsOffered() {
        store.writeText(Versioned.write(1, JSONObject().put("widgets", JSONArray().put(JSONObject().put("id", "x1").put("file", "a.owl")))))
        owl("a.owl")
        owl("b.owl")
        val identity = identity()
        identity.reconcile(listing())
        assertEquals(setOf("b.owl"), identity.unoffered())
    }
}
