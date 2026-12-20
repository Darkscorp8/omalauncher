package dev.omalauncher.system

import dev.omalauncher.storage.Progress
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TransferTasksTest {
    private var now = 0L
    private val center = TaskCenter(clock = { now })

    private fun steps(vararg after: Long): Flow<Progress> =
        flow {
            after.forEachIndexed { i, jump ->
                now += jump
                emit(Progress(i + 1, after.size, (i + 1) * 100L, after.size * 100L, "file$i"))
            }
        }

    private fun tracked(flow: Flow<Progress>) = flow.inTasks(center, "t", "Copying", cancel = {}, clock = { now })

    @Test
    fun aQuickTransferLeavesNothingBehind() {
        runBlocking { tracked(steps(10, 10)).toList() }
        assertNull(center.find("t"))
    }

    @Test
    fun aLongTransferReportsItsProgressThenIsDone() {
        var seen: TaskRecord? = null
        runBlocking { tracked(steps(1_000, 3_000)).collect { if (it.done == 1) seen = center.find("t") } }
        assertEquals(TaskProgress.Fraction(50, 100), seen?.progress)
        assertEquals("file0", seen?.detail)
        assertTrue(seen?.requiresForegroundService == true)
        assertEquals(TaskState.DONE, center.find("t")?.state)
        assertEquals(false, center.find("t")?.requiresForegroundService)
    }

    @Test
    fun aFailureKeepsItsMessage() {
        val failing = flow<Progress> { throw IOException("disk full") }
        runCatching { runBlocking { tracked(failing).toList() } }
        assertEquals(TaskState.FAILED, center.find("t")?.state)
        assertEquals("disk full", center.find("t")?.detail)
    }

    @Test
    fun cancellingTheTaskCancelsTheFlow() {
        var cancelled = false
        val flow = steps(10).inTasks(center, "t", "Copying", cancel = { cancelled = true }, clock = { now })
        runBlocking { flow.collect { center.cancel("t") } }
        assertTrue(cancelled)
        assertEquals(TaskState.CANCELLED, center.find("t")?.state)
    }
}
