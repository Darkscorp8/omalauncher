package dev.omalauncher.storage

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.collect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

class TransferJournalTest {
    @get:Rule val tmp = TemporaryFolder()

    private val payload = "abcdefgh".repeat(20_000)
    private val old = "old"

    private enum class Where { LOCAL, PHONE }

    private inner class Fixture(
        root: File,
        val source: Where,
        val dest: Where,
        val existing: Boolean,
    ) {
        val phone = FakeSide()
        val srcDir = if (source == Where.LOCAL) File(root, "s").apply { mkdirs() }.path else "Pictures/s"
        val dstDir = if (dest == Where.LOCAL) File(root, "d").apply { mkdirs() }.path else "Pictures/d"
        val srcPath = "$srcDir/f.bin"
        val dstPath = "$dstDir/f.bin"
        val sourceSide = side(source)
        val destSide = side(dest)

        init {
            if (source == Where.PHONE) phone.dir("Pictures/s")
            if (dest == Where.PHONE) phone.dir("Pictures/d")
            put(source, srcPath, payload)
            if (existing) put(dest, dstPath, old)
        }

        private fun side(w: Where): Side = if (w == Where.LOCAL) LocalSide else phone

        private fun put(
            w: Where,
            path: String,
            text: String,
        ) {
            if (w == Where.LOCAL) File(path).writeText(text) else phone.file(path, text)
        }
    }

    private fun read(
        side: Side,
        path: String,
    ): String? = side.entry(path)?.let { side.open(path).use { input -> input.readBytes().toString(Charsets.UTF_8) } }

    private fun names(
        side: Side,
        dir: String,
    ): Set<String> = side.children(dir).map { it.name }.toSet()

    private fun assertWhole(
        fx: Fixture,
        move: Boolean,
    ) {
        val src = read(fx.sourceSide, fx.srcPath)
        val dst = read(fx.destSide, fx.dstPath)
        assertTrue("leftovers in the source folder: ${names(fx.sourceSide, fx.srcDir)}", names(fx.sourceSide, fx.srcDir).all { it == "f.bin" })
        assertTrue("leftovers in the destination: ${names(fx.destSide, fx.dstDir)}", names(fx.destSide, fx.dstDir).all { it == "f.bin" })
        if (move) {
            val kept = src == payload && dst == (if (fx.existing) old else null)
            val moved = src == null && dst == payload
            assertTrue("source $src target $dst", kept || moved)
        } else {
            assertEquals(payload, src)
            assertTrue("target $dst", dst == null || dst == payload || (fx.existing && dst == old))
        }
    }

    private fun transferWith(
        fx: Fixture,
        journal: TransferJournal,
        killer: Killer?,
        move: Boolean,
    ) = runBlocking {
        val source = killer?.let { KillingSide(fx.sourceSide, it) } ?: fx.sourceSide
        val dest = killer?.let { KillingSide(fx.destSide, it) } ?: fx.destSide
        val conflict = if (fx.existing) Conflict.REPLACE else Conflict.RENAME
        Transfer(journal).run(source, listOf(Pick(fx.srcPath)), dest, fx.dstDir, move, conflict).collect {}
    }

    private fun aTransferKilledAt(
        source: Where,
        dest: Where,
        move: Boolean,
        existing: Boolean,
    ) {
        for (before in listOf(true, false)) {
            var at = 1
            while (true) {
                val root = tmp.newFolder()
                val fx = Fixture(root, source, dest, existing)
                val journal = TransferJournal(File(root, "transfers").apply { mkdirs() })
                val killer = Killer(at, before)
                val failure = runCatching { transferWith(fx, journal, killer, move) }.exceptionOrNull()
                if (failure != null && failure !is Kill) throw failure
                if (failure == null) {
                    assertWhole(fx, move)
                    break
                }
                val messages = runBlocking { Transfer(journal).reconcile(listOf(LocalSide, fx.phone)) }
                assertEquals("kill at $at (before $before) left messages: $messages", emptyList<String>(), messages)
                assertWhole(fx, move)
                assertTrue("journal left after kill at $at", journal.entries().isEmpty())
                at++
            }
        }
    }

    @Test fun aCopyKilledAtAnyStepIsReconciledWhole() {
        aTransferKilledAt(Where.LOCAL, Where.LOCAL, move = false, existing = false)
    }

    @Test fun aSameVolumeMoveKilledAtAnyStepIsReconciledWhole() {
        aTransferKilledAt(Where.LOCAL, Where.LOCAL, move = true, existing = false)
    }

    @Test fun aMoveToThePhoneKilledAtAnyStepIsReconciledWhole() {
        aTransferKilledAt(Where.LOCAL, Where.PHONE, move = true, existing = false)
    }

    @Test fun aCopyToThePhoneKilledAtAnyStepIsReconciledWhole() {
        aTransferKilledAt(Where.LOCAL, Where.PHONE, move = false, existing = false)
    }

    @Test fun aMoveFromThePhoneKilledAtAnyStepIsReconciledWhole() {
        aTransferKilledAt(Where.PHONE, Where.LOCAL, move = true, existing = false)
    }

    @Test fun aMoveBetweenPhoneFoldersKilledAtAnyStepIsReconciledWhole() {
        aTransferKilledAt(Where.PHONE, Where.PHONE, move = true, existing = false)
    }

    @Test fun aPhoneReplaceKilledAtAnyStepIsReconciledWhole() {
        aTransferKilledAt(Where.LOCAL, Where.PHONE, move = true, existing = true)
    }

    @Test fun aLocalReplaceKilledAtAnyStepIsReconciledWhole() {
        aTransferKilledAt(Where.LOCAL, Where.LOCAL, move = true, existing = true)
    }

    private fun record(
        source: Entry,
        step: Step,
        staged: String? = null,
        target: String,
        move: Boolean = true,
        fast: Boolean = false,
        backup: Entry? = null,
        digest: String? = null,
    ) = Record(
        move = move,
        fast = fast,
        step = step,
        sourceSide = "local",
        source = source,
        targetSide = "local",
        target = target,
        staged = staged,
        backup = backup,
        digest = digest,
    )

    private fun journalIn(root: File) = TransferJournal(File(root, "transfers").apply { mkdirs() })

    @Test fun aStagedLeftoverWhoseSourceIsIntactIsRemoved() {
        val root = tmp.newFolder()
        val src = File(root, "a.txt").apply { writeText("data") }
        val staged = File(root, ".a.txt.x.part").apply { writeText("da") }
        val journal = journalIn(root)
        journal.write("one", record(LocalSide.entry(src.path)!!, Step.STAGED, staged = staged.path, target = File(root, "a (copy).txt").path))
        assertEquals(emptyList<String>(), runBlocking { Transfer(journal).reconcile(listOf(LocalSide)) })
        assertFalse(staged.exists())
        assertEquals("data", src.readText())
        assertTrue(journal.entries().isEmpty())
    }

    @Test fun aStagedLeftoverWhoseSourceChangedIsKept() {
        val root = tmp.newFolder()
        val src = File(root, "a.txt").apply { writeText("data") }
        val staged = File(root, ".a.txt.x.part").apply { writeText("da") }
        val journal = journalIn(root)
        val seen = LocalSide.entry(src.path)!!
        src.setLastModified(seen.modified + 5_000)
        journal.write("one", record(seen, Step.STAGED, staged = staged.path, target = File(root, "b.txt").path))
        val messages = runBlocking { Transfer(journal).reconcile(listOf(LocalSide)) }
        assertEquals(1, messages.size)
        assertTrue(staged.exists())
        assertEquals("data", src.readText())
    }

    @Test fun aPublishThatLandedIsFinishedForAMove() {
        val root = tmp.newFolder()
        val src = File(root, "a.txt").apply { writeText(payload) }
        val target = File(root, "b.txt").apply { writeText(payload) }
        val digest = runBlocking { streamDigest(payload.byteInputStream(), OutputStream.nullOutputStream()).second }
        val journal = journalIn(root)
        journal.write("one", record(LocalSide.entry(src.path)!!, Step.PUBLISHING, staged = File(root, ".a.part").path, target = target.path, digest = digest))
        assertEquals(emptyList<String>(), runBlocking { Transfer(journal).reconcile(listOf(LocalSide)) })
        assertFalse(src.exists())
        assertEquals(payload, target.readText())
    }

    @Test fun aPublishThatDidNotLandLeavesTheSourceAndNoTemp() {
        val root = tmp.newFolder()
        val src = File(root, "a.txt").apply { writeText(payload) }
        val staged = File(root, ".a.part").apply { writeText(payload) }
        val journal = journalIn(root)
        journal.write("one", record(LocalSide.entry(src.path)!!, Step.PUBLISHING, staged = staged.path, target = File(root, "b.txt").path, digest = "x"))
        assertEquals(emptyList<String>(), runBlocking { Transfer(journal).reconcile(listOf(LocalSide)) })
        assertFalse(staged.exists())
        assertEquals(payload, src.readText())
        assertEquals(setOf("a.txt", "transfers"), root.list()!!.toSet())
    }

    @Test fun aMoveKilledBetweenLinkAndUnlinkIsFinished() {
        val root = tmp.newFolder()
        val src = File(root, "a.txt").apply { writeText(payload) }
        val target = File(root, "b.txt")
        Files.createLink(target.toPath(), src.toPath())
        val journal = journalIn(root)
        journal.write("one", record(LocalSide.entry(src.path)!!, Step.PUBLISHING, target = target.path, fast = true))
        assertEquals(emptyList<String>(), runBlocking { Transfer(journal).reconcile(listOf(LocalSide)) })
        assertFalse(src.exists())
        assertEquals(payload, target.readText())
    }

    @Test fun aPhoneReplaceCutBeforeItsPublishGivesBackTheOldFile() {
        val phone = FakeSide()
        phone.dir("Pictures/d")
        phone.file("Pictures/d/.a.txt.x.old", "old")
        phone.file("Pictures/d/.a.txt.y.part", "new")
        val root = tmp.newFolder()
        val src = File(root, "a.txt").apply { writeText("new") }
        val journal = journalIn(root)
        val backup = Entry("Pictures/d/.a.txt.x.old", ".a.txt.x.old", Entry.Kind.FILE, 3, 0)
        journal.write(
            "one",
            Record(
                move = true,
                fast = false,
                step = Step.PUBLISHING,
                sourceSide = "local",
                source = LocalSide.entry(src.path)!!,
                targetSide = "phone",
                target = "Pictures/d/a.txt",
                staged = "Pictures/d/.a.txt.y.part",
                backup = backup,
                digest = "x",
            ),
        )
        assertEquals(emptyList<String>(), runBlocking { Transfer(journal).reconcile(listOf(LocalSide, phone)) })
        assertEquals("old", phone.bytesOf("Pictures/d/a.txt"))
        assertEquals(setOf("a.txt"), phone.names("Pictures/d"))
        assertEquals("new", src.readText())
    }

    @Test fun aTargetThatIsNotTheCopyIsKeptWithAMessage() {
        val root = tmp.newFolder()
        val src = File(root, "a.txt").apply { writeText(payload) }
        val target = File(root, "b.txt").apply { writeText("someone else's") }
        val digest = runBlocking { streamDigest(payload.byteInputStream(), OutputStream.nullOutputStream()).second }
        val journal = journalIn(root)
        journal.write("one", record(LocalSide.entry(src.path)!!, Step.PUBLISHED, target = target.path, digest = digest))
        val messages = runBlocking { Transfer(journal).reconcile(listOf(LocalSide)) }
        assertEquals(1, messages.size)
        assertEquals("someone else's", target.readText())
        assertEquals(payload, src.readText())
        assertTrue(journal.entries().isEmpty())
    }
}
