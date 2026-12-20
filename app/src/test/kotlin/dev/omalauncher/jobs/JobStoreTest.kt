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
import java.util.concurrent.Executor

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
    fun aRunTitleRoundTripsAndRunsWithoutOneReadAsNull() {
        val store = store()
        store.saveRun(RunRecord("rt", null, "rev", "claude", JobMode.ASK, RunStatus.DONE, 1L, title = "Find model"))
        store.saveRun(RunRecord("rn", null, "rev", "claude", JobMode.ASK, RunStatus.DONE, 2L))
        assertEquals("Find model", store().readRun(null, "rt")?.title)
        assertNull(store().readRun(null, "rn")?.title)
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
        val old = store().readRun("j1", "rOld")!!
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
        val old = store().readRun("j1", "rOld")!!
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

    @Test
    fun runRoundTripsWithAndWithoutJobIdAndTaskLessRunsOmitIt() {
        val store = store()
        store.saveRun(RunRecord("rj", "j1", "rev", "claude", JobMode.ASK, RunStatus.DONE, 1L))
        store.saveRun(RunRecord("rf", null, "rev", "claude", JobMode.ASK, RunStatus.DONE, 2L, prompt = "p", source = RunSource.PROMPT))

        assertEquals("j1", store().readRun("j1", "rj")?.jobId)
        val free = store().readRun(null, "rf")!!
        assertNull(free.jobId)
        assertEquals("p", free.prompt)
        assertEquals(RunSource.PROMPT, free.source)
        assertEquals(listOf("rf"), store().listFreeRuns().map { it.runId })
        assertFalse(Versioned.readFile(File(store.runDir(null, "rf"), JobStore.RUN_FILE), 5)!!.has("jobId"))
        assertTrue(Versioned.readFile(File(store.runDir("j1", "rj"), JobStore.RUN_FILE), 5)!!.has("jobId"))
    }

    @Test
    fun runFilesFromEveryOlderVersionStillParse() {
        val store = store()
        for (v in 1..8) {
            val file = File(store.runDir("j1", "rv$v"), JobStore.RUN_FILE)
            file.parentFile!!.mkdirs()
            Versioned.writeFile(
                file,
                v,
                JSONObject()
                    .put("runId", "rv$v")
                    .put("jobId", "j1")
                    .put("revision", "rev")
                    .put("agent", "claude")
                    .put("mode", "ask")
                    .put("status", RunStatus.DONE.wire)
                    .put("startedAtMs", v.toLong()),
            )
        }
        assertEquals(listOf("rv8", "rv7", "rv6", "rv5", "rv4", "rv3", "rv2", "rv1"), store().listRuns("j1").map { it.runId })
        assertEquals("j1", store().readRun("j1", "rv2")?.jobId)
    }

    @Test
    fun timelineNodesRoundTripAndEventsWithoutThemReadAsTopLevel() {
        val store = store()
        store.saveRun(
            RunRecord(
                "rn",
                "j1",
                "rev",
                "claude",
                JobMode.ASK,
                RunStatus.DONE,
                1L,
                timeline =
                    listOf(
                        RunTimelineEvent(RunTimeline.SUBAGENT, 2L, listOf("Map", "running"), node = "a1", parent = "p1"),
                        RunTimelineEvent(RunTimeline.STEP, 3L, listOf("Read", "w.kt"), node = "a1"),
                        RunTimelineEvent(RunTimeline.STEP, 4L, listOf("Read", "x.kt")),
                    ),
            ),
        )
        val saved = store.readRun("j1", "rn")!!.timeline
        assertEquals(listOf("a1", "a1", null), saved.map { it.node })
        assertEquals(listOf("p1", null, null), saved.map { it.parent })
        val file = File(store.runDir("j1", "rn"), JobStore.RUN_FILE)
        val root = JSONObject(file.readText())
        val data = root.getJSONObject("data")
        val events = data.getJSONArray("timeline")
        for (i in 0 until events.length()) events.getJSONObject(i).apply { remove("node"); remove("parent") }
        Versioned.writeFile(file, root.getInt("v"), data)
        assertEquals(listOf(null, null, null), store().readRun("j1", "rn")!!.timeline.map { it.node })
    }

    @Test
    fun taskLessRunsArePrunedByCountAndRecoveredOnStartup() {
        val store = store()
        store.updateSettings { it.copy(retentionCount = 2) }
        for (i in 1..3) {
            now += 1000
            store.saveRun(
                RunRecord("free-$i", null, "rev", "claude", JobMode.ASK, RunStatus.DONE, now, source = RunSource.PROMPT),
            )
        }
        assertEquals(listOf("free-3", "free-2"), store.listFreeRuns().map { it.runId })

        now += 1000
        store.saveRun(RunRecord("free-4", null, "rev", "claude", JobMode.ASK, RunStatus.RUNNING, now, sessionId = "s4"))
        val restarted = store().markInterruptedOnStartup()
        assertEquals(listOf("free-4"), restarted.map { it.runId })
        assertEquals(listOf(null), restarted.map { it.jobId })
        assertEquals(RunStatus.INTERRUPTED, restarted.single().status)
        assertEquals(listOf("free-4", "free-3", "free-2"), store().listFreeRuns().map { it.runId })
    }

    @Test
    fun changedFilesRoundTripWithUnknownCountsAndOldRunsHaveNone() {
        val store = store()
        val files = listOf(RunChangedFile("a.txt", 2, 1), RunChangedFile("img.png", null, null))
        store.saveRun(RunRecord("rc", "j1", "rev", "claude", JobMode.ASK, RunStatus.DONE, 1L, changedFiles = files))
        store.saveRun(RunRecord("rn", "j1", "rev", "claude", JobMode.ASK, RunStatus.DONE, 2L))
        assertEquals(files, store().readRun("j1", "rc")?.changedFiles)
        assertNull(store().readRun("j1", "rn")?.changedFiles)
    }

    @Test
    fun aRestartedStoreListsWhatTheWritesLeftOnDisk() {
        val store = store()
        store.saveRun(
            RunRecord(
                "a",
                "j1",
                "rev",
                "claude",
                JobMode.ASK,
                RunStatus.DONE,
                1L,
                sessionId = "s-a",
                projectId = "alpha",
                timeline = listOf(RunTimelineEvent("step", 2L, listOf("Read"))),
            ),
        )
        store.saveRun(RunRecord("b", "j1", "rev", "claude", JobMode.ASK, RunStatus.RUNNING, 2L))
        store.saveRun(RunRecord("c", null, "rev", "claude", JobMode.ASK, RunStatus.DONE, 3L, prompt = "p", source = RunSource.PROMPT))
        store.saveRun(RunRecord("d", "j1", "rev", "claude", JobMode.ASK, RunStatus.DONE, 4L))
        store.setRunPinned("j1", "a", true)
        store.markResumedBy("j1", "a", "b")
        store.deleteRun("j1", "d")

        val restarted = store()
        assertEquals(store.listAllRuns(), restarted.listAllRuns())
        assertEquals(store.listRuns("j1"), restarted.listRuns("j1"))
        assertEquals(store.listFreeRuns(), restarted.listFreeRuns())
        assertEquals(listOf("b", "a"), restarted.listRuns("j1").map { it.runId })
        assertTrue(restarted.readRun("j1", "a")!!.pinned)
        assertEquals("b", restarted.readRun("j1", "a")!!.resumedByRunId)
        assertNull(restarted.readRun("j1", "d"))
    }

    @Test
    fun aRunWriteWaitsForItsWriterWhileTheIndexAlreadyHasTheRecord() {
        val queued = ArrayDeque<Runnable>()
        val store =
            JobStore(
                jobsDir = File(tmp.root, "jobs"),
                runsDir = File(tmp.root, "private-runs"),
                stateFile = File(tmp.root, "jobs-state.json"),
                clock = { now },
                zone = { ZoneId.of("UTC") },
                runFileWriter = Executor { queued.addLast(it) },
            )
        store.saveRun(RunRecord("r", "j1", "rev", "claude", JobMode.ASK, RunStatus.RUNNING, 1L))
        store.saveRun(
            RunRecord(
                "r",
                "j1",
                "rev",
                "claude",
                JobMode.ASK,
                RunStatus.RUNNING,
                1L,
                timeline = listOf(RunTimelineEvent("step", 2L, listOf("Read"))),
            ),
        )
        assertEquals(1, store.readRun("j1", "r")!!.timeline.size)
        assertFalse(File(store.runDir("j1", "r"), "run.json").exists())
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals(store.readRun("j1", "r"), store().readRun("j1", "r"))
    }

    @Test
    fun pruneByBytesEvictsTheOldestFinishedRunWhenAFinishGoesOverTheBudget() {
        val store = store()
        store.updateSettings { it.copy(retentionBytes = 1024L * 1024L) }
        val log = "x".repeat(600 * 1024)
        store.saveRun(RunRecord("old", "j1", "rev", "claude", JobMode.ASK, RunStatus.DONE, 1L))
        store.appendRunLog("j1", "old", log)
        store.saveRun(RunRecord("new", "j1", "rev", "claude", JobMode.ASK, RunStatus.RUNNING, 2L))
        store.appendRunLog("j1", "new", log)
        assertEquals(listOf("new", "old"), store.listRuns("j1").map { it.runId })

        store.saveRun(RunRecord("new", "j1", "rev", "claude", JobMode.ASK, RunStatus.DONE, 2L))
        assertEquals(listOf("new"), store.listRuns("j1").map { it.runId })
    }

    @Test
    fun savingARunningRunDoesNotPruneUntilARunFinishes() {
        val store = store()
        store.saveRun(RunRecord("r1", "j1", "rev", "claude", JobMode.ASK, RunStatus.DONE, now + 1))
        store.saveRun(RunRecord("r2", "j1", "rev", "claude", JobMode.ASK, RunStatus.DONE, now + 2))
        store.updateSettings { it.copy(retentionCount = 1) }

        var live = RunRecord("live", "j1", "rev", "claude", JobMode.ASK, RunStatus.RUNNING, now + 3)
        repeat(200) { i ->
            live = live.copy(timeline = live.timeline + RunTimelineEvent("step", now + i))
            store.saveRun(live)
        }
        assertEquals(listOf("live", "r2", "r1"), store.listRuns("j1").map { it.runId })

        store.saveRun(live.copy(status = RunStatus.DONE, finishedAtMs = now + 300))
        assertEquals(listOf("live"), store.listRuns("j1").map { it.runId })
    }

    private fun backgroundSpec(
        id: String,
        schedule: String = "",
    ) = JobSpec(id = id, title = "hi", agent = "claude", prompt = "hi there", mode = JobMode.ASK, schedule = schedule)

    private fun seedPromptRuns(
        store: JobStore,
        jobId: String,
        runIds: List<String>,
    ) {
        for (runId in runIds) {
            now += 1000
            store.saveRun(
                RunRecord(runId, jobId, "rev", "claude", JobMode.ASK, RunStatus.DONE, now, prompt = "hi there", source = RunSource.PROMPT),
            )
        }
    }

    private fun downgradeStateToV2() {
        val stateFile = File(tmp.root, "jobs-state.json")
        Versioned.writeFile(stateFile, 2, Versioned.readFile(stateFile, 3)!!)
    }

    @Test
    fun backgroundJobsMigrateIntoTaskLessRunsAndTheirJobFilesGo() {
        val first = store()
        first.saveFromUi(backgroundSpec("bg-1700000000001"), "claude", JobMode.ASK)
        seedPromptRuns(first, "bg-1700000000001", listOf("r-bg-1", "r-bg-2"))
        downgradeStateToV2()

        val migrated = store()
        assertNull(migrated.find("bg-1700000000001"))
        assertFalse(File(migrated.jobsDir, "bg-1700000000001.toml").exists())
        assertFalse(File(File(tmp.root, "private-runs"), "bg-1700000000001").exists())
        val free = migrated.listFreeRuns()
        assertEquals(setOf("r-bg-1", "r-bg-2"), free.map { it.runId }.toSet())
        assertTrue(free.all { it.jobId == null && it.source == RunSource.PROMPT && it.prompt == "hi there" })
        assertFalse(Versioned.readFile(File(migrated.runDir(null, "r-bg-1"), JobStore.RUN_FILE), 5)!!.has("jobId"))
        assertNotNull(Versioned.readFile(File(tmp.root, "jobs-state.json"), 3))
        assertFalse(Versioned.readFile(File(tmp.root, "jobs-state.json"), 3)!!.optJSONObject("approvals")!!.has("bg-1700000000001"))
    }

    @Test
    fun onlyPromptBackgroundJobsMoveSoScheduledRunlessAndOtherJobsStay() {
        val first = store()
        first.saveFromUi(backgroundSpec("bg-1700000000003", schedule = "0 8 * * *"), "claude", JobMode.ASK)
        seedPromptRuns(first, "bg-1700000000003", listOf("r-sched"))
        first.saveFromUi(backgroundSpec("bg-1700000000004"), "claude", JobMode.ASK)
        first.saveFromUi(backgroundSpec("morning"), "claude", JobMode.ASK)
        seedPromptRuns(first, "morning", listOf("r-morning"))
        downgradeStateToV2()

        val migrated = store()
        assertNotNull(migrated.find("bg-1700000000003"))
        assertNotNull(migrated.find("bg-1700000000004"))
        assertNotNull(migrated.find("morning"))
        assertEquals(listOf("r-sched"), migrated.listRuns("bg-1700000000003").map { it.runId })
        assertEquals(listOf("r-morning"), migrated.listRuns("morning").map { it.runId })
        assertTrue(migrated.listFreeRuns().isEmpty())
    }

    @Test
    fun anInterruptedBackgroundMigrationResumesWithoutDuplicatingRuns() {
        val runsDir = File(tmp.root, "private-runs")
        val first = store()
        first.saveFromUi(backgroundSpec("bg-1700000000005"), "claude", JobMode.ASK)
        seedPromptRuns(first, "bg-1700000000005", listOf("r-a", "r-b"))
        downgradeStateToV2()
        File(runsDir, "bg-1700000000005/r-a").copyRecursively(File(runsDir, "_free/r-a"))
        File(File(tmp.root, "jobs"), "bg-1700000000005.toml").delete()

        val migrated = store()
        assertEquals(setOf("r-a", "r-b"), migrated.listFreeRuns().map { it.runId }.toSet())
        assertEquals(2, migrated.listFreeRuns().size)
        assertTrue(migrated.listFreeRuns().all { it.jobId == null })
        assertFalse(File(runsDir, "bg-1700000000005").exists())

        downgradeStateToV2()
        assertEquals(2, store().listFreeRuns().size)
    }

    @Test
    fun aFailedBackgroundMigrationKeepsItsStateAndRunsAndRetriesOnTheNextStart() {
        val runsDir = File(tmp.root, "private-runs")
        val stateFile = File(tmp.root, "jobs-state.json")
        val first = store()
        first.saveFromUi(backgroundSpec("bg-1700000000006"), "claude", JobMode.ASK)
        seedPromptRuns(first, "bg-1700000000006", listOf("r-c", "r-d"))
        downgradeStateToV2()
        File(runsDir, JobStore.FREE_RUNS_DIR).writeText("blocks the free runs folder")

        val failed = store()
        assertTrue(File(failed.jobsDir, "bg-1700000000006.toml").exists())
        assertEquals(setOf("r-c", "r-d"), File(runsDir, "bg-1700000000006").list()!!.toSet())
        assertEquals(2, JSONObject(stateFile.readText()).getInt("v"))
        assertTrue(Versioned.readFile(stateFile, 2)!!.optJSONObject("approvals")!!.has("bg-1700000000006"))

        File(runsDir, JobStore.FREE_RUNS_DIR).delete()
        val migrated = store()
        assertFalse(File(migrated.jobsDir, "bg-1700000000006.toml").exists())
        assertFalse(File(runsDir, "bg-1700000000006").exists())
        assertEquals(setOf("r-c", "r-d"), migrated.listFreeRuns().map { it.runId }.toSet())
        assertEquals(2, migrated.listFreeRuns().size)
        assertEquals(3, JSONObject(stateFile.readText()).getInt("v"))
    }

    @Test
    fun terminalSessionIdRoundTripsAndRunsWithoutItReadAsNull() {
        val store = store()
        store.saveRun(
            RunRecord("term-1", null, "rev", "claude", JobMode.ASK, RunStatus.RUNNING, now, sessionId = "s-1", terminalSessionId = "win-4", source = RunSource.PROMPT),
        )
        assertEquals("win-4", store.readRun(null, "term-1")?.terminalSessionId)
        assertEquals("s-1", store.readRun(null, "term-1")?.sessionId)

        val old = File(store.runDir("j1", "old-run"), JobStore.RUN_FILE)
        old.parentFile!!.mkdirs()
        Versioned.writeFile(
            old,
            5,
            JSONObject()
                .put("runId", "old-run")
                .put("jobId", "j1")
                .put("revision", "rev")
                .put("agent", "claude")
                .put("mode", "ask")
                .put("status", RunStatus.DONE.wire)
                .put("startedAtMs", now),
        )
        assertNotNull(store().readRun("j1", "old-run"))
        assertNull(store().readRun("j1", "old-run")?.terminalSessionId)
    }

    @Test
    fun latestSessionIsTheNewestRunWithAnIdPerProjectAndAgent() {
        val store = store()
        store.saveRun(conversationRun("r1", "alpha", "claude", "s1", now + 1000, RunStatus.DONE))
        store.saveRun(conversationRun("r2", "alpha", "claude", "s2", now + 2000, RunStatus.DONE))
        store.saveRun(conversationRun("r3", "alpha", "claude", null, now + 3000, RunStatus.FAILED))
        store.saveRun(conversationRun("r4", "alpha", "codex", "c1", now + 4000, RunStatus.DONE))
        store.saveRun(conversationRun("r5", "beta", "claude", "b1", now + 5000, RunStatus.DONE))

        assertEquals("s2", store.latestSessionId("alpha", "claude"))
        assertEquals("c1", store.latestSessionId("alpha", "codex"))
        assertNull(store.latestSessionId("alpha", "opencode"))
        assertEquals(setOf("s1", "s2"), store.listAllRuns("alpha").filter { it.agent == "claude" }.mapNotNull { it.sessionId }.toSet())
    }

    @Test
    fun pruningKeepsTheLatestSessionOfEachProjectAndAgent() {
        val store = store()
        store.updateSettings { it.copy(retentionCount = 1) }
        store.saveRun(conversationRun("conv", "alpha", "claude", "s1", now + 1000, RunStatus.DONE))
        for (i in 1..3) {
            store.saveRun(conversationRun("other$i", "beta", "claude", null, now + 1000 + i * 1000L, RunStatus.DONE))
        }

        assertEquals(setOf("conv", "other3"), store.listAllRuns().map { it.runId }.toSet())
        assertEquals("s1", store.latestSessionId("alpha", "claude"))
    }
    @Test
    fun aPausedRunIsFinishedResumableAndNotMarkedInterruptedOnStartup() {
        val store = store()
        store.saveRun(RunRecord("rp", null, "rev", "claude", JobMode.ASK, RunStatus.PAUSED, now, sessionId = "s-p", source = RunSource.PROMPT))

        assertTrue(store().markInterruptedOnStartup().isEmpty())
        val rec = store().readRun(null, "rp")!!
        assertEquals(RunStatus.PAUSED, rec.status)
        assertEquals("s-p", rec.sessionId)
        assertTrue(RunStatus.PAUSED.isTerminal)
    }

    @Test
    fun deleteRunRemovesTheRecordAndItsLog() {
        val store = store()
        store.saveRun(RunRecord("rd", null, "rev", "claude", JobMode.ASK, RunStatus.DONE, now, source = RunSource.PROMPT))
        store.appendRunLog(null, "rd", "line")

        store.deleteRun(null, "rd")

        assertNull(store.readRun(null, "rd"))
        assertFalse(store.runDir(null, "rd").exists())
        assertEquals("", store.readRunLog(null, "rd"))
    }

    @Test
    fun deletingAContinuationClearsTheLinkOnTheRunItContinuedForTaskLessAndJobRuns() {
        val store = store()
        for (jobId in listOf(null, "j1")) {
            val prefix = jobId ?: "free"
            store.saveRun(
                RunRecord("$prefix-old", jobId, "rev", "claude", JobMode.ASK, RunStatus.DONE, now, sessionId = "s-1", source = RunSource.PROMPT, resumedByRunId = "$prefix-new"),
            )
            store.saveRun(
                RunRecord(
                    "$prefix-new",
                    jobId,
                    "rev",
                    "claude",
                    JobMode.ASK,
                    RunStatus.DONE,
                    now + 1000,
                    sessionId = "s-1",
                    source = RunSource.PROMPT,
                    resumedFromRunId = "$prefix-old",
                ),
            )

            store.deleteRun(jobId, "$prefix-new")

            assertNull(store.readRun(jobId, "$prefix-new"))
            val old = store.readRun(jobId, "$prefix-old")
            assertNotNull(old)
            assertNull(old?.resumedByRunId)
            assertEquals("s-1", old?.sessionId)
        }
    }
}

internal fun conversationRun(
    runId: String,
    projectId: String,
    agent: String,
    sessionId: String?,
    startedAtMs: Long,
    status: RunStatus,
): RunRecord =
    RunRecord(
        runId = runId,
        jobId = null,
        revision = "rev",
        agent = agent,
        mode = JobMode.ASK,
        status = status,
        startedAtMs = startedAtMs,
        sessionId = sessionId,
        projectId = projectId,
    )
