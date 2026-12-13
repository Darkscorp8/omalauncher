package dev.omalauncher.recovery

import dev.omalauncher.widgets.lang.sha256Hex
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SourceRevisionsTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 0L
    private val widgets by lazy { File(tmp.root, "widgets").apply { mkdirs() } }
    private val store by lazy { SourceRevisions(File(tmp.root, "widget-revisions")) { ++now } }

    private fun widget(text: String): File = File(widgets, "clock.owl").apply { writeText(text) }

    @Test
    fun recordingTheSameSourceTwiceKeepsOneRevision() {
        store.record("clock.owl", "a".toByteArray(), "owl 30")
        store.record("clock.owl", "a".toByteArray(), "owl 30")
        assertEquals(1, store.list("clock.owl").size)
    }

    @Test
    fun latestUsableIsTheLastRecordedSource() {
        store.record("clock.owl", "a".toByteArray(), "owl 30")
        store.record("clock.owl", "b".toByteArray(), "owl 30")
        val latest = store.latestUsable("clock.owl")!!
        assertEquals(sha256Hex("b".toByteArray()), latest.digest)
        assertEquals("owl 30", latest.compiler)
    }

    @Test
    fun revisionsAreBoundedAndTheOldestContentIsDeleted() {
        val first = "0".toByteArray()
        store.record("clock.owl", first, "owl 30")
        repeat(SourceRevisions.KEEP + 2) { store.record("clock.owl", "v$it".toByteArray(), "owl 30") }
        val all = store.list("clock.owl")
        assertEquals(SourceRevisions.KEEP, all.size)
        assertNull(store.read("clock.owl", SourceRevisions.Revision(sha256Hex(first), "owl 30", 0, false)))
        assertEquals(sha256Hex("v${SourceRevisions.KEEP + 1}".toByteArray()), all.last().digest)
    }

    @Test
    fun readReturnsNothingWhenTheContentNoLongerMatchesItsDigest() {
        store.record("clock.owl", "a".toByteArray(), "owl 30")
        val revision = store.latestUsable("clock.owl")!!
        File(File(tmp.root, "widget-revisions/clock.owl"), "${revision.digest}.owl").writeText("tampered")
        assertNull(store.read("clock.owl", revision))
    }

    @Test
    fun restoreWritesTheRevisionAndKeepsTheReplacedTextAsDraft() {
        store.record("clock.owl", "good".toByteArray(), "owl 30")
        val good = store.latestUsable("clock.owl")!!
        val broken = widget("broken")
        val seen = sha256Hex("broken".toByteArray())

        val result = store.restore("clock.owl", broken, good, seen, "owl 30")

        assertEquals(SourceRevisions.Restore.Done(seen), result)
        assertEquals("good", broken.readText())
        assertEquals(good.digest, store.latestUsable("clock.owl")!!.digest)
        assertTrue(store.list("clock.owl").any { it.draft && it.digest == seen })
    }

    @Test
    fun restoreRefusesWhenTheFileChangedSinceItWasSeen() {
        store.record("clock.owl", "good".toByteArray(), "owl 30")
        val good = store.latestUsable("clock.owl")!!
        val file = widget("edited again")

        val result = store.restore("clock.owl", file, good, sha256Hex("older".toByteArray()), "owl 30")

        assertEquals(SourceRevisions.Restore.Changed, result)
        assertEquals("edited again", file.readText())
    }

    @Test
    fun restoreLeavesTheFileAloneWhenTheRevisionContentIsGone() {
        store.record("clock.owl", "good".toByteArray(), "owl 30")
        val good = store.latestUsable("clock.owl")!!
        File(File(tmp.root, "widget-revisions/clock.owl"), "${good.digest}.owl").delete()
        val file = widget("broken")

        val result = store.restore("clock.owl", file, good, sha256Hex("broken".toByteArray()), "owl 30")

        assertEquals(SourceRevisions.Restore.Unavailable, result)
        assertEquals("broken", file.readText())
    }

    @Test
    fun revalidateDropsRevisionsWhoseContentIsMissingOrDamaged() {
        store.record("clock.owl", "a".toByteArray(), "owl 30")
        store.record("clock.owl", "b".toByteArray(), "owl 30")
        val dir = File(tmp.root, "widget-revisions/clock.owl")
        File(dir, "${sha256Hex("a".toByteArray())}.owl").delete()
        File(dir, "${sha256Hex("b".toByteArray())}.owl").writeText("damaged")

        store.revalidate()

        assertTrue(store.list("clock.owl").isEmpty())
        assertNull(store.latestUsable("clock.owl"))
    }

    private fun reopened() = SourceRevisions(File(tmp.root, "widget-revisions")) { ++now }

    private fun digest(text: String) = sha256Hex(text.toByteArray())

    @Test
    fun undoAndRedoStepTheFileAcrossARestart() {
        store.record("clock.owl", "one".toByteArray(), "owl 30")
        store.record("clock.owl", "two".toByteArray(), "owl 30")
        store.record("clock.owl", "three".toByteArray(), "owl 30")
        val file = widget("three")

        val back = store.step("clock.owl", file, -1) as SourceRevisions.Step.Moved
        assertEquals("two", file.readText())
        assertEquals(digest("two"), back.revision.digest)

        val restarted = reopened()
        assertEquals(SourceRevisions.Step.Moved(restarted.list("clock.owl")[0]), restarted.step("clock.owl", file, -1))
        assertEquals("one", file.readText())
        assertEquals(SourceRevisions.Step.None, restarted.step("clock.owl", file, -1))

        val later = reopened()
        assertEquals(digest("two"), (later.step("clock.owl", file, 1) as SourceRevisions.Step.Moved).revision.digest)
        assertEquals(digest("three"), (later.step("clock.owl", file, 1) as SourceRevisions.Step.Moved).revision.digest)
        assertEquals("three", file.readText())
        assertEquals(SourceRevisions.Step.None, later.step("clock.owl", file, 1))
    }

    @Test
    fun aRecompileOfTheUndoneTextMovesTheCursorAndKeepsTheRevisions() {
        store.record("clock.owl", "one".toByteArray(), "owl 30")
        store.record("clock.owl", "two".toByteArray(), "owl 30")
        val file = widget("two")
        store.step("clock.owl", file, -1)

        store.record("clock.owl", "one".toByteArray(), "owl 30")

        assertEquals(listOf(digest("one"), digest("two")), store.list("clock.owl").map { it.digest })
        assertEquals(digest("one"), store.latestUsable("clock.owl")!!.digest)
    }

    @Test
    fun aNewEditAfterAnUndoDropsTheRevisionsThatWereUndone() {
        store.record("clock.owl", "one".toByteArray(), "owl 30")
        store.record("clock.owl", "two".toByteArray(), "owl 30")
        store.record("clock.owl", "three".toByteArray(), "owl 30")
        val file = widget("three")
        store.step("clock.owl", file, -1)
        file.writeText("four")

        store.record("clock.owl", "four".toByteArray(), "owl 30")

        assertEquals(listOf(digest("one"), digest("two"), digest("four")), store.list("clock.owl").map { it.digest })
        assertEquals(SourceRevisions.Step.None, store.step("clock.owl", file, 1))
        assertNull(store.read("clock.owl", SourceRevisions.Revision(digest("three"), "owl 30", 0, false)))
    }

    @Test
    fun anUndoRefusesAFileThatIsNotTheRevisionAtTheCursorAcrossARestart() {
        store.record("clock.owl", "one".toByteArray(), "owl 30")
        store.record("clock.owl", "two".toByteArray(), "owl 30")
        val file = widget("two")
        store.step("clock.owl", file, -1)
        file.writeText("edited by an agent while the app was closed")

        assertEquals(SourceRevisions.Step.Changed, reopened().step("clock.owl", file, 1))
        assertEquals("edited by an agent while the app was closed", file.readText())

        file.delete()
        assertEquals(SourceRevisions.Step.Changed, reopened().step("clock.owl", file, 1))
        assertFalse(file.exists())
    }

    @Test
    fun anUndoWhoseRevisionContentIsGoneLeavesTheFileAlone() {
        store.record("clock.owl", "one".toByteArray(), "owl 30")
        store.record("clock.owl", "two".toByteArray(), "owl 30")
        File(File(tmp.root, "widget-revisions/clock.owl"), "${digest("one")}.owl").delete()
        val file = widget("two")

        assertEquals(SourceRevisions.Step.Unavailable, store.step("clock.owl", file, -1))
        assertEquals("two", file.readText())
    }

    @Test
    fun aRestoredSourceCanBeRedoneBackToTheTextItReplaced() {
        store.record("clock.owl", "good".toByteArray(), "owl 30")
        val good = store.latestUsable("clock.owl")!!
        val broken = widget("broken")

        store.restore("clock.owl", broken, good, digest("broken"), "owl 30")
        assertEquals("good", broken.readText())

        assertEquals(SourceRevisions.Step.Moved(store.list("clock.owl")[1]), reopened().step("clock.owl", broken, 1))
        assertEquals("broken", broken.readText())
    }

    @Test
    fun aVersionOneIndexOpensWithItsNewestRevisionAsTheCursor() {
        val dir = File(tmp.root, "widget-revisions/clock.owl").apply { mkdirs() }
        File(dir, "${digest("one")}.owl").writeText("one")
        File(dir, "${digest("two")}.owl").writeText("two")
        val entry = { text: String -> "{\"digest\":\"${digest(text)}\",\"compiler\":\"owl 30\",\"at\":1,\"draft\":false}" }
        File(dir, "index.json").writeText("{\"v\":1,\"data\":[${entry("one")},${entry("two")}]}")
        val file = widget("two")

        assertEquals(digest("two"), store.latestUsable("clock.owl")!!.digest)
        assertEquals(digest("one"), (store.step("clock.owl", file, -1) as SourceRevisions.Step.Moved).revision.digest)
        assertEquals("one", file.readText())
        assertEquals(2, reopened().list("clock.owl").size)
        assertEquals(SourceRevisions.VERSION, JSONObject(File(dir, "index.json").readText()).getInt("v"))
    }
}
