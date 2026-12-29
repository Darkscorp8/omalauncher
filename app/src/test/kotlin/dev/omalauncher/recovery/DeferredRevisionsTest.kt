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
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DeferredRevisionsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dir get() = File(tmp.root, "widget-revisions")

    private fun store() = SourceRevisions(dir)

    private fun digest(text: String) = sha256Hex(text.toByteArray())

    private fun blob(name: String, text: String) = File(File(dir, name), "${digest(text)}.owl")

    private fun index(name: String) = File(File(dir, name), "index.json")

    private fun widget(text: String) = File(tmp.root, "clock.owl").also { it.writeText(text) }

    private fun SourceRevisions.add(name: String, vararg values: String) {
        values.forEach { record(name, it.toByteArray(), "owl test") }
    }

    @Test
    fun unchangedStartupRecordDoesNotValidateOlderOrOtherWidgetHistories() {
        val first = store()
        first.add("clock", "one", "two", "three")
        first.add("other", "old", "new")
        blob("clock", "one").writeText("damaged")
        blob("other", "old").writeText("damaged")
        val clockIndex = index("clock").readText()
        val otherIndex = index("other").readText()

        val restarted = store()
        restarted.add("clock", "three")
        assertEquals(clockIndex, index("clock").readText())
        assertEquals(otherIndex, index("other").readText())
        assertTrue(blob("clock", "one").exists())
        assertTrue(blob("other", "old").exists())
        assertEquals(digest("three"), restarted.latestUsable("clock")!!.digest)
        assertEquals(clockIndex, index("clock").readText())

        assertEquals(listOf(digest("two"), digest("three")), restarted.list("clock").map { it.digest })
        assertFalse(blob("clock", "one").exists())
        assertEquals(otherIndex, index("other").readText())
        assertTrue(blob("other", "old").exists())
    }

    @Test
    fun safeModeSelectsVerifiedPriorRevisionWithoutStartingWidgetEngine() {
        val first = store()
        first.add("clock", "one", "two", "three")
        blob("clock", "three").delete()
        blob("clock", "two").writeText("damaged")
        val reopened = store()
        val last = reopened.latestUsable("clock")!!
        assertEquals(digest("one"), last.digest)
        assertEquals(0, JSONObject(index("clock").readText()).getJSONObject("data").getInt("cursor"))

        val file = widget("broken")
        assertEquals(SourceRevisions.Restore.Done(digest("broken")), reopened.restore("clock", file, last, digest("broken"), "owl test"))
        assertEquals("one", file.readText())
        assertEquals(digest("one"), reopened.latestUsable("clock")!!.digest)
        assertTrue(reopened.list("clock").any { it.draft && it.digest == digest("broken") })
    }

    @Test
    fun recordRepairsDamagedCurrentArchiveAndValidatesBeforeApplyingRetention() {
        val first = store()
        first.add("clock", "one", "two", "three")
        blob("clock", "three").writeText("damaged")
        val reopened = store()
        reopened.record("clock", "three".toByteArray(), "repaired compiler")
        assertEquals("three", blob("clock", "three").readText())
        assertEquals("repaired compiler", reopened.latestUsable("clock")!!.compiler)
        assertEquals(listOf(digest("one"), digest("two"), digest("three")), reopened.list("clock").map { it.digest })

        val name = "bounded"
        repeat(SourceRevisions.KEEP) { reopened.add(name, "v$it") }
        blob(name, "v1").writeText("damaged")
        store().add(name, "new")
        assertEquals((listOf("v0") + (2 until SourceRevisions.KEEP).map { "v$it" } + "new").map(::digest), reopened.list(name).map { it.digest })
    }

    @Test
    fun corruptedSelectedUndoRefusesWithoutSkippingToAnOlderRevision() {
        val first = store()
        first.add("clock", "one", "two", "three")
        blob("clock", "two").writeText("corrupt!")
        val before = index("clock").readText()
        val live = widget("three")
        assertEquals(SourceRevisions.Step.Unavailable, store().step("clock", live, -1))
        assertEquals("three", live.readText())
        assertEquals(before, index("clock").readText())

        val reopened = store()
        assertEquals(listOf(digest("one"), digest("three")), reopened.list("clock").map { it.digest })
        assertEquals(SourceRevisions.Step.Moved(reopened.list("clock")[0]), reopened.step("clock", live, -1))
        assertEquals("one", live.readText())
        assertEquals(SourceRevisions.Step.Moved(reopened.list("clock")[1]), reopened.step("clock", live, 1))
        assertEquals("three", live.readText())
    }

    @Test
    fun successfulUndoRemapsCursorWhenAnUnrelatedEntryWasCorrupted() {
        val first = store()
        first.add("clock", "one", "two", "three", "four")
        blob("clock", "one").delete()
        val live = widget("four")
        assertEquals(digest("three"), (store().step("clock", live, -1) as SourceRevisions.Step.Moved).revision.digest)
        assertEquals("three", live.readText())
        val reopened = store()
        assertEquals(listOf(digest("two"), digest("three"), digest("four")), reopened.list("clock").map { it.digest })
        assertEquals(1, JSONObject(index("clock").readText()).getJSONObject("data").getInt("cursor"))
        assertEquals(digest("four"), (reopened.step("clock", live, 1) as SourceRevisions.Step.Moved).revision.digest)
        assertEquals("four", live.readText())
    }

    @Test
    fun unreadableOlderContentDoesNotGetDeletedAsCorruption() {
        val first = store()
        first.add("clock", "one", "two")
        val old = blob("clock", "one")
        assertTrue(old.delete())
        Files.createSymbolicLink(old.toPath(), old.toPath().fileName)
        val indexText = index("clock").readText()
        val reopened = store()
        assertEquals(digest("two"), reopened.latestUsable("clock")!!.digest)
        assertNull(reopened.read("clock", first.list("clock")[0]))
        assertEquals(listOf(digest("one"), digest("two")), reopened.list("clock").map { it.digest })
        assertEquals(indexText, index("clock").readText())
        assertTrue(Files.isSymbolicLink(old.toPath()))
        assertTrue(Files.deleteIfExists(old.toPath()))
        old.writeText("one")
        assertEquals("one", String(reopened.read("clock", reopened.list("clock")[0])!!))
    }

    @Test
    fun rejectedRestoreDoesNotInsertDraftWhenTheSelectedRevisionWouldBeEvicted() {
        val first = store()
        repeat(SourceRevisions.KEEP) { first.add("clock", "v$it") }
        val oldest = first.list("clock").first()
        val before = index("clock").readText()
        val live = widget("broken")
        assertEquals(SourceRevisions.Restore.Unavailable, store().restore("clock", live, oldest, digest("broken"), "owl test"))
        assertEquals("broken", live.readText())
        assertEquals(before, index("clock").readText())
        assertFalse(blob("clock", "broken").exists())
    }

    @Test
    fun concurrentRecordAndInspectionKeepTheLastTenIntact() {
        val shared = store()
        shared.add("clock", "initial")
        val begin = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val writer = executor.submit {
                begin.await()
                repeat(25) { shared.add("clock", "v$it") }
            }
            val reader = executor.submit {
                begin.await()
                repeat(25) {
                    val latest = shared.latestUsable("clock")!!
                    shared.read("clock", latest)?.let { bytes -> assertEquals(latest.digest, sha256Hex(bytes)) }
                    assertTrue(shared.list("clock").size <= SourceRevisions.KEEP)
                }
            }
            begin.countDown()
            writer.get(20, TimeUnit.SECONDS)
            reader.get(20, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
        val reopened = store()
        assertEquals((15..24).map { digest("v$it") }, reopened.list("clock").map { it.digest })
        assertEquals(digest("v24"), reopened.latestUsable("clock")!!.digest)
    }

    @Test
    fun malformedDigestCannotBeReadOrBecomeLatest() {
        val first = store()
        first.add("clock", "one")
        val file = index("clock")
        val document = JSONObject(file.readText())
        val data = document.getJSONObject("data")
        data.getJSONArray("entries").put(JSONObject().put("digest", "not-a-digest").put("compiler", "x").put("at", 1).put("draft", false))
        data.put("cursor", 1)
        file.writeText(document.toString())
        assertEquals(digest("one"), store().latestUsable("clock")!!.digest)
        assertEquals(1, store().list("clock").size)
    }
}
