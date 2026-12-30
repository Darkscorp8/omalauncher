package dev.omalauncher.widgets.render

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext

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
    val pacer = TickPacer(Long.MIN_VALUE)
    val dueNanos get() = pacer.due
    var slowFrameCount: Long = 0L
    var unread: Int = 0
    var active: Boolean = false
    var onPark: (() -> Unit)? = null
}

internal class FrameCoordinator(
    private val driver: FrameDriver,
    refreshHz: Float = 60f,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    private val consumers = LinkedHashSet<FrameConsumer>()
    private var roster: List<FrameConsumer>? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var loopJob: Job? = null
    private var disposed = false

    @Volatile
    var vsyncNanos: Long = toVsyncNanos(refreshHz)
        private set

    var frameCallbacks: Long = 0L
        private set

    fun updateRefreshRate(refreshHz: Float) {
        val nanos = toVsyncNanos(refreshHz)
        if (vsyncNanos != nanos) {
            vsyncNanos = nanos
            wake.trySend(Unit)
        }
    }

    fun targetRateChanged(consumer: FrameConsumer) {
        if (disposed || consumer.active && consumer !in consumers) return
        val fps = consumer.target.frameRate()
        val due = if (
            fps <= 0.0 || consumer.startNanos == Long.MIN_VALUE || consumer.lastNanos == Long.MIN_VALUE
        ) Long.MIN_VALUE else consumer.lastNanos + tickNanos(fps)
        if (consumer.dueNanos == due) return
        consumer.pacer.restart(due)
        if (consumer.active) wake.trySend(Unit)
    }

    fun activeCount(): Int = consumers.size

    fun isRunning(): Boolean = loopJob?.isActive == true

    fun register(consumer: FrameConsumer) {
        check(!disposed)
        if (!consumer.active) {
            consumer.active = true
            if (consumers.add(consumer)) roster = null
        }
        wake.trySend(Unit)
        if (loopJob?.isActive != true) {
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    runLoop()
                } finally {
                    if (loopJob === coroutineContext[Job]) loopJob = null
                }
            }
            loopJob = job
            job.start()
        }
    }

    fun unregister(consumer: FrameConsumer) {
        if (consumer.active) {
            consumer.active = false
            if (consumers.remove(consumer)) roster = null
        }
        if (consumers.isEmpty()) stopLoop()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        for (consumer in consumers) {
            consumer.active = false
            consumer.onPark = null
        }
        consumers.clear()
        roster = null
        stopLoop()
        wake.close()
    }

    private fun stopLoop() {
        val job = loopJob
        loopJob = null
        job?.cancel()
    }

    private suspend fun runLoop() {
        while (consumers.isNotEmpty()) {
            coroutineContext.ensureActive()
            while (wake.tryReceive().isSuccess) Unit
            val sleepMs = nextSleepMs(driver.nowNanos())
            if (sleepMs > 0L) {
                driver.waitOrWake(sleepMs, wake)
                continue
            }
            val now = driver.awaitFrameNanos()
            coroutineContext.ensureActive()
            frameCallbacks++
            dispatch(now)
            if (consumers.isEmpty()) break
        }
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
        val snapshot = if (consumers.size == 1) consumers.toList() else roster ?: consumers.toList().also { roster = it }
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
                c.pacer.restart(now)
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
            val tick = tickNanos(fps)
            if (!c.pacer.ticks(now, tick)) continue
            if (c.target.slow && c.slowFrameCount++ % 2 != 0L) continue
            c.unread = if (c.target.timeRead) 0 else c.unread + 1
            c.target.timeRead = false
            val dt = (now - c.lastNanos) / 1e9
            c.lastNanos = now
            c.target.onFrame((now - c.startNanos) / 1e9, dt)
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

        private fun tickNanos(fps: Double) = (1e9 / fps).toLong().coerceAtLeast(1L)

        private fun toVsyncNanos(refreshHz: Float): Long {
            val hz = if (refreshHz.isFinite() && refreshHz >= 1f) refreshHz else 60f
            return (1_000_000_000.0 / hz).toLong().coerceAtLeast(1L)
        }
    }
}

internal class FrameCoordinatorRegistry(
    private val create: (MonotonicFrameClock, Float) -> FrameCoordinator = { clock, hz ->
        FrameCoordinator(ComposeFrameDriver(clock), hz)
    },
) {
    private class Key(
        val displayId: Int,
        val clock: MonotonicFrameClock,
    ) {
        override fun equals(other: Any?) = other is Key && displayId == other.displayId && clock === other.clock
        override fun hashCode() = 31 * displayId + System.identityHashCode(clock)
    }

    private class Entry(
        val coordinator: FrameCoordinator,
        var leases: Int = 0,
    )

    class Lease internal constructor(
        val coordinator: FrameCoordinator,
        private val release: () -> Unit,
    ) : AutoCloseable {
        private val closed = AtomicBoolean(false)

        override fun close() {
            if (closed.compareAndSet(false, true)) release()
        }
    }

    private val entries = HashMap<Key, Entry>()

    fun acquire(displayId: Int, clock: MonotonicFrameClock, refreshHz: Float): Lease {
        val key = Key(displayId, clock)
        val entry = synchronized(entries) {
            entries.getOrPut(key) { Entry(create(clock, refreshHz)) }.also { it.leases++ }
        }
        entry.coordinator.updateRefreshRate(refreshHz)
        return Lease(entry.coordinator) { release(key, entry) }
    }

    private fun release(key: Key, entry: Entry) {
        val removed = synchronized(entries) {
            if (entries[key] !== entry) false else {
                entry.leases--
                if (entry.leases == 0) {
                    entries.remove(key)
                    true
                } else {
                    false
                }
            }
        }
        if (removed) entry.coordinator.dispose()
    }

    fun size(): Int = synchronized(entries) { entries.size }
}

internal object DisplayFrameCoordinators {
    private val registry = FrameCoordinatorRegistry()

    fun acquire(displayId: Int, clock: MonotonicFrameClock, refreshHz: Float): FrameCoordinatorRegistry.Lease =
        registry.acquire(displayId, clock, refreshHz)
}
