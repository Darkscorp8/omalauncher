package dev.omalauncher.system

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset

class CrashJournalTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun journal() = CrashJournal(temp.root.resolve("crashes"), "version: 9.9.9 (999)\nandroid: 17 (sdk 37)\ndevice: test phone", ZoneOffset.UTC)

    private fun exit(
        atMs: Long,
        kind: CrashJournal.Kind,
        trace: String? = null,
    ) = CrashJournal.Exit(atMs, kind, "dev.omalauncher", "why", trace)

    @Test
    fun aCrashIsWrittenWithItsBuildAndStack() {
        val journal = journal()
        journal.recordCrash(Thread.currentThread(), IllegalStateException("broken", RuntimeException("cause")), "dev.omalauncher", atMs = 1_000)

        val report = journal.reports().single()
        assertEquals(CrashJournal.Kind.CRASH, report.kind)
        assertEquals(1_000L, report.atMs)
        assertEquals("java.lang.IllegalStateException: broken", report.headline)
        val text = journal.text(report)
        assertTrue(text, text.startsWith("kind: crash\ntime: 1970-01-01 00:00:01 +00:00\nversion: 9.9.9 (999)\n"))
        assertTrue(text, "Caused by: java.lang.RuntimeException: cause" in text)
    }

    @Test
    fun onlyTheNewestReportsAreKept() {
        val journal = journal()
        repeat(CrashJournal.KEEP + 5) { journal.recordCrash(Thread.currentThread(), RuntimeException("n$it"), "p", atMs = it.toLong()) }

        val reports = journal.reports()
        assertEquals(CrashJournal.KEEP, reports.size)
        assertEquals((CrashJournal.KEEP + 4).toLong(), reports.first().atMs)
        assertEquals(5L, reports.last().atMs)
    }

    @Test
    fun anExitIsRecordedOnceAndAJavaCrashWeWroteIsNotRecordedTwice() {
        val journal = journal()
        journal.recordCrash(Thread.currentThread(), RuntimeException("ours"), "p", atMs = 10_000)

        journal.recordExits(listOf(exit(12_000, CrashJournal.Kind.CRASH), exit(50_000, CrashJournal.Kind.CRASH), exit(60_000, CrashJournal.Kind.ANR, trace = "\"main\" tid=1 Blocked")))
        journal.recordExits(listOf(exit(50_000, CrashJournal.Kind.CRASH), exit(60_000, CrashJournal.Kind.ANR)))

        val reports = journal.reports()
        assertEquals(listOf(60_000L, 50_000L, 10_000L), reports.map { it.atMs })
        assertEquals("\"main\" tid=1 Blocked", reports.first().headline)
        assertEquals("android: why", reports[1].headline)
    }

    @Test
    fun clearDeletesTheReports() {
        val journal = journal()
        journal.recordCrash(Thread.currentThread(), RuntimeException(), "p", atMs = 1)
        journal.clear()
        assertTrue(journal.reports().isEmpty())
    }

    @Test
    fun exitReasonsMapToKinds() {
        assertEquals(CrashJournal.Kind.ANR, crashKindOf(ApplicationExitInfo.REASON_ANR, 0))
        assertEquals(CrashJournal.Kind.NATIVE, crashKindOf(ApplicationExitInfo.REASON_CRASH_NATIVE, 0))
        assertEquals(CrashJournal.Kind.CRASH, crashKindOf(ApplicationExitInfo.REASON_CRASH, 0))
        assertEquals(CrashJournal.Kind.LOW_MEMORY, crashKindOf(ApplicationExitInfo.REASON_LOW_MEMORY, 0))
        assertEquals(CrashJournal.Kind.START_FAILED, crashKindOf(ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, 0))
        assertNull(crashKindOf(ApplicationExitInfo.REASON_USER_REQUESTED, 0))
    }
}
