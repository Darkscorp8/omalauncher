package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeNotifyBackend : NotifyBackend {
    val posted = LinkedHashMap<Int, NotifyRequest>()
    val cancelled = ArrayList<Int>()
    var enabled = true
    val blockedChannels = HashSet<String>()

    override fun areNotificationsEnabled(): Boolean = enabled

    override fun ensureChannel(
        id: String,
        name: String,
        importance: Int,
    ): Boolean = id !in blockedChannels

    override fun post(
        id: Int,
        request: NotifyRequest,
    ) {
        posted[id] = request
    }

    override fun cancel(id: Int) {
        posted.remove(id)
        cancelled += id
    }
}

class TaskCenterTest {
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

    @Test
    fun aTaskTheUserIsLookingAtStopsAskingAndLeavesNoNotificationOnceItEnds() {
        val center = TaskCenter(clock = { 1_000L })
        val backend = FakeNotifyBackend()
        val notifier = TaskNotifier(center, NotifyHub(), backend, strings)
        center.addListener { tasks, evicted -> notifier.sync(tasks, evicted) }
        val task = TaskRecord(id = "t", kind = TaskKind.TERMINAL, title = "codex", state = TaskState.WAITING_FOR_USER, startedAtMs = 1_000L)

        center.upsert(task)
        assertEquals(TaskNotifier.CHANNEL_ATTENTION, backend.posted.values.single().channel)
        center.upsert(task.copy(seen = true))
        assertEquals(TaskNotifier.CHANNEL_ONGOING, backend.posted.values.single().channel)
        assertTrue(backend.posted.values.single().silent)
        assertEquals(TaskNotifier.CHANNEL_ATTENTION, notifier.buildRequest(task.copy(seen = true), reminder = true).channel)
        center.upsert(task.copy(state = TaskState.DONE, seen = true))
        assertTrue(backend.posted.isEmpty())
    }

    @Test
    fun aRunningTaskAsksToBeALiveUpdateAndSaysHowFarItIs() {
        val notifier = TaskNotifier(TaskCenter(), NotifyHub(), FakeNotifyBackend(), strings)
        val task = TaskRecord(id = "t", kind = TaskKind.TRANSFER, title = "copy", state = TaskState.RUNNING, progress = TaskProgress.Fraction(2, 5), startedAtMs = 1L)
        val running = notifier.buildRequest(task)
        assertTrue(running.promote && running.ongoing)
        assertEquals("40%", running.shortText)
        assertFalse(notifier.buildRequest(task.copy(state = TaskState.DONE)).promote)
    }

    @Test
    fun aBubbledTaskIsAConversationAndItsBubbleCanGoWithoutTheNotification() {
        var gone = 0
        val hub = NotifyHub()
        val backend = FakeNotifyBackend()
        val bubble = NotifyBubble("terminal:w1", "codex", "omarchy://terminal/w1", { error("unused") }, { gone++ })
        val notifier = TaskNotifier(TaskCenter(), hub, backend, strings)
        val request = notifier.buildRequest(TaskRecord(id = "t", kind = TaskKind.TERMINAL, title = "codex", state = TaskState.RUNNING, startedAtMs = 1L, bubble = bubble))
        assertTrue(request.style is NotifyStyle.Conversation)
        val id = hub.post(backend, request)!!
        hub.dispatchBubbleGone(id)
        assertEquals(1, gone)
        assertTrue(id in backend.posted)
    }

    @Test
    fun allowingFromANotificationOpensAScreenOnlyWhenTheUserMustProveWhoTheyAre() {
        fun opens(asks: Boolean): Map<String, Boolean> {
            val center = TaskCenter(clock = { 1_000L })
            val backend = FakeNotifyBackend()
            val notifier = TaskNotifier(center, NotifyHub(), backend, strings, asksWhoApproves = { asks })
            center.addListener { tasks, evicted -> notifier.sync(tasks, evicted) }
            center.upsert(
                TaskRecord(
                    id = "ask",
                    kind = TaskKind.OTHER,
                    title = "An agent asks",
                    state = TaskState.WAITING_FOR_USER,
                    startedAtMs = 1_000L,
                    actions = listOf(TaskAction("allow", "Allow", approves = true), TaskAction("deny", "Deny")),
                ),
            )
            return backend.posted.values.single().actions.filter { it.id != TaskNotifier.ACTION_OPEN }.associate { it.id to it.opensScreen }
        }
        assertEquals(mapOf("allow" to false, "deny" to false), opens(asks = false))
        assertEquals(mapOf("allow" to true, "deny" to false), opens(asks = true))
    }

    @Test
    fun allowingWaitsForTheConfirmationAndHoldsOnlyForTheRequestItWasGivenTo() {
        val confirmations = ArrayDeque<() -> Unit>()
        val center = TaskCenter(clock = { 1_000L }, whenConfirmed = { confirmations += it })
        val done = mutableListOf<String>()
        val ask =
            TaskRecord(
                id = "run",
                kind = TaskKind.AGENT_RUN,
                title = "An agent asks",
                state = TaskState.WAITING_FOR_USER,
                startedAtMs = 1_000L,
                request = "list files",
                actions = listOf(TaskAction("allow", "Allow", approves = true), TaskAction("deny", "Deny")),
            )
        center.upsert(ask, TaskCallbacks(onAction = { done += it }))

        assertTrue(center.performAction("run", "allow"))
        assertEquals(emptyList<String>(), done)
        confirmations.removeFirst()()
        assertEquals(listOf("allow"), done)

        assertTrue(center.performAction("run", "allow"))
        center.update("run") { it.copy(request = "delete files") }
        confirmations.removeFirst()()
        assertEquals(listOf("allow"), done)

        assertTrue(center.performAction("run", "deny"))
        assertEquals(listOf("allow", "deny"), done)
        assertTrue(confirmations.isEmpty())
    }

    @Test
    fun taskLifecycleAndNotificationsAcrossStates() {
        var now = 1_000L
        val center = TaskCenter(clock = { now })
        val hub = NotifyHub()
        val backend = FakeNotifyBackend()
        val notifier = TaskNotifier(center, hub, backend, strings)
        center.addListener { tasks, evicted -> notifier.sync(tasks, evicted) }

        var cancelled = false
        center.upsert(
            TaskRecord(
                id = "t1",
                kind = TaskKind.TRANSFER,
                title = "Copying files",
                state = TaskState.RUNNING,
                progress = TaskProgress.Fraction(2, 5),
                detail = "2 of 5",
                startedAtMs = now,
                canCancel = true,
            ),
            TaskCallbacks(onCancel = { cancelled = true }),
        )
        assertEquals(1, backend.posted.size)
        val runningReq = backend.posted.values.single()
        assertEquals(TaskNotifier.CHANNEL_ONGOING, runningReq.channel)
        assertTrue(runningReq.ongoing)
        assertTrue(runningReq.silent)
        assertEquals(NotifyStyle.Progress(2, 5, false), runningReq.style)
        assertTrue(runningReq.actions.any { it.id == TaskNotifier.ACTION_STOP })

        now = 2_000L
        assertTrue(center.cancel("t1"))
        assertTrue(cancelled)
        val cancelledReq = backend.posted.values.single()
        assertEquals(TaskNotifier.CHANNEL_DONE, cancelledReq.channel)
        assertFalse(cancelledReq.ongoing)
        assertEquals("Cancelled", cancelledReq.subText)
    }

    @Test
    fun interactiveTaskSupportsActionsReplyAndConversationStyle() {
        var now = 10_000L
        val center = TaskCenter(clock = { now })
        val hub = NotifyHub()
        val backend = FakeNotifyBackend()
        val notifier = TaskNotifier(center, hub, backend, strings)
        center.addListener { tasks, evicted -> notifier.sync(tasks, evicted) }

        val actionsTaken = ArrayList<String>()
        var repliedText: String? = null
        center.upsert(
            TaskRecord(
                id = "agent-1",
                kind = TaskKind.AGENT_RUN,
                title = "Claude",
                state = TaskState.WAITING_FOR_USER,
                detail = "Run make test?",
                startedAtMs = now,
                messages = listOf(TaskMessage("Claude", "Run make test?", now)),
                actions =
                    listOf(
                        TaskAction("allow", "Allow"),
                        TaskAction("deny", "Deny"),
                        TaskAction("reply", "Reply", reply = true, replyLabel = "Reply to agent"),
                    ),
            ),
            TaskCallbacks(
                onAction = { actionsTaken += it },
                onReply = { _, text -> repliedText = text },
            ),
        )

        val req = backend.posted.values.single()
        assertEquals(TaskNotifier.CHANNEL_ATTENTION, req.channel)
        assertFalse(req.silent)
        assertTrue(req.style is NotifyStyle.Conversation)
        req.onAction?.invoke("allow")
        req.onReply?.invoke("reply", "yes, run it", null)
        assertEquals(listOf("allow"), actionsTaken)
        assertEquals("yes, run it", repliedText)
    }

    @Test
    fun groupSummaryAppearsAtTwoActiveTasksAndClearsWhenOneFinishes() {
        val center = TaskCenter(clock = { 100L })
        val hub = NotifyHub()
        val backend = FakeNotifyBackend()
        val notifier = TaskNotifier(center, hub, backend, strings)
        center.addListener { tasks, evicted -> notifier.sync(tasks, evicted) }

        center.upsert(TaskRecord("a", TaskKind.SYSTEM_UPDATE, "Update", TaskState.RUNNING, startedAtMs = 100L))
        assertEquals(1, backend.posted.size)

        center.upsert(TaskRecord("b", TaskKind.TRANSFER, "Transfer", TaskState.RUNNING, startedAtMs = 101L))
        assertEquals(3, backend.posted.size)
        assertTrue(backend.posted.values.any { it.title == "2 tasks running" })

        center.update("a") { it.copy(state = TaskState.DONE, result = "Updated") }
        assertEquals(2, backend.posted.size)
        assertFalse(backend.posted.values.any { it.title == "2 tasks running" })
    }

    @Test
    fun serviceOwnersReferenceCountAcrossMultipleOwners() {
        val owners = ServiceOwners()
        assertTrue(owners.acquire("linux"))
        assertFalse(owners.acquire("task:1"))
        assertEquals(2, owners.count())
        assertFalse(owners.release("linux"))
        assertEquals(setOf("task:1"), owners.active())
        assertTrue(owners.release("task:1"))
        assertEquals(0, owners.count())
    }

    @Test
    fun interruptionMarksActiveTasksAsInterruptedWithoutLosingRecentDone() {
        var now = 50L
        val center = TaskCenter(clock = { now })
        center.upsert(TaskRecord("done-1", TaskKind.BACKUP, "Backup", TaskState.DONE, startedAtMs = 10L, finishedAtMs = 20L))
        center.upsert(TaskRecord("run-1", TaskKind.TRANSFER, "Copy", TaskState.RUNNING, startedAtMs = 30L, requiresForegroundService = true))
        now = 99L
        center.interruptActive("Process stopped")
        assertEquals(TaskState.DONE, center.find("done-1")?.state)
        val interrupted = center.find("run-1")
        assertNotNull(interrupted)
        assertEquals(TaskState.INTERRUPTED, interrupted?.state)
        assertEquals("Process stopped", interrupted?.detail)
        assertFalse(interrupted?.requiresForegroundService ?: true)
        assertNull(center.activeForegroundOwners().firstOrNull())
    }
}
