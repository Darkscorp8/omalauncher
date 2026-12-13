package dev.omalauncher.storage

import dev.omalauncher.storage.ConfigTransaction.Edit
import dev.omalauncher.storage.ConfigTransaction.Outcome
import dev.omalauncher.storage.ConfigTransaction.Point
import dev.omalauncher.widgets.lang.sha256Hex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ConfigTransactionTest {
    @get:Rule val tmp = TemporaryFolder()

    private val root by lazy { File(tmp.root, "files").apply { mkdirs() } }
    private val dir get() = File(root, "config-transaction")
    private val layout get() = File(root, "home/layout.toml")
    private val owl get() = File(root, "widgets/a.owl")
    private val record get() = File(root, "widgets/.market.json")

    private class Crash : Error()

    private fun crashAt(
        point: Point,
        nth: Int = 1,
    ): (Point) -> Unit {
        var seen = 0
        return { p -> if (p == point && ++seen == nth) throw Crash() }
    }

    private fun transaction(
        hook: (Point) -> Unit = {},
        free: Long = Long.MAX_VALUE,
    ) = ConfigTransaction(dir, root, { free }, hook)

    private fun write(
        file: File,
        text: String,
    ) {
        file.parentFile.mkdirs()
        file.writeText(text)
    }

    private fun read(file: File): String? = file.takeIf { it.isFile }?.readText()

    private fun digest(file: File): String? = file.takeIf { it.isFile }?.let { sha256Hex(it.readBytes()) }

    private fun edit(
        file: File,
        next: String?,
    ) = Edit(file, digest(file), next?.toByteArray())

    private fun seed() {
        write(layout, "old layout")
        write(record, "old record")
    }

    private fun changes() =
        listOf(
            edit(layout, "new layout"),
            edit(owl, "new owl"),
            edit(record, null),
        )

    private fun noCheck(): (Map<File, ByteArray?>) -> List<String> = { emptyList() }

    private fun assertOld() {
        assertEquals("old layout", read(layout))
        assertNull(read(owl))
        assertEquals("old record", read(record))
    }

    private fun assertNew() {
        assertEquals("new layout", read(layout))
        assertEquals("new owl", read(owl))
        assertNull(read(record))
    }

    private fun recover() = transaction().recover()

    private fun assertNothingStaged() {
        assertFalse(File(dir, "journal.json").exists())
        assertTrue(dir.listFiles().orEmpty().none { it.isDirectory && it.name != "review" })
    }

    @Test
    fun aCommitPublishesEveryFileAndLeavesNothingStaged() {
        seed()
        val outcome = transaction().commit(changes(), noCheck())
        assertEquals(3, (outcome as Outcome.Committed).files)
        assertNew()
        assertEquals(emptyList<String>(), dir.list().orEmpty().toList())
    }

    @Test
    fun aChangedBaseRefusesAndWritesNothing() {
        seed()
        val planned = changes()
        write(layout, "someone else's edit")
        val outcome = transaction().commit(planned, noCheck()) as Outcome.Refused
        assertTrue(outcome.reasons.single().contains("home/layout.toml changed since it was read"))
        assertEquals("someone else's edit", read(layout))
        assertNull(read(owl))
        assertNothingStaged()
    }

    @Test
    fun aFailingCheckLeavesEveryConsumerOnItsLastValidRevision() {
        seed()
        val outcome = transaction().commit(changes()) { files -> listOf("the layout doesn't parse: ${files.size}") } as Outcome.Refused
        assertEquals(listOf("the layout doesn't parse: 3"), outcome.reasons)
        assertOld()
        assertNothingStaged()
    }

    @Test
    fun aChangeThatDoesNotFitTheFreeSpaceIsRefused() {
        seed()
        val outcome = transaction(free = 1024).commit(changes(), noCheck()) as Outcome.Refused
        assertTrue(outcome.reasons.single().startsWith("not enough free space"))
        assertOld()
        assertNothingStaged()
    }

    @Test
    fun aFileOutsideTheLaunchersFilesIsRefused() {
        seed()
        val outside = File(tmp.root, "outside.txt").apply { writeText("x") }
        val outcome = transaction().commit(listOf(Edit(outside, digest(outside), "y".toByteArray())), noCheck()) as Outcome.Refused
        assertTrue(outcome.reasons.single().contains("outside the launcher's files"))
        assertEquals("x", outside.readText())
    }

    @Test
    fun aFileNamedTwiceIsRefused() {
        seed()
        val outcome = transaction().commit(listOf(edit(layout, "a"), edit(layout, "b")), noCheck()) as Outcome.Refused
        assertTrue(outcome.reasons.single().contains("is in the change twice"))
        assertOld()
    }

    @Test
    fun aChangeHoldingTooMuchIsRefused() {
        seed()
        val outcome = transaction().commit(listOf(Edit(owl, null, ByteArray(9 shl 20))), noCheck()) as Outcome.Refused
        assertTrue(outcome.reasons.single().startsWith("a change may hold 8 MiB at most"))
        assertNull(read(owl))
    }

    @Test
    fun aCrashBeforeTheJournalLeavesTheFilesAndRecoveryRemovesTheCopies() {
        seed()
        crash { transaction(crashAt(Point.COPIED)).commit(changes(), noCheck()) }
        assertOld()
        val recovered = recover()
        assertEquals(0, recovered.completed + recovered.reverted)
        assertOld()
        assertNothingStaged()
    }

    @Test
    fun aCrashAfterTheStagedJournalIsDiscardedAtRestart() {
        seed()
        crash { transaction(crashAt(Point.STAGED)).commit(changes(), noCheck()) }
        val recovered = recover()
        assertEquals(emptyList<String>(), recovered.problems)
        assertOld()
        assertNothingStaged()
    }

    @Test
    fun aCrashAtTheCommitPointCompletesTheChangeAtRestart() {
        seed()
        crash { transaction(crashAt(Point.APPLYING)).commit(changes(), noCheck()) }
        assertOld()
        val recovered = recover()
        assertEquals(3, recovered.completed)
        assertEquals(emptyList<String>(), recovered.problems)
        assertNew()
        assertNothingStaged()
    }

    @Test
    fun aCrashAfterTheFirstFileCompletesTheChangeAtRestart() {
        seed()
        crash { transaction(crashAt(Point.PUBLISHED, nth = 1)).commit(changes(), noCheck()) }
        assertEquals("new layout", read(layout))
        assertEquals("old record", read(record))
        recover()
        assertNew()
        assertNothingStaged()
    }

    @Test
    fun aCrashAfterTheSecondFileCompletesTheChangeAtRestart() {
        seed()
        crash { transaction(crashAt(Point.PUBLISHED, nth = 2)).commit(changes(), noCheck()) }
        assertEquals("new owl", read(owl))
        assertEquals("old record", read(record))
        recover()
        assertNew()
        assertNothingStaged()
    }

    @Test
    fun aCrashAfterTheLastFileCompletesTheChangeAtRestart() {
        seed()
        crash { transaction(crashAt(Point.PUBLISHED, nth = 3)).commit(changes(), noCheck()) }
        recover()
        assertNew()
        assertNothingStaged()
    }

    @Test
    fun aCrashAfterApplyingBeforeTheJournalIsRemovedOnlyCleansUp() {
        seed()
        crash { transaction(crashAt(Point.APPLIED)).commit(changes(), noCheck()) }
        val recovered = recover()
        assertEquals(3, recovered.completed)
        assertNew()
        assertNothingStaged()
    }

    @Test
    fun aCrashAfterTheJournalIsRemovedRemovesTheLeftoverCopies() {
        seed()
        crash { transaction(crashAt(Point.UNJOURNALED)).commit(changes(), noCheck()) }
        recover()
        assertNew()
        assertNothingStaged()
    }

    @Test
    fun aConflictFoundMidApplyRevertsTheChangedFilesAndKeepsTheExternalEdit() {
        seed()
        val outcome =
            transaction({ p -> if (p == Point.PUBLISHED && layout.readText() == "new layout") write(owl, "someone else") }).commit(changes(), noCheck()) as Outcome.Reverted
        assertEquals("old layout", read(layout))
        assertEquals("someone else", read(owl))
        assertEquals("old record", read(record))
        assertEquals(1, outcome.review.size)
        assertEquals("new owl", outcome.review.single().readText())
        assertTrue(outcome.reasons.single().contains("home/layout.toml") || outcome.reasons.single().contains("widgets/a.owl"))
        assertNothingStaged()
    }

    @Test
    fun anEditMadeWhileTheChangeIsStoppedIsFoundAtRestartAndKept() {
        seed()
        crash { transaction(crashAt(Point.PUBLISHED, nth = 1)).commit(changes(), noCheck()) }
        write(owl, "edited while closed")
        val recovered = recover()
        assertEquals(1, recovered.reverted)
        assertEquals("old layout", read(layout))
        assertEquals("edited while closed", read(owl))
        assertEquals("new owl", recovered.review.single().readText())
        assertEquals("old record", read(record))
    }

    @Test
    fun aCrashAtTheStartOfTheRevertIsFinishedAtRestart() {
        seed()
        crash {
            transaction({ p -> if (p == Point.PUBLISHED && layout.readText() == "new layout") write(owl, "edited") ; if (p == Point.REVERTING) throw Crash() })
                .commit(changes(), noCheck())
        }
        assertEquals("new layout", read(layout))
        val recovered = recover()
        assertEquals("old layout", read(layout))
        assertEquals("edited", read(owl))
        assertEquals("old record", read(record))
        assertEquals("new owl", recovered.review.single().readText())
        assertNothingStaged()
    }

    @Test
    fun aCrashAfterOneRestoreIsFinishedAtRestart() {
        seed()
        crash {
            transaction({ p -> if (p == Point.PUBLISHED && layout.readText() == "new layout") write(owl, "edited") ; if (p == Point.RESTORED) throw Crash() })
                .commit(changes(), noCheck())
        }
        assertEquals("old layout", read(layout))
        val recovered = recover()
        assertEquals("old layout", read(layout))
        assertEquals("edited", read(owl))
        assertEquals("old record", read(record))
        assertEquals(1, recovered.review.size)
        assertNothingStaged()
    }

    @Test
    fun theReviewFolderKeepsTheNewestCopiesOnly() {
        seed()
        val old = File(dir, "review").apply { mkdirs() }
        repeat(40) { i -> File(old, "old-$i").apply { writeText("x"); setLastModified(1_000L + i) } }
        transaction({ p -> if (p == Point.PUBLISHED && layout.readText() == "new layout") write(owl, "someone else") }).commit(changes(), noCheck())
        assertEquals(33, old.list()!!.size)
        assertTrue(File(old, "old-39").isFile)
        assertFalse(File(old, "old-0").exists())
    }

    @Test
    fun aStagedCopyThatNoLongerMatchesIsRevertedNotPublished() {
        seed()
        crash { transaction(crashAt(Point.APPLYING)).commit(changes(), noCheck()) }
        val copy = dir.listFiles().orEmpty().single { it.isDirectory }.listFiles().orEmpty().single { it.name == "next-0" }
        copy.writeText("damaged")
        val recovered = recover()
        assertEquals(1, recovered.reverted)
        assertTrue(recovered.problems.single().startsWith("home/layout.toml can't be written"))
        assertOld()
        assertNothingStaged()
    }

    @Test
    fun aDamagedJournalKeepsTheFilesAndStagingAndSaysSo() {
        seed()
        crash { transaction(crashAt(Point.APPLYING)).commit(changes(), noCheck()) }
        File(dir, "journal.json").writeText("{ not a journal")
        val recovered = recover()
        assertTrue(recovered.problems.single().startsWith("the change journal can't be read"))
        assertTrue(File(dir, "journal.unreadable.json").isFile)
        assertFalse(File(dir, "journal.json").exists())
        assertOld()
        assertTrue(dir.listFiles().orEmpty().any { it.isDirectory && it.name != "review" })
    }

    @Test
    fun aJournalFromANewerFormatIsTreatedAsDamaged() {
        seed()
        File(dir, "journal.json").apply { parentFile.mkdirs() }.writeText("""{"v":2,"data":{"id":"x"}}""")
        val recovered = recover()
        assertEquals(1, recovered.problems.size)
        assertTrue(File(dir, "journal.unreadable.json").isFile)
        assertOld()
    }

    @Test
    fun aCommitWaitsWhileAJournalCannotBeRecovered() {
        seed()
        File(dir, "journal.json").apply { parentFile.mkdirs() }.writeText("garbage")
        val outcome = transaction().commit(changes(), noCheck()) as Outcome.Refused
        assertEquals(listOf("an earlier change is still being recovered"), outcome.reasons)
        assertOld()
    }

    @Test
    fun theLastCommitAfterARestartPublishesOnTopOfTheRecoveredSet() {
        seed()
        crash { transaction(crashAt(Point.APPLYING)).commit(changes(), noCheck()) }
        recover()
        val next = listOf(edit(layout, "third layout"))
        val outcome = transaction().commit(next, noCheck()) as Outcome.Committed
        assertEquals(1, outcome.files)
        assertEquals("third layout", read(layout))
    }

    private fun crash(block: () -> Unit) {
        try {
            block()
        } catch (e: Crash) {
            return
        }
        fail("the crash point was never reached")
    }
}
