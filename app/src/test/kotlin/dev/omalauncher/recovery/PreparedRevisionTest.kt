package dev.omalauncher.recovery

import dev.omalauncher.widgets.lang.PreparedSourceBytes
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

class PreparedRevisionTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun preparedRecordAndRawRecordProduceIdenticalHistoryFiles() {
        val oldPath = tmp.newFolder("old")
        val newPath = tmp.newFolder("new")
        var oldTick = 0L
        var newTick = 0L
        val a = SourceRevisions(oldPath) { ++oldTick }
        val b = SourceRevisions(newPath) { ++newTick }
        val sourceA = tmp.newFile("a.owl")
        val sourceB = tmp.newFile("b.owl")
        fun compareFiles() {
            val left = oldPath.walkTopDown().filter(File::isFile).map { it.relativeTo(oldPath).invariantSeparatorsPath }.sorted().toList()
            val right = newPath.walkTopDown().filter(File::isFile).map { it.relativeTo(newPath).invariantSeparatorsPath }.sorted().toList()
            assertEquals(left, right)
            for (name in left) assertArrayEquals(File(oldPath, name).readBytes(), File(newPath, name).readBytes())
        }
        fun record(text: String) {
            val raw = text.toByteArray()
            val prepared = PreparedSourceBytes(raw)
            prepared.digest
            a.record("x", raw, "owl 31")
            b.record("x", prepared, "owl 31")
            compareFiles()
        }

        record("first")
        record("first")
        record("second")
        record("third")
        sourceA.writeText("third")
        sourceB.writeText("third")
        assertEquals(a.step("x", sourceA, -1), b.step("x", sourceB, -1))
        record("second")
        compareFiles()

        val latest = a.latestUsable("x")!!.digest
        for (dir in listOf(oldPath, newPath)) File(dir, "x/$latest.owl").writeText("broken")
        record("second")
        for (dir in listOf(oldPath, newPath)) File(dir, "x/$latest.owl").delete()
        record("second")
        repeat(SourceRevisions.KEEP + 3) { record("new-$it") }
        assertEquals(a.list("x"), b.list("x"))
    }

    @Test
    fun preparedSnapshotRemainsTheSourceEvenWhenInputAndCopyAreMutated() {
        val input = "immutable".toByteArray()
        val prepared = PreparedSourceBytes(input)
        val digest = prepared.digest
        input.fill(0)
        prepared.copyBytes().fill(1)
        val store = SourceRevisions(tmp.newFolder("history"))
        store.record("x", prepared, "owl 31")
        store.record("x", prepared, "owl 32")
        val kept = store.latestUsable("x")!!
        assertEquals(digest, kept.digest)
        assertEquals("owl 31", kept.compiler)
        assertArrayEquals("immutable".toByteArray(), store.read("x", kept)!!)
    }
}
