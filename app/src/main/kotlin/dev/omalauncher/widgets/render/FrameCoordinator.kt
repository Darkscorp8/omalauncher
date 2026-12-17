package dev.omalauncher.widgets.render

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

internal interface FrameTarget {
    val runsEachFrame: Boolean
    val slow: Boolean
    var timeRead: Boolean

    fun frameRate(): Double

    fun startClock(systemNanos: Long)

    fun holdClock()

    fun onFrame(
        timeSeconds: Double,
        dtSeconds: Double,
    )
}

internal interface FrameDriver {
    fun nowNanos(): Long

    suspend fun awaitFrameNanos(): Long

    suspend fun waitOrWake(
        waitMs: Long,
        wake: Channel<Unit>,
    )
}

internal class ComposeFrameDriver(
    private val clock: MonotonicFrameClock,
) : FrameDriver {
    override fun nowNanos(): Long = System.nanoTime()

    override suspend fun awaitFrameNanos(): Long = clock.withFrameNanos { it }

    override suspend fun waitOrWake(
        waitMs: Long,
        wake: Channel<Unit>,
    ) {
        withTimeoutOrNull(waitMs) { wake.receive() }
    }
}

internal class FrameConsumer(
    val target: FrameTarget,
    val covered: () -> Boolean,
) {
    var startNanos: Long = Long.MIN_VALUE
    var lastNanos: Long = Long.MIN_VALUE
    var heldNanos: Long = 0L
    var dueNanos: Long = Long.MIN_VALUE
    var slowFrameCount: Long = 0L
    var unread: Int = 0
    var active: Boolean = false
    var onPark: (() -> Unit)? = null
}

internal class FrameCoordinator(
    private var driver: FrameDriver,
    refreshHz: Float = 60f,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val consumers = LinkedHashSet<FrameConsumer>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var loopJob: Job? = null

    @Volatile
    var vsyncNanos: Long = toVsyncNanos(refreshHz)
        private set

    var frameCallbacks: Long = 0L
        private set

    fun updateDisplay(
        driver: FrameDriver,
        refreshHz: Float,
    ) {
        this.driver = driver
        vsyncNanos = toVsyncNanos(refreshHz)
    }

    fun activeCount(): Int = consumers.size

    fun isRunning(): Boolean = loopJob?.isActive == true

    fun register(consumer: FrameConsumer) {
        if (!consumer.active) {
            consumer.active = true
            consumers.add(consumer)
        }
        wake.trySend(Unit)
        if (loopJob?.isActive != true) {
            loopJob = scope.launch { runLoop() }
        }
    }

    fun unregister(consumer: FrameConsumer) {
        if (consumer.active) {
            consumer.active = false
            consumers.remove(consumer)
        }
        if (consumers.isEmpty()) {
            loopJob?.cancel()
            loopJob = null
        }
    }

    private suspend fun runLoop() {
        while (consumers.isNotEmpty()) {
            while (wake.tryReceive().isSuccess) Unit
            val sleepMs = nextSleepMs(driver.nowNanos())
            if (sleepMs > 0L) {
                driver.waitOrWake(sleepMs, wake)
                continue
            }
            val now = driver.awaitFrameNanos()
            frameCallbacks++
            dispatch(now)
            if (consumers.isEmpty()) break
        }
        loopJob = null
    }

    internal fun nextSleepMs(nowNanos: Long): Long {
        if (consumers.isEmpty()) return 0L
        var earliestDue = Long.MAX_VALUE
        for (c in consumers) {
            if (!c.active) continue
            if (c.dueNanos == Long.MIN_VALUE) return 0L
            if (c.dueNanos < earliestDue) earliestDue = c.dueNanos
        }
        if (earliestDue == Long.MAX_VALUE || earliestDue <= nowNanos) return 0L
        val marginNanos = maxOf(vsyncNanos, MIN_SLEEP_MARGIN_NANOS) + SLEEP_JITTER_NANOS
        val waitNanos = earliestDue - nowNanos - marginNanos
        return if (waitNanos >= MIN_SLEEP_NANOS) waitNanos / 1_000_000L else 0L
    }

    internal fun dispatch(now: Long) {
        if (consumers.isEmpty()) return
        val snapshot = consumers.toList()
        for (c in snapshot) {
            if (!c.active) continue
            if (c.covered()) {
                unregister(c)
                c.onPark?.invoke()
                continue
            }
            if (c.startNanos == Long.MIN_VALUE) {
                c.startNanos = now - c.heldNanos
                c.heldNanos = 0L
                c.lastNanos = now
                c.dueNanos = now
                c.target.startClock(c.startNanos)
            }
            val fps = c.target.frameRate()
            if (fps <= 0.0) {
                c.heldNanos = c.lastNanos - c.startNanos
                c.startNanos = Long.MIN_VALUE
                c.target.holdClock()
                unregister(c)
                c.onPark?.invoke()
                continue
            }
            val tick = (1e9 / fps).toLong().coerceAtLeast(1L)
            if (c.dueNanos - now > tick + tick / 4) c.dueNanos = now
            if (now < c.dueNanos - tick / 4) continue
            c.dueNanos = if (now - c.dueNanos > tick) now + tick else c.dueNanos + tick
            if (c.target.slow && c.slowFrameCount++ % 2 != 0L) continue
            c.unread = if (c.target.timeRead) 0 else c.unread + 1
            c.target.timeRead = false
            c.target.onFrame((now - c.startNanos) / 1e9, (now - c.lastNanos) / 1e9)
            c.lastNanos = now
            if (c.unread >= 3 && !c.target.runsEachFrame) {
                unregister(c)
                c.onPark?.invoke()
            }
        }
    }

    companion object {
        private const val MIN_SLEEP_MARGIN_NANOS = 16_000_000L
        private const val SLEEP_JITTER_NANOS = 4_000_000L
        private const val MIN_SLEEP_NANOS = 5_000_000L

        private fun toVsyncNanos(refreshHz: Float): Long {
            val hz = if (refreshHz.isFinite() && refreshHz >= 1f) refreshHz else 60f
            return (1_000_000_000.0 / hz).toLong().coerceAtLeast(1L)
        }
    }
}

internal object DisplayFrameCoordinators {
    private val byDisplay = ConcurrentHashMap<Int, FrameCoordinator>()

    fun forDisplay(
        displayId: Int,
        clock: MonotonicFrameClock,
        refreshHz: Float,
    ): FrameCoordinator {
        val driver = ComposeFrameDriver(clock)
        return byDisplay.compute(displayId) { _, existing ->
            if (existing == null) {
                FrameCoordinator(driver, refreshHz)
            } else {
                existing.updateDisplay(driver, refreshHz)
                existing
            }
        }!!
    }
}
