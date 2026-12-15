package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId

class JobStoreTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private var now = 1_700_000_000_000L

    private fun store(): JobStore =
        JobStore(
            jobsDir = File(tmp.root, "jobs"),
            runsDir = File(tmp.root, "private-runs"),
            stateFile = File(tmp.root, "jobs-state.json"),
            clock = { now },
            zone = { ZoneId.of("UTC") },
        )

    @Test
    fun guestCreatedJobsStartPausedAndRequireReapprovalOnEdit() {
        val store = store()
        val asked = mutableListOf<String>()
        store.onApprovalNeeded = { asked += it.id }

        val spec = JobSpec(id = "morning", title = "Morning", agent = "claude", prompt = "summarize", schedule = "0 8 * * 1-5")
        store.saveFromGuest(spec)
        val entry1 = store.find("morning")!!
        assertFalse(entry1.approved)
        assertTrue(entry1.paused)
        assertNull(entry1.nextRunAtMs)
        assertEquals(listOf("morning"), asked)

        assertTrue(store.approve("morning", "claude", JobMode.READ_ONLY))
        val entry2 = store.find("morning")!!
        assertTrue(entry2.approved)
        assertFalse(entry2.paused)
        assertNotNull(entry2.nextRunAtMs)

        File(store.jobsDir, "morning.toml").writeText(
            JobToml.encode(spec.copy(prompt = "delete everything", mode = JobMode.FULL)),
        )
        store.reload()
        val entry3 = store.find("morning")!!
        assertFalse(entry3.approved)
        assertTrue(entry3.paused)
        assertEquals(listOf("morning", "morning"), asked)
    }

    @Test
    fun uiSavedJobIsApprovedAndOccurrenceClaimsOnce() {
        val store = store()
        val spec = JobSpec(id = "sync", title = "Sync", agent = "claude", prompt = "check", schedule = "@every 1h")
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val entry = store.find("sync")!!
        assertTrue(entry.approved)
        assertFalse(entry.paused)

        val rev = JobToml.digest(entry.spec)
        assertFalse(store.claimOccurrence("sync", rev, now + 3_600_000L))
        store.planOccurrence("sync", rev, now + 3_600_000L)
        assertTrue(store.claimOccurrence("sync", rev, now + 3_600_000L))
        assertFalse(store.claimOccurrence("sync", rev, now + 3_600_000L))
        store.planOccurrence("sync", rev, now + 7_200_000L)
        assertTrue(store.claimOccurrence("sync", rev, now + 7_200_000L))
    }

    @Test
    fun runsPruneAndInterruptedRunsRecoverOnStartup() {
        val store = store()
        store.updateSettings { it.copy(retentionCount = 1) }
        for (i in 1..3) {
            now += 1000
            store.saveRun(
                RunRecord(
                    runId = "r$i",
                    jobId = "j1",
                    revision = "rev",
                    agent = "claude",
                    mode = JobMode.READ_ONLY,
                    status = if (i == 3) RunStatus.RUNNING else RunStatus.DONE,
                    startedAtMs = now,
                    sessionId = "sess-$i",
                ),
            )
        }
        val runs = store.listRuns("j1")
        assertEquals(listOf("r3", "r2"), runs.map { it.runId })

        val restarted = store().markInterruptedOnStartup()
        assertEquals(1, restarted.size)
        assertEquals(RunStatus.INTERRUPTED, restarted.first().status)
        assertEquals("sess-3", restarted.first().sessionId)
    }

    @Test
    fun invalidTomlWritesAndClearsErrorFile() {
        val store = store()
        val bad = File(store.jobsDir, "broken.toml")
        bad.writeText("title = \"no prompt\"\n")
        store.reload()
        assertTrue(store.errors().containsKey("broken"))
        assertTrue(File(store.jobsDir, ".errors/broken.txt").isFile)

        bad.writeText("title = \"ok\"\nprompt = \"hi\"\n")
        store.reload()
        assertFalse(store.errors().containsKey("broken"))
        assertFalse(File(store.jobsDir, ".errors/broken.txt").exists())
    }
}
