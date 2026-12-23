package dev.omalauncher.widgets.render

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameCoordinatorTest {
    private class FakeClockDriver(
        private val vsyncNanos: Long = 16_666_666L,
    ) : FrameDriver {
        var now: Long = 0L
        var jitterNanos: Long = 0L

        override fun nowNanos(): Long = now

        override suspend fun awaitFrameNanos(): Long {
            now += vsyncNanos + jitterNanos
            return now
        }

        override suspend fun waitOrWake(
            waitMs: Long,
            wake: Channel<Unit>,
        ) {
            now += waitMs * 1_000_000L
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
        val driver = FakeClockDriver()
        val coordinator = FrameCoordinator(driver, 120f, testScope())
        assertEquals(0, coordinator.activeCount())
        assertFalse(coordinator.isRunning())
        assertEquals(0L, coordinator.frameCallbacks)
        coordinator.dispatch(100_000_000L)
        assertEquals(0L, coordinator.frameCallbacks)
    }

    @Test
    fun mixedRatesPreserveIndependentFpsAndShareTimestamps() {
        val driver = FakeClockDriver(vsyncNanos = 8_333_333L)
        val coordinator = FrameCoordinator(driver, 120f, testScope())
        val t60 = FakeTarget(fps = 60.0)
        val t30 = FakeTarget(fps = 30.0)
        val t10 = FakeTarget(fps = 10.0)
        val c60 = FrameConsumer(t60) { false }
        val c30 = FrameConsumer(t30) { false }
        val c10 = FrameConsumer(t10) { false }
        c60.active = true
        c30.active = true
        c10.active = true
        val field = FrameCoordinator::class.java.getDeclaredField("consumers").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val set = field.get(coordinator) as MutableSet<FrameConsumer>
        set.addAll(listOf(c60, c30, c10))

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
    }

    @Test
    fun slowConsumerHalvesRateWithoutAffectingPeers() {
        val driver = FakeClockDriver(vsyncNanos = 16_666_666L)
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val fast = FakeTarget(fps = 60.0, slow = false)
        val slow = FakeTarget(fps = 60.0, slow = true)
        val cFast = FrameConsumer(fast) { false }
        val cSlow = FrameConsumer(slow) { false }
        cFast.active = true
        cSlow.active = true
        val field = FrameCoordinator::class.java.getDeclaredField("consumers").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val set = field.get(coordinator) as MutableSet<FrameConsumer>
        set.addAll(listOf(cFast, cSlow))

        var now = 0L
        repeat(60) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }

        assertEquals(60, fast.times.size)
        assertEquals(30, slow.times.size)
    }

    @Test
    fun coveredAndUnreadRulesParkConsumerAndAvoidBurstOnResume() {
        val driver = FakeClockDriver(vsyncNanos = 16_666_666L)
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        var covered = false
        var parkedCount = 0
        val target = FakeTarget(fps = 60.0, keepReadingTime = false)
        val consumer = FrameConsumer(target) { covered }
        consumer.onPark = { parkedCount++ }
        consumer.active = true
        val field = FrameCoordinator::class.java.getDeclaredField("consumers").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val set = field.get(coordinator) as MutableSet<FrameConsumer>
        set.add(consumer)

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
        consumer.active = true
        set.add(consumer)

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
        val driver = FakeClockDriver(vsyncNanos = 16_666_666L)
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val target = FakeTarget(fps = 60.0, runsEachFrame = true, keepReadingTime = false)
        val consumer = FrameConsumer(target) { false }
        consumer.active = true
        val field = FrameCoordinator::class.java.getDeclaredField("consumers").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val set = field.get(coordinator) as MutableSet<FrameConsumer>
        set.add(consumer)

        var now = 0L
        repeat(10) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }
        assertEquals(10, target.times.size)
        assertTrue(consumer.active)
    }

    @Test
    fun jitterWithinQuarterTickDoesNotSkipFrames() {
        val driver = FakeClockDriver(vsyncNanos = 16_666_666L)
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        val target = FakeTarget(fps = 60.0)
        val consumer = FrameConsumer(target) { false }
        consumer.active = true
        val field = FrameCoordinator::class.java.getDeclaredField("consumers").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val set = field.get(coordinator) as MutableSet<FrameConsumer>
        set.add(consumer)

        val timestamps = listOf(0L, 15_000_000L, 34_000_000L, 49_000_000L, 67_000_000L)
        for (ts in timestamps) coordinator.dispatch(ts)
        assertEquals(5, target.times.size)
    }

    @Test
    fun sleepSkipsIntermediateVsyncsForLowFpsAndWakesForNewDisplay() =
        runBlocking {
            val driver = FakeClockDriver(vsyncNanos = 8_333_333L)
            val coordinator = FrameCoordinator(driver, 120f, testScope())
            val slowTarget = FakeTarget(fps = 1.0)
            val consumer = FrameConsumer(slowTarget) { false }
            consumer.startNanos = 0L
            consumer.lastNanos = 0L
            consumer.pacer.restart(1_000_000_000L)
            consumer.active = true
            val field = FrameCoordinator::class.java.getDeclaredField("consumers").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val set = field.get(coordinator) as MutableSet<FrameConsumer>
            set.add(consumer)

            val sleepMs = coordinator.nextSleepMs(0L)
            assertTrue(sleepMs in 970L..985L)

            val fastTarget = FakeTarget(fps = 60.0)
            val fastConsumer = FrameConsumer(fastTarget) { false }
            fastConsumer.active = true
            set.add(fastConsumer)
            assertEquals(0L, coordinator.nextSleepMs(0L))

            coordinator.unregister(consumer)
            coordinator.unregister(fastConsumer)
            assertEquals(0, coordinator.activeCount())
            assertFalse(coordinator.isRunning())
        }

    @Test
    fun dynamicFpsChangeAndScreenReplacingTilePreserveTiming() {
        val driver = FakeClockDriver(vsyncNanos = 16_666_666L)
        val coordinator = FrameCoordinator(driver, 60f, testScope())
        var screenOpen = false
        val tile = FakeTarget(fps = 60.0)
        val screen = FakeTarget(fps = 30.0)
        val cTile = FrameConsumer(tile) { screenOpen }
        val cScreen = FrameConsumer(screen) { !screenOpen }
        cTile.active = true
        cScreen.active = true
        val field = FrameCoordinator::class.java.getDeclaredField("consumers").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val set = field.get(coordinator) as MutableSet<FrameConsumer>
        set.addAll(listOf(cTile, cScreen))

        var now = 0L
        repeat(6) {
            coordinator.dispatch(now)
            now += 16_666_666L
        }
        assertEquals(6, tile.times.size)
        assertEquals(0, screen.times.size)

        screenOpen = true
        cScreen.active = true
        set.add(cScreen)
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
    }
}
