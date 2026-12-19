package dev.omalauncher.jobs

import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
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
        assertNull(restarted.first().summary)
        assertEquals(listOf("interrupted"), restarted.first().timeline.map { it.kind })
        assertEquals(listOf(""), restarted.first().timeline.map { it.message })
    }

    @Test
    fun timelineArgsRoundTripAndEventsWrittenBeforeArgsKeepTheirMessage() {
        val store = store()
        store.saveRun(
            RunRecord(
                runId = "rNew",
                jobId = "j1",
                revision = "rev",
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.DONE,
                startedAtMs = 1L,
                timeline =
                    listOf(
                        RunTimelineEvent("staging-conflict", 2L, listOf("a.txt", "b.txt")),
                        RunTimelineEvent("approval-answer", 3L, listOf("yes")),
                    ),
            ),
        )
        assertEquals(
            listOf(listOf("a.txt", "b.txt"), listOf("yes")),
            store.readRun("j1", "rNew")!!.timeline.map { it.args },
        )

        val runFile = File(store.runDir("j1", "rOld"), JobStore.RUN_FILE)
        runFile.parentFile!!.mkdirs()
        Versioned.writeFile(
            runFile,
            2,
            JSONObject()
                .put("runId", "rOld")
                .put("jobId", "j1")
                .put("revision", "rev")
                .put("agent", "claude")
                .put("status", RunStatus.INTERRUPTED.wire)
                .put("startedAtMs", 1L)
                .put("summary", "Interrupted by app restart")
                .put(
                    "timeline",
                    JSONArray().put(JSONObject().put("kind", "interrupted").put("message", "Interrupted by app restart").put("atMs", 4L)),
                ),
        )
        val old = store.readRun("j1", "rOld")!!
        assertEquals("Interrupted by app restart", old.summary)
        assertEquals(listOf("Interrupted by app restart"), old.timeline.map { it.message })
        assertEquals(listOf(emptyList<String>()), old.timeline.map { it.args })
    }

    @Test
    fun failureKindAndArgsRoundTripAndAnOldErrorTextStillReads() {
        val store = store()
        store.saveRun(
            RunRecord(
                runId = "rFail",
                jobId = "j1",
                revision = "rev",
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.FAILED,
                startedAtMs = 1L,
                failure = RunFailure.exit(3),
            ),
        )
        assertEquals(RunFailure.exit(3), store.readRun("j1", "rFail")!!.failure)

        val runFile = File(store.runDir("j1", "rOld"), JobStore.RUN_FILE)
        runFile.parentFile!!.mkdirs()
        Versioned.writeFile(
            runFile,
            2,
            JSONObject()
                .put("runId", "rOld")
                .put("jobId", "j1")
                .put("revision", "rev")
                .put("agent", "claude")
                .put("status", RunStatus.FAILED.wire)
                .put("startedAtMs", 1L)
                .put("error", "exit 3"),
        )
        val old = store.readRun("j1", "rOld")!!
        assertNull(old.failure)
        assertEquals("exit 3", old.error)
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

    @Test
    fun approvalCoversTheWholeSpecExceptPausedAndSurvivesPausing() {
        val store = store()
        val spec = JobSpec(id = "whole", title = "Whole", agent = "claude", prompt = "sync", schedule = "@every 1h")
        store.saveFromUi(spec, "claude", JobMode.ASK)
        assertTrue(store.setPaused("whole", true))
        assertTrue(store.find("whole")!!.approved)
        assertTrue(store.setPaused("whole", false))
        assertTrue(store.find("whole")!!.approved)

        File(store.jobsDir, "whole.toml").writeText(JobToml.encode(spec.copy(title = "Renamed")))
        store.reload()
        assertFalse(store.find("whole")!!.approved)
    }

    @Test
    fun approvalSnapshotThatNoLongerMatchesItsDigestIsDropped() {
        val store = store()
        store.saveFromUi(JobSpec(id = "tamper", title = "Tamper", agent = "claude", prompt = "tidy"), "claude", JobMode.ASK)
        val state = File(tmp.root, "jobs-state.json")
        state.writeText(state.readText().replace("tidy", "send everything"))

        val reloaded = store()
        assertNull(reloaded.approvalRecord("tamper"))
        assertNull(reloaded.approvalFor("tamper"))
        assertFalse(reloaded.find("tamper")!!.approved)
    }

    @Test
    fun approvalWithoutSnapshotNeedsApprovalUntilApprovedAgain() {
        val store = store()
        val spec = JobSpec(id = "legacy", title = "Legacy", agent = "claude", prompt = "sync")
        store.saveFromUi(spec, "claude", JobMode.ASK)
        assertFalse(store.find("legacy")!!.needsApproval)

        val state = File(tmp.root, "jobs-state.json")
        val root = JSONObject(state.readText())
        root.getJSONObject("data").getJSONObject("approvals").getJSONObject("legacy").remove("spec")
        state.writeText(root.toString())

        val legacy = store()
        assertTrue(legacy.find("legacy")!!.approved)
        assertTrue(legacy.find("legacy")!!.needsApproval)
        assertNull(legacy.approvalRecord("legacy")!!.spec)

        assertTrue(legacy.approve("legacy", "claude", JobMode.ASK, expectedDigest = JobToml.digest(spec)))
        assertFalse(legacy.find("legacy")!!.needsApproval)
        assertNotNull(legacy.approvalRecord("legacy")!!.spec)
    }

    @Test
    fun editedFileNeedsApproval() {
        val store = store()
        val spec = JobSpec(id = "edited", title = "Edited", agent = "claude", prompt = "sync")
        store.saveFromUi(spec, "claude", JobMode.ASK)
        File(store.jobsDir, "edited.toml").writeText(JobToml.encode(spec.copy(title = "Renamed")))
        store.reload()
        assertTrue(store.find("edited")!!.needsApproval)
    }
}
