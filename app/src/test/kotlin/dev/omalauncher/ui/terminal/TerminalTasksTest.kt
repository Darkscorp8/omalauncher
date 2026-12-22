package dev.omalauncher.ui.terminal

import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.system.NotifyBubble
import dev.omalauncher.system.TaskCenter
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskState
import dev.omalauncher.linux.AGENTS
import dev.omalauncher.terminal.TerminalStatus
import dev.omalauncher.ui.terminal.TerminalWindows.Snapshot
import dev.omalauncher.ui.terminal.TerminalWindows.Window
import dev.omalauncher.terminal.WhenDone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalTasksTest {
    private val center = TaskCenter(clock = { 1_000L })
    private val opened = ArrayList<Window>()
    private val stopped = ArrayList<Window>()
    private val closedBubbles = ArrayList<String>()
    private val tasks = TerminalTasks(center, { opened += it }, { stopped += it }, { closedBubbles += it }, { "ended $it" }, { 1_000L })

    private fun window(
        id: String,
        whenDone: WhenDone = WhenDone.KEEP_FAILED,
        run: String? = null,
    ) = Window(id, "cmd", id, AGENTS.first().takeIf { run != null }, null, whenDone).also { it.runId = run }

    @Test
    fun aWindowIsATaskFromItsStartUntilItIsClosed() {
        val window = window("w1")
        tasks.sync(listOf(Snapshot(window, TerminalStatus.Working, seen = false)))
        val running = center.snapshot().single()
        assertEquals(TaskKind.TERMINAL, running.kind)
        assertEquals(TaskState.RUNNING, running.state)

        center.open(running.id)
        center.cancel(running.id)
        assertEquals(listOf(window), opened)
        assertEquals(listOf(window), stopped)

        tasks.sync(listOf(Snapshot(window, TerminalStatus.Ended(3), seen = false)))
        assertEquals(TaskState.FAILED, center.snapshot().single().state)
        assertEquals("ended 3", center.snapshot().single().result)

        tasks.sync(emptyList())
        assertTrue(center.snapshot().isEmpty())
    }

    @Test
    fun anAgentsWindowIsTheTaskOfItsRunAndCarriesItsQuestion() {
        val window = window("w1", run = "run-1")
        tasks.sync(listOf(Snapshot(window, TerminalStatus.Waiting("approve?"), seen = false)))
        val task = center.find(JobRunner.taskId("run-1"))!!
        assertEquals(TaskKind.AGENT_RUN, task.kind)
        assertEquals(TaskState.WAITING_FOR_USER, task.state)
        assertEquals("approve?", task.detail)

        tasks.sync(listOf(Snapshot(window, TerminalStatus.Working, seen = true)))
        assertEquals(TaskState.RUNNING, center.find(task.id)!!.state)
        assertNull(center.find(task.id)!!.detail)
    }

    @Test
    fun aPlainShellIsNotATask() {
        tasks.sync(listOf(Snapshot(window("w1", WhenDone.CLOSE), TerminalStatus.Working, seen = true)))
        assertTrue(center.snapshot().isEmpty())
    }

    @Test
    fun aMinimizedShellIsATaskAndItsShortcutGoesWithItsBubble() {
        val window = window("w1", WhenDone.CLOSE)
        val bubble = NotifyBubble("terminal:w1", "shell", "omarchy://terminal/w1", { error("unused") }, {})
        tasks.sync(listOf(Snapshot(window, TerminalStatus.Working, seen = true, minimized = true, bubble = bubble)))
        assertEquals(bubble, center.snapshot().single().bubble)
        assertTrue(closedBubbles.isEmpty())

        tasks.sync(listOf(Snapshot(window, TerminalStatus.Working, seen = true, minimized = true)))
        assertNull(center.snapshot().single().bubble)
        assertEquals(listOf("terminal:w1"), closedBubbles)

        tasks.sync(listOf(Snapshot(window, TerminalStatus.Working, seen = true)))
        assertTrue(center.snapshot().isEmpty())
    }
}
