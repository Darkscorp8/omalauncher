package dev.omalauncher.jobs

data class AgentControl(
    val stopCleanly: Boolean,
    val resumable: Boolean,
) {
    companion object {
        val NONE = AgentControl(stopCleanly = false, resumable = false)
    }
}

data class RunSnapshot(
    val status: RunStatus,
    val sessionId: String?,
    val resumedByRunId: String?,
    val runnerOwned: Boolean,
    val terminalWindowOpen: Boolean,
    val terminalRun: Boolean,
)

fun RunRecord.snapshot(
    runnerOwned: Boolean,
    terminalWindowOpen: Boolean,
): RunSnapshot =
    RunSnapshot(
        status = status,
        sessionId = sessionId,
        resumedByRunId = resumedByRunId,
        runnerOwned = runnerOwned,
        terminalWindowOpen = terminalWindowOpen,
        terminalRun = isTerminalConversation,
    )

enum class RunAction {
    ANSWER,
    PAUSE,
    CONTINUE,
    STOP,
    SEND_INSTRUCTION,
    RUN_AGAIN,
    PIN,
    DELETE,
    OPEN_CONTINUATION,
    OPEN_TERMINAL,
}

enum class RunUnavailable {
    NOT_RUNNING,
    NO_INSTRUCTION,
    NO_SESSION,
    AGENT_CANNOT_RESUME,
    ALREADY_CONTINUED,
    NOT_CONTROLLED_HERE,
}

data class RunActions(
    val available: List<RunAction>,
    val unavailable: Map<RunAction, RunUnavailable>,
)

fun runActions(
    run: RunSnapshot,
    control: AgentControl,
): RunActions {
    val available = ArrayList<RunAction>()
    val unavailable = LinkedHashMap<RunAction, RunUnavailable>()

    fun offer(
        action: RunAction,
        reason: RunUnavailable?,
    ) {
        if (reason == null) {
            available += action
        } else {
            unavailable[action] = reason
        }
    }

    when (run.status) {
        RunStatus.WAITING_FOR_USER -> {
            offer(RunAction.ANSWER, null)
            offer(RunAction.STOP, stopUnavailable(run))
        }
        RunStatus.QUEUED -> offer(RunAction.STOP, stopUnavailable(run))
        RunStatus.RUNNING -> {
            offer(RunAction.PAUSE, pauseUnavailable(run, control))
            offer(RunAction.STOP, stopUnavailable(run))
            offer(RunAction.SEND_INSTRUCTION, pauseUnavailable(run, control))
        }
        RunStatus.DONE,
        RunStatus.FAILED,
        RunStatus.CANCELLED,
        RunStatus.INTERRUPTED,
        RunStatus.PAUSED,
        RunStatus.SKIPPED,
        -> {
            offer(RunAction.CONTINUE, continueUnavailable(run, control))
            offer(RunAction.RUN_AGAIN, null)
            offer(RunAction.PIN, null)
            offer(RunAction.DELETE, null)
        }
    }
    if (run.resumedByRunId != null) available += RunAction.OPEN_CONTINUATION
    if (run.terminalWindowOpen) available += RunAction.OPEN_TERMINAL
    return RunActions(available, unavailable)
}

internal fun pauseUnavailable(
    run: RunSnapshot,
    control: AgentControl,
): RunUnavailable? =
    when {
        run.status != RunStatus.RUNNING -> RunUnavailable.NOT_RUNNING
        !run.runnerOwned -> RunUnavailable.NOT_CONTROLLED_HERE
        !control.stopCleanly || !control.resumable -> RunUnavailable.AGENT_CANNOT_RESUME
        run.sessionId == null -> RunUnavailable.NO_SESSION
        else -> null
    }

private fun continueUnavailable(
    run: RunSnapshot,
    control: AgentControl,
): RunUnavailable? =
    when {
        run.resumedByRunId != null -> RunUnavailable.ALREADY_CONTINUED
        !control.resumable -> RunUnavailable.AGENT_CANNOT_RESUME
        run.sessionId == null -> RunUnavailable.NO_SESSION
        else -> null
    }

private fun stopUnavailable(run: RunSnapshot): RunUnavailable? =
    if (run.runnerOwned || run.terminalRun) null else RunUnavailable.NOT_CONTROLLED_HERE
