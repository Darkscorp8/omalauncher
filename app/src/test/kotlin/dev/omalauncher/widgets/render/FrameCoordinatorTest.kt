package dev.omalauncher.widgets.render

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameCoordinatorTest {
    private class ManualFrameDriver : FrameDriver {
        override fun nowNanos(): Long = 0L

        override suspend fun awaitFrameNanos(): Long = awaitCancellation()

        override suspend fun waitOrWake(waitMs: Long, wake: Channel<Unit>) {
            wake.receive()
        }
    }

    private class FakeTarget(
        var fps: Double = 60.0,
        override var runsEachFrame: Boolean = false,
        override var slow: Boolean = false,
        var keepReadingTime: Boolean = true,
    ) : FrameTarget {
        override var timeRead: Boolean = true
        var clockStart: Long = Long.MIN_VALUE
        val times = mutableListOf<Double>()
        val dts = mutableListOf<Double>()

        override fun frameRate(): Double = fps

        override fun startClock(systemNanos: Long) {
            clockStart = systemNanos
        }

        override fun holdClock() {
            clockStart = Long.MIN_VALUE
        }

        override fun onFrame(
            timeSeconds: Double,
            dtSeconds: Double,
        ) {
            times.add(timeSeconds)
            dts.add(dtSeconds)
            if (keepReadingTime) timeRead = true
        }
    }

    private fun testScope() = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Test
    fun emptyDisplayHasNoActiveLoopOrCallbacks() {
        val driver = ManualFrameDriver()
        val coordinator = FrameCoordinator(driver, 120f, testScope())
        assertEquals(0, coordinator.activeCount())
        assertFalse(coordinator.isRunning())
        assertEquals(0L, coordinator.frameCallbacks)
        coordinator.dispatch(100_000_000L)
        assertEquals(0L, coordinator.frameCallbacks)
    }

    @Test
    fun mixedRatesPreserveIndependentFpsAndShareTimestamps() {
        val driver = ManualFrameDriver()
        val coordinator = FrameCoordinator(driver, 120f, testScope())
        val t60 = FakeTarget(fps = 60.0)
        val t30 = FakeTarget(fps = 30.0)
        val t10 = FakeTarget(fps = 10.0)
        val c60 = FrameConsumer(t60) { false }
        val c30 = FrameConsumer(t30) { false }
        val c10 = FrameConsumer(t10) { false }
        coordinator.register(c60)
        coordinator.register(c30)
        coordinator.register(c10)

        var now = 0L
        repeat(120) {
            coordinator.dispatch(now)
            now += 8_333_333L
        }

        assertEquals(60, t60.times.size)
        assertEquals(30, t30.times.size)
        assertEquals(11, t10.times.size)
        assertEquals(t60.times[0], t30.times[0], 1e-9)
        assertEquals(t60.times[0], t10.times[0], 1e-9)
        assertEquals(t60.times[6], t30.times[3], 1e-9)
        coordinator.dispose()
    }

    @Test
    fun slowConsumerHalvesRateWithoutAffectingPeers() {
        val driver = ManualFrameDriver()
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val fast = FakeTarget(fps = 60.0, slow = false)
        val slow = FakeTarget(fps = 60.0, slow = true)
        val cFast = FrameConsumer(fast) { false }
        val cSlow = FrameConsumer(slow) { false }
        coordinator.register(cFast)
        coordinator.register(cSlow)

        var now = 0L
        repeat(60) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }

        assertEquals(60, fast.times.size)
        assertEquals(30, slow.times.size)
        coordinator.dispose()
    }

    @Test
    fun coveredAndUnreadRulesParkConsumerAndAvoidBurstOnResume() {
        val driver = ManualFrameDriver()
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        var covered = false
        var parkedCount = 0
        val target = FakeTarget(fps = 60.0, keepReadingTime = false)
        val consumer = FrameConsumer(target) { covered }
        consumer.onPark = { parkedCount++ }
        coordinator.register(consumer)

        var now = 0L
        repeat(10) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }
        assertEquals(4, target.times.size)
        assertEquals(1, parkedCount)
        assertFalse(consumer.active)

        target.keepReadingTime = true
        target.timeRead = true
        consumer.unread = 0
        coordinator.register(consumer)

        now += 5_000_000_000L
        coordinator.dispatch(now)
        assertEquals(5, target.times.size)
        assertEquals(now + 16_666_666L, consumer.dueNanos)

        covered = true
        now += 16_666_666L
        coordinator.dispatch(now)
        assertEquals(5, target.times.size)
        assertEquals(2, parkedCount)
        assertFalse(consumer.active)
    }

    @Test
    fun runsEachFrameStaysActiveWithoutTimeReads() {
        val driver = ManualFrameDriver()
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val target = FakeTarget(fps = 60.0, runsEachFrame = true, keepReadingTime = false)
        val consumer = FrameConsumer(target) { false }
        coordinator.register(consumer)

        var now = 0L
        repeat(10) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }
        assertEquals(10, target.times.size)
        assertTrue(consumer.active)
        coordinator.dispose()
    }

    @Test
    fun jitterWithinQuarterTickDoesNotSkipFrames() {
        val driver = ManualFrameDriver()
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val target = FakeTarget(fps = 60.0)
        val consumer = FrameConsumer(target) { false }
        coordinator.register(consumer)

        val timestamps = listOf(0L, 15_000_000L, 34_000_000L, 49_000_000L, 67_000_000L)
        for (ts in timestamps) coordinator.dispatch(ts)
        assertEquals(5, target.times.size)
        coordinator.dispose()
    }

    @Test
    fun sleepSkipsIntermediateVsyncsForLowFpsAndWakesForNewDisplay() =
        runBlocking {
            val driver = ManualFrameDriver()
            val coordinator = FrameCoordinator(driver, 120f, testScope())
            val slowTarget = FakeTarget(fps = 1.0)
            val consumer = FrameConsumer(slowTarget) { false }
            consumer.startNanos = 0L
            consumer.lastNanos = 0L
            consumer.pacer.restart(1_000_000_000L)
            coordinator.register(consumer)

            val sleepMs = coordinator.nextSleepMs(0L)
            assertTrue(sleepMs in 970L..985L)

            val fastTarget = FakeTarget(fps = 60.0)
            val fastConsumer = FrameConsumer(fastTarget) { false }
            coordinator.register(fastConsumer)
            assertEquals(0L, coordinator.nextSleepMs(0L))

            coordinator.unregister(consumer)
            coordinator.unregister(fastConsumer)
            assertEquals(0, coordinator.activeCount())
            assertFalse(coordinator.isRunning())
        }

    @Test
    fun dynamicFpsChangeAndScreenReplacingTilePreserveTiming() {
        val driver = ManualFrameDriver()
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        var screenOpen = false
        val tile = FakeTarget(fps = 60.0)
        val screen = FakeTarget(fps = 30.0)
        val cTile = FrameConsumer(tile) { screenOpen }
        val cScreen = FrameConsumer(screen) { !screenOpen }
        coordinator.register(cTile)
        coordinator.register(cScreen)

        var now = 0L
        repeat(6) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }
        assertEquals(6, tile.times.size)
        assertEquals(0, screen.times.size)

        screenOpen = true
        coordinator.register(cScreen)
        repeat(6) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }
        assertEquals(6, tile.times.size)
        assertEquals(3, screen.times.size)

        screen.fps = 60.0
        repeat(4) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }
        assertTrue(screen.times.size >= 6)
        coordinator.dispose()
    }
    @Test
    fun dispatchRetainsStartRosterAcrossRemoveAddAndReorder() {
        val coordinator = FrameCoordinator(ManualFrameDriver(), 60f, testScope())
        val calls = ArrayList<String>()
        fun consumer(name: String, action: () -> Unit = {}): FrameConsumer {
            val base = FakeTarget()
            return FrameConsumer(object : FrameTarget by base {
                override fun onFrame(timeSeconds: Double, dtSeconds: Double) {
                    base.onFrame(timeSeconds, dtSeconds)
                    calls += name
                    action()
                }
            }) { false }
        }
        val b = consumer("b")
        val c = consumer("c")
        val d = consumer("d")
        var changed = false
        val a = consumer("a") {
            if (!changed) {
                changed = true
                coordinator.unregister(b)
                coordinator.register(d)
                coordinator.register(b)
                coordinator.unregister(c)
            }
        }
        coordinator.register(a)
        coordinator.register(b)
        coordinator.register(c)
        coordinator.dispatch(0L)
        assertEquals(listOf("a", "b"), calls)
        coordinator.dispatch(16_666_666L)
        assertEquals(listOf("a", "b", "a", "d", "b"), calls)
        coordinator.dispose()
    }

    @Test
    fun nestedDispatchTakesNewRosterWhileOuterUsesItsOwnSnapshot() {
        val coordinator = FrameCoordinator(ManualFrameDriver(), 60f, testScope())
        val calls = ArrayList<String>()
        fun consumer(name: String, action: () -> Unit = {}): FrameConsumer {
            val base = FakeTarget()
            return FrameConsumer(object : FrameTarget by base {
                override fun onFrame(timeSeconds: Double, dtSeconds: Double) {
                    base.onFrame(timeSeconds, dtSeconds)
                    calls += name
                    action()
                }
            }) { false }
        }
        val b = consumer("b")
        val c = consumer("c")
        val d = consumer("d")
        var changed = false
        val a = consumer("a") {
            if (!changed) {
                changed = true
                coordinator.unregister(b)
                coordinator.register(d)
                coordinator.register(b)
                coordinator.dispatch(0L)
            }
        }
        coordinator.register(a)
        coordinator.register(b)
        coordinator.register(c)
        coordinator.dispatch(0L)
        assertEquals(listOf("a", "c", "d", "b"), calls)
        coordinator.dispatch(16_666_666L)
        assertEquals(listOf("a", "c", "d", "b", "a", "c", "d", "b"), calls)
        coordinator.dispose()
    }

    @Test
    fun disposeInsideCallbackClearsRosterAndStopsRemainingDispatch() {
        val coordinator = FrameCoordinator(ManualFrameDriver(), 60f, testScope())
        val base = FakeTarget()
        val second = FakeTarget()
        val a = FrameConsumer(object : FrameTarget by base {
            override fun onFrame(timeSeconds: Double, dtSeconds: Double) {
                base.onFrame(timeSeconds, dtSeconds)
                coordinator.dispose()
            }
        }) { false }
        val b = FrameConsumer(second) { false }
        coordinator.register(a)
        coordinator.register(b)
        coordinator.dispatch(0L)
        coordinator.dispatch(16_666_666L)
        assertEquals(1, base.times.size)
        assertEquals(0, second.times.size)
        assertEquals(0, coordinator.activeCount())
        assertFalse(coordinator.isRunning())
    }

    private class SuspendedClock : MonotonicFrameClock {
        private val frames = Channel<Long>()
        var awaiting = 0
            private set

        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            awaiting++
            try {
                return onFrame(frames.receive())
            } finally {
                awaiting--
            }
        }

        fun tick(nanos: Long = System.nanoTime()) {
            assertTrue("clock has no receiver", frames.trySend(nanos).isSuccess)
        }

        override fun equals(other: Any?) = other is SuspendedClock
        override fun hashCode() = 1
    }

    private fun registry() = FrameCoordinatorRegistry { clock, refreshHz ->
        FrameCoordinator(ComposeFrameDriver(clock), refreshHz, testScope())
    }

    @Test
    fun sameDisplayDifferentClockLifecyclesDoNotBlockEachOther() {
        val registry = registry()
        val stalled = SuspendedClock()
        val live = SuspendedClock()
        assertEquals(stalled, live)
        val old = registry.acquire(0, stalled, 60f)
        val firstTarget = FakeTarget()
        val first = FrameConsumer(firstTarget) { false }
        old.coordinator.register(first)
        assertEquals(1, stalled.awaiting)

        val current = registry.acquire(0, live, 120f)
        val secondTarget = FakeTarget()
        val second = FrameConsumer(secondTarget) { false }
        current.coordinator.register(second)
        assertNotSame(old.coordinator, current.coordinator)
        assertEquals(2, registry.size())
        assertEquals(1, live.awaiting)
        live.tick()
        assertEquals(1, secondTarget.times.size)
        assertEquals(0, firstTarget.times.size)
        assertEquals(1L, current.coordinator.frameCallbacks)
        assertEquals(0L, old.coordinator.frameCallbacks)

        old.coordinator.unregister(first)
        old.close()
        assertEquals(0, stalled.awaiting)
        assertEquals(1, registry.size())
        assertTrue(current.coordinator.isRunning())
        current.coordinator.unregister(second)
        current.close()
        assertEquals(0, live.awaiting)
        assertEquals(0, registry.size())
    }

    @Test
    fun sameClockAndDisplayShareCallbacksAndFinalLeaseDisposes() {
        val registry = registry()
        val clock = SuspendedClock()
        val first = registry.acquire(0, clock, 60f)
        val second = registry.acquire(0, clock, 120f)
        assertSame(first.coordinator, second.coordinator)
        assertEquals(8_333_333L, second.coordinator.vsyncNanos)
        val a = FakeTarget()
        val b = FakeTarget()
        val one = FrameConsumer(a) { false }
        val two = FrameConsumer(b) { false }
        first.coordinator.register(one)
        second.coordinator.register(two)
        assertEquals(1, clock.awaiting)
        clock.tick()
        assertEquals(a.times, b.times)
        assertEquals(1L, first.coordinator.frameCallbacks)
        first.coordinator.unregister(one)
        first.close()
        first.close()
        assertEquals(1, registry.size())
        assertTrue(second.coordinator.isRunning())
        second.coordinator.unregister(two)
        second.close()
        assertEquals(0, clock.awaiting)
        assertFalse(second.coordinator.isRunning())
        assertEquals(0, registry.size())
        val fresh = registry.acquire(0, clock, 60f)
        assertNotSame(second.coordinator, fresh.coordinator)
        fresh.close()
        assertEquals(0, registry.size())
    }

    @Test
    fun parkedLeaseMayRegisterAgainButHistoricalDisplaysAreNotRetained() {
        val registry = registry()
        val clock = SuspendedClock()
        val lease = registry.acquire(0, clock, 60f)
        val target = FakeTarget()
        var covered = true
        val consumer = FrameConsumer(target) { covered }
        lease.coordinator.register(consumer)
        clock.tick()
        assertEquals(0, lease.coordinator.activeCount())
        assertEquals(1, registry.size())
        assertFalse(lease.coordinator.isRunning())
        assertEquals(0, clock.awaiting)
        covered = false
        lease.coordinator.register(consumer)
        clock.tick()
        assertEquals(1, target.times.size)
        lease.coordinator.unregister(consumer)
        lease.close()

        repeat(1000) {
            val now = registry.acquire(it, SuspendedClock(), 60f)
            assertEquals(1, registry.size())
            now.close()
            assertEquals(0, registry.size())
        }
    }

    @Test
    fun twoDisplaysWithSameClockRemainSeparate() {
        val registry = registry()
        val clock = SuspendedClock()
        val one = registry.acquire(0, clock, 60f)
        val two = registry.acquire(1, clock, 120f)
        assertNotSame(one.coordinator, two.coordinator)
        assertEquals(2, registry.size())
        two.close()
        one.close()
        assertEquals(0, registry.size())
    }

    @Test
    fun synchronousParkAndReregisterDoesNotLoseNewLoopOwnership() {
        val registry = registry()
        val clock = SuspendedClock()
        val lease = registry.acquire(0, clock, 60f)
        val target = FakeTarget()
        var covered = true
        val consumer = FrameConsumer(target) { covered }
        consumer.onPark = {
            covered = false
            lease.coordinator.register(consumer)
        }
        lease.coordinator.register(consumer)
        clock.tick()
        assertEquals(1, lease.coordinator.activeCount())
        assertTrue(lease.coordinator.isRunning())
        assertEquals(1, clock.awaiting)
        clock.tick()
        assertEquals(1, target.times.size)
        assertEquals(2L, lease.coordinator.frameCallbacks)
        lease.coordinator.unregister(consumer)
        lease.close()
        assertFalse(lease.coordinator.isRunning())
        assertEquals(0, clock.awaiting)
        assertEquals(0, registry.size())
    }
    private class ObservedDriver(clock: MonotonicFrameClock) : FrameDriver {
        private val compose = ComposeFrameDriver(clock)
        var sleeps = 0
            private set

        override fun nowNanos() = compose.nowNanos()
        override suspend fun awaitFrameNanos() = compose.awaitFrameNanos()

        override suspend fun waitOrWake(waitMs: Long, wake: Channel<Unit>) {
            sleeps++
            compose.waitOrWake(waitMs, wake)
        }
    }

    @Test
    fun lowToHighRateWakesExistingSleepAndRecomputesDeadline() {
        val clock = SuspendedClock()
        val driver = ObservedDriver(clock)
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val target = FakeTarget(fps = 1.0)
        val consumer = FrameConsumer(target) { false }
        coordinator.register(consumer)
        val first = System.nanoTime()
        clock.tick(first)
        assertEquals(1, target.times.size)
        assertEquals(first + 1_000_000_000L, consumer.dueNanos)
        assertEquals(1, driver.sleeps)
        assertEquals(0, clock.awaiting)

        target.fps = 60.0
        coordinator.targetRateChanged(consumer)
        assertEquals(first + 16_666_666L, consumer.dueNanos)
        assertEquals(1, clock.awaiting)
        clock.tick(first + 20_000_000L)
        assertEquals(2, target.times.size)
        assertEquals(0.020, target.dts.last(), 1e-9)
        coordinator.unregister(consumer)
        coordinator.dispose()
    }

    @Test
    fun highToLowRateSkipsPendingVsyncThenSleepsWithoutRepeatedWakes() {
        val clock = SuspendedClock()
        val driver = ObservedDriver(clock)
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val target = FakeTarget(fps = 60.0)
        val consumer = FrameConsumer(target) { false }
        coordinator.register(consumer)
        val first = System.nanoTime()
        clock.tick(first)
        assertEquals(1, clock.awaiting)

        target.fps = 1.0
        coordinator.targetRateChanged(consumer)
        assertEquals(first + 1_000_000_000L, consumer.dueNanos)
        clock.tick(first + 20_000_000L)
        assertEquals(1, target.times.size)
        assertEquals(2L, coordinator.frameCallbacks)
        assertEquals(0, clock.awaiting)
        assertEquals(1, driver.sleeps)
        repeat(1000) { coordinator.targetRateChanged(consumer) }
        assertEquals(1, driver.sleeps)
        assertEquals(2L, coordinator.frameCallbacks)
        coordinator.unregister(consumer)
        coordinator.dispose()
    }

    @Test
    fun changingOneConsumerRateDoesNotResetPeers() {
        val clock = SuspendedClock()
        val coordinator = FrameCoordinator(ComposeFrameDriver(clock), 60f, testScope())
        val fast = FakeTarget(fps = 60.0)
        val slow = FakeTarget(fps = 1.0)
        val a = FrameConsumer(fast) { false }
        val b = FrameConsumer(slow) { false }
        coordinator.register(a)
        coordinator.register(b)
        val first = System.nanoTime()
        clock.tick(first)
        val originalFastDue = a.dueNanos
        slow.fps = 2.0
        coordinator.targetRateChanged(b)
        assertEquals(originalFastDue, a.dueNanos)
        assertEquals(first + 500_000_000L, b.dueNanos)
        clock.tick(first + 20_000_000L)
        assertEquals(2, fast.times.size)
        assertEquals(1, slow.times.size)
        coordinator.unregister(a)
        coordinator.unregister(b)
        coordinator.dispose()
    }

    @Test
    fun zeroRateWakesSleepingConsumerToParkAndInactiveChangesDoNotRestart() {
        val clock = SuspendedClock()
        val driver = ObservedDriver(clock)
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val target = FakeTarget(fps = 1.0)
        val consumer = FrameConsumer(target) { false }
        var parked = 0
        consumer.onPark = { parked++ }
        coordinator.register(consumer)
        val first = System.nanoTime()
        clock.tick(first)
        assertEquals(1, driver.sleeps)
        target.fps = 0.0
        coordinator.targetRateChanged(consumer)
        assertEquals(1, clock.awaiting)
        clock.tick(first + 20_000_000L)
        assertEquals(1, parked)
        assertFalse(coordinator.isRunning())
        assertFalse(consumer.active)
        assertEquals(Long.MIN_VALUE, target.clockStart)

        target.fps = 60.0
        coordinator.targetRateChanged(consumer)
        assertEquals(0, clock.awaiting)
        assertFalse(coordinator.isRunning())
        coordinator.register(consumer)
        clock.tick(first + 40_000_000L)
        assertEquals(2, target.times.size)
        coordinator.unregister(consumer)
        coordinator.dispose()
        target.fps = 1.0
        coordinator.targetRateChanged(consumer)
        assertFalse(coordinator.isRunning())
        assertEquals(0, clock.awaiting)
    }

    @Test
    fun rateChangeInsideFrameUsesCurrentDeliveredTimestamp() {
        val clock = SuspendedClock()
        val coordinator = FrameCoordinator(ComposeFrameDriver(clock), 60f, testScope())
        val base = FakeTarget()
        lateinit var consumer: FrameConsumer
        val target = object : FrameTarget by base {
            override fun onFrame(timeSeconds: Double, dtSeconds: Double) {
                base.onFrame(timeSeconds, dtSeconds)
                if (base.times.size == 2) {
                    base.fps = 1.0
                    coordinator.targetRateChanged(consumer)
                }
            }
        }
        consumer = FrameConsumer(target) { false }
        coordinator.register(consumer)
        val first = System.nanoTime()
        val second = first + 20_000_000L
        clock.tick(first)
        clock.tick(second)
        assertEquals(second + 1_000_000_000L, consumer.dueNanos)
        assertEquals(0.020, base.dts.last(), 1e-9)
        assertEquals(0, clock.awaiting)
        coordinator.unregister(consumer)
        coordinator.dispose()
    }
}
