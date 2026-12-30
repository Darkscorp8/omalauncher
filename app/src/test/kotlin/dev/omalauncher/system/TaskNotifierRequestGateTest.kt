package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskNotifierRequestGateTest {
    @Test fun unchangedOrdinaryTaskDoesNotBuildItsConversation() {
        val f = TaskNoticeFixture()
        val messages = CountingMessages(12)
        f.center.upsert(
            TaskRecord(
                id = "regular",
                kind = TaskKind.TERMINAL,
                title = "Terminal",
                state = TaskState.RUNNING,
                startedAtMs = f.clock.now,
                messages = messages,
            ),
        )
        f.center.upsert(f.record("other-active"))
        val reads = messages.reads
        val posts = f.backend.postsOf("regular")
        assertTrue(reads >= messages.size)
        repeat(20) { f.notifier.sync() }
        assertEquals(posts, f.backend.postsOf("regular"))
        assertEquals(reads, messages.reads)
        f.center.update("regular") { it.copy(detail = "changed") }
        assertEquals(posts + 1, f.backend.postsOf("regular"))
        assertTrue(messages.reads > reads)
    }

    @Test fun singletonEligibleTaskKeepsTheLegacyConstructionPath() {
        val f = TaskNoticeFixture()
        val messages = CountingMessages(8)
        f.center.upsert(f.record("single").copy(messages = messages))
        val first = messages.reads
        f.notifier.sync()
        assertTrue(messages.reads > first)
        f.center.upsert(f.record("seen", state = TaskState.DONE).copy(seen = true))
        f.center.upsert(f.record("recent", state = TaskState.DONE))
        f.center.upsert(f.record("muted-active", kind = TaskKind.VOICE))
        f.notifier.setKindMuted(TaskKind.VOICE, true)
        val next = messages.reads
        val posts = f.backend.posts
        f.notifier.sync()
        assertTrue(messages.reads > next)
        assertEquals(posts, f.backend.posts)
        f.center.remove("single")
        val completed = CountingMessages(4)
        f.center.upsert(f.record("completed", state = TaskState.DONE).copy(messages = completed))
        val completedReads = completed.reads
        f.notifier.sync()
        assertTrue(completed.reads > completedReads)
    }

    @Test fun approvalTasksKeepTheirOriginalGuardEvaluation() {
        val f = TaskNoticeFixture()
        f.center.upsert(f.approval())
        assertEquals(1, f.guardReads)
        f.center.upsert(f.record("other-active"))
        assertEquals(2, f.guardReads)
        val posts = f.backend.postsOf("approval")
        f.guarded = true
        repeat(4) { f.notifier.sync() }
        assertEquals(posts, f.backend.postsOf("approval"))
        assertEquals(6, f.guardReads)
        assertFalse(f.backend.request("approval").actions.first { it.id == "allow" }.opensScreen)
        f.center.update("approval") { it.copy(title = "Changed") }
        assertEquals(7, f.guardReads)
        assertTrue(f.backend.request("approval").actions.first { it.id == "allow" }.opensScreen)
    }

    @Test fun existingSignatureCollisionAndBackendRetryRemainUnchanged() {
        val f = TaskNoticeFixture()
        f.backend.enabled = false
        f.center.upsert(f.record("retry", title = "a|b", detail = "c"))
        f.center.upsert(f.record("other-active"))
        assertEquals(0, f.backend.postsOf("retry"))
        f.backend.enabled = true
        f.notifier.sync()
        assertEquals(1, f.backend.postsOf("retry"))
        f.center.update("retry") { it.copy(title = "a", detail = "b|c") }
        assertEquals(1, f.backend.postsOf("retry"))
        f.backend.blocked += TaskNotifier.CHANNEL_ONGOING
        f.center.update("retry") { it.copy(detail = "new") }
        assertEquals(1, f.backend.postsOf("retry"))
        f.backend.blocked.clear()
        f.notifier.sync()
        assertEquals(2, f.backend.postsOf("retry"))
        assertEquals("new", f.backend.request("retry").text)
    }

    private class CountingMessages(override val size: Int) : AbstractList<TaskMessage>() {
        var reads = 0
            private set
        override fun get(index: Int): TaskMessage {
            require(index in 0 until size)
            reads++
            return TaskMessage("person", "message $index", index.toLong())
        }
    }
}

internal class TraceNoticeBackend(private val events: MutableList<String>) : NotifyBackend {
    private val requests = LinkedHashMap<Int, NotifyRequest>()
    private val stableIds = HashMap<Int, Int>()
    private val perTaskPosts = HashMap<String?, Int>()
    var enabled = true
    val blocked = HashSet<String>()
    var failNext = false
    var posts = 0
        private set

    private fun number(id: Int): Int = stableIds.getOrPut(id) { stableIds.size + 1 }

    override fun areNotificationsEnabled(): Boolean {
        events += "enabled:$enabled"
        return enabled
    }

    override fun ensureChannel(id: String, name: String, importance: Int): Boolean {
        val allowed = id !in blocked
        events += "channel:$id:$name:$importance:$allowed"
        return allowed
    }

    override fun post(id: Int, request: NotifyRequest) {
        val normalized = request.copy(onTap = null, onAction = null, onReply = null, onDismiss = null, bubble = null)
        val bubble = request.bubble?.let { listOf(it.shortcutId, it.label, it.uri) }
        events += "post:${number(id)}:$normalized:tap=${request.onTap != null}:action=${request.onAction != null}:reply=${request.onReply != null}:dismiss=${request.onDismiss != null}:bubble=$bubble"
        if (failNext) {
            failNext = false
            events += "post-failed"
            error("backend failure")
        }
        posts++
        perTaskPosts[request.logicalId] = (perTaskPosts[request.logicalId] ?: 0) + 1
        requests[id] = request
    }

    override fun cancel(id: Int) {
        events += "cancel:${number(id)}"
        requests.remove(id)
    }

    fun id(logicalId: String): Int = requests.entries.last { it.value.logicalId == logicalId }.key
    fun request(logicalId: String): NotifyRequest = requests.getValue(id(logicalId))
    fun postsOf(logicalId: String): Int = perTaskPosts[logicalId] ?: 0

    fun externalDismiss(logicalId: String): Int {
        val id = id(logicalId)
        requests.remove(id)
        events += "external-dismiss:${number(id)}"
        return id
    }
}

internal class TraceNoticeClock(private val events: MutableList<String>) {
    var now = 1000L
    private var nextId = 1
    private val scheduled = ArrayList<Scheduled>()
    private class Scheduled(val id: Int, val dueAt: Long, val action: () -> Unit) {
        var cancelled = false
    }

    val delayed = DelayedActions { delay, action ->
        val item = Scheduled(nextId++, now + delay, action)
        scheduled += item
        events += "arm:${item.id}:${item.dueAt}"
        ({
            item.cancelled = true
            events += "disarm:${item.id}"
        })
    }

    fun advance(by: Long) {
        val target = now + by
        while (true) {
            val next = scheduled.filter { !it.cancelled && it.dueAt <= target }.minByOrNull { it.dueAt } ?: break
            scheduled.remove(next)
            now = next.dueAt
            events += "due:${next.id}:$now"
            next.action()
        }
        now = target
    }
}

internal class TaskNoticeFixture(maxRecent: Int = 50) {
    val events = ArrayList<String>()
    val clock = TraceNoticeClock(events)
    val confirmations = ArrayDeque<() -> Unit>()
    val center = TaskCenter(clock = { clock.now }, maxRecent = maxRecent, whenConfirmed = {
        events += "confirm-request"
        confirmations.addLast(it)
    })
    val hub = NotifyHub()
    val backend = TraceNoticeBackend(events)
    var guarded = false
    var guardReads = 0
        private set

    val strings = TaskNotifierStrings(
        channelOngoing = "Background",
        channelAttention = "Attention",
        channelDone = "Done",
        stopLabel = "Stop",
        openLabel = "Open",
        summaryTitle = { count -> events += "summary-title:$count"; "$count running" },
        stateQueued = "Queued",
        stateRunning = "Running",
        stateWaiting = "Waiting",
        stateDone = "Done",
        stateFailed = "Failed",
        stateCancelled = "Cancelled",
        stateInterrupted = "Interrupted",
        ranLateSuffix = "late",
        reminderText = { text -> events += "reminder-text:$text"; "reminder: $text" },
    )
    val notifier = TaskNotifier(center, hub, backend, strings, delayed = clock.delayed,
        onOpenActivity = { events += "open-activity" },
        asksWhoApproves = { guardReads++; events += "guard:$guarded"; guarded },
    )

    init { center.addListener { tasks, evicted -> notifier.sync(tasks, evicted) } }

    fun record(id: String, title: String = id, detail: String? = null,
               kind: TaskKind = TaskKind.TRANSFER, state: TaskState = TaskState.RUNNING): TaskRecord =
        TaskRecord(id, kind, title, state, detail = detail, startedAtMs = clock.now, canCancel = state.isActive)

    fun approval(): TaskRecord = record("approval", "Approval", "Confirm", TaskKind.AGENT_RUN, TaskState.WAITING_FOR_USER)
        .copy(actions = listOf(TaskAction("allow", "Allow", approves = true), TaskAction("deny", "Deny")))

    fun callbacks(id: String) = TaskCallbacks(
        onCancel = { events += "on-cancel:$id" },
        onOpen = { events += "on-open:$id" },
        onAction = { action -> events += "on-action:$id:$action" },
        onReply = { action, text -> events += "on-reply:$id:$action:$text" },
    )
}
