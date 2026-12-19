package dev.omalauncher.jobs

class ConversationRun internal constructor(
    private val store: JobStore,
    private val clock: () -> Long,
    private var record: RunRecord,
) {
    val runId: String get() = record.runId

    @Synchronized
    fun snapshot(): RunRecord = record

    @Synchronized
    fun attachTerminal(terminalSessionId: String) {
        update { it.copy(terminalSessionId = terminalSessionId) }
    }

    @Synchronized
    fun attachSession(sessionId: String) {
        update { it.copy(sessionId = sessionId) }
    }

    @Synchronized
    fun terminalEnded(exitCode: Int?) {
        finish(
            status =
                when {
                    exitCode == null -> RunStatus.CANCELLED
                    exitCode == 0 -> RunStatus.DONE
                    else -> RunStatus.FAILED
                },
            exitCode = exitCode,
        )
    }

    @Synchronized
    fun finish(
        status: RunStatus,
        exitCode: Int? = null,
        summary: String? = null,
    ) {
        require(status.isTerminal) { "a conversation finishes with a terminal status, not ${status.wire}" }
        update { rec ->
            val now = clock()
            rec.copy(
                status = status,
                finishedAtMs = now,
                exitCode = exitCode,
                summary = summary,
                timeline = rec.timeline + RunTimelineEvent(status.wire, now),
                metrics = (rec.metrics ?: RunMetrics()).copy(elapsedMs = (now - rec.startedAtMs).coerceAtLeast(0L), ownedProcesses = 0),
            )
        }
    }

    private fun update(change: (RunRecord) -> RunRecord) {
        if (record.status.isTerminal) return
        record = change(record)
        store.saveRun(record)
    }
}

val RunRecord.isTerminalConversation: Boolean get() = terminalSessionId != null
