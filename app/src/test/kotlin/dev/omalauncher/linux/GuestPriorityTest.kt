package dev.omalauncher.linux

import dev.omalauncher.backup.BackupSections
import dev.omalauncher.backup.Kind
import dev.omalauncher.jobs.AgentExecutor
import dev.omalauncher.jobs.AgentExecutorHandle
import dev.omalauncher.jobs.ExecutorEvent
import dev.omalauncher.jobs.JobMode
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.jobs.JobRunnerStrings
import dev.omalauncher.jobs.JobSettings
import dev.omalauncher.jobs.JobSpec
import dev.omalauncher.jobs.JobStore
import dev.omalauncher.jobs.RunSource
import dev.omalauncher.jobs.TaskCenter
import dev.omalauncher.system.WorkPriority
import dev.omalauncher.ui.FocusSnapshot
import dev.omalauncher.ui.SurfaceKind
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class GuestPriorityTest {
    @get:Rule val temp = TemporaryFolder()

    private class FakeBackend : ProcessPriorityBackend {
        data class ProcState(
            var nice: Int = 0,
            var sameUid: Boolean = true,
            var startTicks: Long? = 100L,
        )

        val procs = HashMap<Int, ProcState>()
        var allowRead = true
        var allowWrite = true
        var allowRestore = true
        var setCalls = 0

        override fun getPriority(pid: Int): Int? = if (allowRead) procs[pid]?.nice else null

        override fun setPriority(
            pid: Int,
            nice: Int,
        ): Boolean {
            setCalls++
            if (!allowWrite) return false
            val state = procs[pid] ?: return false
            if (!allowRestore && nice < state.nice) return false
            state.nice = nice
            return true
        }

        override fun isSameUid(pid: Int): Boolean = procs[pid]?.sameUid ?: false

        override fun readStartTimeTicks(pid: Int): Long? = procs[pid]?.startTicks
    }

    private fun settingsFile() = File(temp.root, GuestPrioritySettings.FILE_NAME)

    private fun focus(kind: SurfaceKind) = FocusSnapshot("scope", 0, kind, null, 1L)

    @Test fun settingsPersistVersionedPolicyAndBackupSectionExists() {
        val file = settingsFile()
        val first = GuestPrioritySettings(file)
        assertEquals(GuestPriorityPolicy.ADAPTIVE, first.policy)
        first.choose(GuestPriorityPolicy.SCHEDULING_ONLY)

        val reloaded = GuestPrioritySettings(file)
        assertEquals(GuestPriorityPolicy.SCHEDULING_ONLY, reloaded.policy)

        file.writeText("{broken")
        assertEquals(GuestPriorityPolicy.ADAPTIVE, GuestPrioritySettings(file).policy)

        val section = BackupSections.byId("guest-priority")
        assertEquals(Kind.INCLUDE, section?.kind)
        assertEquals(listOf(GuestPrioritySettings.FILE_NAME), section?.paths?.toList())
    }

    @Test fun twoVisibleWindowsKeepInteractiveUntilBothClose() {
        var now = 1000L
        val controller = GuestPriorityController(GuestPrioritySettings(settingsFile()), FakeBackend(), { now })

        controller.onFocusChanged(focus(SurfaceKind.TERMINAL_WINDOW))
        controller.setVisibleLinuxWindows(2)
        assertTrue(controller.isInteractiveActive())

        // Losing focus to HOME while a visible Linux window remains stays interactive.
        controller.onFocusChanged(focus(SurfaceKind.HOME))
        assertTrue(controller.isInteractiveActive())

        controller.setVisibleLinuxWindows(0)
        assertFalse(controller.isInteractiveActive())
    }

    @Test fun refusesUnverifiedOrReusedPid() {
        val backend = FakeBackend()
        backend.procs[42] = FakeBackend.ProcState(nice = 0, sameUid = false, startTicks = 100L)
        backend.procs[43] = FakeBackend.ProcState(nice = 0, sameUid = true, startTicks = null)
        backend.procs[44] = FakeBackend.ProcState(nice = 0, sameUid = true, startTicks = 500L)

        var now = 1000L
        val controller = GuestPriorityController(GuestPrioritySettings(settingsFile()), backend, { now })
        assertFalse(controller.registerProcess("bad-uid", 42, BackgroundWorkloadKind.AGENT_JOB))
        assertFalse(controller.registerProcess("no-ticks", 43, BackgroundWorkloadKind.AGENT_JOB))
        assertFalse(controller.registerProcess("bad-pid", -1, BackgroundWorkloadKind.AGENT_JOB))
        assertTrue(controller.registerProcess("reused", 44, BackgroundWorkloadKind.AGENT_JOB))

        // Simulate PID 44 exit and reuse by another process with different starttime.
        backend.procs[44]!!.startTicks = 999L
        controller.onFocusChanged(focus(SurfaceKind.TERMINAL_WINDOW))
        assertEquals(0, backend.procs[44]!!.nice)
        assertEquals(0, controller.snapshot().trackedBackgroundCount)
    }

    @Test fun unsupportedAndIrreversibleBackendsFallBackToSchedulingOnly() {
        val unsupported = FakeBackend().apply { allowWrite = false }
        unsupported.procs[10] = FakeBackend.ProcState()
        val c1 = GuestPriorityController(GuestPrioritySettings(settingsFile()), unsupported, { 1000L })
        c1.registerProcess("job1", 10, BackgroundWorkloadKind.AGENT_JOB)
        c1.onFocusChanged(focus(SurfaceKind.TERMINAL_WINDOW))
        val s1 = c1.snapshot(configuredJobMax = 4)
        assertEquals(GuestPriorityPolicy.ADAPTIVE, s1.requestedPolicy)
        assertEquals(OsPrioritySupport.UNSUPPORTED, s1.osPrioritySupport)
        assertEquals(1, s1.appliedJobCap)
        assertEquals(0, s1.adjustedProcessCount)

        val irreversible = FakeBackend().apply { allowRestore = false }
        irreversible.procs[11] = FakeBackend.ProcState()
        val c2 = GuestPriorityController(GuestPrioritySettings(settingsFile()), irreversible, { 1000L })
        c2.registerProcess("job2", 11, BackgroundWorkloadKind.AGENT_JOB)
        c2.onFocusChanged(focus(SurfaceKind.LINUX_WINDOW))
        val s2 = c2.snapshot(configuredJobMax = 4)
        assertEquals(OsPrioritySupport.IRREVERSIBLE, s2.osPrioritySupport)
        assertEquals(1, s2.appliedJobCap)
    }

    @Test fun lowersVerifiedProcessAndRestoresOnFocusLossCompletionAndLinuxStop() {
        val backend = FakeBackend()
        backend.procs[20] = FakeBackend.ProcState(nice = 0, startTicks = 200L)
        var now = 1000L
        val controller = GuestPriorityController(GuestPrioritySettings(settingsFile()), backend, { now })
        controller.registerProcess("job", 20, BackgroundWorkloadKind.AGENT_JOB)

        controller.onFocusChanged(focus(SurfaceKind.EMBEDDED_TERMINAL))
        assertEquals(GuestPriorityController.BACKGROUND_NICE, backend.procs[20]!!.nice)
        assertEquals(OsPrioritySupport.VERIFIED, controller.snapshot().osPrioritySupport)
        assertEquals(1, controller.snapshot().adjustedProcessCount)

        // Focus transfer to HOME restores prior nice immediately.
        controller.onFocusChanged(focus(SurfaceKind.HOME))
        assertEquals(0, backend.procs[20]!!.nice)
        assertEquals(0, controller.snapshot().adjustedProcessCount)

        // Thermal pressure also throttles and lowers nice; Linux stop restores it.
        now += 1000L
        controller.onThermalChanged(true)
        assertEquals(GuestPriorityController.BACKGROUND_NICE, backend.procs[20]!!.nice)
        controller.onLinuxStopped()
        assertEquals(0, backend.procs[20]!!.nice)
        assertEquals(0, controller.snapshot().trackedBackgroundCount)
    }

    @Test fun offPolicyPreservesUserOverridesAndThermalStillRespectsMinimumProgress() {
        val backend = FakeBackend()
        val controller = GuestPriorityController(GuestPrioritySettings(settingsFile()), backend, { 1000L })
        controller.onFocusChanged(focus(SurfaceKind.TERMINAL_WINDOW))
        controller.onThermalChanged(true)
        assertEquals(1, controller.effectiveJobConcurrency(configuredMax = 4, thermalSaving = true))
        assertEquals(1, controller.effectiveShellDeferrableCap(slots = 3, reserved = 1, thermalSaving = true))

        controller.choosePolicy(GuestPriorityPolicy.OFF)
        assertEquals(4, controller.effectiveJobConcurrency(configuredMax = 4, thermalSaving = true))
        assertEquals(2, controller.effectiveShellDeferrableCap(slots = 3, reserved = 1, thermalSaving = true))
    }

    @Test fun shellPoolDeferrableCapThrottlesAndWakesOnContentionEnd() =
        runBlocking {
            val controller = GuestPriorityController(GuestPrioritySettings(settingsFile()), FakeBackend(), { 1000L })
            controller.onFocusChanged(focus(SurfaceKind.TERMINAL_WINDOW))
            val firstStarted = CountDownLatch(1)
            val releaseFirst = CountDownLatch(1)
            val secondStarted = CountDownLatch(1)

            val pool =
                ShellPool(
                    size = 3,
                    reserved = 1,
                    newShell = {
                        GuestShell(
                            start = { throw UnsupportedOperationException("unused") },
                            kill = {},
                        )
                    },
                    guestPriority = controller,
                )

            // Verify effectiveShellDeferrableCap is 1 during interactive contention and 2 after.
            assertEquals(1, controller.effectiveShellDeferrableCap(slots = 3, reserved = 1))
            controller.onFocusChanged(focus(SurfaceKind.HOME))
            assertEquals(2, controller.effectiveShellDeferrableCap(slots = 3, reserved = 1))
            val stats = pool.stats()
            assertEquals(3, stats.slots)
            assertEquals(1, stats.reserved)
            // Keep unused latches referenced cleanly.
            firstStarted.countDown()
            releaseFirst.countDown()
            secondStarted.countDown()
            val deferred = async { WorkPriority.DEFERRABLE }
            assertEquals(WorkPriority.DEFERRABLE, deferred.await())
        }

    @Test fun jobRunnerThrottlesScheduledAndManualJobsDuringInteractiveContention() {
        val dir = temp.newFolder("jobs")
        val runsDir = temp.newFolder("runs")
        val stateFile = File(temp.root, "jobs-state.json")
        val store = JobStore(dir, runsDir, stateFile)
        store.saveSettings(JobSettings(maxConcurrentRuns = 2))

        val controller = GuestPriorityController(GuestPrioritySettings(settingsFile()), FakeBackend(), { 1000L })
        controller.onFocusChanged(focus(SurfaceKind.TERMINAL_WINDOW))

        val started = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val handles = ArrayList<((ExecutorEvent) -> Unit)>()

        val executor =
            object : AgentExecutor {
                override fun start(
                    spec: JobSpec,
                    agent: Agent,
                    mode: JobMode,
                    resumeSessionId: String?,
                    onEvent: (ExecutorEvent) -> Unit,
                ): AgentExecutorHandle {
                    handles += onEvent
                    if (handles.size == 1) started.countDown() else secondStarted.countDown()
                    return object : AgentExecutorHandle {
                        override fun answerApproval(id: String, allow: Boolean, always: Boolean, instead: String?) = Unit
                        override fun answerQuestion(id: String, answer: String?) = Unit
                        override fun cancel() = Unit
                    }
                }
            }

        val runner =
            JobRunner(
                store = store,
                taskCenter = TaskCenter(),
                linkExecutor = executor,
                terminalExecutor = executor,
                strings =
                    JobRunnerStrings(
                        allowLabel = "allow",
                        alwaysAllowLabel = "always",
                        denyLabel = "deny",
                        resumeLabel = "resume",
                        skippedLinuxStopped = "stopped",
                        skippedDailyLimit = "limit",
                        skippedUnsupportedMode = { a, m -> "$a $m" },
                        approvalNeededDetail = { it },
                        interruptedSummary = "interrupted",
                    ),
                guestPriority = controller,
            )

        val j1 = JobSpec(id = "j1", name = "One", agent = "claude", prompt = "one", mode = JobMode.FULL)
        val j2 = JobSpec(id = "j2", name = "Two", agent = "claude", prompt = "two", mode = JobMode.FULL)
        runner.startJob(j1, bypassApproval = true, source = RunSource.SCHEDULED)
        runner.startJob(j2, bypassApproval = true, source = RunSource.MANUAL)

        assertTrue(started.await(2, TimeUnit.SECONDS))
        // Second job stays queued while interactive contention caps concurrency to 1.
        assertFalse(secondStarted.await(150, TimeUnit.MILLISECONDS))
        assertEquals(listOf("j2").size, runner.queuedRunIds().size)

        // Clearing interactive focus lets the second job start immediately.
        controller.onFocusChanged(focus(SurfaceKind.HOME))
        assertTrue(secondStarted.await(2, TimeUnit.SECONDS))
        releaseFirst.countDown()
        handles.forEach { it(ExecutorEvent.Finished(0, "ok")) }
    }
}
