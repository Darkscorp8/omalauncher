package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class RecordingBackend : NotifyBackend {
    val posts = ArrayList<Pair<Int, NotifyRequest>>()

    override fun areNotificationsEnabled(): Boolean = true

    override fun ensureChannel(
        id: String,
        name: String,
        importance: Int,
    ): Boolean = true

    override fun post(
        id: Int,
        request: NotifyRequest,
    ) {
        posts += id to request
    }

    override fun cancel(id: Int) = Unit
}

private class FakeClock {
    var now = 0L
    private val jobs = ArrayList<ScheduledJob>()

    private class ScheduledJob(
        val dueAtMs: Long,
        val action: () -> Unit,
    ) {
        var cancelled = false
    }

    val delayed =
        DelayedActions { delayMs, action ->
            val job = ScheduledJob(now + delayMs, action)
            jobs += job
            ({ job.cancelled = true })
        }

    fun pendingCount(): Int = jobs.count { !it.cancelled }

    fun advance(ms: Long) {
        val target = now + ms
        while (true) {
            val next = jobs.filter { !it.cancelled && it.dueAtMs <= target }.minByOrNull { it.dueAtMs } ?: break
            jobs.remove(next)
            now = next.dueAtMs
            next.action()
        }
        now = target
    }
}

class TaskNotifierReminderTest {
    private val strings =
        TaskNotifierStrings(
            channelOngoing = "Background tasks",
            channelAttention = "Needs attention",
            channelDone = "Completed tasks",
            stopLabel = "Stop",
            openLabel = "Open",
            summaryTitle = { "$it tasks running" },
            stateQueued = "Queued",
            stateRunning = "Running",
            stateWaiting = "Waiting for you",
            stateDone = "Done",
            stateFailed = "Failed",
            stateCancelled = "Cancelled",
            stateInterrupted = "Interrupted",
            ranLateSuffix = "ran late",
            reminderText = { "reminder: $it" },
        )

    private val clock = FakeClock()
    private val center = TaskCenter(clock = { clock.now })
    private val backend = RecordingBackend()
    private val notifier = TaskNotifier(center, NotifyHub(), backend, strings, delayed = clock.delayed)

    init {
        center.addListener { tasks, evicted -> notifier.sync(tasks, evicted) }
    }

    private fun approval(id: String = "job-1") =
        TaskRecord(
            id = id,
            kind = TaskKind.AGENT_RUN,
            title = "Nightly",
            state = TaskState.WAITING_FOR_USER,
            detail = "run ls",
            startedAtMs = 0L,
            actions = listOf(TaskAction(id = "job-allow", label = "Allow")),
        )

    private fun reminders(): List<NotifyRequest> = backend.posts.map { it.second }.filter { it.text?.startsWith("reminder:") == true }

    @Test
    fun waitingApprovalIsRemindedOnceAfterFiveMinutesThenHourly() {
        center.upsert(approval())
        assertEquals(0, reminders().size)

        clock.advance(TaskNotifier.REMINDER_FIRST_MS - 1)
        assertEquals(0, reminders().size)
        clock.advance(1)
        assertEquals(1, reminders().size)
        assertEquals("reminder: run ls", reminders().single().text)
        assertEquals(TaskNotifier.CHANNEL_ATTENTION, reminders().single().channel)
        assertTrue(reminders().single().actions.any { it.id == "job-allow" })

        clock.advance(TaskNotifier.REMINDER_EVERY_MS - 1)
        assertEquals(1, reminders().size)
        clock.advance(1)
        assertEquals(2, reminders().size)
        assertEquals(1, clock.pendingCount())
    }

    @Test
    fun identicalStateChangeDoesNotRepostTheNotificationItself() {
        center.upsert(approval())
        val posted = backend.posts.size
        center.update("job-1") { it }
        assertEquals(posted, backend.posts.size)
    }

    @Test
    fun answeredApprovalStopsItsReminders() {
        center.upsert(approval())
        clock.advance(TaskNotifier.REMINDER_FIRST_MS)
        assertEquals(1, reminders().size)

        center.update("job-1") { it.copy(state = TaskState.RUNNING, actions = emptyList()) }
        assertEquals(0, clock.pendingCount())
        clock.advance(TaskNotifier.REMINDER_EVERY_MS * 3)
        assertEquals(1, reminders().size)
    }

    @Test
    fun removedApprovalStopsItsReminders() {
        center.upsert(approval())
        center.remove("job-1")
        assertEquals(0, clock.pendingCount())
        clock.advance(TaskNotifier.REMINDER_EVERY_MS * 3)
        assertEquals(0, reminders().size)
    }

    @Test
    fun mutedKindStopsItsReminders() {
        center.upsert(approval())
        notifier.setKindMuted(TaskKind.AGENT_RUN, muted = true)
        assertEquals(0, clock.pendingCount())
        clock.advance(TaskNotifier.REMINDER_FIRST_MS)
        assertEquals(0, reminders().size)
    }

    @Test
    fun runningTaskIsNotReminded() {
        center.upsert(approval().copy(state = TaskState.RUNNING))
        assertEquals(0, clock.pendingCount())
    }
}
