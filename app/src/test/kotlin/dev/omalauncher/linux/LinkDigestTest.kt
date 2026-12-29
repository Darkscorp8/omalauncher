package dev.omalauncher.linux

import android.os.FileObserver
import dev.omalauncher.storage.DirectoryWatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.Closeable
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class LinkDigestTest {
    @get:Rule val temp = TemporaryFolder()

    private class Observation(val dir: File, val deliver: (Int, String?) -> Unit) {
        var stopped = false
    }
    private val observations = mutableListOf<Observation>()
    private val backend = DirectoryWatcher { dir, _, deliver ->
        val observation = Observation(dir, deliver)
        observations += observation
        DirectoryWatcher.Observation { observation.stopped = true }
    }

    private fun live(dir: File) = observations.single { !it.stopped && it.dir == dir.canonicalFile }

    @Test
    fun quietActiveHourHas120ScansAndPauseClosesWatch() = runTest {
        val selected = MutableStateFlow<Set<String>?>(setOf("one"))
        var scans = 0
        var reconciles = 0
        var closes = 0
        val values = mutableListOf<String>()
        val job = backgroundScope.launch {
            observedLinkDigests(selected, { Closeable { closes++ } }) { _, _, reconcile ->
                scans++
                if (reconcile) reconciles++
                LinkDigestScan("same", true)
            }.collect { values += it }
        }
        runCurrent()
        advanceTimeBy(3_600_000)
        assertEquals(120, scans)
        assertEquals(119, reconciles)
        assertEquals(listOf("same"), values)
        selected.value = null
        runCurrent()
        val paused = scans
        assertEquals(1, closes)
        advanceTimeBy(3_600_000)
        runCurrent()
        assertEquals(paused, scans)
        assertEquals("", values.last())
        job.cancel()
    }

    @Test
    fun eventStormConflatesAndSelectionRefreshesWithoutWaiting() = runTest {
        val selected = MutableStateFlow<Set<String>?>(setOf("a"))
        val callbacks = mutableListOf<() -> Unit>()
        var scans = 0
        var current = ""
        val job = backgroundScope.launch {
            observedLinkDigests(selected, { cb -> callbacks += cb; Closeable {} }) { chosen, _, _ ->
                scans++
                current = chosen.single()
                LinkDigestScan(current, true)
            }.collect {}
        }
        runCurrent()
        repeat(10_000) { callbacks.single()() }
        advanceTimeBy(1_999)
        runCurrent()
        assertEquals(1, scans)
        advanceTimeBy(1); runCurrent()
        assertEquals(2, scans)
        advanceTimeBy(1_000)
        selected.value = setOf("b")
        runCurrent()
        assertEquals(3, scans)
        assertEquals("b", current)
        callbacks.first()()
        advanceTimeBy(3_000); runCurrent()
        assertEquals(3, scans)
        callbacks.last()(); runCurrent()
        advanceTimeBy(2_000); runCurrent()
        assertEquals(4, scans)
        job.cancel()
    }

    @Test
    fun knownWatchFailureKeepsTwoSecondCadenceAndSilentLossReconciles() = runTest {
        val selected = MutableStateFlow<String?>("a")
        var good = false
        var value = "initial"
        var scans = 0
        val values = mutableListOf<String>()
        val job = backgroundScope.launch {
            observedLinkDigests(selected, { Closeable {} }) { _, _, _ ->
                scans++
                LinkDigestScan(value, good)
            }.collect { values += it }
        }
        runCurrent()
        advanceTimeBy(2_000); runCurrent()
        assertEquals(2, scans)
        good = true
        advanceTimeBy(2_000); runCurrent()
        assertEquals(3, scans)
        value = "lost event"
        advanceTimeBy(29_999); runCurrent()
        assertEquals(3, scans)
        advanceTimeBy(1); runCurrent()
        assertEquals(4, scans)
        assertEquals("lost event", values.last())
        job.cancel()
    }

    @Test
    fun exactSourcesAtomicRenameAndNewSyncDirectoryWakeWatch() {
        val root = temp.newFolder()
        val widgets = File(root, "widgets").apply { mkdir() }
        val sync = File(root, "guest/state/sync")
        val identity = File(root, "identity.json")
        val state = File(root, "state").apply { mkdir() }
        var dirty = 0
        LinkFileWatch(root, backend) { dirty++ }.use { watch ->
            assertTrue(watch.refresh(listOf(identity, File(widgets, "selected.owl"), File(state, "selected.json")), sync))
            live(widgets).deliver(FileObserver.MODIFY, "other.owl")
            live(widgets).deliver(FileObserver.CLOSE_WRITE, "other.owl")
            live(state).deliver(FileObserver.CLOSE_WRITE, "other.json")
            live(root).deliver(FileObserver.MOVED_TO, "unrelated")
            assertEquals(0, dirty)
            live(widgets).deliver(FileObserver.MOVED_TO, "selected.owl")
            live(widgets).deliver(FileObserver.MODIFY, "selected.owl")
            live(state).deliver(FileObserver.ATTRIB, "selected.json")
            live(root).deliver(FileObserver.MOVED_TO, "identity.json")
            assertEquals(4, dirty)
            sync.mkdirs()
            live(root).deliver(FileObserver.CREATE, "guest")
            assertEquals(5, dirty)
            assertTrue(watch.refreshSources(identity, sync, false))
            live(sync).deliver(FileObserver.CLOSE_WRITE, "random")
            live(sync).deliver(FileObserver.MOVED_TO, "synced-phone")
            live(sync).deliver(FileObserver.MODIFY, "synced-phone")
            assertEquals(7, dirty)
            val stale = live(sync)
            assertTrue(sync.renameTo(File(sync.parentFile, "old")))
            stale.deliver(FileObserver.MOVE_SELF, null)
            assertTrue(stale.stopped)
            sync.mkdir()
            assertTrue(watch.refreshSources(identity, sync, false))
            stale.deliver(FileObserver.MOVED_TO, "synced-ignored")
            assertEquals(8, dirty)
            live(sync).deliver(FileObserver.MOVED_TO, "synced-new")
            assertEquals(9, dirty)
        }
        assertTrue(observations.all { it.stopped })
    }

    @Test
    fun watchFailureRetriesWithoutLeakingAndOutsideSymlinkUsesFallback() {
        val root = temp.newFolder()
        val outside = temp.newFolder()
        val widgets = File(root, "widgets").apply { mkdir() }
        val sync = File(root, "sync").apply { mkdir() }
        val identity = File(root, "identity.json")
        val ordinary = File(widgets, "selected.owl")
        var fail = true
        val backend = DirectoryWatcher { dir, _, deliver ->
            if (dir == widgets.canonicalFile && fail) throw IllegalStateException("watch unavailable")
            val observation = Observation(dir, deliver)
            observations += observation
            DirectoryWatcher.Observation { observation.stopped = true }
        }
        var dirty = 0
        LinkFileWatch(root, backend) { dirty++ }.use { watch ->
            repeat(3) { assertFalse(watch.refresh(listOf(identity, ordinary), sync, true)) }
            fail = false
            assertTrue(watch.refresh(listOf(identity, ordinary), sync, true))
            live(widgets).deliver(FileObserver.MOVED_TO, ordinary.name)
            assertEquals(1, dirty)
            val outsideFile = File(outside, "external.owl").apply { writeText("outside") }
            java.nio.file.Files.createSymbolicLink(ordinary.toPath(), outsideFile.toPath())
            assertFalse(watch.refresh(listOf(identity, ordinary), sync, true))
            assertTrue(observations.none { it.dir == outside.canonicalFile })
        }
        assertTrue(observations.all { it.stopped })
    }

    @Test
    fun silentDirectoryReplacementUsesNewIdentityAndIgnoresOldCallback() {
        val root = temp.newFolder()
        val widgets = File(root, "widgets").apply { mkdir() }
        val sync = File(root, "sync").apply { mkdir() }
        val identity = File(root, "identity.json")
        val selected = File(widgets, "selected.owl")
        var dirty = 0
        LinkFileWatch(root, backend) { dirty++ }.use { watch ->
            assertTrue(watch.refresh(listOf(identity, selected), sync))
            val before = live(widgets)
            assertTrue(widgets.renameTo(File(root, "old-widgets")))
            assertTrue(widgets.mkdir())

            assertTrue(watch.refreshSources(identity, sync, true))
            assertTrue(before.stopped)
            before.deliver(FileObserver.CLOSE_WRITE, selected.name)
            assertEquals(0, dirty)
            live(widgets).deliver(FileObserver.CLOSE_WRITE, selected.name)
            assertEquals(1, dirty)
        }
    }

    @Test
    fun reconciliationRearmsExclusiveButDoesNotInterruptSharedObservation() {
        val root = temp.newFolder()
        val widgets = File(root, "widgets").apply { mkdir() }
        val sync = File(root, "sync").apply { mkdir() }
        val identity = File(root, "identity.json")
        val selected = File(widgets, "selected.owl")
        var other = 0
        val otherWatch = backend.watch(widgets, FileObserver.CLOSE_WRITE) { _, _ -> other++ }
        var dirty = 0
        LinkFileWatch(root, backend) { dirty++ }.use { watch ->
            assertTrue(watch.refresh(listOf(identity, selected), sync))
            val shared = live(widgets)
            val exclusive = live(sync)
            assertTrue(watch.refreshSources(identity, sync, true))
            assertFalse(shared.stopped)
            assertTrue(exclusive.stopped)
            exclusive.deliver(FileObserver.CLOSE_WRITE, "synced-stale")
            assertEquals(0, dirty)
            assertEquals(0, other)
            live(widgets).deliver(FileObserver.CLOSE_WRITE, selected.name)
            assertEquals(1, dirty)
            assertEquals(1, other)
        }
        live(widgets).deliver(FileObserver.CLOSE_WRITE, selected.name)
        assertEquals(2, other)
        otherWatch.close()
        assertTrue(observations.all { it.stopped })
    }
}
