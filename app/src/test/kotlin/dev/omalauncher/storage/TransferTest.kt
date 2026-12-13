package dev.omalauncher.storage

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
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
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

class TransferTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var transfer: Transfer

    @Before fun setUp() {
        transfer = Transfer(TransferJournal(tmp.newFolder("journal")))
    }

    private fun run(
        source: Side,
        paths: List<String>,
        dest: Side,
        dir: String,
        move: Boolean = false,
        conflict: Conflict = Conflict.RENAME,
    ): Report = runBlocking { transfer.run(source, paths.map(::Pick), dest, dir, move, conflict).toList().last().report!! }

    private fun names(dir: File) = dir.list().orEmpty().toSet()

    @Test fun aCopyIsByteForByteWithItsModeAndTime() {
        val src = tmp.newFile("a.sh").apply { writeText("payload"); setLastModified(1_600_000_000_000L) }
        if (posixSupported()) Files.setPosixFilePermissions(src.toPath(), PosixFilePermissions.fromString("rwxr-x---"))
        val out = tmp.newFolder("out")
        val report = run(LocalSide, listOf(src.path), LocalSide, out.path)
        val copy = File(out, "a.sh")
        assertEquals("payload", copy.readText())
        assertEquals(src.lastModified(), copy.lastModified())
        if (posixSupported()) assertEquals(PosixFilePermissions.fromString("rwxr-x---"), Files.getPosixFilePermissions(copy.toPath()))
        assertEquals(1, report.copied)
        assertTrue(src.exists())
        assertEquals(setOf("a.sh"), names(out))
    }

    @Test fun thePlanListsEveryItemBeforeAnythingIsWritten() {
        val src = tmp.newFolder("src", "dir")
        File(src, "one.txt").writeText("1")
        File(src, "sub").mkdir()
        File(src, "sub/two.txt").writeText("2")
        val phone = FakeSide()
        phone.dir("Pictures/out")
        val plan = transfer.plan(LocalSide, listOf(Pick(src.path)), phone, "Pictures/out", move = true, conflict = Conflict.RENAME)
        assertEquals(listOf(Action.MKDIR, Action.COPY, Action.MKDIR, Action.COPY, Action.RMDIR, Action.RMDIR), plan.items.map { it.action })
        assertEquals(null, phone.entry("Pictures/out/dir"))
        assertTrue(File(src, "one.txt").exists())
    }

    @Test fun aSameVolumeMoveIsOneRenameAndLeavesNoTemp() {
        val src = tmp.newFile("a.txt").apply { writeText("x") }
        val out = tmp.newFolder("out")
        val plan = transfer.plan(LocalSide, listOf(Pick(src.path)), LocalSide, out.path, move = true, conflict = Conflict.RENAME)
        assertEquals(listOf(Action.MOVE), plan.items.map { it.action })
        run(LocalSide, listOf(src.path), LocalSide, out.path, move = true)
        assertFalse(src.exists())
        assertEquals("x", File(out, "a.txt").readText())
        assertEquals(setOf("a.txt"), names(out))
    }

    @Test fun aMoveIntoAFolderLeavesNoEmptyShellOfTheSource() {
        val src = tmp.newFolder("src", "album")
        File(src, "a.txt").writeText("a")
        File(src, "b").mkdir()
        File(src, "b/c.txt").writeText("c")
        val phone = FakeSide()
        phone.dir("Pictures/out")
        run(LocalSide, listOf(src.path), phone, "Pictures/out", move = true)
        assertFalse(src.exists())
        assertEquals("a", phone.bytesOf("Pictures/out/album/a.txt"))
        assertEquals("c", phone.bytesOf("Pictures/out/album/b/c.txt"))
    }

    @Test fun aPhoneSourceCopiesIntoAFolderAndStaysAsItWas() {
        val phone = FakeSide()
        phone.file("Pictures/a.jpg", "jpeg")
        val out = tmp.newFolder("out")
        val report = run(phone, listOf("Pictures/a.jpg"), LocalSide, out.path)
        assertEquals("jpeg", File(out, "a.jpg").readText())
        assertEquals("jpeg", phone.bytesOf("Pictures/a.jpg"))
        assertEquals(1, report.copied)
    }

    @Test fun renameKeepsBothWithACopyName() {
        val src = tmp.newFile("a.txt").apply { writeText("new") }
        val out = tmp.newFolder("out")
        File(out, "a.txt").writeText("old")
        run(LocalSide, listOf(src.path), LocalSide, out.path)
        assertEquals("new", File(out, "a (copy).txt").readText())
        assertEquals("old", File(out, "a.txt").readText())
    }

    @Test fun copyNamesAvoidEachOther() {
        assertEquals("a.txt", copyName("a.txt") { it == "b.txt" })
        assertEquals("a (copy).txt", copyName("a.txt") { it == "a.txt" })
        assertEquals("a (copy 2).txt", copyName("a.txt") { it == "a.txt" || it == "a (copy).txt" })
        assertEquals("noext (copy)", copyName("noext") { it == "noext" })
        assertEquals(".hidden (copy)", copyName(".hidden") { it == ".hidden" })
    }

    @Test fun skipLeavesBothAsTheyWere() {
        val src = tmp.newFile("a.txt").apply { writeText("new") }
        val out = tmp.newFolder("out")
        File(out, "a.txt").writeText("old")
        val report = run(LocalSide, listOf(src.path), LocalSide, out.path, move = true, conflict = Conflict.SKIP)
        assertEquals(listOf("a.txt"), report.skipped)
        assertEquals("new", src.readText())
        assertEquals("old", File(out, "a.txt").readText())
    }

    @Test fun failRefusesBeforeAnythingIsWritten() {
        val a = tmp.newFile("a.txt").apply { writeText("a") }
        val b = tmp.newFile("b.txt").apply { writeText("b") }
        val out = tmp.newFolder("out")
        File(out, "b.txt").writeText("old")
        val failed = runCatching { run(LocalSide, listOf(a.path, b.path), LocalSide, out.path, conflict = Conflict.FAIL) }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertEquals(setOf("b.txt"), names(out))
        assertEquals("old", File(out, "b.txt").readText())
    }

    @Test fun replaceOverAFileIsAtomicWhereTheSideCan() {
        val src = tmp.newFile("a.txt").apply { writeText("new") }
        val out = tmp.newFolder("out")
        File(out, "a.txt").writeText("old")
        run(LocalSide, listOf(src.path), LocalSide, out.path, conflict = Conflict.REPLACE)
        assertEquals("new", File(out, "a.txt").readText())
        assertEquals(setOf("a.txt"), names(out))
    }

    @Test fun aPhoneReplaceKeepsTheOldFileUntilTheNewOneIsComplete() {
        val src = tmp.newFile("a.txt").apply { writeText("new") }
        val phone = FakeSide()
        phone.dir("Pictures/out")
        phone.file("Pictures/out/a.txt", "old")
        phone.failWrites = true
        assertTrue(runCatching { run(LocalSide, listOf(src.path), phone, "Pictures/out", conflict = Conflict.REPLACE) }.isFailure)
        assertEquals("old", phone.bytesOf("Pictures/out/a.txt"))
        assertEquals(setOf("a.txt"), phone.names("Pictures/out"))
        phone.failWrites = false
        run(LocalSide, listOf(src.path), phone, "Pictures/out", move = true, conflict = Conflict.REPLACE)
        assertEquals("new", phone.bytesOf("Pictures/out/a.txt"))
        assertEquals(setOf("a.txt"), phone.names("Pictures/out"))
        assertFalse(src.exists())
    }

    @Test fun aDamagedCopyIsDiscardedAndTheSourceKept() {
        val src = tmp.newFile("a.txt").apply { writeText("payload") }
        val phone = FakeSide()
        phone.dir("Pictures/out")
        phone.corruptWrites = true
        val report = run(LocalSide, listOf(src.path), phone, "Pictures/out", move = true)
        assertEquals(listOf(Kept("a.txt", Why.CHANGED, src.path)), report.kept)
        assertEquals("payload", src.readText())
        assertEquals(emptySet<String>(), phone.names("Pictures/out"))
    }

    @Test fun aSourceThatChangesWhileItIsCopiedIsKept() {
        val phone = FakeSide()
        phone.dir("Pictures/src")
        phone.file("Pictures/src/a.bin", "data")
        phone.onFirstRead = { path -> phone.touch(path) }
        val out = tmp.newFolder("out")
        val report = run(phone, listOf("Pictures/src/a.bin"), LocalSide, out.path, move = true)
        assertEquals(listOf(Kept("a.bin", Why.CHANGED, "Pictures/src/a.bin")), report.kept)
        assertEquals("data", phone.bytesOf("Pictures/src/a.bin"))
        assertEquals(emptySet<String>(), names(out))
    }

    @Test fun linksCopyAsLinksAndStayWhenThePhoneCannotHoldThem() {
        val dir = tmp.newFolder("dir")
        assumeTrue(symlinksAllowed(dir))
        File(dir, "f.txt").writeText("f")
        Files.createSymbolicLink(File(dir, "l").toPath(), File("f.txt").toPath())
        val out = tmp.newFolder("out")
        run(LocalSide, listOf(dir.path), LocalSide, out.path)
        assertEquals("f.txt", Files.readSymbolicLink(File(out, "dir/l").toPath()).toString())

        val phone = FakeSide()
        phone.dir("Pictures/in")
        val report = run(LocalSide, listOf(dir.path), phone, "Pictures/in", move = true)
        assertEquals(listOf(Kept("l", Why.CANT_CARRY, File(dir, "l").path)), report.kept)
        assertEquals("f", phone.bytesOf("Pictures/in/dir/f.txt"))
        assertTrue(Files.isSymbolicLink(File(dir, "l").toPath()))
        assertTrue(dir.exists())
        assertFalse(File(dir, "f.txt").exists())
    }

    @Test fun aPipeIsKeptOnAMove() {
        val dir = tmp.newFolder("dir")
        val pipe = File(dir, "p")
        val made = runCatching { ProcessBuilder("mkfifo", pipe.path).start().waitFor() }.getOrNull()
        assumeTrue(made == 0 && Files.exists(pipe.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
        val phone = FakeSide()
        phone.dir("Pictures/in")
        val report = run(LocalSide, listOf(pipe.path), phone, "Pictures/in", move = true)
        assertEquals(listOf(Kept("p", Why.CANT_CARRY, pipe.path)), report.kept)
        assertTrue(Files.exists(pipe.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS))
    }

    @Test fun aFolderIsNotCopiedIntoItself() {
        val dir = tmp.newFolder("a")
        File(dir, "b").mkdir()
        val failed = runCatching { transfer.plan(LocalSide, listOf(Pick(dir.path)), LocalSide, File(dir, "b").path, move = false, conflict = Conflict.RENAME) }
        assertTrue(failed.exceptionOrNull()?.message.orEmpty().contains("inside itself"))
    }

    @Test fun cancelDeletesWhatWasStaged() {
        val src = tmp.newFile("big.bin").apply { writeBytes(ByteArray(3 shl 20) { it.toByte() }) }
        val phone = FakeSide()
        phone.dir("Pictures/out")
        runBlocking {
            val job =
                launch {
                    transfer.run(LocalSide, listOf(Pick(src.path)), phone, "Pictures/out", move = true, conflict = Conflict.RENAME).collect { p ->
                        if (p.bytesDone > 0) throw CancellationException("stop")
                    }
                }
            job.join()
        }
        assertEquals(emptySet<String>(), phone.names("Pictures/out"))
        assertEquals(3 shl 20, src.length().toInt())
    }

    @Test fun aMovedFolderTakesACopyNameWhereThePhoneHasOne() {
        val src = tmp.newFolder("src", "x")
        File(src, "f.txt").writeText("f")
        val phone = FakeSide()
        phone.dir("Pictures/out")
        phone.dir("Pictures/out/x")
        val report = run(LocalSide, listOf(src.path), phone, "Pictures/out", move = true)
        assertEquals("f", phone.bytesOf("Pictures/out/x (copy)/f.txt"))
        assertEquals(1, report.copied)
        assertNull(phone.entry("Pictures/out/x/f.txt"))
        assertFalse(src.exists())
    }
}
