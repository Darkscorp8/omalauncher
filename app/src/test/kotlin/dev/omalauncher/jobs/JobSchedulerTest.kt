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
            runId: String,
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
                        allowAllLabel = "All",
                        modeLabel = { mode -> mode.name },
                        denyLabel = "Deny",
                        resumeLabel = "Resume",
                        eventText = { it.kind },
                        approvalNeededDetail = { s -> s },
                        interruptedSummary = "Interrupted",
                        queuedDetail = "Queued",
                        cancelledDetail = "Cancelled",
                        resultText = { agent, status, _ -> "$agent: $status" },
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

    @Test
    fun review_staleCallbackMustNotConsumeCurrentDueJob() {
        val (store, exec, pair) = setup()
        val coord = pair.first
        val spec = JobSpec(id = "hourly", title = "Hourly", agent = "claude", prompt = "new", schedule = "@every 1h", onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", JobMode.READ_ONLY)
        coord.reconcile()
        val planned = store.plannedOccurrence(spec.id)!!
        now = planned.scheduledAtMs
        coord.dispatchScheduled(spec.id, "stale", planned.scheduledAtMs - 3600000L)
        coord.dispatchScheduled(spec.id, planned.revision, planned.scheduledAtMs)
        assertEquals("The valid callback should still run the due job", 1, exec.starts)
    }

    @Test
    fun review_simultaneousValidCallbacksMustBothRun() {
        val (store, exec, pair) = setup()
        store.updateSettings { it.copy(maxConcurrentRuns = 2) }
        val coord = pair.first
        val ids = listOf("first", "second")
        for (id in ids) {
            val spec = JobSpec(id = id, title = id, agent = "claude", prompt = "read", schedule = "@every 1h",
                mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
            store.saveFromUi(spec, "claude", spec.mode)
        }
        coord.reconcile()
        val alarms = ids.associateWith { store.plannedOccurrence(it)!! }
        now = alarms.getValue("first").scheduledAtMs
        for ((id, alarm) in alarms) {
            assertEquals(now, alarm.scheduledAtMs)
            coord.dispatchScheduled(id, alarm.revision, alarm.scheduledAtMs)
        }
        assertEquals("Both on-time callbacks must start", 2, exec.starts)
    }

    @Test
    fun review_simultaneousAlarmsWithRuntimeStoreListener() {
        val (store, exec, pair) = setup()
        val coord = pair.first
        store.updateSettings { it.copy(maxConcurrentRuns = 2) }
        store.onChanged = { coord.reconcile(recoverMissed = false) }
        val ids = listOf("first", "second")
        for (id in ids) {
            val spec = JobSpec(id = id, title = id, agent = "claude", prompt = "read", schedule = "@every 1h",
                mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
            store.saveFromUi(spec, "claude", spec.mode)
        }
        coord.reconcile()
        val alarms = ids.associateWith { store.plannedOccurrence(it)!! }
        now = alarms.getValue("first").scheduledAtMs
        for ((id, alarm) in alarms) {
            assertEquals(now, alarm.scheduledAtMs)
            coord.dispatchScheduled(id, alarm.revision, alarm.scheduledAtMs)
        }
        assertEquals("Both valid callbacks must start with the production listener", 2, exec.starts)
    }

    @Test
    fun review_simultaneousAlarmsBothOrdersAndReplayWithStoreListener() {
        for ((idx, order) in listOf(listOf("first", "second"), listOf("second", "first")).withIndex()) {
            val dir = tmp.newFolder("order-$idx")
            val store =
                JobStore(
                    jobsDir = File(dir, "jobs"),
                    runsDir = File(dir, "private-runs"),
                    stateFile = File(dir, "jobs-state.json"),
                    clock = { now },
                    zone = { ZoneId.of("UTC") },
                )
            val exec = CountingExecutor()
            val runner =
                JobRunner(
                    store = store,
                    taskCenter = TaskCenter(clock = { now }),
                    linkExecutor = exec,
                    terminalExecutor = exec,
                    strings =
                        JobRunnerStrings(
                            allowLabel = "Allow",
                            alwaysAllowLabel = "Always",
                            allowAllLabel = "All",
                            modeLabel = { mode -> mode.name },
                            denyLabel = "Deny",
                            resumeLabel = "Resume",
                            eventText = { it.kind },
                            approvalNeededDetail = { s -> s },
                            interruptedSummary = "Interrupted",
                            queuedDetail = "Queued",
                            cancelledDetail = "Cancelled",
                            resultText = { agent, status, _ -> "$agent: $status" },
                        ),
                    agents = AGENTS,
                    clock = { now },
                )
            val backend = FakeBackend()
            val coord = JobCoordinator(store, runner, backend, clock = { now })
            store.updateSettings { it.copy(maxConcurrentRuns = 2) }
            store.onChanged = { coord.reconcile(recoverMissed = false) }
            val ids = listOf("first", "second")
            for (id in ids) {
                val spec = JobSpec(id = id, title = id, agent = "claude", prompt = "read", schedule = "@every 1h",
                    mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
                store.saveFromUi(spec, "claude", spec.mode)
            }
            coord.reconcile()
            val alarms = ids.associateWith { store.plannedOccurrence(it)!! }
            now = alarms.getValue("first").scheduledAtMs
            for (id in order) {
                val alarm = alarms.getValue(id)
                coord.dispatchScheduled(id, alarm.revision, alarm.scheduledAtMs)
            }
            assertEquals("Expected one start per ID for order=$order", 2, exec.starts)
            for (id in ids) {
                assertEquals(1, store.listRuns(id).size)
                assertTrue(store.plannedOccurrence(id)!!.scheduledAtMs > now)
                assertTrue(backend.standardCalls.contains(id))
            }
            for (id in order) {
                val alarm = alarms.getValue(id)
                coord.dispatchScheduled(id, alarm.revision, alarm.scheduledAtMs)
            }
            assertEquals("Replaying callbacks must not add extra starts", 2, exec.starts)
        }
    }

    @Test fun review_onTimeAlarmThatInitializesRuntimeStillRunsOnce() {
        val (store, _, first) = setup()
        val spec = JobSpec(id = "hourly", title = "Hourly", agent = "claude", prompt = "read",
            schedule = "@every 1h", mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", spec.mode)
        first.first.reconcile()
        val alarm = store.plannedOccurrence(spec.id)!!
        now = alarm.scheduledAtMs
        val (reopened, exec, pair) = setup()
        val coord = pair.first
        reopened.onChanged = { coord.reconcile(recoverMissed = false) }
        assertEquals(alarm, reopened.plannedOccurrence(spec.id))
        coord.reconcile()
        repeat(2) { coord.dispatchScheduled(spec.id, alarm.revision, alarm.scheduledAtMs) }
        assertEquals("A valid alarm delivered at its scheduled time must run exactly once", 1, exec.starts)
    }

    @Test fun review_unrelatedStoreRefreshKeepsDeadlineOfUnchangedIntervalJob() {
        val (store, exec, pair) = setup()
        val coord = pair.first
        store.onChanged = { coord.reconcile(recoverMissed = false) }
        val spec = JobSpec(id = "hourly", title = "Hourly", agent = "claude", prompt = "read",
            schedule = "@every 1h", mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", spec.mode)
        val alarm = store.plannedOccurrence(spec.id)!!
        now += 600000L
        store.saveFromUi(spec.copy(id = "manual", schedule = ""), "claude", spec.mode)
        val changed = store.plannedOccurrence(spec.id)!!
        now = alarm.scheduledAtMs
        coord.dispatchScheduled(spec.id, alarm.revision, alarm.scheduledAtMs)
        assertEquals("Alarm shifted by " + (changed.scheduledAtMs - alarm.scheduledAtMs) + "ms", 1, exec.starts)
    }

    @Test fun review_coldCallbackAfterOneMillisecondRunsOnce() {
        val (store, _, first) = setup()
        val spec = JobSpec(id = "hourly", title = "Hourly", agent = "claude", prompt = "read",
            schedule = "@every 1h", mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", spec.mode)
        first.first.reconcile()
        val alarm = store.plannedOccurrence(spec.id)!!
        now = alarm.scheduledAtMs + 1L
        val (reopened, exec, pair) = setup()
        val coord = pair.first
        reopened.onChanged = { coord.reconcile(recoverMissed = false) }
        assertEquals(alarm, reopened.plannedOccurrence(spec.id))
        coord.reconcile()
        repeat(2) { coord.dispatchScheduled(spec.id, alarm.revision, alarm.scheduledAtMs) }
        assertEquals("A valid alarm delivered after 1 ms of initialization must run exactly once", 1, exec.starts)
    }

    @Test fun review_warmCallbackAfterOneMillisecondRunsOnce() {
        val (store, exec, first) = setup()
        val spec = JobSpec(id = "hourly", title = "Hourly", agent = "claude", prompt = "read",
            schedule = "@every 1h", mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", spec.mode)
        first.first.reconcile()
        val alarm = store.plannedOccurrence(spec.id)!!
        now = alarm.scheduledAtMs + 1L
        val coord = first.first
        store.onChanged = { coord.reconcile(recoverMissed = false) }
        repeat(2) { coord.dispatchScheduled(spec.id, alarm.revision, alarm.scheduledAtMs) }
        assertEquals("A valid alarm delivered after 1 ms of initialization must run exactly once", 1, exec.starts)
    }

    @Test fun review_bootWithoutDeliveryMustRearmRecentMissedExactJob() {
        val (store, _, first) = setup(exactAvailable = true)
        store.updateSettings { it.copy(exactMode = true) }
        val spec = JobSpec(id = "boot", title = "Boot", agent = "claude", prompt = "read",
            schedule = "@every 1h", mode = JobMode.READ_ONLY, exact = true, onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", spec.mode)
        first.first.reconcile()
        val due = store.plannedOccurrence(spec.id)!!
        now = due.scheduledAtMs + 1_000L
        val (reopened, exec, pair) = setup(exactAvailable = true)
        reopened.onChanged = { pair.first.reconcile(recoverMissed = false) }
        repeat(2) { pair.first.reconcile() }
        assertEquals(0, exec.starts)
        val registrations = pair.second.exactCalls + pair.second.standardCalls
        assertTrue("No backend registration after boot, planned=" + reopened.plannedOccurrence(spec.id),
            spec.id in registrations)
    }

    @Test fun review_liveDeliveryAfterFiveSecondsMatchesWarmDelivery() {
        val (store, _, first) = setup()
        val spec = JobSpec(id = "cold", title = "Cold", agent = "claude", prompt = "read",
            schedule = "@every 1h", mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", spec.mode)
        first.first.reconcile()
        val due = store.plannedOccurrence(spec.id)!!
        now = due.scheduledAtMs + 5_000L
        val (reopened, exec, pair) = setup()
        reopened.onChanged = { pair.first.reconcile(recoverMissed = false) }
        pair.first.reconcile()
        repeat(2) { pair.first.dispatchScheduled(spec.id, due.revision, due.scheduledAtMs) }
        assertEquals("Current delivery was lost during runtime initialization", 1, exec.starts)
    }

    @Test fun review_warmDeliveryAfterFiveSecondsRunsOnce() {
        val (store, exec, first) = setup()
        val spec = JobSpec(id = "cold", title = "Cold", agent = "claude", prompt = "read",
            schedule = "@every 1h", mode = JobMode.READ_ONLY, onMissed = MissedPolicy.SKIP)
        store.saveFromUi(spec, "claude", spec.mode)
        first.first.reconcile()
        val due = store.plannedOccurrence(spec.id)!!
        now = due.scheduledAtMs + 5_000L
        val pair = first
        store.onChanged = { pair.first.reconcile(recoverMissed = false) }
        repeat(2) { pair.first.dispatchScheduled(spec.id, due.revision, due.scheduledAtMs) }
        assertEquals("Warm delivery should execute once", 1, exec.starts)
    }
}
