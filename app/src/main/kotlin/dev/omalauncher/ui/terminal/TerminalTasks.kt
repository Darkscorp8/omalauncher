package dev.omalauncher.ui.terminal

import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.system.TaskCallbacks
import dev.omalauncher.system.TaskCenter
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import dev.omalauncher.terminal.TerminalStatus
import dev.omalauncher.terminal.WhenDone

class TerminalTasks(
    private val center: TaskCenter,
    private val open: (TerminalWindows.Window) -> Unit,
    private val stop: (TerminalWindows.Window) -> Unit,
    private val bubbleClosed: (shortcutId: String) -> Unit,
    private val endedText: (exitCode: Int) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var shown = emptySet<String>()
    private var bubbles = emptySet<String>()

    fun sync(states: List<TerminalWindows.Snapshot>) {
        val now = states.filter { it.window.whenDone != WhenDone.CLOSE || it.minimized }.associateBy { idOf(it.window) }
        (shown - now.keys).forEach(center::remove)
        for ((id, state) in now) {
            val window = state.window
            center.upsert(record(id, state), TaskCallbacks(onCancel = { stop(window) }, onOpen = { open(window) }))
        }
        shown = now.keys.toSet()
        val open = states.mapNotNullTo(LinkedHashSet()) { it.bubble?.shortcutId }
        (bubbles - open).forEach(bubbleClosed)
        bubbles = open
    }

    private fun record(
        id: String,
        state: TerminalWindows.Snapshot,
    ): TaskRecord {
        val status = state.status
        val ended = (status as? TerminalStatus.Ended)?.let { endedText(it.exitCode) }
        return TaskRecord(
            id = id,
            kind = if (state.window.runId != null) TaskKind.AGENT_RUN else TaskKind.TERMINAL,
            title = state.window.name,
            state =
                when (status) {
                    TerminalStatus.Working -> TaskState.RUNNING
                    is TerminalStatus.Waiting -> TaskState.WAITING_FOR_USER
                    is TerminalStatus.Ended -> if (status.exitCode == 0) TaskState.DONE else TaskState.FAILED
                },
            detail = (status as? TerminalStatus.Waiting)?.text,
            result = ended,
            startedAtMs = clock(),
            canCancel = status !is TerminalStatus.Ended,
            agentLine = state.window.agent?.name,
            request = (status as? TerminalStatus.Waiting)?.text,
            seen = state.seen,
            bubble = state.bubble,
        )
    }

    private fun idOf(window: TerminalWindows.Window): String = window.runId?.let(JobRunner::taskId) ?: "terminal:${window.id}"
}
