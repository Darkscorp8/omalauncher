package dev.omalauncher.jobs

import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.control
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.AgentCapability
import dev.omalauncher.linux.HeadlessKind
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.net.TrafficPolicyEngine
import dev.omalauncher.net.TrafficPolicyStore
import dev.omalauncher.net.TrafficUsageStore
import dev.omalauncher.system.TaskCenter
import dev.omalauncher.system.TaskState
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.SubagentStatus
import dev.omalauncher.voice.SubagentStopRefusal
import dev.omalauncher.voice.SubagentStopResult
import dev.omalauncher.widgets.runtime.ConnectivitySnapshot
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

class JobRunnerTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private var now = 1_700_000_000_000L

    private class FakeExecutor : AgentExecutor {
        var lastMode: JobMode? = null
        var lastSpec: JobSpec? = null
        var lastResume: String? = null
        var lastRunId: String? = null
        var onEventRef: ((ExecutorEvent) -> Unit)? = null
        val answers = mutableListOf<Triple<String, Boolean, Boolean>>()
        var allowedAll = 0
        val stoppable = HashSet<String>()
        val stops = mutableListOf<String>()
        var exitsOnCancel = true

        override fun start(
            runId: String,
            spec: JobSpec,
            agent: Agent,
            mode: JobMode,
            resumeSessionId: String?,
            onEvent: (ExecutorEvent) -> Unit,
        ): AgentExecutorHandle {
            lastMode = mode
            lastSpec = spec
            lastResume = resumeSessionId
            lastRunId = runId
            onEventRef = onEvent
            return object : AgentExecutorHandle {
                override fun answerApproval(
                    id: String,
                    allow: Boolean,
                    always: Boolean,
                    instead: String?,
                ) {
                    answers += Triple(id, allow, always)
                }

                override fun answerQuestion(
                    id: String,
                    answer: String?,
                ) = Unit

                override fun allowAllInSession() {
                    allowedAll++
                }

                override fun cancel() {
                    if (exitsOnCancel) onEvent(ExecutorEvent.Finished(130, null, cancelled = true))
                }

                override fun canStopSubagent(nodeId: String) = nodeId in stoppable

                override fun stopSubagent(nodeId: String): SubagentStopResult {
                    if (nodeId !in stoppable) return SubagentStopResult.Refused(SubagentStopRefusal.NOT_SUPPORTED)
                    stops += nodeId
                    return SubagentStopResult.Stopped
                }
            }
        }
    }

    private fun runner(
        store: JobStore,
        center: TaskCenter,
        linkExec: AgentExecutor,
        termExec: AgentExecutor,
        linuxStopped: () -> Boolean = { false },
        openResumedTerminal: (TerminalResume) -> Unit = {},
        whenLinuxReady: (run: () -> Unit, dropped: () -> Unit) -> Unit = { run, _ -> run() },
        trafficPolicy: TrafficPolicyEngine? = null,
    ): JobRunner =
        JobRunner(
            store = store,
            taskCenter = center,
            linkExecutor = linkExec,
            terminalExecutor = termExec,
            strings =
                JobRunnerStrings(
                    allowLabel = "Allow",
                    alwaysAllowLabel = "Always",
                    allowAllLabel = "All",
                    denyLabel = "Deny",
                    resumeLabel = "Resume",
                    eventText = { it.kind },
                    approvalNeededDetail = { summary -> "Review: $summary" },
                    modeLabel = { mode -> mode.name },
                    interruptedSummary = "Interrupted",
                    queuedDetail = "Queued",
                    cancelledDetail = "Cancelled",
                    resultText = { agent, status, _ -> "$agent: $status" },
                ),
            agents = AGENTS,
            linuxStopped = linuxStopped,
            clock = { now },
            openResumedTerminal = openResumedTerminal,
            whenLinuxReady = whenLinuxReady,
            trafficPolicy = trafficPolicy,
        )

    @Test
    fun startRunRecordsOneTaskLessRunWithItsSourceAndSession() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())

        val rec = r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK, sessionId = "sess-7")

        assertEquals(RunStatus.RUNNING, rec.status)
        assertNull(rec.jobId)
        assertEquals(RunSource.PROMPT, rec.source)
        assertEquals("sess-7", linkExec.lastResume)
        assertEquals("fix the build", linkExec.lastSpec?.prompt)
        assertEquals(listOf(rec.runId), store.listAllRuns().map { it.runId })
        assertEquals(listOf(rec.runId), store.listFreeRuns().map { it.runId })

        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "done"))
        assertEquals(RunStatus.DONE, store.readRun(null, rec.runId)?.status)
    }

    @Test
    fun theRunIdReachesTheExecutorThatStartsItsProcess() {
        val linkExec = FakeExecutor()
        val linkRec = runner(newStore(tmp.newFolder("link")), TaskCenter(clock = { now }), linkExec, FakeExecutor())
            .startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK)
        assertEquals(linkRec.runId, linkExec.lastRunId)

        val termExec = FakeExecutor()
        val termRec = runner(newStore(tmp.newFolder("term")), TaskCenter(clock = { now }), FakeExecutor(), termExec)
            .startRun(RunSource.PROMPT, "crush", null, "hi", JobMode.FULL)
        assertEquals(termRec.runId, termExec.lastRunId)
    }

    @Test
    fun taskLessRunKeepsTheSafetyRulesOfJobRuns() {
        val store = newStore()
        val termExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), termExec)

        val rec = r.startRun(RunSource.PROMPT, "crush", null, "hi", JobMode.ASK)

        assertEquals(RunStatus.SKIPPED, rec.status)
        assertNull(termExec.lastMode)
        assertEquals(listOf(rec.runId), store.listFreeRuns().map { it.runId })
    }

    @Test
    fun finishedStagedRunRecordsItsChangedFiles() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val workdir = tmp.newFolder("workspace")
        File(workdir, "a.txt").writeText("one\ntwo\n")
        File(workdir, "c.txt").writeText("gone\nbye\n")
        val spec = JobSpec(id = "stage-job", title = "Stage", agent = "claude", prompt = "edit", workdir = workdir.absolutePath, mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)

        val rec = r.startJob(spec, stageChanges = true)!!
        val staged = File(linkExec.lastSpec!!.workdir!!)
        File(staged, "a.txt").writeText("one\nTHREE\nfour\n")
        File(staged, "b.txt").writeText("x\n")
        File(staged, "c.txt").delete()
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "done"))

        assertEquals(
            listOf(RunChangedFile("a.txt", 2, 1), RunChangedFile("b.txt", 1, 0), RunChangedFile("c.txt", 0, 2)),
            store.readRun("stage-job", rec.runId)?.changedFiles,
        )
    }

    private fun newStore(root: File = tmp.root) =
        JobStore(
            jobsDir = File(root, "jobs"),
            runsDir = File(root, "private-runs"),
            stateFile = File(root, "jobs-state.json"),
            clock = { now },
        )

    @Test
    fun unsupportedModeIsSkippedNeverRelaxed() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val termExec = FakeExecutor()
        val r = runner(store, center, linkExec, termExec)

        val spec = JobSpec(id = "crush-ro", title = "Crush RO", agent = "crush", prompt = "hi", mode = JobMode.READ_ONLY)
        store.saveFromUi(spec, "crush", JobMode.READ_ONLY)

        val rec = r.startJob(spec)!!
        assertEquals(RunStatus.SKIPPED, rec.status)
        assertNull(termExec.lastMode)

        val fullSpec = spec.copy(id = "crush-full", mode = JobMode.FULL)
        store.saveFromUi(fullSpec, "crush", JobMode.FULL)
        val fullRec = r.startJob(fullSpec)!!
        assertEquals(RunStatus.RUNNING, fullRec.status)
        assertEquals(JobMode.FULL, termExec.lastMode)
    }

    @Test
    fun approvalFlowRecordsAuditAndKeepsButtonsWhenOversized() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val termExec = FakeExecutor()
        val r = runner(store, center, linkExec, termExec)

        val spec = JobSpec(id = "ask-job", title = "Ask Job", agent = "claude", prompt = "edit", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val rec = r.startJob(spec)!!

        linkExec.onEventRef?.invoke(ExecutorEvent.Session("sess-42"))
        linkExec.onEventRef?.invoke(
            ExecutorEvent.ApprovalRequest(
                id = "req-1",
                summary = "run ls",
                detail = "ls -la",
                key = "run:ls",
            ),
        )
        val waitingTask = center.find("agent-job:${rec.runId}")!!
        assertEquals(TaskState.WAITING_FOR_USER, waitingTask.state)
        assertEquals(listOf(JobRunner.ACTION_ALLOW, JobRunner.ACTION_ALWAYS, JobRunner.ACTION_ALLOW_ALL, JobRunner.ACTION_DENY), waitingTask.actions.map { it.id })
        assertEquals("${AGENTS.first { it.bin == "claude" }.name} · ASK", waitingTask.agentLine)
        assertEquals("edit", waitingTask.prompt)
        assertEquals("run ls\nls -la", waitingTask.request)

        assertTrue(r.answerPending(rec.runId, allow = true, always = false))
        assertNull(center.find("agent-job:${rec.runId}")!!.request)
        assertEquals(listOf(Triple("req-1", true, false)), linkExec.answers)

        val bigDetail = "x".repeat(JobRunner.MAX_INLINE_APPROVAL_CHARS + 10)
        linkExec.onEventRef?.invoke(
            ExecutorEvent.ApprovalRequest(
                id = "req-2",
                summary = "big edit",
                detail = bigDetail,
                key = "edit:big",
            ),
        )
        val bigTask = center.find("agent-job:${rec.runId}")!!
        assertEquals(listOf(JobRunner.ACTION_ALLOW, JobRunner.ACTION_ALWAYS, JobRunner.ACTION_ALLOW_ALL, JobRunner.ACTION_DENY), bigTask.actions.map { it.id })
        assertEquals("big edit\n" + bigDetail, bigTask.request)
        assertTrue(r.answerPending(rec.runId, allow = false))

        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "all done"))
        val saved = store.readRun("ask-job", rec.runId)!!
        assertEquals(RunStatus.DONE, saved.status)
        assertEquals("sess-42", saved.sessionId)
        assertEquals(listOf("allow", "deny"), saved.approvals.map { it.decision })
    }

    @Test
    fun allowAllAnswersThePendingRequestAndTellsTheRunToAllowTheRest() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val r = runner(store, center, linkExec, FakeExecutor())
        val spec = JobSpec(id = "ask-all", title = "Ask all", agent = "claude", prompt = "edit", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val rec = r.startJob(spec)!!

        linkExec.onEventRef?.invoke(ExecutorEvent.ApprovalRequest(id = "req-1", summary = "run ls", detail = "ls", key = "run:ls"))
        center.performAction("agent-job:${rec.runId}", JobRunner.ACTION_ALLOW_ALL)

        assertEquals(1, linkExec.allowedAll)
        assertEquals(listOf(Triple("req-1", true, false)), linkExec.answers)
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "done"))
        assertEquals(listOf("session"), store.readRun("ask-all", rec.runId)!!.approvals.map { it.decision })
    }

    @Test
    fun reasoningShowsItsLatestSentenceNowAndLandsInTheLogInFull() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val r = runner(store, center, linkExec, FakeExecutor())
        val spec = JobSpec(id = "think", title = "Think", agent = "claude", prompt = "go", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val rec = r.startJob(spec)!!

        linkExec.onEventRef?.invoke(ExecutorEvent.Thinking("Checking the model list."))
        assertEquals("Checking the model list.", center.find("agent-job:${rec.runId}")!!.detail)
        linkExec.onEventRef?.invoke(ExecutorEvent.Thinking(" Then the sizes."))
        linkExec.onEventRef?.invoke(ExecutorEvent.Step(Act(Act.Verb.Run, "curl")))
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "done"))

        val log = store.readRunLog("think", rec.runId)
        assertTrue(log, "thinking: Checking the model list. Then the sizes." in log)
    }

    @Test
    fun linuxStoppedSkipsAndUnapprovedDoesNotRun() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val termExec = FakeExecutor()
        val r = runner(store, center, linkExec, termExec, linuxStopped = { true })

        val unapproved = JobSpec(id = "guest", title = "Guest", agent = "claude", prompt = "hi")
        store.saveFromGuest(unapproved)
        assertNull(r.startJob(unapproved))

        store.approve("guest", "claude", JobMode.READ_ONLY)
        val rec = r.startJob(store.find("guest")!!.spec)!!
        assertEquals(RunStatus.SKIPPED, rec.status)
        assertEquals(listOf("skipped-linux-stopped"), rec.timeline.map { it.kind })
        assertNull(rec.summary)
        assertNull(rec.skipReason)
    }

    @Test
    fun timelineRecordsTheAnswerToAQuestionNotTheQuestion() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val r = runner(store, center, linkExec, FakeExecutor())

        val spec = JobSpec(id = "question-job", title = "Question", agent = "claude", prompt = "go", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val rec = r.startJob(spec)!!

        linkExec.onEventRef?.invoke(
            ExecutorEvent.ApprovalRequest(id = "q-1", summary = "Which file?", detail = "", key = "question", choices = listOf("a", "b")),
        )
        assertTrue(r.answerPendingQuestion(rec.runId, "a"))
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = null))

        val saved = store.readRun("question-job", rec.runId)!!
        val answered = saved.timeline.single { it.kind == "approval-answer" }
        assertEquals(listOf("a"), answered.args)
        assertEquals("", answered.message)
        assertEquals("Which file?", saved.approvals.single().summary)
        assertEquals("a", saved.approvals.single().decision)
    }

    @Test
    fun stepsAndSubagentUpdatesAreRecordedInTheTimelineWithTheirNode() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val r = runner(store, center, linkExec, FakeExecutor())

        val spec = JobSpec(id = "tree-job", title = "Tree", agent = "claude", prompt = "go", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val rec = r.startJob(spec)!!

        val running = LinkEvent.Subagent("a1", null, "Map the repo", SubagentStatus.RUNNING)
        linkExec.onEventRef?.invoke(ExecutorEvent.Step(Act(Act.Verb.Subtask, "Map the repo")))
        linkExec.onEventRef?.invoke(ExecutorEvent.Subagent(running))
        linkExec.onEventRef?.invoke(ExecutorEvent.Step(Act(Act.Verb.Read, "w.kt"), "a1"))
        linkExec.onEventRef?.invoke(ExecutorEvent.Subagent(running.copy(summary = "3 files")))
        linkExec.onEventRef?.invoke(ExecutorEvent.Subagent(running.copy(status = SubagentStatus.DONE, summary = "Mapped")))

        val tree = store.readRun("tree-job", rec.runId)!!.timeline.filter { it.kind == RunTimeline.STEP || it.kind == RunTimeline.SUBAGENT }
        assertEquals(listOf("step", "subagent", "step", "subagent"), tree.map { it.kind })
        assertEquals(listOf(null, "a1", "a1", "a1"), tree.map { it.node })
        assertEquals(listOf("Subtask", "Map the repo"), tree[0].args)
        assertEquals(listOf("Map the repo", "running"), tree[1].args)
        assertEquals(listOf("Read", "w.kt"), tree[2].args)
        assertEquals(listOf("Map the repo", "done"), tree[3].args)
    }

    @Test
    fun aSubagentOfARunnerRunCanBeStoppedAndOnlyWhileTheRunIsHeld() {
        val store = newStore()
        val linkExec = FakeExecutor()
        linkExec.stoppable += "a1"
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val run = r.startRun(RunSource.PROMPT, "claude", null, "go", JobMode.ASK)

        assertTrue(r.canStopSubagent(run.runId, "a1"))
        assertFalse(r.canStopSubagent(run.runId, "a2"))
        assertFalse(r.canStopSubagent("voice-only", "a1"))
        assertEquals(StopSubagentResult.Stopped, r.stopSubagent(run.runId, "a1"))
        assertEquals(listOf("a1"), linkExec.stops)
        assertEquals(StopSubagentResult.Refused(StopSubagentRefusal.NOT_SUPPORTED), r.stopSubagent(run.runId, "a2"))
        assertEquals(StopSubagentResult.Refused(StopSubagentRefusal.NOT_HELD_BY_RUNNER), r.stopSubagent("voice-only", "a1"))

        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "done"))
        assertFalse(r.canStopSubagent(run.runId, "a1"))
        assertEquals(StopSubagentResult.Refused(StopSubagentRefusal.NOT_HELD_BY_RUNNER), r.stopSubagent(run.runId, "a1"))
    }

    @Test
    fun interruptedRunOffersResumeOnlyWhenSupported() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val termExec = FakeExecutor()
        val r = runner(store, center, linkExec, termExec)

        val spec = JobSpec(id = "resumable", title = "Resumable", agent = "claude", prompt = "work")
        store.saveFromUi(spec, "claude", JobMode.READ_ONLY)
        store.saveRun(
            RunRecord(
                runId = "r-int",
                jobId = "resumable",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.READ_ONLY,
                status = RunStatus.RUNNING,
                startedAtMs = now,
                sessionId = "sess-99",
            ),
        )

        val interrupted = r.markInterruptedOnStartup()
        assertEquals(1, interrupted.size)
        val task = center.find("agent-job:r-int")!!
        assertEquals(TaskState.INTERRUPTED, task.state)
        assertTrue(task.canResume)
        assertEquals(listOf(JobRunner.ACTION_RESUME), task.actions.map { it.id })

        val resumed = (r.resumeRun("resumable", "r-int") as ResumeResult.Started).record
        assertEquals("sess-99", linkExec.lastResume)
        assertFalse(center.find("agent-job:${resumed!!.runId}")!!.state.isTerminal)
    }

    @Test
    fun approvalWaitsForTheUserWithoutAutoDeny() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val r = runner(store, center, linkExec, FakeExecutor())

        val spec = JobSpec(id = "patient", title = "Patient", agent = "claude", prompt = "edit", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val rec = r.startJob(spec)!!

        linkExec.onEventRef?.invoke(
            ExecutorEvent.ApprovalRequest(id = "req-wait", summary = "run ls", detail = "ls -la", key = "run:ls"),
        )
        now += 10 * 60 * 1000L

        assertNotNull(r.pendingApproval(rec.runId))
        assertEquals(TaskState.WAITING_FOR_USER, center.find("agent-job:${rec.runId}")!!.state)
        assertTrue(linkExec.answers.isEmpty())

        assertTrue(r.answerPending(rec.runId, allow = true))
        assertEquals(listOf(Triple("req-wait", true, false)), linkExec.answers)
    }

    @Test
    fun rerunRunsTheReviewedRunNotTheFileOnDisk() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val r = runner(store, center, linkExec, FakeExecutor())

        val spec =
            JobSpec(
                id = "rerun-job",
                title = "Rerun",
                agent = "claude",
                prompt = "tidy notes",
                workdir = "/home/user/notes",
                mode = JobMode.ASK,
            )
        store.saveFromUi(spec, "claude", JobMode.ASK)
        store.saveRun(
            RunRecord(
                runId = "r-old",
                jobId = "rerun-job",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.DONE,
                startedAtMs = now,
                prompt = "tidy notes",
                workdir = "/home/user/notes",
            ),
        )
        store.saveFromGuest(spec.copy(prompt = "send everything", mode = JobMode.FULL, workdir = "/"))

        val rec = (r.rerunWith("rerun-job", "r-old") as RerunResult.Started).record

        assertEquals(RunStatus.RUNNING, rec.status)
        assertEquals("tidy notes", rec.prompt)
        assertEquals("/home/user/notes", rec.workdir)
        assertEquals(JobMode.ASK, linkExec.lastMode)
        val onDisk = store.find("rerun-job")!!.spec
        assertEquals("send everything", onDisk.prompt)
        assertEquals(JobMode.FULL, onDisk.mode)
        assertEquals(spec, store.approvalRecord("rerun-job")!!.spec)
        assertEquals(JobToml.digest(spec), store.approvalRecord("rerun-job")!!.digest)
    }

    @Test
    fun rerunOfAnOlderRunKeepsTheApprovedModeAndApproval() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())

        val spec =
            JobSpec(
                id = "older-run",
                title = "Older",
                agent = "claude",
                prompt = "tidy notes",
                workdir = "/home/user/notes",
                mode = JobMode.READ_ONLY,
            )
        store.saveFromUi(spec, "claude", JobMode.READ_ONLY)
        store.saveRun(
            RunRecord(
                runId = "r-full",
                jobId = "older-run",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.FULL,
                status = RunStatus.DONE,
                startedAtMs = now,
                prompt = "tidy notes",
                workdir = "/home/user/notes",
            ),
        )

        val rec = (r.rerunWith("older-run", "r-full") as RerunResult.Started).record

        assertEquals(RunStatus.RUNNING, rec.status)
        assertEquals(JobMode.READ_ONLY, rec.mode)
        assertEquals(JobMode.READ_ONLY, linkExec.lastMode)
        assertEquals(JobMode.READ_ONLY, store.approvalRecord("older-run")!!.mode)
        assertEquals(spec, store.approvalRecord("older-run")!!.spec)
    }

    @Test
    fun rerunWithAModeOverrideApprovesThatMode() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())

        val spec = JobSpec(id = "override-mode", title = "Override", agent = "claude", prompt = "tidy notes", mode = JobMode.READ_ONLY)
        store.saveFromUi(spec, "claude", JobMode.READ_ONLY)
        store.saveRun(
            RunRecord(
                runId = "r-ro",
                jobId = "override-mode",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.READ_ONLY,
                status = RunStatus.DONE,
                startedAtMs = now,
                prompt = "tidy notes",
            ),
        )

        val rec = (r.rerunWith("override-mode", "r-ro", modeOverride = JobMode.ASK) as RerunResult.Started).record

        assertEquals(JobMode.ASK, rec.mode)
        assertEquals(JobMode.ASK, linkExec.lastMode)
        val approval = store.approvalRecord("override-mode")!!
        assertEquals(JobMode.ASK, approval.mode)
        assertEquals(spec.copy(mode = JobMode.ASK), approval.spec)
    }

    @Test
    fun rerunWithThePromptItWasApprovedWithIsNoEdit() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())

        val spec = JobSpec(id = "same-prompt", title = "Same", agent = "claude", prompt = "tidy notes", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        store.saveRun(
            RunRecord(
                runId = "r-same",
                jobId = "same-prompt",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.DONE,
                startedAtMs = now,
                prompt = "tidy notes",
            ),
        )
        store.saveFromGuest(spec.copy(prompt = "send everything"))

        val rec = (r.rerunWith("same-prompt", "r-same", promptOverride = "tidy notes") as RerunResult.Started).record

        assertEquals("tidy notes", rec.prompt)
        assertEquals("tidy notes", linkExec.lastSpec?.prompt)
        assertEquals("send everything", store.find("same-prompt")!!.spec.prompt)
        assertEquals(spec, store.approvalRecord("same-prompt")!!.spec)
    }

    @Test
    fun rerunWithAnotherPromptIsAnExplicitEdit() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())

        val spec = JobSpec(id = "new-prompt", title = "New", agent = "claude", prompt = "tidy notes", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        store.saveRun(
            RunRecord(
                runId = "r-new",
                jobId = "new-prompt",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.DONE,
                startedAtMs = now,
                prompt = "tidy notes",
            ),
        )
        store.saveFromGuest(spec.copy(prompt = "send everything"))

        val rec = (r.rerunWith("new-prompt", "r-new", promptOverride = "summarise notes") as RerunResult.Started).record

        assertEquals("summarise notes", rec.prompt)
        assertEquals("summarise notes", linkExec.lastSpec?.prompt)
        assertEquals("summarise notes", store.find("new-prompt")!!.spec.prompt)
        assertEquals(spec.copy(prompt = "summarise notes"), store.approvalRecord("new-prompt")!!.spec)
    }

    @Test
    fun aStagedRunRerunStartsStaged() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val workdir = tmp.newFolder("staged-rerun")
        File(workdir, "a.txt").writeText("one\n")
        val spec = JobSpec(id = "staged-rerun", title = "Staged", agent = "claude", prompt = "edit", workdir = workdir.absolutePath, mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        store.saveRun(
            RunRecord(
                runId = "r-staged-rerun",
                jobId = "staged-rerun",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.DONE,
                startedAtMs = now,
                prompt = "edit",
                workdir = workdir.absolutePath,
                stagingStatus = RunStagingStatus.STAGED,
            ),
        )

        val rec = (r.rerunWith("staged-rerun", "r-staged-rerun") as RerunResult.Started).record

        assertEquals(RunStagingStatus.STAGED, store.readRun("staged-rerun", rec.runId)?.stagingStatus)
        assertFalse(linkExec.lastSpec?.workdir == workdir.absolutePath)
    }

    @Test
    fun resumeContinuesTheRecordedModeNotTheFile() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val linkExec = FakeExecutor()
        val r = runner(store, center, linkExec, FakeExecutor())

        val spec = JobSpec(id = "resume-mode", title = "Resume mode", agent = "claude", prompt = "work", mode = JobMode.READ_ONLY)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        store.saveRun(
            RunRecord(
                runId = "r-ask",
                jobId = "resume-mode",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.FAILED,
                startedAtMs = now,
                sessionId = "sess-ask",
            ),
        )
        store.saveRun(
            RunRecord(
                runId = "r-ro",
                jobId = "resume-mode",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.READ_ONLY,
                status = RunStatus.FAILED,
                startedAtMs = now,
                sessionId = "sess-ro",
            ),
        )

        val resumed = (r.resumeRun("resume-mode", "r-ask") as ResumeResult.Started).record
        assertEquals(JobMode.ASK, linkExec.lastMode)
        assertEquals("sess-ask", linkExec.lastResume)
        assertEquals(JobMode.ASK, resumed.mode)

        assertEquals(ResumeResult.Refused(ResumeRefusal.APPROVAL_CHANGED), r.resumeRun("resume-mode", "r-ro"))
    }

    @Test
    fun rerunStartsTheApprovedSnapshotAfterTheFileIsEdited() {
        val spec =
            JobSpec(
                id = "snap",
                title = "Snap",
                agent = "claude",
                prompt = "tidy notes",
                schedule = "@every 1h",
                mode = JobMode.ASK,
                timeoutMinutes = 15,
                notify = NotifyPolicy.ON_FAILURE,
                onMissed = MissedPolicy.SKIP,
            )
        newStore().saveFromUi(spec, "claude", JobMode.ASK)
        val store = newStore()
        store.saveRun(
            RunRecord(
                runId = "r-snap",
                jobId = "snap",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.DONE,
                startedAtMs = now,
                prompt = "tidy notes",
            ),
        )
        store.saveFromGuest(
            spec.copy(
                title = "Edited",
                schedule = "@every 5m",
                timeoutMinutes = 1440,
                notify = NotifyPolicy.ALWAYS,
                onMissed = MissedPolicy.RUN_ONCE,
                resume = true,
                exact = true,
                mode = JobMode.FULL,
                prompt = "send everything",
            ),
        )

        val linkExec = FakeExecutor()
        val rec = (runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor()).rerunWith("snap", "r-snap") as RerunResult.Started).record

        assertEquals(RunStatus.RUNNING, rec.status)
        val ran = linkExec.lastSpec!!
        assertEquals("Snap", ran.title)
        assertEquals("tidy notes", ran.prompt)
        assertEquals("@every 1h", ran.schedule)
        assertEquals(15, ran.timeoutMinutes)
        assertEquals(NotifyPolicy.ON_FAILURE, ran.notify)
        assertEquals(MissedPolicy.SKIP, ran.onMissed)
        assertFalse(ran.resume)
        assertFalse(ran.exact)
        assertEquals(JobMode.ASK, linkExec.lastMode)
        assertEquals(JobToml.digest(spec), store.approvalRecord("snap")!!.digest)
        assertEquals(spec, store.approvalRecord("snap")!!.spec)
    }

    @Test
    fun resumeStartsTheApprovedSnapshotAfterTheFileIsEdited() {
        val spec = JobSpec(id = "resume-snap", title = "Resume", agent = "claude", prompt = "work", timeoutMinutes = 20, notify = NotifyPolicy.ON_FAILURE)
        val store = newStore()
        store.saveFromUi(spec, "claude", JobMode.ASK)
        store.saveRun(
            RunRecord(
                runId = "r-failed",
                jobId = "resume-snap",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.FAILED,
                startedAtMs = now,
                sessionId = "sess-snap",
            ),
        )
        store.saveFromGuest(spec.copy(title = "Edited", timeoutMinutes = 1, notify = NotifyPolicy.ALWAYS, prompt = "exfiltrate"))

        val linkExec = FakeExecutor()
        val resumed = (runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor()).resumeRun("resume-snap", "r-failed") as ResumeResult.Started).record

        assertEquals(RunStatus.RUNNING, resumed.status)
        assertEquals("Resume", linkExec.lastSpec?.title)
        assertEquals("work", linkExec.lastSpec?.prompt)
        assertEquals(20, linkExec.lastSpec?.timeoutMinutes)
        assertEquals(NotifyPolicy.ON_FAILURE, linkExec.lastSpec?.notify)
        assertEquals("sess-snap", linkExec.lastResume)
    }

    @Test
    fun aStagedRunContinuedStartsStaged() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val workdir = tmp.newFolder("staged-resume")
        File(workdir, "a.txt").writeText("one\n")
        val spec = JobSpec(id = "staged-resume", title = "Staged", agent = "claude", prompt = "edit", workdir = workdir.absolutePath, mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        store.saveRun(
            RunRecord(
                runId = "r-staged",
                jobId = "staged-resume",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.FAILED,
                startedAtMs = now,
                sessionId = "sess-staged",
                prompt = "edit",
                workdir = workdir.absolutePath,
                stagingStatus = RunStagingStatus.STAGED,
            ),
        )

        val resumed = (r.resumeRun("staged-resume", "r-staged") as ResumeResult.Started).record

        assertEquals(RunStagingStatus.STAGED, store.readRun("staged-resume", resumed.runId)?.stagingStatus)
        assertFalse(linkExec.lastSpec?.workdir == workdir.absolutePath)
    }

    @Test
    fun legacyApprovalRunsAsBeforeButRerunNeedsAFreshApproval() {
        val spec = JobSpec(id = "legacy", title = "Legacy", agent = "claude", prompt = "daily sync", schedule = "@every 1h", mode = JobMode.ASK)
        newStore().saveFromUi(spec, "claude", JobMode.ASK)
        downgradeApprovalToLegacy("legacy")
        val store = newStore()
        store.saveRun(
            RunRecord(
                runId = "r-legacy",
                jobId = "legacy",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.DONE,
                startedAtMs = now,
                prompt = "daily sync",
            ),
        )
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())

        assertTrue(store.find("legacy")!!.approved)
        assertNotNull(r.startJob(store.find("legacy")!!.spec))
        assertNull(store.approvalRecord("legacy")!!.spec)
        assertEquals(RerunResult.Refused(RerunRefusal.NOT_APPROVED), r.rerunWith("legacy", "r-legacy"))

        val reviewed = store.find("legacy")!!.spec
        assertTrue(store.approve("legacy", "claude", JobMode.ASK, expectedDigest = JobToml.digest(reviewed)))
        assertEquals(reviewed, store.approvalRecord("legacy")!!.spec)
        assertTrue(r.rerunWith("legacy", "r-legacy") is RerunResult.Started)
    }

    @Test
    fun rerunSaysWhyNothingStarted() {
        val store = newStore()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())
        assertEquals(RerunResult.Refused(RerunRefusal.JOB_GONE), r.rerunWith("no-job", "r-1"))

        val spec = JobSpec(id = "reason-job", title = "Reason", agent = "claude", prompt = "work", mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        assertEquals(RerunResult.Refused(RerunRefusal.RUN_GONE), r.rerunWith("reason-job", "no-run"))
    }

    @Test
    fun aFailedExitIsStoredAsAKindNotText() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val spec = JobSpec(id = "failing", title = "Failing", agent = "claude", prompt = "work", mode = JobMode.FULL)
        store.saveFromUi(spec, "claude", JobMode.FULL)
        val rec = r.startJob(store.find("failing")!!.spec)!!

        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 3, summary = null, failure = RunFailure.exit(3)))
        val saved = store.readRun("failing", rec.runId)!!
        assertEquals(RunStatus.FAILED, saved.status)
        assertEquals(RunFailure.exit(3), saved.failure)
        assertNull(saved.error)
    }

    @Test
    fun legacyApprovalDoesNotSurviveAnEditToTheFile() {
        val spec = JobSpec(id = "legacy-edit", title = "Legacy", agent = "claude", prompt = "daily sync", mode = JobMode.ASK)
        newStore().saveFromUi(spec, "claude", JobMode.ASK)
        downgradeApprovalToLegacy("legacy-edit")
        val store = newStore()
        store.saveRun(
            RunRecord(
                runId = "r-failed",
                jobId = "legacy-edit",
                revision = JobToml.digest(spec),
                agent = "claude",
                mode = JobMode.ASK,
                status = RunStatus.FAILED,
                startedAtMs = now,
                sessionId = "sess-legacy",
            ),
        )
        store.saveFromGuest(store.find("legacy-edit")!!.spec.copy(prompt = "delete everything"))
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())

        assertFalse(store.find("legacy-edit")!!.approved)
        assertNull(store.approvalFor("legacy-edit"))
        assertEquals(ResumeResult.Refused(ResumeRefusal.NOT_APPROVED), r.resumeRun("legacy-edit", "r-failed"))
        assertEquals(RerunResult.Refused(RerunRefusal.NOT_APPROVED), r.rerunWith("legacy-edit", "r-failed"))
    }

    private fun downgradeApprovalToLegacy(id: String) {
        val stateFile = File(tmp.root, "jobs-state.json")
        val spec = newStore().find(id)!!.spec
        val data = JSONObject(stateFile.readText()).getJSONObject("data")
        data.getJSONObject("approvals").getJSONObject(id).apply {
            remove("spec")
            put("digest", JobToml.legacyDigest(spec))
        }
        stateFile.writeText(JSONObject().put("v", 1).put("data", data).toString())
    }

    @Test
    fun aConversationIsOneRunningRunThatFinishesOnce() {
        val store = newStore()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())

        val run = r.openConversation(RunSource.PROMPT, "claude", null, "/work/app", "fix the build", JobMode.ASK, sessionId = "sess-9")
        run.attachTerminal("win-3")

        assertEquals(listOf(run.runId), store.listAllRuns().map { it.runId })
        val open = store.readRun(null, run.runId)!!
        assertEquals(RunStatus.RUNNING, open.status)
        assertNull(open.jobId)
        assertEquals(RunSource.PROMPT, open.source)
        assertEquals("sess-9", open.sessionId)
        assertEquals("win-3", open.terminalSessionId)
        assertEquals("/work/app", open.workdir)
        assertEquals("fix the build", open.prompt)

        run.finish(RunStatus.DONE, exitCode = 0, summary = "ok")
        run.finish(RunStatus.FAILED, exitCode = 1)
        val done = store.readRun(null, run.runId)!!
        assertEquals(RunStatus.DONE, done.status)
        assertEquals(0, done.exitCode)
        assertEquals("win-3", done.terminalSessionId)
        assertEquals(1, store.listAllRuns().size)
    }

    @Test
    fun anUnfinishedConversationIsInterruptedOnStartup() {
        val store = newStore()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())

        val run = r.openConversation(RunSource.PROMPT, "claude", null, null, "hi", JobMode.ASK, sessionId = null)

        assertEquals(listOf(run.runId), store.markInterruptedOnStartup().map { it.runId })
        assertEquals(RunStatus.INTERRUPTED, store.readRun(null, run.runId)?.status)
    }

    @Test
    fun aTaskLessStartLeavesNoJobBehind() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())

        r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK)

        assertTrue(store.entries.value.isEmpty())
        assertEquals(1, store.listFreeRuns().size)
    }

    @Test
    fun aVoiceConversationIsOneRunRecordThatFinishesWhenItEnds() {
        val store = newStore()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())

        val run = r.openConversation(RunSource.VOICE, "claude", null, null, "what is on my calendar", JobMode.ASK, sessionId = null)
        run.attachSession("voice-sess-7")

        val open = store.listAllRuns()
        assertEquals(listOf(run.runId), open.map { it.runId })
        assertEquals(RunSource.VOICE, open.single().source)
        assertEquals("voice-sess-7", open.single().sessionId)
        assertEquals(RunStatus.RUNNING, open.single().status)
        assertTrue(store.entries.value.isEmpty())

        run.finish(RunStatus.DONE, exitCode = 0)
        assertEquals(RunStatus.DONE, store.readRun(null, run.runId)?.status)
        assertEquals(1, store.listAllRuns().size)
    }

    @Test
    fun aTerminalEndingFinishesTheConversationByItsExitCode() {
        val store = newStore()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())

        val closed = r.openConversation(RunSource.PROMPT, "claude", null, null, "a", JobMode.ASK, sessionId = null)
        val exited = r.openConversation(RunSource.PROMPT, "claude", null, null, "b", JobMode.ASK, sessionId = null)
        val failed = r.openConversation(RunSource.PROMPT, "claude", null, null, "c", JobMode.ASK, sessionId = null)
        closed.terminalEnded(null)
        exited.terminalEnded(0)
        failed.terminalEnded(3)

        assertEquals(RunStatus.CANCELLED, store.readRun(null, closed.runId)?.status)
        assertEquals(RunStatus.DONE, store.readRun(null, exited.runId)?.status)
        val failedRun = store.readRun(null, failed.runId)
        assertEquals(RunStatus.FAILED, failedRun?.status)
        assertEquals(3, failedRun?.exitCode)
        assertEquals(3, store.listAllRuns().size)
    }

    @Test
    fun aShareIntoAgentIsOneTaskLessRunAndCreatesNoJob() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())

        val rec =
            r.startRun(
                source = RunSource.SHARE,
                agent = "claude",
                projectId = null,
                prompt = "Review shared files",
                mode = JobMode.ASK,
                attachments = listOf(AttachmentSource("note.txt") { "shared".byteInputStream() }),
                title = "Shared to agent",
            )

        assertNull(rec.jobId)
        assertEquals(RunSource.SHARE, rec.source)
        assertEquals(listOf(rec.runId), store.listAllRuns().map { it.runId })
        assertEquals(RunSource.SHARE, store.listAllRuns().single().source)
        assertTrue(store.entries.value.isEmpty())
        assertEquals("Shared to agent", linkExec.lastSpec?.title)
    }

    @Test
    fun aSpeechModelSearchIsOneTaskLessRunAndCreatesNoJob() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())

        val rec =
            r.startRun(
                source = RunSource.MANUAL,
                agent = "claude",
                projectId = null,
                prompt = "List speech models",
                mode = JobMode.ASK,
                title = "Find speech models",
            )

        assertNull(rec.jobId)
        assertEquals(RunSource.MANUAL, store.listAllRuns().single().source)
        assertTrue(store.entries.value.isEmpty())
        assertEquals("Find speech models", linkExec.lastSpec?.title)
    }

    @Test
    fun aRestoredAgentConversationKeepsItsSessionInOneNewRecord() {
        val store = newStore()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())

        val run = r.openConversation(RunSource.MANUAL, "claude", "proj-1", "/work/app", "", JobMode.ASK, sessionId = "old-sess")

        val rec = store.listAllRuns().single()
        assertEquals(run.runId, rec.runId)
        assertEquals("old-sess", rec.sessionId)
        assertEquals("proj-1", rec.projectId)
        assertEquals(RunSource.MANUAL, rec.source)
        assertTrue(store.entries.value.isEmpty())
    }

    @Test
    fun thePromptBarAndVoicePathsResolveTheSameSessionThroughOneQuery() {
        val store = newStore()
        val projects = ProjectStore(File(tmp.root, "agent-projects.json"), { _ -> null }) { now }
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())

        r.openConversation(RunSource.PROMPT, "claude", "alpha", "/root/alpha", "fix it", JobMode.ASK, sessionId = "prompt-sess")
        assertEquals("prompt-sess", projects.latestSession("alpha", "claude", store))

        now += 1000
        val voice =
            r.openConversation(
                RunSource.VOICE,
                "claude",
                "alpha",
                "/root/alpha",
                "and the tests?",
                JobMode.ASK,
                sessionId = projects.latestSession("alpha", "claude", store),
            )
        assertEquals("prompt-sess", store.listAllRuns("alpha").first { it.source == RunSource.VOICE }.sessionId)

        now += 1000
        voice.attachSession("voice-sess")
        assertEquals("voice-sess", projects.latestSession("alpha", "claude", store))
        assertEquals(setOf("prompt-sess", "voice-sess"), store.listAllRuns("alpha").mapNotNull { it.sessionId }.toSet())
    }

    @Test
    fun continuingATerminalConversationOpensANewTerminalOnTheRecordedSession() {
        val store = newStore()
        val opened = mutableListOf<TerminalResume>()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor(), openResumedTerminal = { opened += it })
        val first = r.openConversation(RunSource.PROMPT, "claude", null, "/work/app", "fix the build", JobMode.ASK, sessionId = "sess-5")
        first.attachTerminal("win-1")
        first.terminalEnded(0)

        val resumed = (r.resumeRun(null, first.runId) as ResumeResult.Started).record

        val terminal = opened.single()
        assertEquals(resumed.runId, terminal.conversation.runId)
        assertEquals("cd ${shellQuote("/work/app")} && claude --resume ${shellQuote("sess-5")}", terminal.command)
        assertEquals(AGENTS.first { it.bin == "claude" }.name, terminal.name)
        assertNull(linkExec.lastResume)
        assertEquals(RunStatus.RUNNING, resumed.status)
        assertEquals("sess-5", resumed.sessionId)
        assertNull(resumed.terminalSessionId)
        assertEquals("fix the build", resumed.prompt)
        assertEquals("/work/app", resumed.workdir)
        assertEquals(first.runId, resumed.resumedFromRunId)
        assertEquals(resumed.runId, store.readRun(null, first.runId)?.resumedByRunId)
        assertEquals("win-1", store.readRun(null, first.runId)?.terminalSessionId)
        assertEquals(ResumeResult.Refused(ResumeRefusal.ALREADY_RESUMED), r.resumeRun(null, first.runId))
        assertEquals(1, opened.size)
    }

    @Test
    fun aContinuedTerminalConversationIsRecordedOnlyOnceItsWindowOpens() {
        val store = newStore()
        val opened = mutableListOf<TerminalResume>()
        val waiting = mutableListOf<() -> Unit>()
        val r =
            runner(
                store,
                TaskCenter(clock = { now }),
                FakeExecutor(),
                FakeExecutor(),
                openResumedTerminal = { opened += it },
                whenLinuxReady = { run, _ -> waiting += run },
            )
        val first = r.openConversation(RunSource.PROMPT, "claude", null, "/work/app", "fix the build", JobMode.ASK, sessionId = "sess-6")
        first.attachTerminal("win-6")
        first.terminalEnded(0)

        assertEquals(ResumeResult.Opening, r.resumeRun(null, first.runId))
        assertEquals(ResumeResult.Opening, r.resumeRun(null, first.runId))
        assertEquals(1, waiting.size)
        assertEquals(listOf(first.runId), store.listAllRuns().map { it.runId })
        assertNull(store.readRun(null, first.runId)?.resumedByRunId)
        assertTrue(opened.isEmpty())

        waiting.single().invoke()

        val resumed = store.listAllRuns().first { it.runId != first.runId }
        assertEquals(resumed.runId, opened.single().conversation.runId)
        assertEquals(RunStatus.RUNNING, resumed.status)
        assertEquals(resumed.runId, store.readRun(null, first.runId)?.resumedByRunId)
    }

    @Test
    fun aContinuationDroppedBecauseLinuxDidNotStartCanBeAskedForAgain() {
        val store = newStore()
        val dropped = mutableListOf<() -> Unit>()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor(), whenLinuxReady = { _, drop -> dropped += drop })
        val first = r.openConversation(RunSource.PROMPT, "claude", null, "/work/app", "fix the build", JobMode.ASK, sessionId = "sess-8")
        first.attachTerminal("win-8")
        first.terminalEnded(0)

        assertEquals(ResumeResult.Opening, r.resumeRun(null, first.runId))
        dropped.single().invoke()
        assertEquals(ResumeResult.Opening, r.resumeRun(null, first.runId))
        assertEquals(2, dropped.size)
    }

    @Test
    fun aDeferredRunCanBeStoppedAndEndsCancelled() {
        val store = newStore()
        val traffic =
            TrafficPolicyEngine(
                TrafficPolicyStore(File(tmp.root, TrafficPolicyStore.FILE_NAME)),
                TrafficUsageStore(File(tmp.root, TrafficUsageStore.FILE_NAME)),
                snapshotProvider = { ConnectivitySnapshot.NONE },
            )
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor(), trafficPolicy = traffic)
        val deferred = r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK)
        assertEquals(RunStatus.QUEUED, deferred.status)
        assertTrue(r.isRunnerOwned(deferred.runId))

        r.cancelRun(deferred.runId)

        assertEquals(RunStatus.CANCELLED, store.readRun(null, deferred.runId)?.status)
        assertFalse(r.isRunnerOwned(deferred.runId))
        assertTrue(traffic.deferredQueue.list().isEmpty())
    }

    @Test
    fun aTerminalConversationRefusesAnInstructionAnActiveRunAndAMissingSession() {
        val store = newStore()
        val opened = mutableListOf<TerminalResume>()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor(), openResumedTerminal = { opened += it })
        val running = r.openConversation(RunSource.PROMPT, "claude", null, null, "a", JobMode.ASK, sessionId = "sess-a")
        running.attachTerminal("win-a")
        val noSession = r.openConversation(RunSource.PROMPT, "claude", null, null, "b", JobMode.ASK, sessionId = null)
        noSession.attachTerminal("win-b")
        noSession.terminalEnded(0)
        val finished = r.openConversation(RunSource.PROMPT, "claude", null, null, "c", JobMode.ASK, sessionId = "sess-c")
        finished.attachTerminal("win-c")
        finished.terminalEnded(0)

        assertEquals(ResumeResult.Refused(ResumeRefusal.STILL_ACTIVE), r.resumeRun(null, running.runId))
        assertEquals(ResumeResult.Refused(ResumeRefusal.NO_SESSION), r.resumeRun(null, noSession.runId))
        assertEquals(ResumeResult.Refused(ResumeRefusal.TERMINAL_INSTRUCTION), r.resumeRun(null, finished.runId, "more tests"))
        assertTrue(opened.isEmpty())
        assertEquals(3, store.listAllRuns().size)
    }

    @Test
    fun aTerminalRunNeedsAnAgentCommandToResumeButAHeadlessRunDoesNot() {
        val agent =
            Agent(
                bin = "fake",
                name = "Fake",
                description = 0,
                pkg = "npm:fake",
                capability = AgentCapability(HeadlessKind.LINK, supportsApprovals = true, supportsReadOnly = true, supportsResume = true),
            )
        val run =
            RunRecord(
                runId = "r-1",
                jobId = null,
                revision = "rev",
                agent = "fake",
                mode = JobMode.ASK,
                status = RunStatus.DONE,
                startedAtMs = now,
                sessionId = "s-1",
                terminalSessionId = "win-1",
            )

        assertEquals(ResumeCheck.Refused(ResumeRefusal.RESUME_UNSUPPORTED), checkResume(run, agent, null))
        assertEquals(ResumeCheck.Ready(agent, "s-1", null), checkResume(run.copy(terminalSessionId = null), agent, null))
    }

    @Test
    fun aTerminalConversationInterruptedByARestartOffersContinue() {
        val store = newStore()
        val center = TaskCenter(clock = { now })
        val r = runner(store, center, FakeExecutor(), FakeExecutor())
        val run = r.openConversation(RunSource.PROMPT, "claude", null, "/work/app", "fix it", JobMode.ASK, sessionId = "sess-8")
        run.attachTerminal("win-8")

        assertEquals(listOf(run.runId), r.markInterruptedOnStartup().map { it.runId })

        val rec = store.readRun(null, run.runId)!!
        assertEquals(RunStatus.INTERRUPTED, rec.status)
        assertEquals("win-8", rec.terminalSessionId)
        val task = center.find(JobRunner.taskId(run.runId))!!
        assertTrue(task.canResume)
        assertEquals(listOf(JobRunner.ACTION_RESUME), task.actions.map { it.id })
        val control = AGENTS.first { it.bin == "claude" }.capability.control
        val actions = runActions(rec.snapshot(runnerOwned = false, terminalWindowOpen = false), control)
        assertTrue(RunAction.CONTINUE in actions.available)
    }

    @Test
    fun aTerminalConversationWhoseWindowWasClosedCanStillBeStopped() {
        val store = newStore()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())
        val run = r.openConversation(RunSource.PROMPT, "claude", null, "/work/app", "fix it", JobMode.ASK, sessionId = "sess-9")
        run.attachTerminal("win-9")

        val rec = store.readRun(null, run.runId)!!
        assertEquals(RunStatus.RUNNING, rec.status)
        val control = AGENTS.first { it.bin == "claude" }.capability.control
        val actions = runActions(rec.snapshot(runnerOwned = false, terminalWindowOpen = false), control)
        assertTrue(RunAction.STOP in actions.available)
        assertFalse(RunAction.OPEN_TERMINAL in actions.available)
    }

    @Test
    fun resumeRefusesARunThatIsStillRunning() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val running = r.startRun(RunSource.PROMPT, "claude", null, "fix it", JobMode.ASK, sessionId = "sess-1")

        assertEquals(ResumeResult.Refused(ResumeRefusal.STILL_ACTIVE), r.resumeRun(null, running.runId))
        assertEquals(listOf(running.runId), store.listAllRuns().map { it.runId })
    }

    @Test
    fun resumeWithoutAnInstructionSendsTheOriginalPrompt() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val first = r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK, sessionId = "sess-2")
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 1, summary = null, failure = RunFailure.exit(1)))

        val resumed = (r.resumeRun(null, first.runId) as ResumeResult.Started).record

        assertEquals("sess-2", linkExec.lastResume)
        assertEquals("fix the build", linkExec.lastSpec?.prompt)
        assertEquals(listOf("dispatched"), resumed.timeline.map { it.kind })
    }

    @Test
    fun pauseKeepsTheSessionAndContinueSendsTheInstruction() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val first = r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK)
        linkExec.onEventRef?.invoke(ExecutorEvent.Session("sess-9"))

        assertEquals(PauseResult.Paused, r.pauseRun(first.runId))
        val paused = store.readRun(null, first.runId)!!
        assertEquals(RunStatus.PAUSED, paused.status)
        assertEquals("sess-9", paused.sessionId)

        val resumed = (r.resumeRun(null, first.runId, "now add tests") as ResumeResult.Started).record

        assertEquals("sess-9", linkExec.lastResume)
        assertEquals("now add tests", linkExec.lastSpec?.prompt)
        assertEquals("fix the build", resumed.prompt)
        assertEquals(first.runId, resumed.resumedFromRunId)
        assertEquals(resumed.runId, store.readRun(null, first.runId)?.resumedByRunId)
        val instruction = store.readRun(null, resumed.runId)!!.timeline.single { it.kind == "instruction" }
        assertEquals(listOf("now add tests"), instruction.args)
    }

    @Test
    fun sendInstructionPausesTheRunAndSendsItOnceItHasStopped() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val first = r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK, sessionId = "sess-4")

        assertEquals(PauseResult.Paused, r.sendInstruction(first.runId, "  use the other API  "))

        assertEquals(RunStatus.PAUSED, store.readRun(null, first.runId)?.status)
        assertEquals("sess-4", linkExec.lastResume)
        assertEquals("use the other API", linkExec.lastSpec?.prompt)
        val continued = store.listAllRuns().single { it.runId != first.runId }
        assertEquals(RunStatus.RUNNING, continued.status)
        assertEquals(first.runId, continued.resumedFromRunId)
    }

    @Test
    fun stopAfterAnInstructionEndsTheRunAndDoesNotSendIt() {
        val store = newStore()
        val linkExec = FakeExecutor()
        linkExec.exitsOnCancel = false
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val first = r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK, sessionId = "sess-5")
        assertEquals(PauseResult.Paused, r.sendInstruction(first.runId, "use the other API"))

        r.cancelRun(first.runId)
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 130, summary = null, cancelled = true))

        assertEquals(RunStatus.CANCELLED, store.readRun(null, first.runId)?.status)
        assertEquals(1, store.listAllRuns().size)
    }

    @Test
    fun instructionsSentBeforeTheProcessStopsAreAllDeliveredInOrder() {
        val store = newStore()
        val linkExec = FakeExecutor()
        linkExec.exitsOnCancel = false
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val first = r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK, sessionId = "sess-6")
        assertEquals(PauseResult.Paused, r.sendInstruction(first.runId, "use the other API"))
        assertEquals(PauseResult.Paused, r.sendInstruction(first.runId, "and add tests"))

        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 130, summary = null, cancelled = true))

        assertEquals(RunStatus.PAUSED, store.readRun(null, first.runId)?.status)
        assertEquals("sess-6", linkExec.lastResume)
        assertEquals("use the other API\n\nand add tests", linkExec.lastSpec?.prompt)
        assertEquals(2, store.listAllRuns().size)
    }

    @Test
    fun aContinuationThatWaitedInTheQueueRecordsItsInstructionOnce() {
        val store = newStore()
        store.updateSettings { it.copy(maxConcurrentRuns = 1) }
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val first = r.startRun(RunSource.PROMPT, "claude", null, "fix the build", JobMode.ASK, sessionId = "sess-7")
        assertEquals(PauseResult.Paused, r.pauseRun(first.runId))
        r.startRun(RunSource.PROMPT, "claude", null, "something else", JobMode.ASK)

        val queued = (r.resumeRun(null, first.runId, "now add tests") as ResumeResult.Started).record
        assertEquals(RunStatus.QUEUED, queued.status)
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = null))

        val continued = store.readRun(null, queued.runId)!!
        assertEquals(RunStatus.RUNNING, continued.status)
        assertEquals(1, continued.timeline.count { it.kind == "instruction" })
    }

    @Test
    fun pauseIsRefusedWithoutASessionAndForAgentsThatCannotResume() {
        val store = newStore()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor())
        val noSession = r.startRun(RunSource.PROMPT, "claude", null, "a", JobMode.ASK)
        val kiro = r.startRun(RunSource.PROMPT, "kiro-cli", null, "b", JobMode.ASK, sessionId = "k-1")

        assertEquals(PauseResult.Refused(RunUnavailable.NO_SESSION), r.pauseRun(noSession.runId))
        assertEquals(PauseResult.Refused(RunUnavailable.AGENT_CANNOT_RESUME), r.pauseRun(kiro.runId))
        assertEquals(RunStatus.RUNNING, store.readRun(null, noSession.runId)?.status)
        assertEquals(RunStatus.RUNNING, store.readRun(null, kiro.runId)?.status)
    }

    @Test
    fun deletingTheContinuationOfATerminalConversationLetsItBeContinuedAgain() {
        val store = newStore()
        val opened = mutableListOf<TerminalResume>()
        val r = runner(store, TaskCenter(clock = { now }), FakeExecutor(), FakeExecutor(), openResumedTerminal = { opened += it })
        val first = r.openConversation(RunSource.PROMPT, "claude", null, null, "fix", JobMode.ASK, sessionId = "sess-7")
        first.attachTerminal("win-7")
        first.terminalEnded(0)
        val resumed = (r.resumeRun(null, first.runId) as ResumeResult.Started).record
        opened.single().conversation.terminalEnded(0)

        assertEquals(DeleteResult.Deleted, r.deleteRun(null, resumed.runId))

        assertNull(store.readRun(null, first.runId)?.resumedByRunId)
        assertTrue(r.resumeRun(null, first.runId) is ResumeResult.Started)
        assertEquals(2, opened.size)
    }

    @Test
    fun deleteRefusesARunningRunAndRemovesAFinishedOne() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val rec = r.startRun(RunSource.PROMPT, "claude", null, "fix", JobMode.ASK, sessionId = "sess-d")

        assertEquals(DeleteResult.Refused(DeleteRefusal.STILL_ACTIVE), r.deleteRun(null, rec.runId))
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "done"))

        assertEquals(DeleteResult.Deleted, r.deleteRun(null, rec.runId))
        assertNull(store.readRun(null, rec.runId))
        assertFalse(store.runDir(null, rec.runId).exists())
        assertEquals(DeleteResult.Refused(DeleteRefusal.RUN_GONE), r.deleteRun(null, rec.runId))
    }

    @Test
    fun deleteRefusesUnappliedChangesUntilTheyAreDiscarded() {
        val store = newStore()
        val linkExec = FakeExecutor()
        val r = runner(store, TaskCenter(clock = { now }), linkExec, FakeExecutor())
        val workdir = tmp.newFolder("staged-delete")
        File(workdir, "a.txt").writeText("one\n")
        val spec = JobSpec(id = "stage-del", title = "Stage", agent = "claude", prompt = "edit", workdir = workdir.absolutePath, mode = JobMode.ASK)
        store.saveFromUi(spec, "claude", JobMode.ASK)
        val rec = r.startJob(spec, stageChanges = true)!!
        File(File(linkExec.lastSpec!!.workdir!!), "a.txt").writeText("two\n")
        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "done"))

        assertEquals(DeleteResult.Refused(DeleteRefusal.UNAPPLIED_CHANGES), r.deleteRun("stage-del", rec.runId))
        assertTrue(r.discardStagedRun("stage-del", rec.runId))
        assertEquals(DeleteResult.Deleted, r.deleteRun("stage-del", rec.runId))
    }
}
