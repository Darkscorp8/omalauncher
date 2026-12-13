package dev.omalauncher.linux

import dev.omalauncher.storage.Conflict
import dev.omalauncher.storage.ConflictCause
import dev.omalauncher.storage.FakeSide
import dev.omalauncher.storage.IncomingFile
import dev.omalauncher.storage.IncomingSide
import dev.omalauncher.storage.LocalSide
import dev.omalauncher.storage.Report
import dev.omalauncher.storage.Side
import dev.omalauncher.storage.Transfer
import dev.omalauncher.storage.TransferConflict
import dev.omalauncher.storage.TransferJournal
import dev.omalauncher.storage.TransferUnsupported
import dev.omalauncher.storage.Why
import dev.omalauncher.storage.symlinksAllowed
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class PhoneCopyTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var transfer: Transfer

    @Before fun setUp() {
        transfer = Transfer(TransferJournal(tmp.newFolder("journal")))
    }

    private fun copy(
        source: Side,
        sources: List<String>,
        dest: Side,
        destPath: String,
        conflict: Conflict = Conflict.FAIL,
        was: Long? = null,
    ): Report =
        runBlocking {
            PhoneCopy.run(transfer, source, sources, dest, destPath, Writing(conflict, was))
        }

    private fun conflictOf(block: () -> Unit): TransferConflict? = runCatching(block).exceptionOrNull() as? TransferConflict

    private fun names(dir: File) = dir.list().orEmpty().toSet()

    private fun fileIn(dir: File, name: String, text: String) = File(dir, name).apply { writeText(text) }

    @Test fun putRefusesAnExistingFileByDefaultAndWritesNothing() {
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "old")
        val src = fileIn(tmp.newFolder("src"), "a.txt", "new")
        val clash = conflictOf { copy(LocalSide, listOf(src.path), phone, "Pictures") }
        assertEquals("a.txt", clash?.name)
        assertEquals(ConflictCause.EXISTS, clash?.reason)
        assertEquals("old", phone.bytesOf("Pictures/a.txt"))
        assertEquals(setOf("a.txt"), phone.names("Pictures"))
    }

    @Test fun getRefusesAnExistingFileByDefaultAndKeepsIt() {
        val out = tmp.newFolder("out")
        fileIn(out, "a.txt", "old")
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "new")
        assertEquals(ConflictCause.EXISTS, conflictOf { copy(phone, listOf("Pictures/a.txt"), LocalSide, out.path) }?.reason)
        assertEquals("old", File(out, "a.txt").readText())
        assertEquals(setOf("a.txt"), names(out))
    }

    @Test fun aClashAnywhereInASetStopsItBeforeAnyWrite() {
        val out = tmp.newFolder("out")
        fileIn(out, "b.txt", "old")
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "a")
        phone.file("Pictures/b.txt", "b")
        assertEquals("b.txt", conflictOf { copy(phone, listOf("Pictures/a.txt", "Pictures/b.txt"), LocalSide, out.path) }?.name)
        assertEquals(setOf("b.txt"), names(out))
        assertEquals("old", File(out, "b.txt").readText())
    }

    @Test fun replaceWritesOverTheFileThroughATempAndLeavesNoTemp() {
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "old")
        val src = fileIn(tmp.newFolder("src"), "a.txt", "new")
        copy(LocalSide, listOf(src.path), phone, "Pictures", conflict = Conflict.REPLACE)
        assertEquals("new", phone.bytesOf("Pictures/a.txt"))
        assertEquals(setOf("a.txt"), phone.names("Pictures"))
    }

    @Test fun aConditionIsRefusedBeforeWritingWhereTheDestinationCannotCheckIt() {
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "old")
        val now = phone.entry("Pictures/a.txt")!!.modified / 1000
        val src = fileIn(tmp.newFolder("src"), "a.txt", "new")
        for (was in listOf(now, now + 1)) {
            val refused = runCatching { copy(LocalSide, listOf(src.path), phone, "Pictures", Conflict.REPLACE, was) }.exceptionOrNull()
            assertTrue("was=$was", refused is TransferUnsupported)
        }
        assertEquals("old", phone.bytesOf("Pictures/a.txt"))
        assertEquals(setOf("a.txt"), phone.names("Pictures"))
    }

    @Test fun aConditionReplacesOnlyTheVersionItNamesInLinux() {
        val out = tmp.newFolder("out")
        File(out, "a.txt").apply { writeText("old"); setLastModified(1_700_000_123_000L) }
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "new")
        copy(phone, listOf("Pictures/a.txt"), LocalSide, out.path, Conflict.REPLACE, was = 1_700_000_123L)
        assertEquals("new", File(out, "a.txt").readText())
        assertEquals(setOf("a.txt"), names(out))
    }

    @Test fun aConditionOnAnotherVersionChangesNothing() {
        val out = tmp.newFolder("out")
        File(out, "a.txt").apply { writeText("old"); setLastModified(1_700_000_123_000L) }
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "new")
        assertEquals(ConflictCause.CHANGED, conflictOf { copy(phone, listOf("Pictures/a.txt"), LocalSide, out.path, Conflict.REPLACE, was = 1_700_000_124L) }?.reason)
        assertEquals("old", File(out, "a.txt").readText())
        assertEquals(setOf("a.txt"), names(out))
    }

    @Test fun aConditionNeedsTheFileItNamesToBeThere() {
        val out = tmp.newFolder("out")
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "new")
        assertEquals(ConflictCause.MISSING, conflictOf { copy(phone, listOf("Pictures/a.txt"), LocalSide, out.path, Conflict.REPLACE, was = 1L) }?.reason)
        assertEquals(emptySet<String>(), names(out))
    }

    @Test fun getToANewNameWritesThatName() {
        val out = tmp.newFolder("out")
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "data")
        val report = copy(phone, listOf("Pictures/a.txt"), LocalSide, File(out, "renamed.txt").path)
        assertEquals("data", File(out, "renamed.txt").readText())
        assertEquals(listOf(File(out, "renamed.txt").path), report.written)
    }

    @Test fun aSetCannotGoToANameThatIsNotAFolder() {
        val out = tmp.newFolder("out")
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "a")
        phone.file("Pictures/b.txt", "b")
        val refused = runCatching { copy(phone, listOf("Pictures/a.txt", "Pictures/b.txt"), LocalSide, File(out, "one.txt").path) }.exceptionOrNull()
        assertTrue(refused?.message.orEmpty(), refused?.message?.contains("isn't a folder") == true)
        assertEquals(emptySet<String>(), names(out))
    }

    @Test fun aLinkInsideAFolderIsReportedNotCopied() {
        val dir = tmp.newFolder("dir")
        assumeTrue(symlinksAllowed(dir))
        File(dir, "f.txt").writeText("f")
        Files.createSymbolicLink(File(dir, "l").toPath(), File("f.txt").toPath())
        val phone = FakeSide()
        phone.dir("Pictures/in")
        val report = copy(LocalSide, listOf(dir.path), phone, "Pictures/in")
        assertEquals(listOf(Why.CANT_CARRY), report.kept.map { it.why })
        assertEquals(File(dir, "l").path, report.kept.single().path)
        assertEquals(listOf("Pictures/in/dir"), report.written)
        assertEquals("f", phone.bytesOf("Pictures/in/dir/f.txt"))
    }

    @Test fun aLinkAtTheDestinationIsReplacedAndItsTargetStays() {
        val out = tmp.newFolder("out")
        assumeTrue(symlinksAllowed(out))
        val own = fileIn(tmp.newFolder("own"), "own.xml", "secret")
        Files.createSymbolicLink(File(out, "a.txt").toPath(), own.toPath())
        val phone = FakeSide()
        phone.file("Pictures/a.txt", "new")
        assertEquals(ConflictCause.EXISTS, conflictOf { copy(phone, listOf("Pictures/a.txt"), LocalSide, out.path) }?.reason)
        assertTrue(Files.isSymbolicLink(File(out, "a.txt").toPath()))
        copy(phone, listOf("Pictures/a.txt"), LocalSide, out.path, Conflict.REPLACE)
        assertFalse(Files.isSymbolicLink(File(out, "a.txt").toPath()))
        assertEquals("new", File(out, "a.txt").readText())
        assertEquals("secret", own.readText())
    }

    @Test fun aSharedFileIsSavedBesideWhatIsThereUnderANewName() {
        val out = tmp.newFolder("out")
        fileIn(out, "shared.txt", "older")
        val bytes = "hello".toByteArray()
        val incoming = IncomingSide(listOf(IncomingFile("shared.txt", bytes.size.toLong(), 0) { bytes.inputStream() }))
        val report = runBlocking { transfer.runAndReport(incoming, incoming.picks, LocalSide, out.path, move = false, conflict = Conflict.RENAME) }
        assertEquals(listOf(File(out, "shared (copy).txt").path), report.written)
        assertEquals("hello", File(out, "shared (copy).txt").readText())
        assertEquals("older", File(out, "shared.txt").readText())
    }

    @Test fun theWriteOptionsComeBeforeTheSeparatorAndTheWordsAfterItAreKept() {
        val (replace, words) = Writing.parse(listOf("--replace", "--", "--was", "x"))!!
        assertEquals(Conflict.REPLACE, replace.conflict)
        assertNull(replace.was)
        assertEquals(listOf("--was", "x"), words)
        assertEquals(Conflict.FAIL, Writing.parse(listOf("--", "a"))!!.first.conflict)
        val (was, _) = Writing.parse(listOf("--was=42", "--"))!!
        assertEquals(Conflict.REPLACE, was.conflict)
        assertEquals(42L, was.was)
        assertNull(Writing.parse(listOf("--frob", "--")))
        assertNull(Writing.parse(listOf("--was=soon", "--")))
        assertNull(Writing.parse(listOf("a")))
    }
}
