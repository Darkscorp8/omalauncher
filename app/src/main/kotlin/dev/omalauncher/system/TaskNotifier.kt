package dev.omalauncher.system

import android.app.Notification
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

data class TaskNotifierStrings(
    val channelOngoing: String,
    val channelAttention: String,
    val channelDone: String,
    val stopLabel: String,
    val openLabel: String,
    val summaryTitle: (Int) -> String,
    val stateQueued: String,
    val stateRunning: String,
    val stateWaiting: String,
    val stateDone: String,
    val stateFailed: String,
    val stateCancelled: String,
    val stateInterrupted: String,
    val ranLateSuffix: String,
    val reminderText: (String) -> String,
)

fun interface DelayedActions {
    fun after(
        delayMs: Long,
        action: () -> Unit,
    ): () -> Unit
}

private object ExecutorDelayedActions : DelayedActions {
    private val timers: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { Thread(it, "task-reminders").apply { isDaemon = true } }
    }

    override fun after(
        delayMs: Long,
        action: () -> Unit,
    ): () -> Unit {
        val future = timers.schedule(Runnable { action() }, delayMs, TimeUnit.MILLISECONDS)
        return { future.cancel(false) }
    }
}

class TaskNotifier(
    private val center: TaskCenter,
    private val hub: NotifyHub,
    private val backend: NotifyBackend,
    private val strings: TaskNotifierStrings,
    private val delayed: DelayedActions = ExecutorDelayedActions,
    private val onOpenActivity: (() -> Unit)? = null,
    private val asksWhoApproves: () -> Boolean = { false },
) {
    private val lock = Any()
    private val postedSignatures = HashMap<String, String>()
    private val mutedKinds = HashSet<TaskKind>()
    private val reminders = HashMap<String, Reminder>()
    private var summaryPosted = false

    private val producer = NotifyProducer(NotifyProducerKind.TASK, id = "center")

    fun setKindMuted(
        kind: TaskKind,
        muted: Boolean,
    ) {
        synchronized(lock) {
            if (muted) mutedKinds.add(kind) else mutedKinds.remove(kind)
        }
        sync(center.snapshot(), emptyList())
    }

    fun isKindMuted(kind: TaskKind): Boolean = synchronized(lock) { kind in mutedKinds }

    fun mutedKinds(): Set<TaskKind> = synchronized(lock) { mutedKinds.toSet() }

    fun sync(
        tasks: List<TaskRecord> = center.snapshot(),
        evicted: List<String> = emptyList(),
    ) {
        evicted.forEach { id ->
            cancelTaskNotification(id)
        }
        val activeCount = tasks.count { it.state.isActive && !isKindMuted(it.kind) }
        tasks.forEach { task ->
            if (isKindMuted(task.kind) || (task.seen && task.state.isTerminal)) {
                cancelTaskNotification(task.id)
            } else {
                postOrUpdate(task)
            }
        }
        syncSummary(activeCount)
        syncReminders(tasks)
    }

    private fun syncReminders(tasks: List<TaskRecord>) {
        val waiting = tasks.filter { it.state == TaskState.WAITING_FOR_USER && !isKindMuted(it.kind) }.mapTo(HashSet()) { it.id }
        synchronized(lock) {
            reminders.keys.filter { it !in waiting }.forEach { reminders.remove(it)?.cancel() }
            waiting.filter { it !in reminders }.forEach { id ->
                reminders[id] = Reminder(id).also { it.arm(REMINDER_FIRST_MS) }
            }
        }
    }

    private inner class Reminder(
        val taskId: String,
    ) {
        private var cancelPending: () -> Unit = {}

        fun arm(delayMs: Long) {
            cancelPending = delayed.after(delayMs) { due(this) }
        }

        fun cancel() {
            cancelPending()
        }
    }

    private fun due(reminder: Reminder) {
        if (synchronized(lock) { reminders[reminder.taskId] !== reminder }) return
        val task = center.find(reminder.taskId)?.takeIf { it.state == TaskState.WAITING_FOR_USER && !isKindMuted(it.kind) }
        if (task == null) {
            synchronized(lock) { if (reminders[reminder.taskId] === reminder) reminders.remove(reminder.taskId) }
            return
        }
        hub.postWithResult(backend, buildRequest(task, reminder = true))
        synchronized(lock) {
            if (reminders[reminder.taskId] === reminder) reminder.arm(REMINDER_EVERY_MS)
        }
    }

    private fun cancelTaskNotification(taskId: String) {
        val had = synchronized(lock) { postedSignatures.remove(taskId) != null }
        if (had) {
            hub.cancelByKey(backend, producer.scopedKey(taskId))
        }
    }

    private fun postOrUpdate(task: TaskRecord) {
        val req = buildRequest(task)
        val sig = signature(task, req)
        val unchanged = synchronized(lock) { postedSignatures[task.id] == sig }
        if (unchanged) return
        val res = hub.postWithResult(backend, req)
        if (res.ok) {
            synchronized(lock) { postedSignatures[task.id] = sig }
        }
    }

    private fun syncSummary(activeCount: Int) {
        if (activeCount >= 2) {
            val req =
                NotifyRequest(
                    channel = CHANNEL_ONGOING,
                    channelName = strings.channelOngoing,
                    title = strings.summaryTitle(activeCount),
                    importance = NotifyUrgency.LOW.importance,
                    group = GROUP_TASKS,
                    logicalId = SUMMARY_LOGICAL_ID,
                    producer = producer,
                    ongoing = true,
                    silent = true,
                    onlyAlertOnce = true,
                    autoCancel = false,
                    onTap = onOpenActivity,
                )
            hub.postWithResult(backend, req)
            synchronized(lock) { summaryPosted = true }
        } else if (synchronized(lock) { summaryPosted }) {
            hub.cancelByKey(backend, producer.scopedKey(SUMMARY_LOGICAL_ID))
            synchronized(lock) { summaryPosted = false }
        }
    }

    fun buildRequest(
        task: TaskRecord,
        reminder: Boolean = false,
    ): NotifyRequest {
        val (channel, channelName, urgency) =
            when (task.state) {
                TaskState.QUEUED, TaskState.RUNNING -> Triple(CHANNEL_ONGOING, strings.channelOngoing, NotifyUrgency.LOW)
                TaskState.WAITING_FOR_USER ->
                    if (task.seen && !reminder) {
                        Triple(CHANNEL_ONGOING, strings.channelOngoing, NotifyUrgency.LOW)
                    } else {
                        Triple(CHANNEL_ATTENTION, strings.channelAttention, NotifyUrgency.HIGH)
                    }
                TaskState.DONE, TaskState.FAILED, TaskState.CANCELLED, TaskState.INTERRUPTED ->
                    Triple(CHANNEL_DONE, strings.channelDone, NotifyUrgency.NORMAL)
            }
        val stateLabel =
            when (task.state) {
                TaskState.QUEUED -> strings.stateQueued
                TaskState.RUNNING -> strings.stateRunning
                TaskState.WAITING_FOR_USER -> strings.stateWaiting
                TaskState.DONE -> strings.stateDone
                TaskState.FAILED -> strings.stateFailed
                TaskState.CANCELLED -> strings.stateCancelled
                TaskState.INTERRUPTED -> strings.stateInterrupted
            }
        val bodyBase = task.result?.takeIf { task.state.isTerminal } ?: task.detail ?: stateLabel
        val bodyText = if (task.runLate && task.state.isTerminal) "$bodyBase (${strings.ranLateSuffix})" else bodyBase
        val shownText = if (reminder) strings.reminderText(bodyText) else bodyText
        val style =
            when {
                task.bubble != null ->
                    NotifyStyle.Conversation(
                        messages = listOf(NotifyStyle.ConversationMessage(task.bubble.label, shownText, task.startedAtMs)),
                    )
                task.messages.isNotEmpty() ->
                    NotifyStyle.Conversation(
                        messages = task.messages.map { NotifyStyle.ConversationMessage(it.sender, it.text, it.timeMs, it.isSelf) },
                        title = task.title,
                    )
                task.state.isActive && task.progress is TaskProgress.Fraction ->
                    NotifyStyle.Progress(task.progress.current, task.progress.total, indeterminate = false)
                task.state.isActive && task.progress is TaskProgress.Indeterminate ->
                    NotifyStyle.Progress(0, 100, indeterminate = true)
                shownText.length > 64 -> NotifyStyle.BigText(shownText)
                else -> NotifyStyle.Standard
            }
        val actions = buildList {
            task.actions.forEach { act ->
                add(
                    NotifyAction(
                        id = act.id,
                        label = act.label,
                        reply = act.reply,
                        replyLabel = act.replyLabel,
                        choices = act.choices,
                        opensScreen = act.approves && asksWhoApproves(),
                    ),
                )
            }
            if (task.state.isActive && task.canCancel && none { it.id == ACTION_STOP }) {
                add(NotifyAction(id = ACTION_STOP, label = strings.stopLabel))
            }
            if (none { it.id == ACTION_OPEN }) {
                add(NotifyAction(id = ACTION_OPEN, label = strings.openLabel, launcherWord = "activity", opensScreen = true))
            }
        }
        val ongoing = task.state.isActive
        return NotifyRequest(
            channel = channel,
            channelName = channelName,
            title = task.title,
            text = shownText,
            importance = urgency.importance,
            group = GROUP_TASKS,
            logicalId = task.id,
            producer = producer,
            style = style,
            ongoing = ongoing,
            silent = channel == CHANNEL_ONGOING,
            onlyAlertOnce = channel == CHANNEL_ONGOING,
            autoCancel = !ongoing,
            subText = stateLabel,
            category = if (task.state.isActive) Notification.CATEGORY_PROGRESS else Notification.CATEGORY_STATUS,
            actions = actions,
            onTap = {
                if (!center.open(task.id)) onOpenActivity?.invoke()
            },
            onAction = { actionId ->
                when (actionId) {
                    ACTION_STOP -> center.cancel(task.id)
                    ACTION_OPEN -> if (!center.open(task.id)) onOpenActivity?.invoke()
                    else -> center.performAction(task.id, actionId)
                }
            },
            onReply = { actionId, text, _ ->
                center.reply(task.id, actionId, text)
            },
            promote = ongoing,
            shortText = (task.progress as? TaskProgress.Fraction)?.takeIf { ongoing && it.total > 0 }?.let { "${it.current * 100 / it.total}%" },
            bubble = task.bubble,
        )
    }

    private fun signature(
        task: TaskRecord,
        req: NotifyRequest,
    ): String =
        buildString {
            append(task.state.wire).append('|')
            append(task.title).append('|')
            append(req.text).append('|')
            append(req.channel).append('|')
            append(task.progress).append('|')
            append(task.actions.joinToString(",") { "${it.id}:${it.label}:${it.reply}" }).append('|')
            append(task.bubble?.shortcutId).append('|')
            append(task.messages.size).append('|')
            append(task.runLate)
        }

    companion object {
        const val CHANNEL_ONGOING = "tasks_ongoing"
        const val CHANNEL_ATTENTION = "tasks_attention"
        const val CHANNEL_DONE = "tasks_done"
        const val GROUP_TASKS = "tasks"
        const val SUMMARY_LOGICAL_ID = "__summary__"
        const val ACTION_STOP = "__stop__"
        const val ACTION_OPEN = "__open__"
        const val REMINDER_FIRST_MS = 5 * 60 * 1000L
        const val REMINDER_EVERY_MS = 60 * 60 * 1000L
    }
}
