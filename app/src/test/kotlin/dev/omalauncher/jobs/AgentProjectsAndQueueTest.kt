package dev.omalauncher.jobs

import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.BridgeConsent
import dev.omalauncher.search.SavedScenarios
import dev.omalauncher.search.ScenarioKind
import dev.omalauncher.system.TaskCenter
import dev.omalauncher.system.TaskState
import dev.omalauncher.upgrade.Versioned
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File

class AgentProjectsAndQueueTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private var now = 1_700_000_000_000L

    private class ControllableExecutor : AgentExecutor {
        data class ActiveCall(
            val spec: JobSpec,
            val mode: JobMode,
            val resumeSessionId: String?,
            val onEvent: (ExecutorEvent) -> Unit,
        )

        val started = mutableListOf<ActiveCall>()

        override fun start(
            runId: String,
            spec: JobSpec,
            agent: Agent,
            mode: JobMode,
            resumeSessionId: String?,
            onEvent: (ExecutorEvent) -> Unit,
        ): AgentExecutorHandle {
            val call = ActiveCall(spec, mode, resumeSessionId, onEvent)
            started += call
            return object : AgentExecutorHandle {
                override fun answerApproval(
                    id: String,
                    allow: Boolean,
                    always: Boolean,
                    instead: String?,
                ) = Unit

                override fun answerQuestion(
                    id: String,
                    answer: String?,
                ) = Unit

                override fun cancel() {
                    onEvent(ExecutorEvent.Finished(130, null, cancelled = true))
                }
            }
        }
    }

    private fun guestResolver(root: File): (String) -> File? = { guestPath ->
        val norm = ProjectPathValidator.normalizeGuestPath(guestPath)
        if (norm == null) {
            null
        } else {
            File(root, norm.removePrefix("/"))
        }
    }

    private fun newStore() =
        JobStore(
            jobsDir = File(tmp.root, "jobs"),
            runsDir = File(tmp.root, "private-runs"),
            stateFile = File(tmp.root, "jobs-state.json"),
            clock = { now },
        )

    private fun newStrings() =
        JobRunnerStrings(
            allowLabel = "Allow",
            alwaysAllowLabel = "Always",
            allowAllLabel = "All",
            modeLabel = { mode -> mode.name },
            denyLabel = "Deny",
            resumeLabel = "Resume",
            eventText = { it.kind },
            approvalNeededDetail = { summary -> "Review: $summary" },
            interruptedSummary = "Interrupted",
            queuedDetail = "Queued",
            cancelledDetail = "Cancelled",
            resultText = { agent, status, _ -> "$agent: $status" },
        )

    @Test
    fun latestSessionReadsRunsFirstAndTheOldProjectFieldOnlyWithoutOne() {
        val file = File(tmp.root, "agent-projects.json")
        val project =
            JSONObject()
                .put("id", "alpha")
                .put("name", "Alpha")
                .put("workdir", "/root/alpha")
                .put("sessionRefs", JSONObject().put("claude", "legacy-sess"))
        file.writeText(Versioned.write(1, JSONObject().put("projects", JSONArray().put(project))))
        val resolver = guestResolver(tmp.newFolder("guest"))
        val runs = newStore()

        val projects = ProjectStore(file, resolver) { now }
        assertEquals("legacy-sess", projects.latestSession("alpha", "claude", runs))

        runs.saveRun(conversationRun("older", "alpha", "claude", "s1", now + 1000, RunStatus.DONE))
        runs.saveRun(conversationRun("newer", "alpha", "claude", "s2", now + 2000, RunStatus.FAILED))
        runs.saveRun(conversationRun("noId", "alpha", "claude", null, now + 3000, RunStatus.FAILED))
        runs.saveRun(conversationRun("other", "alpha", "codex", "c1", now + 4000, RunStatus.DONE))
        assertEquals("s2", projects.latestSession("alpha", "claude", runs))
        assertNull(projects.latestSession("alpha", "opencode", runs))

        projects.select("alpha")
        val reloaded = ProjectStore(file, resolver) { now }
        val emptyRuns =
            JobStore(
                jobsDir = File(tmp.root, "empty-jobs"),
                runsDir = File(tmp.root, "empty-runs"),
                stateFile = File(tmp.root, "empty-state.json"),
                clock = { now },
            )
        assertEquals("legacy-sess", reloaded.latestSession("alpha", "claude", emptyRuns))
    }

    @Test
    fun projectStoreValidatesPathsAndRevalidatesAtLaunch() {
        val guestRoot = tmp.newFolder("guest")
        val projADir = File(guestRoot, "root/alpha").apply { mkdirs() }
        val projBDir = File(guestRoot, "root/beta").apply { mkdirs() }
        val resolver = guestResolver(guestRoot)

        val store = ProjectStore(File(tmp.root, "agent-projects.json"), resolver) { now }
        assertTrue(store.create("Bad", "/root/../etc").isFailure)
        assertTrue(store.create("Missing", "/root/missing").isFailure)

        val a = store.create("Alpha", "~/alpha", preferredAgent = "claude").getOrThrow()
        val b = store.create("Beta", "/root/beta", preferredAgent = "codex").getOrThrow()
        assertEquals("/root/alpha", a.workdir)
        assertEquals("/root/beta", b.workdir)

        val reloaded = ProjectStore(File(tmp.root, "agent-projects.json"), resolver) { now }
        assertTrue(reloaded.validateForLaunch(a.id).isSuccess)

        projADir.deleteRecursively()
        assertTrue(reloaded.validateForLaunch(a.id).isFailure)
        assertTrue(reloaded.validateForLaunch(b.id).isSuccess)
        assertTrue(projBDir.isDirectory)
    }

    @Test
    fun versionedV1RunRecordMigratesCleanly() {
        val store = newStore()
        val dir = store.runDir("job1", "run-v1").apply { mkdirs() }
        val v1Json =
            JSONObject()
                .put("runId", "run-v1")
                .put("jobId", "job1")
                .put("revision", "abc")
                .put("agent", "claude")
                .put("mode", "ask")
                .put("status", "done")
                .put("startedAtMs", 1000L)
                .put("finishedAtMs", 2000L)
                .put("summary", "ok")
        Versioned.writeFile(File(dir, JobStore.RUN_FILE), 1, v1Json)

        val loaded = newStore().readRun("job1", "run-v1")
        assertNotNull(loaded)
        assertEquals(RunStatus.DONE, loaded?.status)
        assertEquals("ok", loaded?.summary)
        assertEquals(RunSource.MANUAL, loaded?.source)
        assertFalse(loaded?.pinned ?: true)
    }

    private class ResumeFixture(
        val store: JobStore,
        val exec: ControllableExecutor,
        val runner: JobRunner,
        val projectId: String,
    )

    private fun resumeFixture(): ResumeFixture {
        val guestRoot = tmp.newFolder("guest-resume")
        File(guestRoot, "root/proj").mkdirs()
        val resolver = guestResolver(guestRoot)
        val projects = ProjectStore(File(tmp.root, "projects-resume.json"), resolver) { now }
        val proj = projects.create("Proj", "/root/proj", "claude").getOrThrow()
        val store = newStore()
        val exec = ControllableExecutor()
        val runner =
            JobRunner(
                store = store,
                taskCenter = TaskCenter(clock = { now }),
                linkExecutor = exec,
                terminalExecutor = exec,
                strings = newStrings(),
                agents = AGENTS,
                clock = { now },
                projectStore = projects,
                resolveGuestFile = resolver,
            )
        return ResumeFixture(store, exec, runner, proj.id)
    }

    private fun runResumeTask(
        f: ResumeFixture,
        agent: String,
        resume: Boolean,
        projectId: String? = f.projectId,
    ): RunRecord {
        val spec = JobSpec(id = "task-resume", title = "Resume", agent = agent, prompt = "continue", projectId = projectId, mode = JobMode.ASK, resume = resume)
        f.store.saveFromUi(spec, agent, JobMode.ASK)
        return f.runner.startJob(spec)!!
    }

    @Test
    fun aTaskWithResumeContinuesTheLatestSessionOfItsAgentInItsProject() {
        val f = resumeFixture()
        f.store.saveRun(conversationRun("older", f.projectId, "claude", "s1", now + 1000, RunStatus.DONE))
        f.store.saveRun(conversationRun("newer", f.projectId, "claude", "s2", now + 2000, RunStatus.DONE))

        val rec = runResumeTask(f, "claude", resume = true)

        assertEquals("s2", f.exec.started.single().resumeSessionId)
        assertEquals("s2", f.store.readRun("task-resume", rec.runId)?.sessionId)
        assertEquals(listOf("dispatched"), f.store.readRun("task-resume", rec.runId)?.timeline?.map { it.kind })
    }

    @Test
    fun aTaskWithoutResumeStartsFreshEvenWhenASessionExists() {
        val f = resumeFixture()
        f.store.saveRun(conversationRun("older", f.projectId, "claude", "s1", now + 1000, RunStatus.DONE))

        runResumeTask(f, "claude", resume = false)

        assertNull(f.exec.started.single().resumeSessionId)
    }

    @Test
    fun aTaskWithResumeStartsFreshAndRecordsWhyWhenItsProjectHasNoSession() {
        val f = resumeFixture()

        val rec = runResumeTask(f, "claude", resume = true)

        assertNull(f.exec.started.single().resumeSessionId)
        assertEquals(listOf("resume-no-session", "dispatched"), f.store.readRun("task-resume", rec.runId)?.timeline?.map { it.kind })
    }

    @Test
    fun aTaskWithResumeStartsFreshWhenItsAgentCannotResume() {
        val f = resumeFixture()
        f.store.saveRun(conversationRun("kiro-old", f.projectId, "kiro-cli", "k-1", now + 1000, RunStatus.DONE))

        val rec = runResumeTask(f, "kiro-cli", resume = true)

        assertNull(f.exec.started.single().resumeSessionId)
        assertEquals(listOf("resume-agent-cannot-resume", "dispatched"), f.store.readRun("task-resume", rec.runId)?.timeline?.map { it.kind })
    }

    @Test
    fun aTaskWithResumeStartsFreshAndRecordsWhyWhenAnActiveRunHoldsTheSession() {
        val f = resumeFixture()
        f.runner.openConversation(RunSource.PROMPT, "claude", f.projectId, "/root/proj", "work", JobMode.ASK, sessionId = "s1")

        val rec = runResumeTask(f, "claude", resume = true)

        assertNull(f.exec.started.single().resumeSessionId)
        assertEquals(listOf("resume-session-busy", "dispatched"), f.store.readRun("task-resume", rec.runId)?.timeline?.map { it.kind })
    }

    @Test
    fun aTaskWithResumeAndNoProjectStartsFreshAndRecordsWhy() {
        val f = resumeFixture()

        val rec = runResumeTask(f, "claude", resume = true, projectId = null)

        assertNull(f.exec.started.single().resumeSessionId)
        assertEquals(listOf("resume-no-project", "dispatched"), f.store.readRun("task-resume", rec.runId)?.timeline?.map { it.kind })
    }

    @Test
    fun queueExcludesSimultaneousProjectWritersCoalescesScheduleAndRechecksAtDispatch() {
        val guestRoot = tmp.newFolder("guest-q")
        File(guestRoot, "root/proj").mkdirs()
        val resolver = guestResolver(guestRoot)
        val projects = ProjectStore(File(tmp.root, "projects.json"), resolver) { now }
        val proj = projects.create("Proj", "/root/proj", "claude").getOrThrow()

        val store = newStore()
        val center = TaskCenter(clock = { now })
        val exec = ControllableExecutor()
        val runner =
            JobRunner(
                store = store,
                taskCenter = center,
                linkExecutor = exec,
                terminalExecutor = exec,
                strings = newStrings(),
                agents = AGENTS,
                clock = { now },
                projectStore = projects,
                resolveGuestFile = resolver,
            )

        val spec1 = JobSpec(id = "j1", title = "Job 1", agent = "claude", prompt = "secret prompt 1", projectId = proj.id, mode = JobMode.ASK)
        val spec2 = JobSpec(id = "j2", title = "Job 2", agent = "claude", prompt = "secret prompt 2", projectId = proj.id, mode = JobMode.ASK)
        val specRo = JobSpec(id = "jro", title = "Job RO", agent = "claude", prompt = "read only", projectId = proj.id, mode = JobMode.READ_ONLY)
        store.saveFromUi(spec1, "claude", JobMode.ASK)
        store.saveFromUi(spec2, "claude", JobMode.ASK)
        store.saveFromUi(specRo, "claude", JobMode.READ_ONLY)

        val r1 = runner.startJob(spec1, source = RunSource.SCHEDULED)!!
        assertEquals(RunStatus.RUNNING, r1.status)
        val coalesced = runner.startJob(spec1, source = RunSource.SCHEDULED)!!
        assertEquals(r1.runId, coalesced.runId)

        val r2 = runner.startJob(spec2, source = RunSource.MANUAL)!!
        assertEquals(RunStatus.QUEUED, r2.status)
        assertEquals(listOf(r2.runId), runner.queuedRunIds())

        val rRo = runner.startJob(specRo, source = RunSource.MANUAL)!!
        assertEquals(RunStatus.RUNNING, rRo.status)
        assertEquals(2, exec.started.size)

        val task2 = center.tasks.value.first { it.id == "agent-job:${r2.runId}" }
        assertEquals(TaskState.QUEUED, task2.state)
        assertFalse(task2.title.contains("secret prompt"))

        exec.started[0].onEvent(ExecutorEvent.Finished(0, "done1"))
        assertEquals(3, exec.started.size)
        val after2 = store.readRun("j2", r2.runId)!!
        assertEquals(RunStatus.RUNNING, after2.status)
        assertTrue(runner.queuedRunIds().isEmpty())

        val spec3 = JobSpec(id = "j3", title = "Job 3", agent = "claude", prompt = "p3", projectId = proj.id, mode = JobMode.ASK)
        store.saveFromUi(spec3, "claude", JobMode.ASK)
        val r3 = runner.startJob(spec3)!!
        assertEquals(RunStatus.QUEUED, r3.status)
        runner.cancelRun(r3.runId)
        assertEquals(RunStatus.CANCELLED, store.readRun("j3", r3.runId)?.status)
    }

    @Test
    fun backgroundTitleIsTheFirstNonBlankLine() {
        assertEquals("Fix the build", JobSpec.titleFromPrompt("\n  Fix the build  \nand the tests"))
        assertEquals("x".repeat(JobSpec.TITLE_MAX_LENGTH), JobSpec.titleFromPrompt("x".repeat(80)))
        assertEquals("", JobSpec.titleFromPrompt(" \n  "))
    }

    @Test
    fun projectErrorsNameTheirProblem() {
        val guestRoot = tmp.newFolder("guest-problems")
        val store = ProjectStore(File(tmp.root, "problem-projects.json"), guestResolver(guestRoot)) { now }
        fun problemOf(result: Result<AgentProject>) = (result.exceptionOrNull() as ProjectException).problem
        assertEquals(ProjectProblem.NAME_REQUIRED, problemOf(store.create(" ", "/root")))
        assertEquals(ProjectProblem.FOLDER_INVALID, problemOf(store.create("Bad", "/root/../etc")))
        assertEquals(ProjectProblem.FOLDER_MISSING, problemOf(store.create("Missing", "/root/missing")))
        assertEquals(ProjectProblem.NOT_FOUND, problemOf(store.update("nope", name = "x")))
        assertEquals(ProjectProblem.NOT_FOUND, problemOf(store.validateForLaunch("nope")))
    }

    @Test
    fun interruptedRunResumesOnlyOnceAndRerunStartsFresh() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val exec = ControllableExecutor()
        val runner = JobRunner(store, center, exec, exec, newStrings(), AGENTS, clock = { now })

        val spec = JobSpec(id = "j-int", title = "Interruptible", agent = "claude", prompt = "go", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val r1 = runner.startJob(spec)!!
        exec.started[0].onEvent(ExecutorEvent.Session("sess-xyz"))

        val restartedStore =
            JobStore(
                jobsDir = File(tmp.root, "jobs"),
                runsDir = File(tmp.root, "private-runs"),
                stateFile = File(tmp.root, "jobs-state.json"),
                clock = { now + 1000L },
            )
        val runner2 = JobRunner(restartedStore, TaskCenter(clock = { now }), exec, exec, newStrings(), AGENTS, clock = { now + 1000L })
        val interrupted = runner2.markInterruptedOnStartup()
        assertEquals(1, interrupted.size)
        assertEquals(RunStatus.INTERRUPTED, interrupted[0].status)

        val resumed = (runner2.resumeRun("j-int", r1.runId) as ResumeResult.Started).record
        assertEquals("sess-xyz", exec.started[1].resumeSessionId)
        assertEquals(ResumeResult.Refused(ResumeRefusal.ALREADY_RESUMED), runner2.resumeRun("j-int", r1.runId))

        val rerun = (runner2.rerunWith("j-int", r1.runId, promptOverride = "fresh prompt") as RerunResult.Started).record
        assertNotEquals(r1.runId, rerun.runId)
        assertNull(exec.started[2].resumeSessionId)
    }

    @Test
    fun stagingDetectsConflictsAppliesAtomicallyAndLogsAudit() {
        val guestRoot = tmp.newFolder("guest-stage")
        val workdir = File(guestRoot, "root/app").apply { mkdirs() }
        val targetFile = File(workdir, "hello.txt").apply { writeText("v1") }
        val resolver = guestResolver(guestRoot)

        val projects = ProjectStore(File(tmp.root, "projects-s.json"), resolver) { now }
        val proj = projects.create("App", "/root/app", "claude").getOrThrow()
        val consent = BridgeConsent(tmp.root, clock = { now })
        val store = newStore()
        val exec = ControllableExecutor()
        val runner =
            JobRunner(
                store = store,
                taskCenter = TaskCenter(clock = { now }),
                linkExecutor = exec,
                terminalExecutor = exec,
                strings = newStrings(),
                agents = AGENTS,
                clock = { now },
                projectStore = projects,
                resolveGuestFile = resolver,
                onAuditDecision = { op, dec, reason -> consent.recordExternalDecision(op, dec, reason) },
            )

        val spec = JobSpec(id = "j-stage", title = "Stage", agent = "claude", prompt = "edit", projectId = proj.id, mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val attach = AttachmentSource("note.txt", "text/plain") { ByteArrayInputStream("hi".toByteArray()) }
        val rec = runner.startJob(spec, attachments = listOf(attach), stageChanges = true)!!
        assertEquals(RunStagingStatus.STAGED, rec.stagingStatus)
        assertEquals(1, rec.attachments.size)
        val prematureApply = runner.applyStagedRun("j-stage", rec.runId)
        assertTrue(prematureApply is ApplyStagingResult.Failed)
        assertTrue(targetFile.isFile)

        val stagedPath = exec.started[0].spec.workdir!!
        val stagedWorkHost = resolver(stagedPath)!!
        File(stagedWorkHost, "hello.txt").writeText("v2-from-agent")
        exec.started[0].onEvent(ExecutorEvent.Finished(0, "edited"))

        targetFile.writeText("v-external-edit")
        val conflictRes = runner.applyStagedRun("j-stage", rec.runId)
        assertTrue(conflictRes is ApplyStagingResult.Conflict)
        assertEquals("v-external-edit", targetFile.readText())

        targetFile.writeText("v1")
        val okRes = runner.applyStagedRun("j-stage", rec.runId)
        assertTrue(okRes is ApplyStagingResult.Applied)
        assertEquals("v2-from-agent", targetFile.readText())
        assertTrue(consent.audit.value.any { it.operation == "staging_apply" })
    }

    @Test
    fun pinnedRunsSurviveRetentionAndApprovedJobsBindToScenarios() {
        val store = newStore()
        store.updateSettings { it.copy(retentionCount = 1) }

        val r1 = RunRecord("r1", "j", "rev", "claude", JobMode.READ_ONLY, RunStatus.DONE, 100L, 200L, pinned = true)
        val r2 = RunRecord("r2", "j", "rev", "claude", JobMode.READ_ONLY, RunStatus.DONE, 300L, 400L)
        val r3 = RunRecord("r3", "j", "rev", "claude", JobMode.READ_ONLY, RunStatus.DONE, 500L, 600L)
        store.saveRun(r1)
        store.saveRun(r2)
        store.saveRun(r3)

        val remaining = store.listRuns("j").map { it.runId }.toSet()
        assertTrue("r1" in remaining)
        assertTrue("r3" in remaining)
        assertFalse("r2" in remaining)

        store.eraseHistory("j", includePinned = false)
        assertEquals(listOf("r1"), store.listRuns("j").map { it.runId })

        val scenarios = SavedScenarios(File(tmp.root, SavedScenarios.FILE_NAME))
        val spec = JobSpec(id = "sc-job", title = "Morning", agent = "claude", prompt = "summarize")
        assertFalse(scenarios.bindApprovedJob(spec, approved = false))
        store.saveFromUi(spec, "claude", JobMode.READ_ONLY)
        assertTrue(scenarios.bindApprovedJob(spec, approved = true))
        val list = scenarios.list()
        assertEquals(1, list.size)
        assertEquals(ScenarioKind.AGENT, list[0].kind)
        assertNotNull(scenarios.approvedJobFor(list[0].id, store))
    }

    @Test
    fun queuedPromptDoesNotInheritLaterApprovalAndStagingFailureDoesNotDirectWrite() {
        val guestRoot = tmp.newFolder("guest-q2")
        val projDir = File(guestRoot, "root/proj").apply { mkdirs() }
        val resolver = guestResolver(guestRoot)
        val projects = ProjectStore(File(tmp.root, "projects-q2.json"), resolver) { now }
        val proj = projects.create("Proj", "/root/proj", "claude").getOrThrow()

        val store = newStore()
        val center = TaskCenter(clock = { now })
        val exec = ControllableExecutor()
        val runner =
            JobRunner(
                store = store,
                taskCenter = center,
                linkExecutor = exec,
                terminalExecutor = exec,
                strings = newStrings(),
                agents = AGENTS,
                clock = { now },
                projectStore = projects,
                resolveGuestFile = resolver,
            )

        val spec1 = JobSpec(id = "j1", title = "Job 1", agent = "claude", prompt = "prompt 1", projectId = proj.id, mode = JobMode.ASK)
        val spec2 = JobSpec(id = "j2", title = "Job 2", agent = "claude", prompt = "prompt 2", projectId = proj.id, mode = JobMode.ASK)
        store.saveFromUi(spec1, "claude", JobMode.ASK)
        store.saveFromUi(spec2, "claude", JobMode.ASK)

        val r1 = runner.startJob(spec1, source = RunSource.SCHEDULED)!!
        assertEquals(RunStatus.RUNNING, r1.status)
        val r2 = runner.startJob(spec2, source = RunSource.MANUAL)!!
        assertEquals(RunStatus.QUEUED, r2.status)

        store.saveFromUi(spec2.copy(prompt = "Revised", mode = JobMode.FULL), "claude", JobMode.FULL)
        exec.started[0].onEvent(ExecutorEvent.Finished(0, "done1"))
        assertEquals("Old prompt must not run under the new approval", 1, exec.started.size)
        assertEquals(RunStatus.SKIPPED, store.readRun("j2", r2.runId)?.status)

        for (i in 0..2001) File(projDir, "f$i.txt").writeText("x")
        val bigSpec = JobSpec(id = "j-big", title = "Big", agent = "claude", prompt = "edit", projectId = proj.id, mode = JobMode.ASK)
        store.saveFromUi(bigSpec, "claude", JobMode.ASK)
        val bigRec = runner.startJob(bigSpec, stageChanges = true)!!
        assertEquals(RunStatus.SKIPPED, bigRec.status)
        assertEquals(1, exec.started.size)
    }

    @Test
    fun review_staleManualDispatchCannotUseAnotherRevisionsFullApproval() {
        val store = newStore()
        val exec = ControllableExecutor()
        val runner = JobRunner(
            store = store,
            taskCenter = TaskCenter(clock = { now }),
            linkExecutor = exec,
            terminalExecutor = exec,
            strings = newStrings(),
            agents = AGENTS,
            clock = { now },
        )
        val old = JobSpec(id = "manual", title = "Manual", agent = "claude", prompt = "old", mode = JobMode.ASK)
        store.saveFromUi(old, "claude", JobMode.ASK)
        val row = store.find(old.id)!!
        store.saveFromUi(old.copy(prompt = "new", mode = JobMode.FULL), "claude", JobMode.FULL)
        runner.startJob(row.spec)
        assertTrue("Unexpected dispatch: " + exec.started.map { it.spec.prompt to it.mode }, exec.started.isEmpty())
    }
}
