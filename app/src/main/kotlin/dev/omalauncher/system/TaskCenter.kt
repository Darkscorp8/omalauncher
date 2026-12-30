package dev.omalauncher.system

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.CopyOnWriteArrayList

enum class TaskKind(
    val wire: String,
) {
    ROOTFS("rootfs"),
    AGENT_INSTALL("agent-install"),
    PACKAGE("package"),
    SYSTEM_UPDATE("system-update"),
    GPU("gpu"),
    TRANSFER("transfer"),
    BACKUP("backup"),
    RESTORE("restore"),
    AGENT_RUN("agent-run"),
    TERMINAL("terminal"),
    VOICE("voice"),
    OTHER("other"),
    ;

    companion object {
        fun parse(raw: String?): TaskKind? = entries.firstOrNull { it.wire == raw }
    }
}

enum class TaskState(
    val wire: String,
    val isActive: Boolean,
    val isTerminal: Boolean,
) {
    QUEUED("queued", isActive = true, isTerminal = false),
    RUNNING("running", isActive = true, isTerminal = false),
    WAITING_FOR_USER("waiting-for-user", isActive = true, isTerminal = false),
    DONE("done", isActive = false, isTerminal = true),
    FAILED("failed", isActive = false, isTerminal = true),
    CANCELLED("cancelled", isActive = false, isTerminal = true),
    INTERRUPTED("interrupted", isActive = false, isTerminal = true),
    ;

    companion object {
        fun parse(raw: String?): TaskState? = entries.firstOrNull { it.wire == raw }
    }
}

sealed interface TaskProgress {
    data object None : TaskProgress

    data object Indeterminate : TaskProgress

    data class Fraction(
        val current: Int,
        val total: Int,
    ) : TaskProgress
}

data class TaskAction(
    val id: String,
    val label: String,
    val reply: Boolean = false,
    val replyLabel: String? = null,
    val choices: List<String> = emptyList(),
    val approves: Boolean = false,
)

data class TaskMessage(
    val sender: String,
    val text: String,
    val timeMs: Long,
    val isSelf: Boolean = false,
)

data class TaskRecord(
    val id: String,
    val kind: TaskKind,
    val title: String,
    val state: TaskState,
    val progress: TaskProgress = TaskProgress.None,
    val detail: String? = null,
    val startedAtMs: Long,
    val finishedAtMs: Long? = null,
    val result: String? = null,
    val log: List<String> = emptyList(),
    val actions: List<TaskAction> = emptyList(),
    val messages: List<TaskMessage> = emptyList(),
    val requiresForegroundService: Boolean = false,
    val canCancel: Boolean = false,
    val canResume: Boolean = false,
    val runLate: Boolean = false,
    val agentLine: String? = null,
    val prompt: String? = null,
    val request: String? = null,
    val seen: Boolean = false,
    val bubble: NotifyBubble? = null,
)

data class TaskCallbacks(
    val onCancel: (() -> Unit)? = null,
    val onAction: ((String) -> Unit)? = null,
    val onReply: ((String, String) -> Unit)? = null,
    val onOpen: (() -> Unit)? = null,
    val onRerun: (() -> Unit)? = null,
)

class ServiceOwners {
    private val lock = Any()
    private val owners = LinkedHashSet<String>()

    fun acquire(ownerId: String): Boolean =
        synchronized(lock) {
            val wasEmpty = owners.isEmpty()
            owners.add(ownerId)
            wasEmpty && owners.isNotEmpty()
        }

    fun release(ownerId: String): Boolean =
        synchronized(lock) {
            owners.remove(ownerId)
            owners.isEmpty()
        }

    fun sync(desired: Set<String>): Pair<Boolean, Boolean> =
        synchronized(lock) {
            val wasEmpty = owners.isEmpty()
            owners.clear()
            owners.addAll(desired)
            val isEmpty = owners.isEmpty()
            Pair(wasEmpty && !isEmpty, !wasEmpty && isEmpty)
        }

    fun active(): Set<String> = synchronized(lock) { owners.toSet() }

    fun count(): Int = synchronized(lock) { owners.size }
}

class TaskCenter(
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxRecent: Int = 50,
    private val whenConfirmed: (approve: () -> Unit) -> Unit = { it() },
) {
    private val lock = Any()
    private val records = LinkedHashMap<String, TaskRecord>()
    private val callbacksMap = HashMap<String, TaskCallbacks>()
    private val listeners = CopyOnWriteArrayList<(List<TaskRecord>, List<String>) -> Unit>()

    private val _tasks = MutableStateFlow<List<TaskRecord>>(emptyList())
    val tasks: StateFlow<List<TaskRecord>> = _tasks.asStateFlow()

    fun addListener(listener: (List<TaskRecord>, List<String>) -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: (List<TaskRecord>, List<String>) -> Unit) {
        listeners.remove(listener)
    }

    fun upsert(
        record: TaskRecord,
        callbacks: TaskCallbacks? = null,
    ) {
        val (ordered, evicted) =
            synchronized(lock) {
                val prev = records[record.id]
                val finished =
                    when {
                        record.state.isActive -> null
                        record.finishedAtMs != null -> record.finishedAtMs
                        prev?.finishedAtMs != null && prev.state == record.state -> prev.finishedAtMs
                        else -> clock()
                    }
                val normalized =
                    record.copy(
                        startedAtMs = prev?.startedAtMs ?: record.startedAtMs,
                        finishedAtMs = finished,
                    )
                records[record.id] = normalized
                if (callbacks != null) {
                    callbacksMap[record.id] = callbacks
                }
                trimmedOrderedLocked()
            }
        publish(ordered, evicted)
    }

    fun update(
        id: String,
        transform: (TaskRecord) -> TaskRecord,
    ): Boolean {
        val (ordered, evicted) =
            synchronized(lock) {
                val current = records[id] ?: return false
                val updated = transform(current)
                val finished =
                    when {
                        updated.state.isActive -> null
                        updated.finishedAtMs != null -> updated.finishedAtMs
                        current.finishedAtMs != null && current.state == updated.state -> current.finishedAtMs
                        else -> clock()
                    }
                records[id] = updated.copy(finishedAtMs = finished)
                trimmedOrderedLocked()
            }
        publish(ordered, evicted)
        return true
    }

    fun remove(id: String): Boolean {
        val ordered =
            synchronized(lock) {
                if (records.remove(id) == null) return false
                callbacksMap.remove(id)
                orderedLocked()
            }
        publish(ordered, listOf(id))
        return true
    }

    fun clearFinished(): List<String> {
        val (ordered, removed) =
            synchronized(lock) {
                val toRemove = records.values.filter { it.state.isTerminal }.map { it.id }
                toRemove.forEach {
                    records.remove(it)
                    callbacksMap.remove(it)
                }
                orderedLocked() to toRemove
            }
        if (removed.isNotEmpty()) publish(ordered, removed)
        return removed
    }

    fun cancel(id: String): Boolean {
        val (cb, changed, ordered, evicted) =
            synchronized(lock) {
                val current = records[id] ?: return false
                if (current.state.isTerminal) return false
                val cb = callbacksMap[id]?.onCancel
                if (!current.canCancel && cb == null) return false
                records[id] =
                    current.copy(
                        state = TaskState.CANCELLED,
                        finishedAtMs = clock(),
                        requiresForegroundService = false,
                        canCancel = false,
                    )
                val (ordered, removed) = trimmedOrderedLocked()
                Quad(cb, true, ordered, removed)
            }
        if (changed) publish(ordered, evicted)
        cb?.invoke()
        return true
    }

    fun performAction(
        id: String,
        actionId: String,
    ): Boolean {
        val asked = task(id) ?: return false
        val action = asked.actions.firstOrNull { it.id == actionId } ?: return false
        val callback = synchronized(lock) { callbacksMap[id]?.onAction } ?: return false
        if (action.approves) whenConfirmed { if (task(id)?.asksSameAs(asked) == true) callback(actionId) } else callback(actionId)
        return true
    }

    private fun task(id: String): TaskRecord? = synchronized(lock) { records[id] }

    private fun TaskRecord.asksSameAs(other: TaskRecord) = actions == other.actions && request == other.request && detail == other.detail

    fun reply(
        id: String,
        actionId: String,
        text: String,
    ): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val cb =
            synchronized(lock) {
                val current = records[id] ?: return false
                if (current.actions.none { it.id == actionId && (it.reply || it.choices.isNotEmpty()) }) return false
                callbacksMap[id]?.onReply
            } ?: return false
        cb(actionId, clean)
        return true
    }

    fun open(id: String): Boolean {
        val cb = synchronized(lock) { callbacksMap[id]?.onOpen } ?: return false
        cb()
        return true
    }

    fun rerun(id: String): Boolean {
        val cb = synchronized(lock) { callbacksMap[id]?.onRerun } ?: return false
        cb()
        return true
    }

    fun interruptActive(reason: String? = null) {
        val (ordered, evicted) =
            synchronized(lock) {
                var any = false
                val now = clock()
                for ((id, rec) in records) {
                    if (rec.state.isActive) {
                        records[id] =
                            rec.copy(
                                state = TaskState.INTERRUPTED,
                                finishedAtMs = now,
                                detail = reason ?: rec.detail,
                                requiresForegroundService = false,
                                canCancel = false,
                            )
                        any = true
                    }
                }
                if (!any) return
                trimmedOrderedLocked()
            }
        publish(ordered, evicted)
    }

    fun snapshot(): List<TaskRecord> = synchronized(lock) { orderedLocked() }

    fun find(id: String): TaskRecord? = synchronized(lock) { records[id] }

    fun activeCount(): Int = synchronized(lock) { records.values.count { it.state.isActive } }

    fun activeForegroundOwners(): Set<String> =
        synchronized(lock) {
            records.values
                .filter { it.state.isActive && it.requiresForegroundService }
                .mapTo(LinkedHashSet()) { "task:${it.id}" }
        }

    private class TaskRows(val active: ArrayList<TaskRecord>, val finished: ArrayList<TaskRecord>) {
        fun ordered(): List<TaskRecord> {
            for (record in finished) active.add(record)
            return active
        }
    }

    private fun sortedRowsLocked(): TaskRows {
        val active = ArrayList<TaskRecord>(records.size)
        val finished = ArrayList<TaskRecord>()
        for (record in records.values) {
            if (record.state.isActive) active.add(record)
            if (record.state.isTerminal) finished.add(record)
        }
        active.sortWith(activeTaskOrder)
        finished.sortWith(finishedTaskOrder)
        return TaskRows(active, finished)
    }

    private fun orderedLocked(): List<TaskRecord> {
        val active = records.values.filter { it.state.isActive }.sortedByDescending { it.startedAtMs }
        val finished = records.values.filter { it.state.isTerminal }.sortedByDescending { it.finishedAtMs ?: it.startedAtMs }
        return active + finished
    }

    private fun trimmedOrderedLocked(): Pair<List<TaskRecord>, List<String>> {
        if (records.size <= 1 && records.size <= maxRecent) return orderedLocked() to emptyList()
        val rows = sortedRowsLocked()
        if (rows.finished.size <= maxRecent) return rows.ordered() to emptyList()
        val excess = rows.finished.drop(maxRecent)
        val drop = excess.map { it.id }
        var exact = true
        for (record in excess) {
            if (records.remove(record.id) !== record) exact = false
            callbacksMap.remove(record.id)
        }
        if (!exact) return orderedLocked() to drop
        rows.finished.subList(maxRecent, rows.finished.size).clear()
        return rows.ordered() to drop
    }

    private fun publish(
        ordered: List<TaskRecord>,
        evicted: List<String>,
    ) {
        _tasks.value = ordered
        listeners.forEach { it(ordered, evicted) }
    }

    private data class Quad<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D,
    )
}

private val activeTaskOrder = Comparator<TaskRecord> { a, b -> b.startedAtMs.compareTo(a.startedAtMs) }
private val finishedTaskOrder = Comparator<TaskRecord> { a, b -> (b.finishedAtMs ?: b.startedAtMs).compareTo(a.finishedAtMs ?: a.startedAtMs) }
