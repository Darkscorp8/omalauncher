package dev.omalauncher.system

import android.os.PowerManager
import dev.omalauncher.wayland.WaylandServer
import dev.omalauncher.wayland.WindowManagerHooks
import dev.omalauncher.wayland.XdgToplevel
import dev.omalauncher.widgets.runtime.DueTimer
import dev.omalauncher.widgets.runtime.EvalCounts
import dev.omalauncher.widgets.runtime.PolledBatchCache
import dev.omalauncher.widgets.runtime.PowerChoice
import dev.omalauncher.widgets.runtime.SharedSourceStats
import dev.omalauncher.widgets.runtime.WidgetUsage
import dev.omalauncher.widgets.lang.Num
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerDiagnosticsTest {
    @Test
    fun thermalAndPowerSaveChangesUpdatePolicyCeilings() {
        var current = PowerReading(powerSave = false, thermal = PowerManager.THERMAL_STATUS_NONE, charging = false, batteryLow = false)
        var notify: (() -> Unit)? = null
        val source =
            object : PowerSource {
                override fun read() = current

                override fun watch(onChange: () -> Unit): AutoCloseable {
                    notify = onChange
                    return AutoCloseable { notify = null }
                }
            }
        val state = PowerState(source)

        val cool = snapshot(power = state.state.value, installed = false).since(null)
        assertFalse(cool.power.savingFrames)
        assertEquals(60, cool.windowCapFps)
        assertEquals(60.0, cool.ceilings.maxFps, 0.0)
        assertEquals(1.0, cool.ceilings.refreshStretch, 0.0)

        current = current.copy(thermal = PowerManager.THERMAL_STATUS_SEVERE)
        notify!!.invoke()

        val hot = snapshot(power = state.state.value, installed = false).since(null)
        assertTrue(hot.power.savingFrames)
        assertEquals(30, hot.windowCapFps)
        assertEquals(30.0, hot.ceilings.maxFps, 0.0)
        assertEquals(2.0, hot.ceilings.refreshStretch, 0.0)
    }

    @Test
    fun resetComputesExactDeltasAndBoundsTopWidgets() {
        val baseWidgets =
            (1..12).map { i ->
                WidgetWorkEntry(
                    name = "w$i.owl",
                    refreshes = i.toLong(),
                    refreshNanos = i * 1_000_000L,
                    triggerRuns = 1L,
                    triggerNanos = 500_000L,
                    frameRuns = 0L,
                    frameNanos = 0L,
                    guestRuns = 0L,
                    heldRuns = 0L,
                    evaluations = i * 2L,
                    animated = false,
                )
            }
        val baseline =
            snapshot(
                capturedAtMs = 1_000L,
                power = PowerReading(powerSave = false, thermal = 0, charging = false, batteryLow = false),
                installed = true,
                schedulerWakeups = 10L,
                procShimWakes = 5L,
                windowFrames = 20L,
                windowDrawNanos = 40_000_000L,
                shared = SharedSourceStats.Snapshot(requestsMade = 4, duplicatesAvoided = 2, deliveries = 6, sharedBytes = 100),
                widgets = baseWidgets,
            )

        val laterWidgets =
            baseWidgets.mapIndexed { idx, w ->
                val add = (idx + 1).toLong()
                w.copy(
                    refreshes = w.refreshes + add,
                    refreshNanos = w.refreshNanos + add * 2_000_000L,
                    frameRuns = w.frameRuns + add * 2,
                    frameNanos = w.frameNanos + add * 1_000_000L,
                    evaluations = w.evaluations + add * 3,
                )
            }
        val current =
            snapshot(
                capturedAtMs = 6_000L,
                power = PowerReading(powerSave = false, thermal = 0, charging = false, batteryLow = false),
                installed = true,
                schedulerWakeups = 17L,
                procShimWakes = 9L,
                windowFrames = 32L,
                windowDrawNanos = 70_000_000L,
                shared = SharedSourceStats.Snapshot(requestsMade = 6, duplicatesAvoided = 5, deliveries = 11, sharedBytes = 250),
                widgets = laterWidgets,
            )

        val delta = current.since(baseline)
        assertTrue(delta.isReset)
        assertEquals(5_000L, delta.elapsedMs)
        assertEquals(7L, delta.schedulerWakeups)
        assertEquals(4L, delta.procShimWakes)
        assertEquals(12L, delta.windowFrames)
        assertEquals(30_000_000L, delta.windowDrawNanos)
        assertEquals(2L, delta.sharedSources.requestsMade)
        assertEquals(3L, delta.sharedSources.duplicatesAvoided)
        assertEquals(5L, delta.sharedSources.deliveries)
        assertEquals(150L, delta.sharedSources.sharedBytes)
        assertEquals(78L, delta.refreshes)
        assertEquals(156L, delta.frameRuns)
        assertEquals(0L, delta.triggerRuns)
        assertEquals(234L, delta.evaluations)

        val top = delta.topWidgets()
        assertEquals(DiagnosticsDelta.MAX_TOP_WIDGETS, top.size)
        assertEquals("w12.owl", top.first().name)
        assertEquals(36L, top.first().totalCallbacks)
        assertEquals("w5.owl", top.last().name)
    }

    @Test
    fun fixedWorkloadReconcilesWithCountersAndIdleIntroducesNoPolling() =
        runBlocking {
            var now = 1_000_000_000L
            val timerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val prevEval = EvalCounts.enabled
            EvalCounts.enabled = false
            try {
                val timer = DueTimer(timerScope, now = { now }, slackNanos = 0L)
                assertEquals(0L, timer.wakeups)
                assertEquals(0, timer.waiting)

                val stats = SharedSourceStats()
                val cache = PolledBatchCache(stats)
                val usage = WidgetUsage()

                val w1 = timer.until(now)
                now += 100_000_000L
                val w2 = timer.until(now)
                assertTrue(w2 > w1)
                assertEquals(2L, timer.wakeups)

                repeat(3) {
                    cache.getOrSample(batchId = 1L, name = "device", arg = null) { Num(1.0) }
                    usage.refreshed(2_000_000L)
                }
                usage.triggered(1_500_000L)
                usage.framed(500_000L)

                val hooks =
                    object : WindowManagerHooks {
                        override fun toplevelCreated(toplevel: XdgToplevel) {}

                        override fun toplevelDestroyed(toplevel: XdgToplevel) {}

                        override fun cursorChanged(cursor: dev.omalauncher.wayland.GuestCursor) {}
                    }
                val server = WaylandServer("/tmp/unused", hooks)
                server.recordWindowFrame(3_000_000L)
                server.recordWindowFrame(4_000_000L)

                val snap =
                    snapshot(
                        power = PowerReading(powerSave = false, thermal = 0, charging = false, batteryLow = false),
                        installed = false,
                        schedulerWakeups = timer.wakeups,
                        windowFrames = server.renderedFrames,
                        windowDrawNanos = server.renderedNanos,
                        shared = stats.snapshot(),
                        evaluationsEnabled = EvalCounts.enabled,
                        widgets =
                            listOf(
                                WidgetWorkEntry(
                                    name = "clock.owl",
                                    refreshes = usage.refreshes,
                                    refreshNanos = usage.refreshNanos,
                                    triggerRuns = usage.triggerRuns,
                                    triggerNanos = usage.triggerNanos,
                                    frameRuns = usage.frameRuns,
                                    frameNanos = usage.frameNanos,
                                    guestRuns = usage.guestRuns,
                                    heldRuns = usage.heldRuns,
                                    evaluations = 0L,
                                    animated = true,
                                ),
                            ),
                    ).since(null)

                assertFalse(snap.evaluationsEnabled)
                assertFalse(snap.linux.installed)
                assertEquals(2L, snap.schedulerWakeups)
                assertEquals(3L, snap.refreshes)
                assertEquals(6_000_000L, snap.refreshNanos)
                assertEquals(1L, snap.triggerRuns)
                assertEquals(1L, snap.frameRuns)
                assertEquals(1L, snap.sharedSources.requestsMade)
                assertEquals(2L, snap.sharedSources.duplicatesAvoided)
                assertEquals(3L, snap.sharedSources.deliveries)
                assertEquals(2L, snap.windowFrames)
                assertEquals(7_000_000L, snap.windowDrawNanos)
                assertEquals(0, timer.waiting)
                assertEquals(2L, timer.wakeups)
            } finally {
                EvalCounts.enabled = prevEval
                timerScope.cancel()
            }
        }

    private fun snapshot(
        capturedAtMs: Long = 1_000L,
        power: PowerReading,
        installed: Boolean,
        schedulerWakeups: Long = 0L,
        procShimWakes: Long = 0L,
        windowFrames: Long = 0L,
        windowDrawNanos: Long = 0L,
        shared: SharedSourceStats.Snapshot = SharedSourceStats.Snapshot(0, 0, 0, 0),
        evaluationsEnabled: Boolean = true,
        widgets: List<WidgetWorkEntry> = emptyList(),
    ) = DiagnosticsSnapshot(
        capturedAtMs = capturedAtMs,
        power = power,
        widgets =
            WidgetDiagnosticsSnapshot(
                schedulerWakeups = schedulerWakeups,
                schedulerWaiting = 0,
                loadedWidgets = widgets.size,
                pausedWidgets = 0,
                animatedWidgets = widgets.count { it.animated },
                evaluationsEnabled = evaluationsEnabled,
                powerChoice = PowerChoice.BALANCED,
                sharedSources = shared,
                widgets = widgets,
            ),
        linux =
            LinuxDiagnosticsSnapshot(
                installed = installed,
                running = installed,
                procShimActive = installed,
                procShimWakes = procShimWakes,
                deviceSyncActive = false,
                updatesChecking = false,
                lastUpdateCheckMs = 0L,
                openWindows = 0,
                windowFrames = windowFrames,
                windowDrawNanos = windowDrawNanos,
                openSources = 0,
                openStreams = 0,
                openTerminals = 0,
                overdueResources = 0,
            ),
    )
}
