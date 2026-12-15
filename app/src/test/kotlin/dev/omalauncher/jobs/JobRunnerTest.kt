package dev.omalauncher.jobs

import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.system.TaskCenter
import dev.omalauncher.system.TaskState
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
        var lastResume: String? = null
        var onEventRef: ((ExecutorEvent) -> Unit)? = null
        val answers = mutableListOf<Triple<String, Boolean, Boolean>>()

        override fun start(
            spec: JobSpec,
            agent: Agent,
            mode: JobMode,
            resumeSessionId: String?,
            onEvent: (ExecutorEvent) -> Unit,
        ): AgentExecutorHandle {
            lastMode = mode
            lastResume = resumeSessionId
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

                override fun cancel() {
                    onEvent(ExecutorEvent.Finished(130, null, cancelled = true))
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
        approvalTimeoutMs: Long = 5000L,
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
                    denyLabel = "Deny",
                    resumeLabel = "Resume",
                    skippedLinuxStopped = "Linux stopped",
                    skippedDailyLimit = "Daily limit reached",
                    skippedUnsupportedMode = { name, mode -> "$name does not support $mode" },
                    approvalNeededDetail = { summary -> "Review: $summary" },
                    interruptedSummary = "Interrupted",
                ),
            agents = AGENTS,
            linuxStopped = linuxStopped,
            clock = { now },
            approvalTimeoutMs = approvalTimeoutMs,
        )

    private fun newStore() =
        JobStore(
            jobsDir = File(tmp.root, "jobs"),
            runsDir = File(tmp.root, "private-runs"),
            stateFile = File(tmp.root, "jobs-state.json"),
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
    fun approvalFlowRecordsAuditAndHidesInlineButtonsWhenOversized() {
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
        assertEquals(listOf(JobRunner.ACTION_ALLOW, JobRunner.ACTION_ALWAYS, JobRunner.ACTION_DENY), waitingTask.actions.map { it.id })

        assertTrue(r.answerPending(rec.runId, allow = true, always = false))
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
        assertTrue(bigTask.actions.isEmpty())
        assertTrue(r.answerPending(rec.runId, allow = false))

        linkExec.onEventRef?.invoke(ExecutorEvent.Finished(exitCode = 0, summary = "all done"))
        val saved = store.readRun("ask-job", rec.runId)!!
        assertEquals(RunStatus.DONE, saved.status)
        assertEquals("sess-42", saved.sessionId)
        assertEquals(listOf("allow", "deny"), saved.approvals.map { it.decision })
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
        assertEquals("Linux stopped", rec.skipReason)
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

        val resumed = r.resumeRun("resumable", "r-int")
        assertNotNull(resumed)
        assertEquals("sess-99", linkExec.lastResume)
        assertFalse(center.find("agent-job:${resumed!!.runId}")!!.state.isTerminal)
    }
}
