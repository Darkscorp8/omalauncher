package dev.omalauncher.linux

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LinkSupervisorTest {
    private class FakeProcess(val number: Int) {
        val exit = CompletableDeferred<Int>()
        var ready: (() -> Unit)? = null
    }

    @Test
    fun parkedAfterStopHasNoHourlyAttemptsAndRestartIsImmediate() = runTest {
        val processes = mutableListOf<FakeProcess>()
        val kills = mutableListOf<Int>()
        val retries = mutableListOf<Long>()
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { FakeProcess(processes.size + 1).also(processes::add) },
                run = { p, ready -> p.ready = ready; ready(); p.exit.await() },
                kill = { p -> kills += p.number; p.exit.complete(1) },
                awaitExit = { p -> p.exit.await() },
                failure = { error(it) },
                retry = { _, backoff -> retries += backoff },
            )
        supervisor.setWanted(true)
        runCurrent()
        val first = supervisor.announcement.value
        assertEquals(1L, first)
        supervisor.setWanted(false)
        supervisor.setWanted(false)
        runCurrent()
        assertNull(supervisor.announcement.value)
        assertEquals(listOf(1), kills)
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(1, processes.size)
        assertTrue(retries.isEmpty())
        supervisor.setWanted(true)
        runCurrent()
        assertEquals(2, processes.size)
        assertNotEquals(first, supervisor.announcement.value)
        supervisor.setWanted(false)
        runCurrent()
    }

    @Test
    fun stoppedDuringSpawnKillsStaleProcessBeforeAnyReadOrAnnouncement() = runTest {
        val launchBarrier = CompletableDeferred<Unit>()
        val processes = mutableListOf<FakeProcess>()
        val kills = mutableListOf<Int>()
        val runs = mutableListOf<Int>()
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = {
                    val process = FakeProcess(processes.size + 1).also(processes::add)
                    if (process.number == 1) launchBarrier.await()
                    process
                },
                run = { p, ready ->
                    runs += p.number
                    p.ready = ready
                    ready()
                    p.exit.await()
                },
                kill = { p -> kills += p.number; p.exit.complete(1) },
                awaitExit = { p -> p.exit.await() },
                failure = { error(it) },
                retry = { _, _ -> error("stale launch retried") },
            )
        supervisor.setWanted(true)
        runCurrent()
        assertEquals(1, processes.size)
        supervisor.setWanted(false)
        val drained = async { supervisor.awaitStopped(10_000L) }
        runCurrent()
        assertFalse(drained.isCompleted)
        assertNull(supervisor.announcement.value)
        launchBarrier.complete(Unit)
        runCurrent()
        assertTrue(drained.isCompleted)
        assertTrue(drained.await())
        assertEquals(listOf(1), kills)
        assertTrue(runs.isEmpty())
        assertNull(supervisor.announcement.value)
        supervisor.setWanted(true)
        runCurrent()
        assertEquals(listOf(2), runs)
        assertEquals(2L, supervisor.announcement.value)
        supervisor.setWanted(false)
        runCurrent()
    }

    @Test
    fun rapidRestartWaitsForOwnedKillAndIgnoresStaleReady() = runTest {
        val processes = mutableListOf<FakeProcess>()
        val kills = mutableListOf<Int>()
        val finishKill = CompletableDeferred<Unit>()
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { FakeProcess(processes.size + 1).also(processes::add) },
                run = { p, ready -> p.ready = ready; ready(); p.exit.await() },
                kill = { p ->
                    kills += p.number
                    p.exit.complete(1)
                    if (p.number == 1) finishKill.await()
                },
                awaitExit = { p -> p.exit.await() },
                failure = { error(it) },
                retry = { _, _ -> error("unexpected retry") },
            )
        supervisor.setWanted(true)
        runCurrent()
        val first = processes.single()
        assertEquals(1L, supervisor.announcement.value)
        supervisor.setWanted(false)
        supervisor.setWanted(true)
        runCurrent()
        assertNull(supervisor.announcement.value)
        assertEquals(1, processes.size)
        first.ready!!.invoke()
        assertNull(supervisor.announcement.value)
        finishKill.complete(Unit)
        runCurrent()
        assertEquals(2, processes.size)
        assertEquals(2L, supervisor.announcement.value)
        first.ready!!.invoke()
        assertEquals(2L, supervisor.announcement.value)
        assertEquals(listOf(1), kills)
        supervisor.setWanted(false)
        runCurrent()
    }

    @Test
    fun drainWaitsForBothRunningProcessExitAndOwnedKillCompletion() = runTest {
        val process = FakeProcess(1)
        val finishKill = CompletableDeferred<Unit>()
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { process },
                run = { p, ready -> ready(); p.exit.await() },
                kill = { finishKill.await() },
                awaitExit = { p -> p.exit.await() },
                failure = { error(it) },
                retry = { _, _ -> error("unexpected retry") },
            )
        supervisor.setWanted(true)
        runCurrent()
        supervisor.setWanted(false)
        val drained = async { supervisor.awaitStopped(10_000L) }
        runCurrent()
        assertFalse(drained.isCompleted)
        finishKill.complete(Unit)
        runCurrent()
        assertFalse(drained.isCompleted)
        process.exit.complete(0)
        runCurrent()
        assertTrue(drained.await())
    }

    @Test
    fun failedKillAndStillAliveProcessRefusesDrainUntilActualExit() = runTest {
        val process = FakeProcess(1)
        val failures = mutableListOf<String?>()
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { process },
                run = { p, ready -> ready(); p.exit.await() },
                kill = { throw IllegalStateException("kill failed") },
                awaitExit = { p -> p.exit.await() },
                failure = { failures += it.message },
                retry = { _, _ -> error("unexpected retry") },
            )
        supervisor.setWanted(true)
        runCurrent()
        supervisor.setWanted(false)
        val barrier = async { supervisor.awaitStopped(10_000L) }
        runCurrent()
        assertEquals(listOf("kill failed"), failures)
        advanceTimeBy(10_000L)
        runCurrent()
        assertFalse(barrier.await())
        assertNull(supervisor.announcement.value)
        process.exit.complete(0)
        runCurrent()
        assertTrue(supervisor.awaitStopped(10_000L))
    }

    @Test
    fun staleSpawnWithSilentKillFailureWaitsForExitWithoutAnnouncing() = runTest {
        val process = FakeProcess(1)
        val spawn = CompletableDeferred<Unit>()
        var reads = 0
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { spawn.await(); process },
                run = { _, _ -> reads++; error("stale process read") },
                kill = {},
                awaitExit = { p -> p.exit.await() },
                failure = { error(it) },
                retry = { _, _ -> error("unexpected retry") },
            )
        supervisor.setWanted(true)
        runCurrent()
        supervisor.setWanted(false)
        spawn.complete(Unit)
        runCurrent()
        val barrier = async { supervisor.awaitStopped(10_000L) }
        advanceTimeBy(10_000L)
        runCurrent()
        assertFalse(barrier.await())
        assertEquals(0, reads)
        assertNull(supervisor.announcement.value)
        process.exit.complete(0)
        runCurrent()
        assertTrue(supervisor.awaitStopped(10_000L))
    }

    @Test
    fun failureBackoffCancelsOnPauseAndResetsForNewGeneration() = runTest {
        val attempts = mutableListOf<Long>()
        val delays = mutableListOf<Long>()
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { attempts += currentTime; throw IllegalStateException("launch failed") },
                run = { _: FakeProcess, _ -> error("unexpected run") },
                kill = { _: FakeProcess -> error("unexpected kill") },
                awaitExit = { _: FakeProcess -> error("unexpected exit wait") },
                failure = {},
                retry = { _, backoff -> delays += backoff },
            )
        supervisor.setWanted(true)
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(0L, 1_000L), attempts)
        assertEquals(listOf(1_000L, 2_000L), delays)
        advanceTimeBy(200)
        supervisor.setWanted(false)
        runCurrent()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(2, attempts.size)
        supervisor.setWanted(true)
        runCurrent()
        assertEquals(listOf(0L, 1_000L, 61_200L), attempts)
        assertEquals(1_000L, delays.last())
        supervisor.setWanted(false)
        runCurrent()
    }

    @Test
    fun unexpectedReadFailureCleansProcessBeforeRetry() = runTest {
        val processes = mutableListOf<FakeProcess>()
        val kills = mutableListOf<Int>()
        val retries = mutableListOf<Long>()
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { FakeProcess(processes.size + 1).also(processes::add) },
                run = { p, ready -> p.ready = ready; ready(); throw IllegalStateException("read failed") },
                kill = { p -> kills += p.number; p.exit.complete(1) },
                awaitExit = { p -> p.exit.await() },
                failure = {},
                retry = { _, backoff -> retries += backoff },
            )
        supervisor.setWanted(true)
        runCurrent()
        assertNull(supervisor.announcement.value)
        assertEquals(listOf(1), kills)
        assertEquals(listOf(1_000L), retries)
        processes.single().ready!!.invoke()
        assertNull(supervisor.announcement.value)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(listOf(1, 2), kills)
        supervisor.setWanted(false)
        runCurrent()
    }

    @Test
    fun naturalExitRetiresAnnouncementWithoutDuplicateKillOrStaleReady() = runTest {
        val processes = mutableListOf<FakeProcess>()
        val kills = mutableListOf<Int>()
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { FakeProcess(processes.size + 1).also(processes::add) },
                run = { p, ready -> p.ready = ready; ready(); p.exit.await() },
                kill = { p -> kills += p.number; p.exit.complete(1) },
                awaitExit = { p -> p.exit.await() },
                failure = { error(it) },
                retry = { _, _ -> },
            )
        supervisor.setWanted(true)
        runCurrent()
        val first = processes.single()
        first.exit.complete(0)
        runCurrent()
        assertNull(supervisor.announcement.value)
        first.ready!!.invoke()
        assertNull(supervisor.announcement.value)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(2L, supervisor.announcement.value)
        first.ready!!.invoke()
        assertEquals(2L, supervisor.announcement.value)
        assertTrue(kills.isEmpty())
        supervisor.setWanted(false)
        runCurrent()
        assertEquals(listOf(2), kills)
    }

    @Test
    fun stopBeforeFirstWorkerDispatchDoesNotSpawn() = runTest {
        var starts = 0
        val supervisor =
            LinkSupervisor(
                backgroundScope, StandardTestDispatcher(testScheduler), { currentTime },
                start = { starts++; FakeProcess(starts) },
                run = { p, ready -> ready(); p.exit.await() },
                kill = { p -> p.exit.complete(1) },
                awaitExit = { p -> p.exit.await() },
                failure = { error(it) },
                retry = { _, _ -> },
            )
        supervisor.setWanted(true)
        supervisor.setWanted(false)
        runCurrent()
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(0, starts)
        assertNull(supervisor.announcement.value)
    }

    @Test
    fun durableAuthorizationPrecedesStartAndFailureRetires() {
        val calls = mutableListOf<String>()
        updateLinkAuthorization(true, true, { calls += "write"; true }, { calls += "wanted=$it" })
        assertEquals(listOf("write", "wanted=true"), calls)
        calls.clear()
        updateLinkAuthorization(true, true, { calls += "write failed"; false }, { calls += "wanted=$it" })
        assertEquals(listOf("write failed", "wanted=false"), calls)
        calls.clear()
        updateLinkAuthorization(true, false, { calls += "empty keys"; true }, { calls += "wanted=$it" })
        assertEquals(listOf("wanted=false", "empty keys"), calls)
        calls.clear()
        updateLinkAuthorization(false, false, { error("guest stopped") }, { calls += "wanted=$it" })
        assertEquals(listOf("wanted=false"), calls)
    }

    @Test
    fun digestWorkerParksWhenPausedAndReadsFreshSnapshotOnResume() = runTest {
        val enabled = MutableStateFlow(false)
        var reads = 0
        var value = "first"
        val received = mutableListOf<String>()
        val job = backgroundScope.launch { observedLinkDigests(enabled.map { if (it) Unit else null }, { java.io.Closeable {} }) { _, _, _ -> reads++; LinkDigestScan(value, false) }.collect { received += it } }
        runCurrent()
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(0, reads)
        assertEquals(listOf(""), received)
        enabled.value = true
        runCurrent()
        assertEquals(1, reads)
        assertEquals("first", received.last())
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2, reads)
        enabled.value = false
        runCurrent()
        assertEquals("", received.last())
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(2, reads)
        value = "fresh"
        enabled.value = true
        runCurrent()
        assertEquals(3, reads)
        assertEquals("fresh", received.last())
        job.cancel()
        runCurrent()
    }

    @Test
    fun digestCancellationDoesNotStartAnotherReadAfterInFlightPause() = runTest {
        val enabled = MutableStateFlow(true)
        var started = 0
        var finished = 0
        val collector =
            backgroundScope.launch {
                observedLinkDigests(enabled.map { if (it) Unit else null }, { java.io.Closeable {} }) { _, _, _ ->
                    started++
                    try {
                        delay(60_000)
                        LinkDigestScan("value", false)
                    } finally {
                        finished++
                    }
                }.collect { }
            }
        runCurrent()
        assertEquals(1, started)
        enabled.value = false
        runCurrent()
        assertEquals(1, finished)
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(1, started)
        collector.cancel()
        runCurrent()
    }
}
