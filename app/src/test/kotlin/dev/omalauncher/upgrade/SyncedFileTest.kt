package dev.omalauncher.upgrade

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class SyncedFileTest {
    @get:Rule val tmp = TemporaryFolder()

    private var shown = "first"
    private val writes = ArrayList<String>()

    private fun TestScope.synced(): SyncedFile {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return SyncedFile(File(tmp.root, "layout.toml"), File(tmp.root, "errors.txt"), "the test file", CoroutineScope(SupervisorJob() + dispatcher), dispatcher) { shown }
            .apply { onWritten = { writes += it } }
    }

    @Test
    fun severalSavesInsideTheDelayAreOneWrite() =
        runTest {
            val s = synced()
            s.create()
            shown = "second"
            s.save()
            advanceTimeBy(100)
            shown = "third"
            s.save()
            advanceTimeBy(100)
            shown = "fourth"
            s.save()
            advanceTimeBy(399)
            assertEquals(listOf("first"), writes)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf("first", "fourth"), writes)
            assertEquals("fourth", s.file.readText())
        }

    @Test
    fun aSaveAfterTheDelayIsAnotherWrite() =
        runTest {
            val s = synced()
            s.create()
            shown = "second"
            s.save()
            advanceUntilIdle()
            shown = "third"
            s.save()
            advanceUntilIdle()
            assertEquals(listOf("first", "second", "third"), writes)
        }

    @Test
    fun aPublishedTextIsAdoptedSoTheNextSaveWritesOver() =
        runTest {
            val s = synced()
            s.create()
            s.file.writeText("published by a transaction")
            s.adopt("published by a transaction")
            shown = "after"
            s.save()
            advanceUntilIdle()
            assertEquals(listOf("first", "after"), writes)
            assertEquals("after", s.file.readText())
        }

    @Test
    fun aPublishedTextNotAdoptedLeavesTheSaveAsAnEditToKeep() =
        runTest {
            val s = synced()
            s.create()
            s.file.writeText("published by a transaction")
            shown = "after"
            s.save()
            advanceUntilIdle()
            assertEquals(listOf("first"), writes)
            assertEquals("published by a transaction", s.file.readText())
        }

    @Test
    fun theErrorsFileHoldsTheLatestErrorsWhicheverWriteRunsLast() {
        val waiting = ArrayDeque<Runnable>()
        val newestFirst =
            object : CoroutineDispatcher() {
                override fun dispatch(
                    context: CoroutineContext,
                    block: Runnable,
                ) = waiting.addLast(block)
            }
        val errors = File(tmp.root, "errors.txt")
        val s = SyncedFile(File(tmp.root, "layout.toml"), errors, "the test file", CoroutineScope(SupervisorJob() + newestFirst), newestFirst) { shown }
        s.report("one")
        s.report("two")
        while (waiting.isNotEmpty()) waiting.removeLast().run()
        assertEquals(listOf("one", "two"), errors.readLines())
    }
}
