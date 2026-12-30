package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ChangeStagingTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun stagedRun(vararg files: Pair<String, String>): Pair<File, File> {
        val workdir = tmp.newFolder("workspace")
        files.forEach { (name, text) -> File(workdir, name).writeText(text) }
        val runDir = tmp.newFolder("run")
        ChangeStaging.stageWorkspace(runDir, workdir).getOrThrow()
        return runDir to workdir
    }

    private fun stagedCopy(
        runDir: File,
        name: String,
    ) = File(runDir, "staging/work/$name")

    private fun lines(result: FileDiff): List<LineEdit> = (result as FileDiff.Lines).edits

    @Test
    fun aModifiedFileShowsItsChangedLinesAgainstTheLiveOriginal() {
        val (runDir, workdir) = stagedRun("a.txt" to "one\ntwo\n")
        stagedCopy(runDir, "a.txt").writeText("one\nTHREE\n")
        val edits = lines(ChangeStaging.fileDiff(runDir, workdir, "a.txt"))
        assertEquals(listOf("one"), edits.filter { it.kind == LineEditKind.SAME }.map { it.text })
        assertEquals(
            setOf(LineEdit(LineEditKind.REMOVED, "two"), LineEdit(LineEditKind.ADDED, "THREE")),
            edits.filter { it.kind != LineEditKind.SAME }.toSet(),
        )
    }

    @Test
    fun aNewFileIsAllAddedAndADeletedFileIsAllRemoved() {
        val (runDir, workdir) = stagedRun("c.txt" to "gone\nbye\n")
        stagedCopy(runDir, "c.txt").delete()
        File(runDir, "staging/work/b.txt").writeText("x\ny\n")
        assertEquals(
            listOf(LineEdit(LineEditKind.ADDED, "x"), LineEdit(LineEditKind.ADDED, "y")),
            lines(ChangeStaging.fileDiff(runDir, workdir, "b.txt")),
        )
        assertEquals(
            listOf(LineEdit(LineEditKind.REMOVED, "gone"), LineEdit(LineEditKind.REMOVED, "bye")),
            lines(ChangeStaging.fileDiff(runDir, workdir, "c.txt")),
        )
    }

    @Test
    fun aFileChangedSinceTheRunHasNoOriginalToShow() {
        val (runDir, workdir) = stagedRun("a.txt" to "one\n")
        stagedCopy(runDir, "a.txt").writeText("two\n")
        File(workdir, "a.txt").writeText("edited by the user\n")
        assertEquals(DiffUnavailable.CHANGED_SINCE_RUN, (ChangeStaging.fileDiff(runDir, workdir, "a.txt") as FileDiff.Unavailable).reason)
    }

    @Test
    fun binaryAndOversizedFilesShowNoText() {
        val (runDir, workdir) = stagedRun("blob.bin" to "\u0000a", "big.txt" to "line\n".repeat(60_000))
        stagedCopy(runDir, "blob.bin").writeText("\u0000b")
        stagedCopy(runDir, "big.txt").writeText("small\n")
        assertEquals(DiffUnavailable.NOT_TEXT, (ChangeStaging.fileDiff(runDir, workdir, "blob.bin") as FileDiff.Unavailable).reason)
        assertEquals(DiffUnavailable.NOT_TEXT, (ChangeStaging.fileDiff(runDir, workdir, "big.txt") as FileDiff.Unavailable).reason)
    }

    @Test
    fun aDiffTooLongToShowIsRefusedWhileTheCountsStillWork() {
        val (runDir, workdir) = stagedRun("many.txt" to List(600) { "old $it" }.joinToString("\n", postfix = "\n"))
        stagedCopy(runDir, "many.txt").writeText(List(600) { "new $it" }.joinToString("\n", postfix = "\n"))
        assertEquals(DiffUnavailable.TOO_LONG, (ChangeStaging.fileDiff(runDir, workdir, "many.txt") as FileDiff.Unavailable).reason)
        assertEquals(RunChangedFile("many.txt", 600, 600), ChangeStaging.changedFiles(runDir, workdir)!!.single())
    }

    @Test
    fun onlyFilesOfTheStagedChangesCanBeShown() {
        val (runDir, workdir) = stagedRun("a.txt" to "one\n")
        stagedCopy(runDir, "a.txt").writeText("two\n")
        File(workdir, "secret.txt").writeText("not part of the run\n")
        assertEquals(DiffUnavailable.NOT_IN_RUN, (ChangeStaging.fileDiff(runDir, workdir, "secret.txt") as FileDiff.Unavailable).reason)
        assertEquals(DiffUnavailable.NOT_IN_RUN, (ChangeStaging.fileDiff(runDir, workdir, "../a.txt") as FileDiff.Unavailable).reason)
        assertTrue(ChangeStaging.fileDiff(runDir, workdir, "a.txt") is FileDiff.Lines)
    }

    @Test
    fun aFileChangedInTheProjectDuringTheRunHasNoLineCounts() {
        val (runDir, workdir) = stagedRun("a.txt" to "one\n", "b.txt" to "one\n")
        stagedCopy(runDir, "a.txt").writeText("one\ntwo\n")
        stagedCopy(runDir, "b.txt").writeText("one\ntwo\n")
        File(workdir, "a.txt").writeText("x\ny\nz\n")
        assertEquals(
            listOf(RunChangedFile("a.txt", null, null), RunChangedFile("b.txt", 1, 0)),
            ChangeStaging.changedFiles(runDir, workdir),
        )
    }

    @Test
    fun aDiscardedRunShowsNoDiff() {
        val (runDir, workdir) = stagedRun("a.txt" to "one\n")
        stagedCopy(runDir, "a.txt").writeText("two\n")
        ChangeStaging.discard(runDir)
        assertEquals(DiffUnavailable.DISCARDED, (ChangeStaging.fileDiff(runDir, workdir, "a.txt") as FileDiff.Unavailable).reason)
    }

    @Test
    fun stagedManifestKeepsExactHashesAndRevision() {
        val workdir = tmp.newFolder("workspace")
        val runDir = tmp.newFolder("run")
        val files = mapOf(
            "z.txt" to "A line\r\n".toByteArray(),
            "猫.bin" to ByteArray(256) { it.toByte() },
            "empty.txt" to ByteArray(0),
        )
        for ((name, bytes) in files) File(workdir, name).writeBytes(bytes)
        ChangeStaging.stageWorkspace(runDir, workdir).getOrThrow()
        val saved = dev.omalauncher.upgrade.Versioned.readFile(File(runDir, "staging/base.json"), 1)!!
        val hashes = files.mapValues { (_, bytes) ->
            java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        }
        val actual = saved.getJSONObject("files")
        for ((name, hash) in hashes) assertEquals(hash, actual.getString(name))
        val revision = java.security.MessageDigest.getInstance("SHA-256")
        for (name in hashes.keys.sorted()) {
            revision.update(name.toByteArray())
            revision.update(0)
            revision.update(hashes.getValue(name).toByteArray())
            revision.update(0)
        }
        assertEquals(revision.digest().joinToString("") { "%02x".format(it) }.take(12), saved.getString("baseRevision"))
        assertTrue(ChangeStaging.computeDiff(runDir, workdir)!!.changes.isEmpty())
    }
}
