package dev.omalauncher.recovery

import dev.omalauncher.widgets.lang.sha256Hex
import org.junit.Assert.assertEquals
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
}
