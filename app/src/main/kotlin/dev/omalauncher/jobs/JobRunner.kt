package dev.omalauncher.jobs

import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.HeadlessKind
import dev.omalauncher.system.TaskAction
import dev.omalauncher.system.TaskCallbacks
import dev.omalauncher.system.TaskCenter
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskProgress
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class PendingApproval(
    val runId: String,
    val jobId: String,
    val request: ExecutorEvent.ApprovalRequest,
    val timeoutTask: ScheduledFuture<*>?,
)

data class JobRunnerStrings(
    val allowLabel: String,
    val alwaysAllowLabel: String,
    val denyLabel: String,
    val resumeLabel: String,
    val skippedLinuxStopped: String,
    val skippedDailyLimit: String,
    val skippedUnsupportedMode: (String, String) -> String,
    val approvalNeededDetail: (String) -> String,
    val interruptedSummary: String,
)

class JobRunner(
    private val store: JobStore,
    private val taskCenter: TaskCenter,
    private val linkExecutor: AgentExecutor,
    private val terminalExecutor: AgentExecutor,
    private val strings: JobRunnerStrings,
    private val agents: List<Agent> = AGENTS,
    private val defaultAgent: () -> String = { "claude" },
    private val linuxStopped: () -> Boolean = { false },
    private val onForegroundOwner: (String, Boolean) -> Unit = { _, _ -> },
    private val onOpenJob: (String, String?) -> Unit = { _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis,
    private val approvalTimeoutMs: Long = DEFAULT_APPROVAL_TIMEOUT_MS,
) {
    private val seq = AtomicInteger(0)
    private val timers: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { Thread(it, "job-approval-timeout").apply { isDaemon = true } }

    private val activeHandles = ConcurrentHashMap<String, AgentExecutorHandle>()
    private val activeRecords = ConcurrentHashMap<String, RunRecord>()
    private val activeSpecs = ConcurrentHashMap<String, JobSpec>()
    private val activeLogs = ConcurrentHashMap<String, ArrayDeque<String>>()
    private val pendingApprovals = ConcurrentHashMap<String, PendingApproval>()
    private val hadApproval = ConcurrentHashMap<String, Boolean>()

    fun resolveAgent(rawBin: String): Agent? {
        val bin = if (rawBin == JobSpec.DEFAULT_AGENT) defaultAgent().ifEmpty { "claude" } else rawBin
        return agents.firstOrNull { it.bin == bin }
    }

    fun canRunUnattended(
        agent: Agent,
        mode: JobMode,
    ): String? =
        when {
            mode == JobMode.READ_ONLY && !agent.capability.supportsReadOnly ->
                strings.skippedUnsupportedMode(agent.name, mode.wire)
            mode == JobMode.ASK && !agent.capability.supportsApprovals ->
                strings.skippedUnsupportedMode(agent.name, mode.wire)
            else -> null
        }

    fun startJob(
        spec: JobSpec,
        runLate: Boolean = false,
        resumeSessionId: String? = null,
        bypassApproval: Boolean = false,
    ): RunRecord? {
        val approved = if (bypassApproval) null else store.approvalFor(spec.id)
        if (!bypassApproval && approved == null) return null

        val agent = resolveAgent(approved?.agent ?: spec.agent)
        val effectiveMode = approved?.mode ?: spec.mode
        val revision = JobToml.digest(spec)
        val runId = "run-${clock()}-${seq.incrementAndGet()}"

        if (agent == null) {
            return recordSkipped(spec, spec.agent, effectiveMode, revision, runId, "unknown agent: ${spec.agent}", runLate)
        }
        if (linuxStopped()) {
            return recordSkipped(spec, agent.bin, effectiveMode, revision, runId, strings.skippedLinuxStopped, runLate)
        }
        if (!store.canRunToday()) {
            return recordSkipped(spec, agent.bin, effectiveMode, revision, runId, strings.skippedDailyLimit, runLate)
        }
        val modeError = canRunUnattended(agent, effectiveMode)
        if (modeError != null) {
            return recordSkipped(spec, agent.bin, effectiveMode, revision, runId, modeError, runLate)
        }

        store.recordDailyRun()
        val initial =
            RunRecord(
                runId = runId,
                jobId = spec.id,
                revision = revision,
                agent = agent.bin,
                mode = effectiveMode,
                status = RunStatus.RUNNING,
                startedAtMs = clock(),
                sessionId = resumeSessionId,
                runLate = runLate,
            )
        activeRecords[runId] = initial
        activeSpecs[runId] = spec
        activeLogs[runId] = ArrayDeque()
        store.saveRun(initial)
        onForegroundOwner(runId, true)

        val taskId = taskIdFor(runId)
        taskCenter.upsert(
            TaskRecord(
                id = taskId,
                kind = TaskKind.AGENT_RUN,
                title = spec.title,
                state = TaskState.RUNNING,
                progress = TaskProgress.Indeterminate,
                detail = agent.name,
                startedAtMs = initial.startedAtMs,
                requiresForegroundService = true,
                canCancel = true,
                runLate = runLate,
            ),
            callbacksFor(runId, spec.id),
        )

        val executor =
            when (agent.capability.headless) {
                HeadlessKind.LINK -> linkExecutor
                HeadlessKind.TERMINAL -> terminalExecutor
            }
        val handle =
            executor.start(spec, agent, effectiveMode, resumeSessionId) { event ->
                handleEvent(runId, agent, event)
            }
        activeHandles[runId] = handle
        return initial
    }

    fun resumeRun(
        jobId: String,
        runId: String,
    ): RunRecord? {
        val entry = store.find(jobId) ?: return null
        val prev = store.readRun(jobId, runId) ?: return null
        val sessionId = prev.sessionId ?: return null
        val agent = resolveAgent(prev.agent) ?: return null
        if (!agent.capability.supportsResume) return null
        return startJob(entry.spec, resumeSessionId = sessionId, bypassApproval = entry.approved)
    }

    fun cancelRun(runId: String) {
        pendingApprovals.remove(runId)?.timeoutTask?.cancel(false)
        activeHandles[runId]?.cancel()
    }

    fun answerPending(
        runId: String,
        allow: Boolean,
        always: Boolean = false,
        instead: String? = null,
    ): Boolean {
        val pending = pendingApprovals.remove(runId) ?: return false
        pending.timeoutTask?.cancel(false)
        val handle = activeHandles[runId] ?: return false
        val decision =
            when {
                allow && always -> "always"
                allow -> "allow"
                else -> "deny"
            }
        recordApprovalDecision(runId, pending.request.id, pending.request.summary, decision)
        handle.answerApproval(pending.request.id, allow, always, instead)
        restoreRunningTask(runId)
        return true
    }

    fun answerPendingQuestion(
        runId: String,
        answer: String?,
    ): Boolean {
        val pending = pendingApprovals.remove(runId) ?: return false
        pending.timeoutTask?.cancel(false)
        val handle = activeHandles[runId] ?: return false
        recordApprovalDecision(runId, pending.request.id, pending.request.summary, answer ?: "skip")
        handle.answerQuestion(pending.request.id, answer)
        restoreRunningTask(runId)
        return true
    }

    fun pendingApproval(runId: String): PendingApproval? = pendingApprovals[runId]

    fun markInterruptedOnStartup(): List<RunRecord> {
        val interrupted = store.markInterruptedOnStartup()
        for (rec in interrupted) {
            val entry = store.find(rec.jobId)
            val agent = resolveAgent(rec.agent)
            val canResume = entry?.approved == true && agent?.capability?.supportsResume == true && rec.sessionId != null
            val actions =
                if (canResume) {
                    listOf(TaskAction(id = ACTION_RESUME, label = strings.resumeLabel))
                } else {
                    emptyList()
                }
            taskCenter.upsert(
                TaskRecord(
                    id = taskIdFor(rec.runId),
                    kind = TaskKind.AGENT_RUN,
                    title = entry?.spec?.title ?: rec.jobId,
                    state = TaskState.INTERRUPTED,
                    detail = strings.interruptedSummary,
                    result = strings.interruptedSummary,
                    startedAtMs = rec.startedAtMs,
                    finishedAtMs = rec.finishedAtMs,
                    actions = actions,
                    canResume = canResume,
                ),
                TaskCallbacks(
                    onOpen = { onOpenJob(rec.jobId, rec.runId) },
                    onAction = { actionId ->
                        if (actionId == ACTION_RESUME) resumeRun(rec.jobId, rec.runId)
                    },
                    onRerun = if (canResume) ({ resumeRun(rec.jobId, rec.runId) }) else null,
                ),
            )
        }
        return interrupted
    }

    private fun handleEvent(
        runId: String,
        agent: Agent,
        event: ExecutorEvent,
    ) {
        val rec = activeRecords[runId] ?: return
        val spec = activeSpecs[runId] ?: return
        val taskId = taskIdFor(runId)
        when (event) {
            is ExecutorEvent.Session -> {
                val updated = rec.copy(sessionId = event.id)
                activeRecords[runId] = updated
                store.saveRun(updated)
            }
            is ExecutorEvent.Log -> appendLog(runId, rec.jobId, event.line)
            is ExecutorEvent.OutputText -> appendLog(runId, rec.jobId, event.text)
            is ExecutorEvent.Step -> {
                appendLog(runId, rec.jobId, event.summary)
                taskCenter.update(taskId) { it.copy(detail = event.summary, log = recentLog(runId)) }
            }
            is ExecutorEvent.ApprovalRequest -> {
                hadApproval[runId] = true
                appendLog(runId, rec.jobId, "approval requested: ${event.summary}")
                val timeoutFuture =
                    timers.schedule({
                        val expired = pendingApprovals.remove(runId) ?: return@schedule
                        recordApprovalDecision(runId, expired.request.id, expired.request.summary, "timeout-deny")
                        appendLog(runId, rec.jobId, "approval timed out -> denied")
                        if (expired.request.choices != null) {
                            activeHandles[runId]?.answerQuestion(expired.request.id, null)
                        } else {
                            activeHandles[runId]?.answerApproval(expired.request.id, allow = false)
                        }
                        restoreRunningTask(runId)
                    }, approvalTimeoutMs, TimeUnit.MILLISECONDS)
                pendingApprovals[runId] = PendingApproval(runId, rec.jobId, event, timeoutFuture)

                val fitsInline = event.detail.length <= MAX_INLINE_APPROVAL_CHARS
                val actions =
                    when {
                        !fitsInline -> emptyList()
                        event.choices != null ->
                            listOf(
                                TaskAction(
                                    id = ACTION_REPLY,
                                    label = strings.allowLabel,
                                    reply = true,
                                    choices = event.choices,
                                ),
                            )
                        else ->
                            listOf(
                                TaskAction(id = ACTION_ALLOW, label = strings.allowLabel),
                                TaskAction(id = ACTION_ALWAYS, label = strings.alwaysAllowLabel),
                                TaskAction(id = ACTION_DENY, label = strings.denyLabel),
                            )
                    }
                val detailText =
                    if (fitsInline && event.detail.isNotBlank()) {
                        "${event.summary}: ${event.detail}"
                    } else {
                        strings.approvalNeededDetail(event.summary)
                    }
                taskCenter.update(taskId) {
                    it.copy(
                        state = TaskState.WAITING_FOR_USER,
                        detail = detailText,
                        actions = actions,
                        log = recentLog(runId),
                    )
                }
            }
            is ExecutorEvent.Finished -> {
                pendingApprovals.remove(runId)?.timeoutTask?.cancel(false)
                activeHandles.remove(runId)
                onForegroundOwner(runId, false)
                val finalStatus =
                    when {
                        event.cancelled -> RunStatus.CANCELLED
                        event.error == null && event.exitCode == 0 -> RunStatus.DONE
                        else -> RunStatus.FAILED
                    }
                val finalRec =
                    activeRecords.remove(runId)?.copy(
                        status = finalStatus,
                        finishedAtMs = clock(),
                        exitCode = event.exitCode,
                        summary = event.summary ?: event.error,
                    ) ?: rec
                activeSpecs.remove(runId)
                val logLines = recentLog(runId)
                activeLogs.remove(runId)
                val askedInput = hadApproval.remove(runId) == true
                store.saveRun(finalRec)

                val taskState =
                    when (finalStatus) {
                        RunStatus.DONE -> TaskState.DONE
                        RunStatus.CANCELLED -> TaskState.CANCELLED
                        else -> TaskState.FAILED
                    }
                val canResume =
                    finalStatus == RunStatus.FAILED && agent.capability.supportsResume && finalRec.sessionId != null
                val shouldNotify =
                    when (spec.notify) {
                        NotifyPolicy.ALWAYS -> true
                        NotifyPolicy.ON_FAILURE -> finalStatus == RunStatus.FAILED
                        NotifyPolicy.ON_NEEDS_INPUT -> askedInput || finalStatus == RunStatus.FAILED
                    }
                if (shouldNotify) {
                    taskCenter.update(taskId) {
                        it.copy(
                            state = taskState,
                            progress = TaskProgress.None,
                            detail = finalRec.summary ?: event.error,
                            result = finalRec.summary ?: event.error,
                            log = logLines,
                            actions = if (canResume) listOf(TaskAction(ACTION_RESUME, strings.resumeLabel)) else emptyList(),
                            requiresForegroundService = false,
                            canCancel = false,
                            canResume = canResume,
                        )
                    }
                } else {
                    taskCenter.remove(taskId)
                }
            }
        }
    }

    private fun restoreRunningTask(runId: String) {
        val rec = activeRecords[runId] ?: return
        taskCenter.update(taskIdFor(runId)) {
            it.copy(
                state = TaskState.RUNNING,
                detail = rec.agent,
                actions = emptyList(),
                log = recentLog(runId),
            )
        }
    }

    private fun recordApprovalDecision(
        runId: String,
        id: String,
        summary: String,
        decision: String,
    ) {
        val current = activeRecords[runId] ?: return
        val updated =
            current.copy(
                approvals = current.approvals + RunApprovalEvent(id, summary, decision, clock()),
            )
        activeRecords[runId] = updated
        store.saveRun(updated)
    }

    private fun recordSkipped(
        spec: JobSpec,
        agentBin: String,
        mode: JobMode,
        revision: String,
        runId: String,
        reason: String,
        runLate: Boolean,
    ): RunRecord {
        val now = clock()
        val rec =
            RunRecord(
                runId = runId,
                jobId = spec.id,
                revision = revision,
                agent = agentBin,
                mode = mode,
                status = RunStatus.SKIPPED,
                startedAtMs = now,
                finishedAtMs = now,
                skipReason = reason,
                summary = reason,
                runLate = runLate,
            )
        store.saveRun(rec)
        if (spec.notify != NotifyPolicy.ON_NEEDS_INPUT) {
            taskCenter.upsert(
                TaskRecord(
                    id = taskIdFor(runId),
                    kind = TaskKind.AGENT_RUN,
                    title = spec.title,
                    state = TaskState.FAILED,
                    detail = reason,
                    result = reason,
                    startedAtMs = now,
                    finishedAtMs = now,
                    runLate = runLate,
                ),
                TaskCallbacks(onOpen = { onOpenJob(spec.id, runId) }),
            )
        }
        return rec
    }

    private fun callbacksFor(
        runId: String,
        jobId: String,
    ) = TaskCallbacks(
        onCancel = { cancelRun(runId) },
        onOpen = { onOpenJob(jobId, runId) },
        onAction = { actionId ->
            when (actionId) {
                ACTION_ALLOW -> answerPending(runId, allow = true, always = false)
                ACTION_ALWAYS -> answerPending(runId, allow = true, always = true)
                ACTION_DENY -> answerPending(runId, allow = false)
                ACTION_RESUME -> resumeRun(jobId, runId)
            }
        },
        onReply = { actionId, text ->
            if (actionId == ACTION_REPLY) answerPendingQuestion(runId, text)
        },
    )

    private fun appendLog(
        runId: String,
        jobId: String,
        line: String,
    ) {
        val trimmed = line.trimEnd()
        if (trimmed.isEmpty()) return
        store.appendRunLog(jobId, runId, trimmed)
        val buf = activeLogs[runId] ?: return
        synchronized(buf) {
            buf.addLast(trimmed)
            while (buf.size > MAX_TASK_LOG_LINES) buf.removeFirst()
        }
    }

    private fun recentLog(runId: String): List<String> {
        val buf = activeLogs[runId] ?: return emptyList()
        return synchronized(buf) { buf.toList() }
    }

    private fun taskIdFor(runId: String) = "agent-job:$runId"

    companion object {
        const val ACTION_ALLOW = "job-allow"
        const val ACTION_ALWAYS = "job-always"
        const val ACTION_DENY = "job-deny"
        const val ACTION_REPLY = "job-reply"
        const val ACTION_RESUME = "job-resume"
        const val MAX_INLINE_APPROVAL_CHARS = 280
        private const val MAX_TASK_LOG_LINES = 40
        private const val DEFAULT_APPROVAL_TIMEOUT_MS = 5 * 60 * 1000L
    }
}
