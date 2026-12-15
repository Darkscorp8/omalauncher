package dev.omalauncher.jobs

import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.system.TaskCenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId

class JobSchedulerTest {
    @Rule
    @JvmField
    val tmp = TemporaryFolder()

    private var now = 1_700_000_000_000L

    private class FakeBackend(
        var exactAvailable: Boolean = false,
    ) : JobScheduleBackend {
        val standardCalls = mutableListOf<String>()
        val exactCalls = mutableListOf<String>()
        val cancelled = mutableListOf<String>()

        override fun scheduleStandard(
            jobId: String,
            delayMs: Long,
            persisted: Boolean,
            revision: String?,
            scheduledAtMs: Long?,
        ) {
            standardCalls += jobId
        }

        override fun scheduleExact(
            jobId: String,
            triggerAtMs: Long,
            revision: String?,
        ): Boolean {
            if (!exactAvailable) return false
            exactCalls += jobId
            return true
        }

        override fun cancel(jobId: String) {
            cancelled += jobId
        }

        override fun canUseExact(): Boolean = exactAvailable
    }

    private class CountingExecutor : AgentExecutor {
        var starts = 0

        override fun start(
            spec: JobSpec,
            agent: Agent,
            mode: JobMode,
            resumeSessionId: String?,
            onEvent: (ExecutorEvent) -> Unit,
        ): AgentExecutorHandle {
            starts++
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

                override fun cancel() = Unit
            }
        }
    }

    private fun setup(exactAvailable: Boolean = false): Triple<JobStore, CountingExecutor, Pair<JobCoordinator, FakeBackend>> {
        val store =
            JobStore(
                jobsDir = File(tmp.root, "jobs"),
                runsDir = File(tmp.root, "private-runs"),
                stateFile = File(tmp.root, "jobs-state.json"),
                clock = { now },
                zone = { ZoneId.of("UTC") },
            )
        val center = TaskCenter(clock = { now })
        val exec = CountingExecutor()
        val runner =
            JobRunner(
                store = store,
                taskCenter = center,
                linkExecutor = exec,
                terminalExecutor = exec,
                strings =
                    JobRunnerStrings(
                        allowLabel = "Allow",
                        alwaysAllowLabel = "Always",
                        denyLabel = "Deny",
                        resumeLabel = "Resume",
                        skippedLinuxStopped = "Linux stopped",
                        skippedDailyLimit = "Daily limit",
                        skippedUnsupportedMode = { n, m -> "$n $m" },
                        approvalNeededDetail = { s -> s },
                        interruptedSummary = "Interrupted",
                    ),
                agents = AGENTS,
                clock = { now },
            )
        val backend = FakeBackend(exactAvailable)
        val coordinator = JobCoordinator(store, runner, backend, clock = { now })
        return Triple(store, exec, coordinator to backend)
    }

    @Test
    fun missedRunOnceExecutesOnceAndNeverDuplicatesOnReconcile() {
        val (store, exec, pair) = setup()
        val (coord, _) = pair
        val spec = JobSpec(id = "j1", title = "J1", agent = "claude", prompt = "hi", schedule = "@every 1h", onMissed = MissedPolicy.RUN_ONCE)
        store.saveFromUi(spec, "claude", JobMode.READ_ONLY)
        val digest = JobToml.digest(spec)
        store.planOccurrence("j1", digest, now - 10_000L)

        coord.reconcile()
        assertEquals(1, exec.starts)
        assertTrue(store.listRuns("j1").first().runLate)

        coord.reconcile()
        assertEquals(1, exec.starts)
    }

    @Test
    fun missedSkipDoesNotExecuteAndDuplicateDispatchIsIgnored() {
        val (store, exec, pair) = setup()
        val (coord, _) = pair
        val spec = JobSpec(id = "j2", title = "J2", agent = "claude", prompt = "hi", schedule = "@every 1h", onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", JobMode.READ_ONLY)
        val digest = JobToml.digest(spec)
        store.planOccurrence("j2", digest, now - 10_000L)

        coord.reconcile()
        assertEquals(0, exec.starts)

        val nextOcc = store.plannedOccurrence("j2")!!
        coord.dispatchScheduled("j2")
        assertEquals("Future occurrence must wait until due", 0, exec.starts)

        now = nextOcc.scheduledAtMs + 1000L
        coord.dispatchScheduled("j2")
        assertEquals(1, exec.starts)

        coord.dispatchScheduled("j2")
        assertEquals(1, exec.starts)
    }

    @Test
    fun exactFallsBackToStandardWhenDenied() {
        val (store, _, pair) = setup(exactAvailable = false)
        val (coord, backend) = pair
        store.updateSettings { it.copy(exactMode = true) }
        val spec = JobSpec(id = "j3", title = "J3", agent = "claude", prompt = "hi", schedule = "@every 1h", exact = true)
        store.saveFromUi(spec, "claude", JobMode.READ_ONLY)

        coord.reconcile()
        assertTrue(backend.exactCalls.isEmpty())
        assertEquals(listOf("j3"), backend.standardCalls)
    }
}
