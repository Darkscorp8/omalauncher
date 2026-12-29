package dev.omalauncher.widgets.runtime

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MediaMonitorTest {
    private enum class Play { PLAYING, PAUSED }

    private data class Controller(val token: Int, val name: String = "player")

    private data class Details(val text: String, val valid: Boolean = true)

    private class Backend : MediaBackend<Controller, Play, Int, Details> {
        var allowed = true
        var sessions = listOf(Controller(1))
        val states = mutableMapOf<Int, Play?>(1 to Play.PLAYING)
        val info = mutableMapOf(1 to Details("first"))
        var revokeDuringActive = false
        var revokeDuringMetadata = false
        var canListenList = true
        var canListenMedia = true
        var grantReads = 0
        var activeReads = 0
        var stateReads = 0
        var metadataReads = 0
        var listOpens = 0
        var listCloses = 0
        var mediaOpens = 0
        var mediaCloses = 0
        var listEvent: (() -> Unit)? = null
        var stateEvent: (() -> Unit)? = null
        var metadataEvent: (() -> Unit)? = null

        override fun granted(): Boolean { grantReads++; return allowed }

        override fun active(): List<Controller>? {
            activeReads++
            if (revokeDuringActive) {
                allowed = false
                return null
            }
            return sessions
        }

        override fun state(controller: Controller): Play? { stateReads++; return states[controller.token] }

        override fun playing(state: Play?) = state == Play.PLAYING

        override fun token(controller: Controller) = controller.token

        override fun details(controller: Controller): Details {
            metadataReads++
            if (revokeDuringMetadata) {
                allowed = false
                return Details("failed", valid = false)
            }
            return info[controller.token] ?: Details("")
        }

        override fun reusable(details: Details) = details.valid

        override fun listenSessions(changed: () -> Unit): AutoCloseable? {
            if (!canListenList) return null
            listOpens++
            listEvent = changed
            return AutoCloseable { listCloses++; listEvent = null }
        }

        override fun listenController(controller: Controller, changed: () -> Unit, metadataChanged: () -> Unit): AutoCloseable? {
            if (!canListenMedia) return null
            mediaOpens++
            stateEvent = changed
            metadataEvent = metadataChanged
            return AutoCloseable { mediaCloses++; stateEvent = null; metadataEvent = null }
        }
    }

    @Test
    fun singleOrderedSelectionReadsEachStateAtMostOnce() {
        val b = Backend()
        b.sessions = listOf(Controller(1), Controller(2), Controller(3), Controller(4))
        b.states[1] = Play.PAUSED
        b.states[2] = null
        b.states[3] = Play.PLAYING
        b.states[4] = Play.PLAYING
        val sample = sampleMedia(b)
        assertEquals(3, sample.controller?.token)
        assertEquals(Play.PLAYING, sample.state)
        assertEquals(1, b.grantReads)
        assertEquals(1, b.activeReads)
        assertEquals(3, b.stateReads)

        b.states[3] = Play.PAUSED
        b.states[4] = Play.PAUSED
        val paused = sampleMedia(b)
        assertEquals(1, paused.controller?.token)
        assertEquals(Play.PAUSED, paused.state)
        assertEquals(7, b.stateReads)
    }

    @Test
    fun stablePlayingHourUsesOneSnapshotAndBoundedMetadataRefresh() {
        val b = Backend()
        var now = 0L
        MediaMonitor(b, { now }) {}.use { monitor ->
            repeat(3600) {
                val step = monitor.step(event = it == 0)
                assertEquals(1_000L, step.nextDelayMs)
                assertEquals("first", step.reading?.details?.text)
                now += step.nextDelayMs
            }
            assertEquals(3600, b.grantReads)
            assertEquals(3600, b.activeReads)
            assertEquals(3600, b.stateReads)
            assertEquals(720, b.metadataReads)
            assertEquals(1, b.listOpens)
            assertEquals(1, b.mediaOpens)
        }
        assertEquals(1, b.listCloses)
        assertEquals(1, b.mediaCloses)
    }

    @Test
    fun nonselectedPlayerCanStartWithoutActiveListEvent() {
        val b = Backend()
        b.sessions = listOf(Controller(1), Controller(2))
        b.states[1] = Play.PAUSED
        b.states[2] = Play.PAUSED
        b.info[2] = Details("second")
        var now = 0L
        MediaMonitor(b, { now }) {}.use { monitor ->
            assertEquals(5_000L, monitor.step(true).nextDelayMs)
            b.states[2] = Play.PLAYING
            now = 5_000L
            val next = monitor.step(false)
            assertEquals(2, next.reading?.selection?.controller?.token)
            assertEquals("second", next.reading?.details?.text)
            assertEquals(1_000L, next.nextDelayMs)
            b.states[1] = Play.PLAYING
            now += 1_000L
            assertEquals(1, monitor.step(false).reading?.selection?.controller?.token)
            assertEquals(3, b.mediaOpens)
            assertEquals(2, b.mediaCloses)
        }
    }

    @Test
    fun metadataCallbackRefreshesSameTokenImmediatelyAndStateCallbackKeepsCache() {
        val b = Backend()
        var now = 0L
        var wakes = 0
        MediaMonitor(b, { now }) { wakes++ }.use { monitor ->
            assertEquals("first", monitor.step(true).reading?.details?.text)
            now = 500
            b.stateEvent!!.invoke()
            assertEquals("first", monitor.step(true).reading?.details?.text)
            assertEquals(1, b.metadataReads)
            now = 700
            b.info[1] = Details("new artwork")
            b.metadataEvent!!.invoke()
            assertEquals(2, wakes)
            assertEquals("new artwork", monitor.step(true).reading?.details?.text)
            assertEquals(2, b.metadataReads)
        }
    }

    @Test
    fun pausedStateEventRefreshesDetailsEvenWithoutMetadataCallback() {
        val b = Backend().apply { states[1] = Play.PAUSED }
        MediaMonitor(b, { 0L }) {}.use { monitor ->
            monitor.step(true)
            b.info[1] = Details("paused track changed")
            b.stateEvent!!.invoke()
            assertEquals("paused track changed", monitor.step(true).reading?.details?.text)
            assertEquals(2, b.metadataReads)
        }
    }

    @Test
    fun silentMetadataChangesRevalidateAtFiveSeconds() {
        val b = Backend()
        var now = 0L
        MediaMonitor(b, { now }) {}.use { monitor ->
            monitor.step(true)
            b.info[1] = Details("changed without callback")
            now = 4_999
            assertEquals("first", monitor.step(false).reading?.details?.text)
            now = 5_000
            assertEquals("changed without callback", monitor.step(false).reading?.details?.text)
        }
    }

    @Test
    fun permissionRevocationClosesListenersAndRegrantGetsFreshDetails() {
        val b = Backend()
        var now = 0L
        MediaMonitor(b, { now }) {}.use { monitor ->
            monitor.step(true)
            val staleCallback = b.metadataEvent!!
            b.allowed = false
            now = 1_000
            val revoked = monitor.step(false).reading!!
            assertFalse(revoked.selection.granted)
            assertNull(revoked.selection.controller)
            assertNull(revoked.details)
            assertEquals(1, b.listCloses)
            assertEquals(1, b.mediaCloses)
            staleCallback()
            assertNull(monitor.step(true).reading?.details)
            assertEquals(1, b.activeReads)
            assertEquals(1, b.metadataReads)

            b.allowed = true
            b.info[1] = Details("fresh after regrant")
            now += 100
            val fresh = monitor.step(false).reading!!
            assertTrue(fresh.selection.granted)
            assertEquals("fresh after regrant", fresh.details?.text)
            assertEquals(2, b.listOpens)
            assertEquals(2, b.mediaOpens)
        }
    }

    @Test
    fun revokeDuringListOrMetadataFailureDoesNotPublishOldSelection() {
        val b = Backend()
        MediaMonitor(b, { 0L }) {}.use { monitor ->
            monitor.step(true)
            b.revokeDuringActive = true
            val revoked = monitor.step(false).reading!!
            assertFalse(revoked.selection.granted)
            assertNull(revoked.selection.controller)
            assertNull(revoked.details)
            assertEquals(1, b.mediaCloses)
            assertEquals(1, b.listCloses)

            b.revokeDuringActive = false
            b.allowed = true
            b.revokeDuringMetadata = true
            val second = monitor.step(true)
            assertEquals(5_000L, second.nextDelayMs)
            assertFalse(second.reading!!.selection.granted)
            assertNull(second.reading.details)
            assertEquals(2, b.mediaCloses)
            assertEquals(2, b.listCloses)
        }
    }

    @Test
    fun missingCallbackDoesNotReuseMetadataAndCanRecoverRegistration() {
        val b = Backend().apply {
            canListenMedia = false
            canListenList = false
        }
        var now = 0L
        MediaMonitor(b, { now }) {}.use { monitor ->
            monitor.step(true)
            now += 1_000
            b.info[1] = Details("one")
            assertEquals("one", monitor.step(false).reading?.details?.text)
            b.canListenMedia = true
            b.canListenList = true
            now += 1_000
            b.info[1] = Details("two")
            assertEquals("two", monitor.step(false).reading?.details?.text)
            now += 1_000
            monitor.step(false)
            assertEquals(3, b.metadataReads)
            assertEquals(1, b.listOpens)
            assertEquals(1, b.mediaOpens)
        }
    }

    @Test
    fun failedMetadataFetchIsNotCachedAndExternalFreshReadInvalidatesCache() {
        val b = Backend()
        var revision = 0L
        var now = 0L
        b.info[1] = Details("failed", valid = false)
        MediaMonitor(b, { now }, { revision }) {}.use { monitor ->
            monitor.step(true)
            now += 100
            b.info[1] = Details("recovered")
            assertEquals("recovered", monitor.step(false).reading?.details?.text)
            now += 100
            b.info[1] = Details("fresh direct read")
            revision++
            assertEquals("fresh direct read", monitor.step(false).reading?.details?.text)
            assertEquals(3, b.metadataReads)
        }
    }

    @Test
    fun idleSampleDoesNotPublishUnlessSessionStateOrEventChanged() {
        val b = Backend().apply { states[1] = Play.PAUSED }
        var now = 0L
        MediaMonitor(b, { now }) {}.use { monitor ->
            assertNotNull(monitor.step(true).reading)
            repeat(10) {
                now += 5_000
                val idle = monitor.step(false)
                assertNull(idle.reading)
                assertEquals(5_000L, idle.nextDelayMs)
            }
            assertEquals(1, b.metadataReads)
            b.sessions = emptyList()
            now += 5_000
            assertNull(monitor.step(false).reading?.selection?.controller)
            assertEquals(1, b.mediaCloses)
        }
    }

    @Test
    fun tokenChangesAndLateOldCallbacksCannotPublishOldDetails() {
        val b = Backend()
        b.sessions = listOf(Controller(1), Controller(2))
        b.states[2] = Play.PLAYING
        b.info[2] = Details("different session same app")
        var now = 0L
        MediaMonitor(b, { now }) {}.use { monitor ->
            monitor.step(true)
            val old = b.metadataEvent!!
            b.sessions = listOf(Controller(2), Controller(1))
            now += 100
            assertEquals("different session same app", monitor.step(true).reading?.details?.text)
            old()
            now += 100
            assertEquals("different session same app", monitor.step(true).reading?.details?.text)
            assertEquals(1, b.mediaCloses)
        }
        assertEquals(2, b.mediaCloses)
    }

    @Test
    fun actualReadingFlowWakesOnMetadataEventAndParksAfterCancel() = runTest {
        val b = Backend()
        val readings = mutableListOf<MediaReading<Controller, Play, Details>>()
        val collector = launch { mediaReadings(b, { currentTime }).collect { readings += it } }
        runCurrent()
        assertEquals(1, readings.size)
        assertEquals("first", readings.last().details?.text)
        advanceTimeBy(300)
        runCurrent()
        b.info[1] = Details("event")
        b.metadataEvent!!.invoke()
        runCurrent()
        assertEquals(2, readings.size)
        assertEquals("event", readings.last().details?.text)
        advanceTimeBy(999)
        runCurrent()
        assertEquals(2, readings.size)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(3, readings.size)
        assertEquals(3, b.activeReads)
        collector.cancelAndJoin()
        assertEquals(1, b.listCloses)
        assertEquals(1, b.mediaCloses)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(3, b.activeReads)
    }

    @Test
    fun actualFlowAccessEventRevokesWithoutWaitingForIdleHeartbeat() = runTest {
        val b = Backend().apply { states[1] = Play.PAUSED }
        val access = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val readings = mutableListOf<MediaReading<Controller, Play, Details>>()
        val collector = launch { mediaReadings(b, { currentTime }, accessEvents = access).collect { readings += it } }
        runCurrent()
        assertEquals(1, readings.size)
        advanceTimeBy(100)
        runCurrent()
        b.allowed = false
        assertTrue(access.tryEmit(Unit))
        runCurrent()
        assertEquals(2, readings.size)
        assertFalse(readings.last().selection.granted)
        assertNull(readings.last().details)
        assertEquals(1, b.mediaCloses)
        collector.cancelAndJoin()
    }

    private fun feeds(scope: CoroutineScope, b: Backend, clock: () -> Long, access: MutableSharedFlow<Unit>? = null): MediaFeeds<String> =
        MediaFeeds(scope) { demand ->
            mediaReadings(b, clock, accessEvents = access, demand = demand).map { reading ->
                val status = if (!reading.selection.granted) "denied" else if (b.playing(reading.selection.state)) "playing" else "paused"
                val full = reading.detailsEpoch?.let { reading.details?.text ?: status }
                MediaUpdate(status, full, reading.detailsEpoch)
            }
        }

    @Test
    fun wallpaperOnlyPlayingHourNeverReadsMetadataAndIgnoresMetadataEvents() = runTest {
        val b = Backend()
        val values = mutableListOf<String>()
        val f = feeds(backgroundScope, b, { currentTime })
        val wallpaper = backgroundScope.launch { f.playback().collect { values += it } }
        runCurrent()
        assertEquals(listOf("playing"), values)
        assertEquals(1, b.activeReads)
        repeat(50) { b.metadataEvent!!.invoke(); runCurrent() }
        assertEquals(1, b.activeReads)
        advanceTimeBy(3_600_000)
        assertEquals(3600, b.activeReads)
        assertEquals(3600, b.stateReads)
        assertEquals(0, b.metadataReads)
        assertEquals(listOf("playing"), values)
        wallpaper.cancelAndJoin()
        runCurrent()
        assertEquals(1, b.listCloses)
        assertEquals(1, b.mediaCloses)
    }

    @Test
    fun fullAndWallpaperShareOneMonitorAndFullDetailsAreFreshOnEveryNewDemand() = runTest {
        val b = Backend().apply { states[1] = Play.PAUSED }
        val f = feeds(backgroundScope, b, { currentTime })
        val playback = mutableListOf<String>()
        val full = mutableListOf<String>()
        val wallpaper = backgroundScope.launch { f.playback().collect { playback += it } }
        runCurrent()
        assertEquals(0, b.metadataReads)
        val widget = backgroundScope.launch { f.full().collect { full += it } }
        runCurrent()
        assertEquals(listOf("first"), full)
        assertEquals(listOf("paused"), playback)
        assertEquals(1, b.metadataReads)
        assertEquals(1, b.listOpens)
        assertEquals(1, b.mediaOpens)
        val secondValues = mutableListOf<String>()
        val widget2 = backgroundScope.launch { f.full().collect { secondValues += it } }
        runCurrent()
        assertEquals(listOf("first"), secondValues)
        assertEquals(1, b.metadataReads)
        widget.cancelAndJoin()
        runCurrent()
        b.info[1] = Details("second")
        b.metadataEvent!!.invoke()
        runCurrent()
        assertEquals(listOf("first", "second"), secondValues)
        assertEquals(2, b.metadataReads)
        assertEquals(1, b.listOpens)
        widget2.cancelAndJoin()
        runCurrent()
        assertEquals(0, b.listCloses)
        b.info[1] = Details("fresh after status-only")
        b.metadataEvent!!.invoke()
        runCurrent()
        assertEquals(2, b.metadataReads)
        val restarted = mutableListOf<String>()
        val widget3 = backgroundScope.launch { f.full().collect { restarted += it } }
        runCurrent()
        assertEquals(listOf("fresh after status-only"), restarted)
        assertEquals(3, b.metadataReads)
        assertEquals(1, b.listOpens)
        assertEquals(1, b.mediaOpens)
        wallpaper.cancelAndJoin()
        runCurrent()
        assertEquals(0, b.listCloses)
        widget3.cancelAndJoin()
        runCurrent()
        assertEquals(1, b.listCloses)
        assertEquals(1, b.mediaCloses)
    }

    @Test
    fun addingWallpaperDoesNotAddPollingToFullMediaAndRevokeStillWakesBoth() = runTest {
        val b = Backend()
        val access = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val f = feeds(backgroundScope, b, { currentTime }, access)
        val full = mutableListOf<String>()
        val playback = mutableListOf<String>()
        val widget = backgroundScope.launch { f.full().collect { full += it } }
        runCurrent()
        val wallpaper = backgroundScope.launch { f.playback().collect { playback += it } }
        runCurrent()
        assertEquals(1, b.activeReads)
        assertEquals(1, b.metadataReads)
        advanceTimeBy(60_000)
        assertEquals(60, b.activeReads)
        assertEquals(12, b.metadataReads)
        assertEquals(listOf("first"), full)
        assertEquals(listOf("playing"), playback)
        b.allowed = false
        assertTrue(access.tryEmit(Unit))
        runCurrent()
        assertEquals("denied", full.last())
        assertEquals("denied", playback.last())
        assertEquals(1, b.listCloses)
        assertEquals(1, b.mediaCloses)
        widget.cancelAndJoin()
        runCurrent()
        b.info[1] = Details("granted again")
        b.allowed = true
        assertTrue(access.tryEmit(Unit))
        runCurrent()
        assertEquals("playing", playback.last())
        assertEquals(12, b.metadataReads)
        val restarted = mutableListOf<String>()
        val widget2 = backgroundScope.launch { f.full().collect { restarted += it } }
        runCurrent()
        assertEquals(listOf("granted again"), restarted)
        assertEquals(13, b.metadataReads)
        widget2.cancelAndJoin()
        wallpaper.cancelAndJoin()
        runCurrent()
    }

    @Test
    fun wallpaperDetectsOtherSessionStartingWithoutReadingMetadataWhenIdle() = runTest {
        val b = Backend().apply {
            sessions = listOf(Controller(1), Controller(2))
            states[1] = Play.PAUSED
            states[2] = Play.PAUSED
        }
        val f = feeds(backgroundScope, b, { currentTime })
        val playback = mutableListOf<String>()
        val wallpaper = backgroundScope.launch { f.playback().collect { playback += it } }
        runCurrent()
        b.states[2] = Play.PLAYING
        advanceTimeBy(4_999)
        runCurrent()
        assertEquals(listOf("paused"), playback)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("paused", "playing"), playback)
        assertEquals(0, b.metadataReads)
        assertEquals(2, b.mediaOpens)
        wallpaper.cancelAndJoin()
        runCurrent()
    }

}
