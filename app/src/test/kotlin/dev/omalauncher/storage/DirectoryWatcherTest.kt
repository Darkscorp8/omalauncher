package dev.omalauncher.storage

import android.os.FileObserver
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class DirectoryWatcherTest {
    private class Started(
        val dir: File,
        val mask: Int,
        val deliver: (Int, String?) -> Unit,
    ) {
        var stopped = false
    }

    private val started = ArrayList<Started>()

    private val watcher =
        DirectoryWatcher { dir, mask, deliver ->
            val s = Started(dir, mask, deliver)
            started += s
            DirectoryWatcher.Observation { s.stopped = true }
        }

    private val live get() = started.filter { !it.stopped }

    @get:Rule val temp = TemporaryFolder()

    private val dir = File("build/watched")

    @Test
    fun `failed initial watch does not leave an orphan subscriber`() {
        val existing = temp.newFolder()
        var fail = true
        val started = mutableListOf<Started>()
        val watcher = DirectoryWatcher { dir, mask, deliver ->
            if (fail) throw IllegalStateException("watch unavailable")
            val observation = Started(dir, mask, deliver).also(started::add)
            DirectoryWatcher.Observation { observation.stopped = true }
        }
        var orphan = 0
        assertTrue(runCatching { watcher.watch(existing, SOURCES) { _, _ -> orphan++ } }.isFailure)
        fail = false
        val valid = watcher.watch(existing, SOURCES) { _, _ -> }
        started.single().deliver(FileObserver.CLOSE_WRITE, "selected.owl")
        assertEquals(0, orphan)
        valid.close()
        assertTrue(started.single().stopped)
    }

    @Test
    fun `failed mask expansion restores previous subscribers and remains closable`() {
        val existing = temp.newFolder()
        val installed = mutableListOf<Started>()
        val watcher = DirectoryWatcher { dir, mask, deliver ->
            if (mask and FileObserver.MODIFY != 0) throw IllegalStateException("new mask unavailable")
            val observation = Started(dir, mask, deliver).also(installed::add)
            DirectoryWatcher.Observation { observation.stopped = true }
        }
        var good = 0
        var orphan = 0
        val original = watcher.watch(existing, FileObserver.CLOSE_WRITE) { _, _ -> good++ }
        val stale = installed.single()
        assertTrue(runCatching { watcher.watch(existing, FileObserver.MODIFY) { _, _ -> orphan++ } }.isFailure)
        assertTrue(stale.stopped)
        stale.deliver(FileObserver.CLOSE_WRITE, "old")
        assertEquals(0, good)
        val active = installed.single { !it.stopped }
        active.deliver(FileObserver.CLOSE_WRITE, "new")
        active.deliver(FileObserver.MODIFY, "new")
        assertEquals(1, good)
        assertEquals(0, orphan)
        assertTrue(original.covers(existing))
        original.close()
        assertTrue(installed.all { it.stopped })
    }

    @Test
    fun `two watchers of one folder both hear its changes`() {
        val launcher = ArrayList<String?>()
        val reader = ArrayList<String?>()
        watcher.watch(dir, SOURCES) { _, name -> launcher += name }
        watcher.watch(dir, READS) { _, name -> reader += name }

        assertEquals(1, live.size)
        live.single().deliver(FileObserver.CLOSE_WRITE, "market-a.owl")

        assertEquals(listOf("market-a.owl"), launcher)
        assertEquals(listOf("market-a.owl"), reader)
    }

    @Test
    fun `one folder is watched once, for what all its watchers ask`() {
        watcher.watch(dir, SOURCES) { _, _ -> }
        watcher.watch(dir, READS) { _, _ -> }

        assertEquals(1, live.size)
        assertEquals(SOURCES or READS, live.single().mask and (SOURCES or READS))
    }

    @Test
    fun `renewing a folder's watch keeps its watchers and drops the old observation`() {
        val heard = ArrayList<String?>()
        watcher.watch(dir, SOURCES) { _, name -> heard += name }
        val stale = live.single()

        watcher.renew(dir)
        stale.deliver(FileObserver.CLOSE_WRITE, "old.owl")
        live.single().deliver(FileObserver.CLOSE_WRITE, "new.owl")

        assertTrue(stale.stopped)
        assertEquals(stale.mask, live.single().mask)
        assertEquals(listOf("new.owl"), heard)
    }

    @Test
    fun `a watcher hears only the events it asked for`() {
        val launcher = ArrayList<String?>()
        val reader = ArrayList<String?>()
        watcher.watch(dir, SOURCES) { _, name -> launcher += name }
        watcher.watch(dir, READS) { _, name -> reader += name }

        live.single().deliver(FileObserver.MODIFY, "notes.txt")

        assertEquals(emptyList<String?>(), launcher)
        assertEquals(listOf<String?>("notes.txt"), reader)
    }

    @Test
    fun `one watcher stopping leaves the other watching`() {
        val launcher = ArrayList<String?>()
        watcher.watch(dir, SOURCES) { _, name -> launcher += name }
        val reader = watcher.watch(dir, READS) { _, _ -> }

        reader.close()
        live.single().deliver(FileObserver.MOVED_TO, "market-b.owl")

        assertEquals(1, live.size)
        assertEquals(listOf<String?>("market-b.owl"), launcher)
    }

    @Test
    fun `the last watcher stopping stops watching the folder`() {
        val a = watcher.watch(dir, SOURCES) { _, _ -> }
        val b = watcher.watch(dir, READS) { _, _ -> }

        a.close()
        b.close()
        b.close()

        assertTrue(live.isEmpty())
    }

    @Test
    fun `an observation that was replaced delivers nothing`() {
        val heard = ArrayList<String?>()
        watcher.watch(dir, FileObserver.CLOSE_WRITE) { _, name -> heard += name }
        val first = live.single()
        watcher.watch(dir, FileObserver.MODIFY) { _, _ -> }

        first.deliver(FileObserver.CLOSE_WRITE, "late.owl")

        assertEquals(emptyList<String?>(), heard)
    }

    @Test
    fun `a folder deleted and made again is watched again by the next watcher`() {
        val heard = ArrayList<String?>()
        watcher.watch(dir, SOURCES) { _, name -> heard += name }
        live.single().deliver(FileObserver.DELETE_SELF, null)
        assertTrue(live.isEmpty())

        watcher.watch(dir, READS) { _, _ -> }
        live.single().deliver(FileObserver.CREATE, "again.owl")

        assertEquals(listOf<String?>("again.owl"), heard)
    }

    @Test
    fun `a watch no longer covers a folder that was deleted and made again`() {
        val folder = temp.newFolder("made-again")
        val watch = watcher.watch(folder, SOURCES) { _, _ -> }
        assertTrue(watch.covers(folder))

        live.single().deliver(FileObserver.DELETE_SELF, null)
        assertFalse(watch.covers(folder))

        watch.close()
        assertTrue(watcher.watch(folder, SOURCES) { _, _ -> }.covers(folder))
    }

    @Test
    fun `a folder put in another's place is watched anew for everyone, before any event says so`() {
        val folder = temp.newFolder("replaced")
        val heard = ArrayList<String?>()
        val first = watcher.watch(folder, SOURCES) { _, name -> heard += name }
        assertTrue(folder.renameTo(File(temp.root, "moved-away")))
        assertTrue(folder.mkdir())
        assertFalse(first.covers(folder))

        val second = watcher.watch(folder, SOURCES) { _, _ -> }
        live.single().deliver(FileObserver.CLOSE_WRITE, "new.owl")

        assertEquals(2, started.size)
        assertTrue(first.covers(folder) && second.covers(folder))
        assertEquals(listOf<String?>("new.owl"), heard)
    }

    @Test
    fun `one watcher failing doesn't keep the event from the others`() {
        val heard = ArrayList<String?>()
        watcher.watch(dir, SOURCES) { _, _ -> error("broken") }
        watcher.watch(dir, SOURCES) { _, name -> heard += name }

        live.single().deliver(FileObserver.CLOSE_WRITE, "market-c.owl")

        assertEquals(listOf<String?>("market-c.owl"), heard)
    }

    @Test
    fun `changes emits for each event of the folder it asks for, and stops watching when collection ends`() =
        runTest {
            var heard = 0
            val collector = launch { watcher.changes(dir, SOURCES).collect { heard++ } }
            runCurrent()
            assertEquals(1, live.size)

            live.single().deliver(FileObserver.CLOSE_WRITE, "neon.toml")
            live.single().deliver(FileObserver.MOVED_TO, "dusk.toml")
            live.single().deliver(FileObserver.MODIFY, "ignored.toml")
            runCurrent()
            assertEquals(2, heard)

            collector.cancel()
            runCurrent()
            assertTrue(live.isEmpty())
        }

    @Test
    fun `different folders are watched apart`() {
        watcher.watch(File(dir, "a"), SOURCES) { _, _ -> }
        watcher.watch(File(dir, "b"), SOURCES) { _, _ -> }

        assertEquals(2, live.size)
    }

    private companion object {
        const val SOURCES = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE or FileObserver.CREATE
        const val READS = SOURCES or FileObserver.MODIFY
    }
}
