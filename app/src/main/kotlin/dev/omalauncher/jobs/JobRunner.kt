package dev.omalauncher.jobs

import dev.omalauncher.linux.AGENTS
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.GuestPriorityController
import dev.omalauncher.linux.HeadlessKind
import dev.omalauncher.linux.agentResumeTerminalCommand
import dev.omalauncher.linux.control
import dev.omalauncher.net.TrafficCategory
import dev.omalauncher.net.TrafficDecision
import dev.omalauncher.net.TrafficPolicyEngine
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.system.TaskAction
import dev.omalauncher.system.TaskCallbacks
import dev.omalauncher.system.TaskCenter
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskProgress
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.system.TaskState
import dev.omalauncher.voice.SubagentStopRefusal
import dev.omalauncher.voice.SubagentStopResult
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class PendingApproval(
    val runId: String,
    val jobId: String?,
    val request: ExecutorEvent.ApprovalRequest,
)

data class JobRunnerStrings(
    val allowLabel: String,
    val alwaysAllowLabel: String,
    val allowAllLabel: String,
    val denyLabel: String,
    val resumeLabel: String,
    val eventText: (RunTimelineEvent) -> String,
    val approvalNeededDetail: (String) -> String,
    val modeLabel: (JobMode) -> String,
    val interruptedSummary: String,
    val queuedDetail: String,
    val cancelledDetail: String,
    val resultText: (agentName: String, status: RunStatus, failure: RunFailure?) -> String,
)

sealed interface ResumeResult {
    data class Started(
        val record: RunRecord,
    ) : ResumeResult

    data class Refused(
        val reason: ResumeRefusal,
    ) : ResumeResult

    data object Opening : ResumeResult
}

enum class ResumeRefusal {
    RUN_GONE,
    STILL_ACTIVE,
    ALREADY_RESUMED,
    NO_SESSION,
    AGENT_UNAVAILABLE,
    RESUME_UNSUPPORTED,
    NOT_APPROVED,
    APPROVAL_CHANGED,
    TERMINAL_INSTRUCTION,
}

internal sealed interface ResumeCheck {
    data class Ready(
        val agent: Agent,
        val sessionId: String,
        val terminalCommand: String?,
    ) : ResumeCheck

    data class Refused(
        val reason: ResumeRefusal,
    ) : ResumeCheck
}

internal fun checkResume(
    run: RunRecord,
    agent: Agent?,
    instruction: String?,
): ResumeCheck {
    if (run.status.isActive) return ResumeCheck.Refused(ResumeRefusal.STILL_ACTIVE)
    if (run.resumedByRunId != null) return ResumeCheck.Refused(ResumeRefusal.ALREADY_RESUMED)
    val sessionId = run.sessionId ?: return ResumeCheck.Refused(ResumeRefusal.NO_SESSION)
    if (agent == null) return ResumeCheck.Refused(ResumeRefusal.AGENT_UNAVAILABLE)
    if (!agent.capability.control.resumable) return ResumeCheck.Refused(ResumeRefusal.RESUME_UNSUPPORTED)
    if (!run.isTerminalConversation) return ResumeCheck.Ready(agent, sessionId, terminalCommand = null)
    if (instruction != null) return ResumeCheck.Refused(ResumeRefusal.TERMINAL_INSTRUCTION)
    val command =
        agentResumeTerminalCommand(agent, sessionId, run.workdir)
            ?: return ResumeCheck.Refused(ResumeRefusal.RESUME_UNSUPPORTED)
    return ResumeCheck.Ready(agent, sessionId, terminalCommand = command)
}

class TerminalResume(
    val conversation: ConversationRun,
    val agent: Agent,
    val command: String,
    val name: String,
)

enum class ResumeSkip(
    val kind: String,
) {
    NO_PROJECT("resume-no-project"),
    NO_SESSION("resume-no-session"),
    AGENT_CANNOT_RESUME("resume-agent-cannot-resume"),
    SESSION_BUSY("resume-session-busy"),
}

private data class TaskResume(
    val sessionId: String?,
    val skip: ResumeSkip?,
)

sealed interface PauseResult {
    data object Paused : PauseResult

    data class Refused(
        val reason: RunUnavailable,
    ) : PauseResult
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult

    data class Refused(
        val reason: DeleteRefusal,
    ) : DeleteResult
}

enum class DeleteRefusal {
    RUN_GONE,
    STILL_ACTIVE,
    UNAPPLIED_CHANGES,
}

sealed interface RerunResult {
    data class Started(
        val record: RunRecord,
    ) : RerunResult

    data class Refused(
        val reason: RerunRefusal,
    ) : RerunResult
}

enum class RerunRefusal {
    JOB_GONE,
    RUN_GONE,
    NOT_APPROVED,
}

sealed interface StopSubagentResult {
    data object Stopped : StopSubagentResult

    data class Refused(
        val reason: StopSubagentRefusal,
    ) : StopSubagentResult
}

enum class StopSubagentRefusal {
    NOT_HELD_BY_RUNNER,
    UNKNOWN_SUBAGENT,
    NOT_WORKING,
    NOT_SUPPORTED,
}

private fun SubagentStopRefusal.toRunnerRefusal(): StopSubagentRefusal =
    when (this) {
        SubagentStopRefusal.UNKNOWN_SUBAGENT -> StopSubagentRefusal.UNKNOWN_SUBAGENT
        SubagentStopRefusal.NOT_WORKING -> StopSubagentRefusal.NOT_WORKING
        SubagentStopRefusal.NOT_SUPPORTED -> StopSubagentRefusal.NOT_SUPPORTED
    }

private class DeferredRun(
    val transferId: String,
    val item: QueuedRun,
)

private data class QueuedRun(
    val runId: String,
    val jobId: String?,
    val spec: JobSpec,
    val revision: String,
    val approvedRevision: String?,
    val freeApproval: ApprovedRevision?,
    val projectId: String?,
    val workdir: String?,
    val source: RunSource,
    val runLate: Boolean,
    val resumeSessionId: String?,
    val resumeSkip: ResumeSkip?,
    val resumedFromRunId: String?,
    val bypassApproval: Boolean,
    val stageChanges: Boolean,
    val attachments: List<RunAttachment>,
    val enqueuedAtMs: Long,
    val title: String?,
    val overrideTrafficOnce: Boolean = false,
    val instruction: String? = null,
)

private data class ActiveSlot(
    val exclusionKey: String?,
    val isWriter: Boolean,
    val guestStageDir: File?,
    val guestAttachDir: File?,
    val startedAtMs: Long,
    val queueWaitMs: Long,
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
    private val onOpenJob: (String?, String?) -> Unit = { _, _ -> },
    private val clock: () -> Long = System::currentTimeMillis,
    private val projectStore: ProjectStore? = null,
    private val resolveGuestFile: ((String) -> File?)? = null,
    private val onAuditDecision: ((String, String, String) -> Unit)? = null,
    private val trafficPolicy: TrafficPolicyEngine? = null,
    private val guestPriority: GuestPriorityController? = null,
    private val thermalSaving: () -> Boolean = { false },
    private val onProjectSession: ((AgentProject, String) -> Unit)? = null,
    private val openResumedTerminal: (TerminalResume) -> Unit = {},
    private val whenLinuxReady: (run: () -> Unit, dropped: () -> Unit) -> Unit = { run, _ -> run() },
) {
    private val seq = AtomicInteger(0)

    private val queueLock = Any()
    private val queuedRuns = ArrayList<QueuedRun>()
    private val deferredRuns = HashMap<String, DeferredRun>()
    private val openingResumes = ConcurrentHashMap.newKeySet<String>()
    private val activeSlots = ConcurrentHashMap<String, ActiveSlot>()
    private val activeHandles = ConcurrentHashMap<String, AgentExecutorHandle>()
    private val activeRecords = ConcurrentHashMap<String, RunRecord>()
    private val activeSpecs = ConcurrentHashMap<String, JobSpec>()
    private val activeLogs = ConcurrentHashMap<String, ArrayDeque<String>>()
    private val activeReasoning = ConcurrentHashMap<String, Reasoning>()
    private val pendingApprovals = ConcurrentHashMap<String, PendingApproval>()
    private val hadApproval = ConcurrentHashMap<String, Boolean>()
    private val pausing: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val pendingInstructions = ConcurrentHashMap<String, String>()

    init {
        guestPriority?.addListener { drainQueue() }
    }

    fun resolveAgent(
        rawBin: String,
        projectId: String? = null,
    ): Agent? {
        val bin =
            if (projectStore != null) {
                projectStore.resolveAgentFor(projectId, rawBin, defaultAgent())
            } else {
                if (rawBin == JobSpec.DEFAULT_AGENT) defaultAgent().ifEmpty { "claude" } else rawBin
            }
        return agents.firstOrNull { it.bin == bin }
    }

    fun canRunUnattended(
        agent: Agent,
        mode: JobMode,
    ): RunSkip? =
        when {
            mode == JobMode.READ_ONLY && !agent.capability.supportsReadOnly -> RunSkip.UNSUPPORTED_MODE
            mode == JobMode.ASK && !agent.capability.supportsApprovals -> RunSkip.UNSUPPORTED_MODE
            else -> null
        }

    fun queuedRunIds(): List<String> = synchronized(queueLock) { queuedRuns.map { it.runId } }

    fun startJob(
        spec: JobSpec,
        runLate: Boolean = false,
        resumeSessionId: String? = null,
        bypassApproval: Boolean = false,
        source: RunSource = RunSource.MANUAL,
        projectId: String? = spec.projectId,
        attachments: List<AttachmentSource> = emptyList(),
        stageChanges: Boolean = false,
        resumedFromRunId: String? = null,
        instruction: String? = null,
    ): RunRecord? {
        val approved = if (bypassApproval) null else store.approvalFor(spec.id)
        val revision = JobToml.digest(spec)
        if (!bypassApproval && (approved == null || approved.digest != revision)) return null

        if (source == RunSource.SCHEDULED) {
            existingScheduledActive(spec.id)?.let { return it }
        }

        return start(
            runId = newRunId(),
            jobId = spec.id,
            spec = spec,
            runTitle = spec.title,
            approved = approved,
            runLate = runLate,
            resumeSessionId = resumeSessionId,
            bypassApproval = bypassApproval,
            source = source,
            projectId = projectId,
            attachments = attachments,
            stageChanges = stageChanges,
            resumedFromRunId = resumedFromRunId,
            instruction = instruction,
        )
    }

    fun startRun(
        source: RunSource,
        agent: String,
        projectId: String?,
        prompt: String,
        mode: JobMode,
        sessionId: String? = null,
        stageChanges: Boolean = false,
        resumedFromRunId: String? = null,
        attachments: List<AttachmentSource> = emptyList(),
        title: String? = null,
        instruction: String? = null,
    ): RunRecord {
        val runId = newRunId()
        val bin = resolveAgent(agent, projectId)?.bin ?: agent
        val spec = taskLessSpec(runId, bin, prompt, projectId, mode, title)
        val approval = ApprovedRevision(JobToml.digest(spec), bin, mode, clock(), spec)
        return start(
            runId = runId,
            jobId = null,
            spec = spec,
            runTitle = title,
            approved = approval,
            runLate = false,
            resumeSessionId = sessionId,
            bypassApproval = false,
            source = source,
            projectId = projectId,
            attachments = attachments,
            stageChanges = stageChanges,
            resumedFromRunId = resumedFromRunId,
            instruction = instruction,
        )
    }

    fun openConversation(
        source: RunSource,
        agentBin: String,
        projectId: String?,
        workdir: String?,
        prompt: String,
        mode: JobMode,
        sessionId: String?,
        resumedFromRunId: String? = null,
        title: String? = null,
    ): ConversationRun {
        val runId = newRunId()
        val spec = taskLessSpec(runId, agentBin, prompt, projectId, mode, title = null)
        val now = clock()
        val record =
            RunRecord(
                runId = runId,
                jobId = null,
                title = title,
                revision = JobToml.digest(spec),
                agent = agentBin,
                mode = mode,
                status = RunStatus.RUNNING,
                startedAtMs = now,
                sessionId = sessionId,
                projectId = projectId,
                workdir = workdir,
                source = source,
                prompt = prompt,
                resumedFromRunId = resumedFromRunId,
                timeline = listOf(RunTimelineEvent("dispatched", now)),
            )
        store.saveRun(record)
        return ConversationRun(store, clock, record)
    }

    private fun taskLessSpec(
        runId: String,
        agentBin: String,
        prompt: String,
        projectId: String?,
        mode: JobMode,
        title: String?,
    ): JobSpec =
        JobSpec(
            id = runId,
            title = title ?: JobSpec.titleFromPrompt(prompt),
            agent = agentBin,
            prompt = prompt,
            projectId = projectId,
            mode = mode,
        ).normalized()

    private fun start(
        runId: String,
        jobId: String?,
        spec: JobSpec,
        approved: ApprovedRevision?,
        runLate: Boolean,
        resumeSessionId: String?,
        bypassApproval: Boolean,
        source: RunSource,
        projectId: String?,
        attachments: List<AttachmentSource>,
        stageChanges: Boolean,
        resumedFromRunId: String?,
        instruction: String?,
        runTitle: String?,
    ): RunRecord {
        val revision = JobToml.digest(spec)
        val effectiveProjectId = projectId ?: spec.projectId
        val agent = resolveAgent(approved?.agent ?: spec.agent, effectiveProjectId)
        val effectiveMode = approved?.mode ?: spec.mode

        val validatedProject =
            if (effectiveProjectId != null && projectStore != null) {
                projectStore.validateForLaunch(effectiveProjectId).getOrElse { err ->
                    return recordSkipped(
                        jobId = jobId,
                        spec = spec,
                        agentBin = agent?.bin ?: spec.agent,
                        mode = effectiveMode,
                        revision = revision,
                        runId = runId,
                        skip = RunSkip.PROJECT,
                        runLate = runLate,
                        title = runTitle,
                        projectId = effectiveProjectId,
                        source = source,
                        args = projectSkipArgs(err),
                    )
                }
            } else {
                null
            }
        val effectiveWorkdir = validatedProject?.workdir ?: spec.workdir

        if (agent == null) {
            return recordSkipped(
                jobId = jobId,
                spec = spec,
                agentBin = spec.agent,
                mode = effectiveMode,
                revision = revision,
                runId = runId,
                skip = RunSkip.UNKNOWN_AGENT,
                runLate = runLate,
                title = runTitle,
                projectId = effectiveProjectId,
                source = source,
                args = listOf(spec.agent),
            )
        }
        val modeError = canRunUnattended(agent, effectiveMode)
        if (modeError != null) {
            return recordSkipped(
                jobId = jobId,
                spec = spec,
                agentBin = agent.bin,
                mode = effectiveMode,
                revision = revision,
                runId = runId,
                skip = modeError,
                runLate = runLate,
                title = runTitle,
                projectId = effectiveProjectId,
                source = source,
                args = listOf(agent.name, effectiveMode.wire),
            )
        }

        val runDir = store.runDir(jobId, runId)
        val stagedAttachments =
            RunAttachments.stage(runDir, attachments).getOrElse { err ->
                return recordSkipped(
                    jobId = jobId,
                    spec = spec,
                    agentBin = agent.bin,
                    mode = effectiveMode,
                    revision = revision,
                    runId = runId,
                    skip = RunSkip.ATTACHMENTS_FAILED,
                    runLate = runLate,
                    title = runTitle,
                    projectId = effectiveProjectId,
                    source = source,
                )
            }

        val resume = resumeSessionId?.let { TaskResume(it, null) } ?: taskResume(spec, effectiveProjectId, agent)
        val now = clock()
        val item =
            QueuedRun(
                runId = runId,
                jobId = jobId,
                spec = spec.copy(workdir = effectiveWorkdir, projectId = effectiveProjectId),
                revision = revision,
                approvedRevision = approved?.digest,
                freeApproval = if (jobId == null) approved else null,
                projectId = effectiveProjectId,
                workdir = effectiveWorkdir,
                source = source,
                runLate = runLate,
                resumeSessionId = resume.sessionId,
                resumeSkip = resume.skip,
                resumedFromRunId = resumedFromRunId,
                bypassApproval = bypassApproval,
                stageChanges = stageChanges,
                attachments = stagedAttachments,
                enqueuedAtMs = now,
                title = runTitle,
                instruction = instruction,
            )

        val shouldQueue =
            synchronized(queueLock) {
                !canDispatchLocked(item, effectiveMode)
            }
        if (shouldQueue) {
            val queued =
                RunRecord(
                    runId = runId,
                    jobId = jobId,
                    revision = revision,
                    agent = agent.bin,
                    mode = effectiveMode,
                    status = RunStatus.QUEUED,
                    startedAtMs = now,
                    sessionId = resume.sessionId,
                    runLate = runLate,
                    projectId = effectiveProjectId,
                    workdir = effectiveWorkdir,
                    source = source,
                    prompt = spec.prompt,
                    queuedAtMs = now,
                    title = item.title,
                    resumedFromRunId = resumedFromRunId,
                    timeline = instructionTimeline(instruction, now) + RunTimelineEvent("queued", now),
                    attachments = stagedAttachments,
                )
            synchronized(queueLock) {
                queuedRuns += item
            }
            store.saveRun(queued)
            taskCenter.upsert(
                TaskRecord(
                    id = taskIdFor(runId),
                    kind = TaskKind.AGENT_RUN,
                    title = redactedTitle(spec, validatedProject),
                    state = TaskState.QUEUED,
                    progress = TaskProgress.Indeterminate,
                    detail = strings.queuedDetail,
                    startedAtMs = now,
                    canCancel = true,
                    runLate = runLate,
                ),
                callbacksFor(runId, jobId),
            )
            return queued
        }

        return dispatchRun(item, agent, effectiveMode, revision)
    }

    fun resumeRun(
        jobId: String?,
        runId: String,
        instruction: String? = null,
    ): ResumeResult {
        val prev = store.readRun(jobId, runId) ?: return ResumeResult.Refused(ResumeRefusal.RUN_GONE)
        val next = instruction?.trim()?.ifEmpty { null }
        val ready =
            when (val check = checkResume(prev, resolveAgent(prev.agent, prev.projectId), next)) {
                is ResumeCheck.Refused -> return ResumeResult.Refused(check.reason)
                is ResumeCheck.Ready -> check
            }
        ready.terminalCommand?.let { command ->
            return resumeInTerminal(prev, ready.agent, ready.sessionId, command)
        }
        val agent = ready.agent
        val sessionId = ready.sessionId
        if (jobId == null) {
            val resumed =
                startRun(
                    source = prev.source,
                    agent = agent.bin,
                    projectId = prev.projectId,
                    prompt = prev.prompt.orEmpty(),
                    mode = prev.mode,
                    sessionId = sessionId,
                    resumedFromRunId = runId,
                    instruction = next,
                    stageChanges = prev.stagingStatus.staged,
                    title = prev.title,
                )
            if (resumed.status != RunStatus.SKIPPED) {
                store.markResumedBy(null, runId, resumed.runId)
            }
            return ResumeResult.Started(resumed)
        }
        val approval = store.approvalRecord(jobId) ?: return ResumeResult.Refused(ResumeRefusal.NOT_APPROVED)
        if (approval.agent != agent.bin || approval.mode != prev.mode) return ResumeResult.Refused(ResumeRefusal.APPROVAL_CHANGED)
        val approved =
            approval.spec ?: store.find(jobId)?.takeIf { it.approved }?.spec
                ?: return ResumeResult.Refused(ResumeRefusal.NOT_APPROVED)
        val projectId = prev.projectId ?: approved.projectId
        val started =
            startJob(
                spec = approved.copy(agent = agent.bin, mode = prev.mode, projectId = projectId),
                resumeSessionId = sessionId,
                bypassApproval = true,
                source = RunSource.MANUAL,
                projectId = projectId,
                resumedFromRunId = runId,
                instruction = next,
                stageChanges = prev.stagingStatus.staged,
            ) ?: return ResumeResult.Refused(ResumeRefusal.NOT_APPROVED)
        if (started.status != RunStatus.SKIPPED) {
            store.markResumedBy(jobId, runId, started.runId)
        }
        return ResumeResult.Started(started)
    }

    private fun resumeInTerminal(
        prev: RunRecord,
        agent: Agent,
        sessionId: String,
        command: String,
    ): ResumeResult {
        val name = prev.projectId?.let { projectStore?.find(it)?.name } ?: agent.name
        if (!openingResumes.add(prev.runId)) return ResumeResult.Opening
        var started: RunRecord? = null
        whenLinuxReady({
            openingResumes.remove(prev.runId)
            val conversation =
                openConversation(
                    source = prev.source,
                    agentBin = agent.bin,
                    projectId = prev.projectId,
                    workdir = prev.workdir,
                    prompt = prev.prompt.orEmpty(),
                    mode = prev.mode,
                    sessionId = sessionId,
                    resumedFromRunId = prev.runId,
                    title = prev.title,
                )
            openResumedTerminal(TerminalResume(conversation, agent, command, name))
            store.markResumedBy(null, prev.runId, conversation.runId)
            started = conversation.snapshot()
        }, { openingResumes.remove(prev.runId) })
        return started?.let { ResumeResult.Started(it) } ?: ResumeResult.Opening
    }

    fun pauseRun(runId: String): PauseResult = requestPause(runId, instruction = null)

    fun sendInstruction(
        runId: String,
        instruction: String,
    ): PauseResult {
        val text = instruction.trim().ifEmpty { return PauseResult.Refused(RunUnavailable.NO_INSTRUCTION) }
        return requestPause(runId, text)
    }

    private fun requestPause(
        runId: String,
        instruction: String?,
    ): PauseResult {
        synchronized(queueLock) {
            val rec = activeRecords[runId] ?: return PauseResult.Refused(RunUnavailable.NOT_RUNNING)
            pauseUnavailable(snapshotOf(rec, terminalWindowOpen = false), controlOf(rec))?.let {
                return PauseResult.Refused(it)
            }
            instruction?.let { text -> pendingInstructions.merge(runId, text) { earlier, later -> "$earlier\n\n$later" } }
            pausing += runId
        }
        activeHandles[runId]?.cancel()
        return PauseResult.Paused
    }

    fun deleteRun(
        jobId: String?,
        runId: String,
    ): DeleteResult {
        val rec = store.readRun(jobId, runId) ?: return DeleteResult.Refused(DeleteRefusal.RUN_GONE)
        if (rec.status.isActive) return DeleteResult.Refused(DeleteRefusal.STILL_ACTIVE)
        if (rec.stagingStatus == RunStagingStatus.STAGED || rec.stagingStatus == RunStagingStatus.CONFLICT) {
            return DeleteResult.Refused(DeleteRefusal.UNAPPLIED_CHANGES)
        }
        store.deleteRun(jobId, runId)
        taskCenter.remove(taskIdFor(runId))
        return DeleteResult.Deleted
    }

    fun isRunnerOwned(runId: String): Boolean =
        activeHandles.containsKey(runId) || synchronized(queueLock) { queuedRuns.any { it.runId == runId } || runId in deferredRuns }

    fun actionsFor(
        run: RunRecord,
        terminalWindowOpen: Boolean,
    ): RunActions = runActions(snapshotOf(run, terminalWindowOpen), controlOf(run))

    private fun snapshotOf(
        run: RunRecord,
        terminalWindowOpen: Boolean,
    ): RunSnapshot = run.snapshot(runnerOwned = isRunnerOwned(run.runId), terminalWindowOpen = terminalWindowOpen)

    private fun controlOf(run: RunRecord): AgentControl = resolveAgent(run.agent, run.projectId)?.capability?.control ?: AgentControl.NONE

    fun rerunWith(
        jobId: String?,
        runId: String,
        agentOverride: String? = null,
        modeOverride: JobMode? = null,
        projectIdOverride: String? = null,
        promptOverride: String? = null,
    ): RerunResult {
        if (jobId == null) {
            val prev = store.readRun(null, runId) ?: return RerunResult.Refused(RerunRefusal.RUN_GONE)
            val rerun =
                startRun(
                    source = RunSource.MANUAL,
                    agent = agentOverride ?: prev.agent,
                    projectId = projectIdOverride ?: prev.projectId,
                    prompt = promptOverride?.trim()?.ifEmpty { null } ?: prev.prompt.orEmpty(),
                    mode = modeOverride ?: prev.mode,
                    stageChanges = prev.stagingStatus.staged,
                    title = prev.title,
                )
            return RerunResult.Started(rerun)
        }
        store.find(jobId) ?: return RerunResult.Refused(RerunRefusal.JOB_GONE)
        val approved = store.approvalRecord(jobId)?.spec?.normalized() ?: return RerunResult.Refused(RerunRefusal.NOT_APPROVED)
        val prev = store.readRun(jobId, runId) ?: return RerunResult.Refused(RerunRefusal.RUN_GONE)
        val edited =
            approved
                .copy(
                    agent = agentOverride ?: approved.agent,
                    mode = modeOverride ?: approved.mode,
                    projectId = projectIdOverride ?: approved.projectId,
                    prompt = promptOverride?.trim()?.ifEmpty { null } ?: approved.prompt,
                ).normalized()
        if (edited != approved) {
            val resolvedAgent = resolveAgent(edited.agent, edited.projectId)?.bin ?: edited.agent
            store.saveFromUi(edited, resolvedAgent, edited.mode)
        }
        val started =
            startJob(
                spec = edited,
                source = RunSource.MANUAL,
                projectId = edited.projectId,
                bypassApproval = true,
                stageChanges = prev.stagingStatus.staged,
            ) ?: return RerunResult.Refused(RerunRefusal.NOT_APPROVED)
        return RerunResult.Started(started)
    }

    fun applyStagedRun(
        jobId: String?,
        runId: String,
    ): ApplyStagingResult {
        val rec = store.readRun(jobId, runId) ?: return ApplyStagingResult.Failed("run not found")
        if (!rec.status.isTerminal) return ApplyStagingResult.Failed("run is still active")
        if (rec.stagingStatus != RunStagingStatus.STAGED && rec.stagingStatus != RunStagingStatus.CONFLICT) {
            return ApplyStagingResult.Failed("no staged changes")
        }
        val workdir = rec.workdir ?: return ApplyStagingResult.Failed("no workspace directory")
        val result = ChangeStaging.apply(store.runDir(jobId, runId), hostWorkdir(workdir))
        val now = clock()
        when (result) {
            is ApplyStagingResult.Applied -> {
                store.saveRun(
                    rec.copy(
                        stagingStatus = RunStagingStatus.APPLIED,
                        timeline = rec.timeline + RunTimelineEvent("staging-applied", now, listOf(result.fileCount.toString())),
                    ),
                )
                onAuditDecision?.invoke("staging_apply", "allow", "applied ${result.fileCount} file(s) for $runId")
            }
            is ApplyStagingResult.Conflict -> {
                store.saveRun(
                    rec.copy(
                        stagingStatus = RunStagingStatus.CONFLICT,
                        timeline = rec.timeline + RunTimelineEvent("staging-conflict", now, result.paths),
                    ),
                )
                onAuditDecision?.invoke("staging_apply", "deny", "conflict on ${result.paths.size} file(s) for $runId")
            }
            is ApplyStagingResult.Failed -> {
                onAuditDecision?.invoke("staging_apply", "deny", result.reason)
            }
        }
        return result
    }

    fun discardStagedRun(
        jobId: String?,
        runId: String,
    ): Boolean {
        val rec = store.readRun(jobId, runId) ?: return false
        if (!rec.status.isTerminal) return false
        ChangeStaging.discard(store.runDir(jobId, runId))
        val now = clock()
        store.saveRun(
            rec.copy(
                stagingStatus = RunStagingStatus.DISCARDED,
                timeline = rec.timeline + RunTimelineEvent("staging-discarded", now),
            ),
        )
        onAuditDecision?.invoke("staging_discard", "allow", "discarded staged changes for $runId")
        return true
    }

    fun cancelRun(runId: String) {
        synchronized(queueLock) {
            pausing.remove(runId)
            pendingInstructions.remove(runId)
        }
        val deferred = synchronized(queueLock) { deferredRuns.remove(runId) }
        deferred?.let { trafficPolicy?.deferredQueue?.cancel(it.transferId) }
        val cancelledQueued =
            deferred?.item ?: synchronized(queueLock) {
                val idx = queuedRuns.indexOfFirst { it.runId == runId }
                if (idx >= 0) queuedRuns.removeAt(idx) else null
            }
        if (cancelledQueued != null) {
            val now = clock()
            val prev = store.readRun(cancelledQueued.jobId, runId)
            val updated =
                (prev ?: RunRecord(
                    runId = runId,
                    jobId = cancelledQueued.jobId,
                    title = cancelledQueued.title,
                    revision = JobToml.digest(cancelledQueued.spec),
                    agent = cancelledQueued.spec.agent,
                    mode = cancelledQueued.spec.mode,
                    status = RunStatus.CANCELLED,
                    startedAtMs = now,
                )).copy(
                    status = RunStatus.CANCELLED,
                    finishedAtMs = now,
                    timeline = (prev?.timeline ?: emptyList()) + RunTimelineEvent("cancelled-queued", now),
                )
            store.saveRun(updated)
            taskCenter.update(taskIdFor(runId)) {
                it.copy(
                    state = TaskState.CANCELLED,
                    progress = TaskProgress.None,
                    detail = strings.cancelledDetail,
                    result = strings.cancelledDetail,
                    canCancel = false,
                )
            }
            return
        }
        pendingApprovals.remove(runId)
        activeHandles[runId]?.cancel()
    }

    fun canStopSubagent(
        runId: String,
        nodeId: String,
    ): Boolean = activeHandles[runId]?.canStopSubagent(nodeId) == true

    fun stopSubagent(
        runId: String,
        nodeId: String,
    ): StopSubagentResult {
        val handle = activeHandles[runId] ?: return StopSubagentResult.Refused(StopSubagentRefusal.NOT_HELD_BY_RUNNER)
        return when (val result = handle.stopSubagent(nodeId)) {
            SubagentStopResult.Stopped -> StopSubagentResult.Stopped
            is SubagentStopResult.Refused -> StopSubagentResult.Refused(result.reason.toRunnerRefusal())
        }
    }

    fun answerPending(
        runId: String,
        allow: Boolean,
        always: Boolean = false,
        instead: String? = null,
        session: Boolean = false,
    ): Boolean {
        val pending = pendingApprovals.remove(runId) ?: return false
        val handle = activeHandles[runId] ?: return false
        val decision =
            when {
                allow && session -> "session"
                allow && always -> "always"
                allow -> "allow"
                else -> "deny"
            }
        recordApprovalDecision(runId, pending.request.id, pending.request.summary, decision, "approval-$decision", emptyList())
        if (allow && session) handle.allowAllInSession()
        handle.answerApproval(pending.request.id, allow, always, instead)
        restoreRunningTask(runId)
        return true
    }

    fun answerPendingQuestion(
        runId: String,
        answer: String?,
    ): Boolean {
        val pending = pendingApprovals.remove(runId) ?: return false
        val handle = activeHandles[runId] ?: return false
        if (answer == null) {
            recordApprovalDecision(runId, pending.request.id, pending.request.summary, "skip", "approval-skip", emptyList())
        } else {
            recordApprovalDecision(runId, pending.request.id, pending.request.summary, answer, "approval-answer", listOf(answer))
        }
        handle.answerQuestion(pending.request.id, answer)
        restoreRunningTask(runId)
        return true
    }

    fun pendingApproval(runId: String): PendingApproval? = pendingApprovals[runId]

    fun markInterruptedOnStartup(): List<RunRecord> = store.markInterruptedOnStartup().also(::publishInterrupted)

    internal fun publishInterrupted(interrupted: List<RunRecord>) {
        for (rec in interrupted) {
            val entry = rec.jobId?.let { store.find(it) }
            val agent = resolveAgent(rec.agent, rec.projectId)
            val canResume =
                (rec.jobId == null || entry?.approved == true) &&
                    checkResume(rec, agent, instruction = null) is ResumeCheck.Ready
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
                    title = entry?.spec?.title ?: rec.jobId ?: JobSpec.titleFromPrompt(rec.prompt.orEmpty()).ifEmpty { rec.runId },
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
    }

    private fun sendAfterStop(
        stopped: RunRecord,
        instruction: String,
    ) {
        val refused = resumeRun(stopped.jobId, stopped.runId, instruction) as? ResumeResult.Refused ?: return
        store.saveRun(
            stopped.copy(
                timeline = stopped.timeline + RunTimelineEvent("instruction-not-sent", clock(), listOf(refused.reason.name)),
            ),
        )
    }

    private fun taskResume(
        spec: JobSpec,
        projectId: String?,
        agent: Agent,
    ): TaskResume {
        if (!spec.resume) return TaskResume(sessionId = null, skip = null)
        if (projectId == null) return TaskResume(sessionId = null, skip = ResumeSkip.NO_PROJECT)
        if (!agent.capability.control.resumable) return TaskResume(sessionId = null, skip = ResumeSkip.AGENT_CANNOT_RESUME)
        val session = projectStore?.latestSession(projectId, agent.bin, store)
        if (session == null) return TaskResume(sessionId = null, skip = ResumeSkip.NO_SESSION)
        if (store.listAllRuns(projectId).any { it.sessionId == session && it.status.isActive }) return TaskResume(sessionId = null, skip = ResumeSkip.SESSION_BUSY)
        return TaskResume(sessionId = session, skip = null)
    }

    private fun instructionTimeline(
        instruction: String?,
        atMs: Long,
    ): List<RunTimelineEvent> = listOfNotNull(instruction?.let { RunTimelineEvent("instruction", atMs, listOf(it)) })

    private fun newRunId(): String = "run-${clock()}-${seq.incrementAndGet()}"

    private fun hostWorkdir(workdir: String): File = resolveGuestFile?.invoke(workdir) ?: File(workdir)

    private fun approvalOf(item: QueuedRun): ApprovedRevision? =
        when {
            item.jobId == null -> item.freeApproval
            item.bypassApproval -> null
            else -> store.approvalFor(item.jobId)
        }

    private fun existingScheduledActive(jobId: String): RunRecord? {
        activeRecords.values.firstOrNull { it.jobId == jobId && it.source == RunSource.SCHEDULED && it.status.isActive }?.let {
            return it
        }
        val queuedId =
            synchronized(queueLock) {
                queuedRuns.firstOrNull { it.jobId == jobId && it.source == RunSource.SCHEDULED }?.runId
            } ?: return null
        return store.readRun(jobId, queuedId)
    }

    private fun canDispatchLocked(
        item: QueuedRun,
        mode: JobMode,
    ): Boolean {
        val configuredMax = store.settings().maxConcurrentRuns
        val maxConcurrent = guestPriority?.effectiveJobConcurrency(configuredMax, thermalSaving()) ?: configuredMax
        if (activeSlots.size >= maxConcurrent) return false
        val isWriter = mode != JobMode.READ_ONLY
        val key = item.projectId ?: item.workdir
        if (isWriter && key != null) {
            val busy = activeSlots.values.any { it.isWriter && it.exclusionKey == key }
            if (busy) return false
        }
        return true
    }

    private fun drainQueue() {
        while (true) {
            val next =
                synchronized(queueLock) {
                    val idx =
                        queuedRuns.indexOfFirst { item ->
                            val approved = approvalOf(item)
                            val approvalChanged = !item.bypassApproval && (approved == null || approved.digest != item.approvedRevision || approved.digest != item.revision)
                            val mode = if (approvalChanged) item.spec.mode else (approved?.mode ?: item.spec.mode)
                            approvalChanged || canDispatchLocked(item, mode)
                        }
                    if (idx < 0) null else queuedRuns.removeAt(idx)
                } ?: break

            val approved = approvalOf(next)
            if (!next.bypassApproval && (approved == null || approved.digest != next.approvedRevision || approved.digest != next.revision)) {
                recordSkipped(
                    jobId = next.jobId,
                    spec = next.spec,
                    agentBin = next.spec.agent,
                    mode = next.spec.mode,
                    revision = next.revision,
                    runId = next.runId,
                    skip = RunSkip.APPROVAL,
                    runLate = next.runLate,
                    title = next.title,
                    projectId = next.projectId,
                    source = next.source,
                )
                continue
            }
            val agent = resolveAgent(approved?.agent ?: next.spec.agent, next.projectId)
            val mode = approved?.mode ?: next.spec.mode
            val revision = next.revision
            if (agent == null) {
                recordSkipped(next.jobId, next.spec, next.spec.agent, mode, revision, next.runId, RunSkip.UNKNOWN_AGENT, next.runLate, next.title, next.projectId, next.source, listOf(next.spec.agent))
                continue
            }
            if (next.projectId != null && projectStore != null) {
                val valid = projectStore.validateForLaunch(next.projectId)
                val err = valid.exceptionOrNull()
                if (err != null) {
                    recordSkipped(next.jobId, next.spec, agent.bin, mode, revision, next.runId, RunSkip.PROJECT, next.runLate, next.title, next.projectId, next.source, projectSkipArgs(err))
                    continue
                }
            }
            val modeErr = canRunUnattended(agent, mode)
            if (modeErr != null) {
                recordSkipped(next.jobId, next.spec, agent.bin, mode, revision, next.runId, modeErr, next.runLate, next.title, next.projectId, next.source, listOf(agent.name, mode.wire))
                continue
            }
            dispatchRun(next, agent, mode, revision)
        }
    }

    private fun dispatchRun(
        item: QueuedRun,
        agent: Agent,
        effectiveMode: JobMode,
        revision: String,
    ): RunRecord {
        val runId = item.runId
        val spec = item.spec
        if (linuxStopped()) {
            return recordSkipped(item.jobId, spec, agent.bin, effectiveMode, revision, runId, RunSkip.LINUX_STOPPED, item.runLate, item.title, item.projectId, item.source)
        }
        if (!store.canRunToday()) {
            return recordSkipped(item.jobId, spec, agent.bin, effectiveMode, revision, runId, RunSkip.DAILY_LIMIT, item.runLate, item.title, item.projectId, item.source)
        }
        if (trafficPolicy != null && !item.overrideTrafficOnce) {
            val decision = trafficPolicy.evaluate(TrafficCategory.AGENTS)
            if (decision is TrafficDecision.Deferred) {
                val transferId = "agent:${spec.id}:$runId"
                synchronized(queueLock) { deferredRuns[runId] = DeferredRun(transferId, item) }
                val enqueued =
                    trafficPolicy.deferredQueue.enqueue(
                        id = transferId,
                        category = TrafficCategory.AGENTS,
                        label = spec.title.ifBlank { spec.id },
                        sourceKey = null,
                        decision = decision,
                        isWrite = false,
                        onRun = { overrideOnce ->
                            val waiting =
                                synchronized(queueLock) {
                                    (deferredRuns.remove(runId) != null).also { if (it) queuedRuns.add(item.copy(overrideTrafficOnce = overrideOnce)) }
                                }
                            if (waiting) drainQueue()
                        },
                        onCancel = {
                            if (synchronized(queueLock) { deferredRuns.remove(runId) } == null) return@enqueue
                            recordSkipped(
                                item.jobId,
                                spec,
                                agent.bin,
                                effectiveMode,
                                revision,
                                runId,
                                RunSkip.DEFERRED,
                                item.runLate,
                                item.title,
                                item.projectId,
                                item.source,
                                listOf(decision.reason.wire),
                            )
                        },
                    )
                if (enqueued) {
                    val rec =
                        RunRecord(
                            runId = runId,
                            jobId = item.jobId,
                            revision = revision,
                            agent = agent.bin,
                            mode = effectiveMode,
                            status = RunStatus.QUEUED,
                            startedAtMs = clock(),
                            runLate = item.runLate,
                            projectId = item.projectId,
                            source = item.source,
                            title = item.title,
                            timeline = listOf(RunTimelineEvent("deferred", clock(), listOf(decision.reason.wire))),
                        )
                    store.saveRun(rec)
                    return rec
                }
                synchronized(queueLock) { deferredRuns.remove(runId) }
            }
        }

        store.recordDailyRun()
        val now = clock()
        val queueWaitMs = (now - item.enqueuedAtMs).coerceAtLeast(0L)
        val runDir = store.runDir(item.jobId, runId)

        var guestStageDir: File? = null
        var execWorkdir = item.workdir
        val stagingStatus =
            if (item.stageChanges && item.workdir != null && agent.capability.headless == HeadlessKind.LINK && effectiveMode != JobMode.READ_ONLY) {
                val guestStageGuestPath = "/tmp/omalauncher-stage/$runId"
                val guestCopy = resolveGuestFile?.invoke(guestStageGuestPath)
                val staged = ChangeStaging.stageWorkspace(runDir, hostWorkdir(item.workdir), guestCopy)
                if (staged.isSuccess) {
                    guestStageDir = guestCopy
                    execWorkdir = if (guestCopy != null) guestStageGuestPath else staged.getOrThrow().absolutePath
                    RunStagingStatus.STAGED
                } else {
                    return recordSkipped(item.jobId, spec, agent.bin, effectiveMode, revision, runId, RunSkip.STAGING_FAILED, item.runLate, item.title, item.projectId, item.source)
                }
            } else if (effectiveMode != JobMode.READ_ONLY && item.workdir != null) {
                RunStagingStatus.DIRECT_WRITE
            } else {
                RunStagingStatus.NONE
            }

        var guestAttachDir: File? = null
        val effectiveAttachments =
            if (item.attachments.isNotEmpty() && resolveGuestFile != null) {
                val guestBase = "/tmp/omalauncher-attach/$runId"
                val hostBase = resolveGuestFile.invoke(guestBase)
                if (hostBase != null) {
                    hostBase.mkdirs()
                    guestAttachDir = hostBase
                    item.attachments.mapNotNull { att ->
                        val src = File(att.stagedPath)
                        val dst = File(hostBase, src.name)
                        runCatching { src.copyTo(dst, overwrite = true) }.getOrNull()?.let {
                            att.copy(stagedPath = "$guestBase/${src.name}")
                        }
                    }
                } else {
                    item.attachments
                }
            } else {
                item.attachments
            }

        val effectivePrompt = RunAttachments.promptWithAttachments(item.instruction ?: spec.prompt, effectiveAttachments)
        val execSpec = spec.copy(workdir = execWorkdir, prompt = effectivePrompt)

        val prev = store.readRun(item.jobId, runId)
        val timeline =
            (prev?.timeline ?: instructionTimeline(item.instruction, now)) +
                listOfNotNull(item.resumeSkip?.let { RunTimelineEvent(it.kind, now) }) +
                RunTimelineEvent("dispatched", now)
        val transferBytes = item.attachments.sumOf { it.bytes }
        val initial =
            RunRecord(
                runId = runId,
                jobId = item.jobId,
                revision = revision,
                agent = agent.bin,
                mode = effectiveMode,
                status = RunStatus.RUNNING,
                startedAtMs = prev?.startedAtMs ?: now,
                sessionId = item.resumeSessionId,
                runLate = item.runLate,
                projectId = item.projectId,
                workdir = item.workdir,
                source = item.source,
                prompt = spec.prompt,
                title = item.title,
                queuedAtMs = item.enqueuedAtMs,
                resumedFromRunId = item.resumedFromRunId,
                timeline = timeline,
                metrics =
                    RunMetrics(
                        queueWaitMs = queueWaitMs,
                        transferCount = if (item.attachments.isNotEmpty()) item.attachments.size else null,
                        transferBytes = if (item.attachments.isNotEmpty()) transferBytes else null,
                        ownedProcesses = 1,
                    ),
                stagingStatus = stagingStatus,
                attachments = item.attachments,
            )

        activeSlots[runId] =
            ActiveSlot(
                exclusionKey = item.projectId ?: item.workdir,
                isWriter = effectiveMode != JobMode.READ_ONLY,
                guestStageDir = guestStageDir,
                guestAttachDir = guestAttachDir,
                startedAtMs = now,
                queueWaitMs = queueWaitMs,
            )
        activeRecords[runId] = initial
        activeSpecs[runId] = spec
        activeLogs[runId] = ArrayDeque()
        store.saveRun(initial)
        onForegroundOwner(runId, true)

        val project = item.projectId?.let { projectStore?.find(it) }
        val taskId = taskIdFor(runId)
        taskCenter.upsert(
            TaskRecord(
                id = taskId,
                kind = TaskKind.AGENT_RUN,
                title = redactedTitle(spec, project),
                state = TaskState.RUNNING,
                progress = TaskProgress.Indeterminate,
                detail = agent.name,
                startedAtMs = initial.startedAtMs,
                requiresForegroundService = true,
                canCancel = true,
                runLate = item.runLate,
            ),
            callbacksFor(runId, item.jobId),
        )

        val executor =
            when (agent.capability.headless) {
                HeadlessKind.LINK -> linkExecutor
                HeadlessKind.TERMINAL -> terminalExecutor
            }
        val handle =
            executor.start(runId, execSpec, agent, effectiveMode, item.resumeSessionId) { event ->
                handleEvent(runId, agent, event)
            }
        activeHandles[runId] = handle
        return initial
    }

    private fun handleEvent(
        runId: String,
        agent: Agent,
        event: ExecutorEvent,
    ) {
        val rec = activeRecords[runId] ?: return
        val spec = activeSpecs[runId] ?: return
        val taskId = taskIdFor(runId)
        if (event is ExecutorEvent.Thinking) {
            val latest = activeReasoning.getOrPut(runId) { Reasoning() }.append(event.text, clock())
            if (latest != null) taskCenter.update(taskId) { if (it.state == TaskState.RUNNING) it.copy(detail = latest) else it }
            return
        }
        activeReasoning.remove(runId)?.take()?.let { appendLog(runId, rec.jobId, "thinking: $it") }
        when (event) {
            is ExecutorEvent.Thinking -> Unit
            is ExecutorEvent.Session -> {
                val updated = rec.copy(sessionId = event.id)
                activeRecords[runId] = updated
                store.saveRun(updated)
                val pid = rec.projectId
                if (pid != null) {
                    projectStore?.find(pid)?.let { proj -> onProjectSession?.invoke(proj, agent.bin) }
                }
            }
            is ExecutorEvent.Log -> appendLog(runId, rec.jobId, event.line)
            is ExecutorEvent.OutputText -> appendLog(runId, rec.jobId, event.text)
            is ExecutorEvent.Step -> {
                appendLog(runId, rec.jobId, event.summary)
                recordTimeline(runId, RunTimelineEvent(RunTimeline.STEP, clock(), listOf(event.act.verb.name, event.act.what), node = event.node))
                taskCenter.update(taskId) { it.copy(detail = event.summary, log = recentLog(runId)) }
            }
            is ExecutorEvent.Subagent -> {
                val node = event.event
                appendLog(runId, rec.jobId, "subagent ${node.label}: ${node.status.wire}")
                node.summary?.let { appendLog(runId, rec.jobId, it) }
                val last = rec.timeline.lastOrNull { it.kind == RunTimeline.SUBAGENT && it.node == node.id }
                if (last?.args?.getOrNull(1) != node.status.wire) {
                    recordTimeline(
                        runId,
                        RunTimelineEvent(
                            RunTimeline.SUBAGENT,
                            clock(),
                            listOf(node.label, node.status.wire),
                            node = node.id,
                            parent = node.parent,
                        ),
                    )
                }
            }
            is ExecutorEvent.ApprovalRequest -> {
                hadApproval[runId] = true
                appendLog(runId, rec.jobId, "approval requested: ${event.summary}")
                val currentWait = activeRecords[runId]
                if (currentWait != null) {
                    val waitRec =
                        currentWait.copy(
                            status = RunStatus.WAITING_FOR_USER,
                            timeline = currentWait.timeline + RunTimelineEvent("waiting", clock()),
                        )
                    activeRecords[runId] = waitRec
                    store.saveRun(waitRec)
                }
                pendingApprovals[runId] = PendingApproval(runId, rec.jobId, event)

                val actions =
                    when {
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
                            listOfNotNull(
                                TaskAction(id = ACTION_ALLOW, label = strings.allowLabel, approves = true),
                                TaskAction(id = ACTION_ALWAYS, label = strings.alwaysAllowLabel, approves = true).takeIf { event.key != null },
                                TaskAction(id = ACTION_ALLOW_ALL, label = strings.allowAllLabel, approves = true),
                                TaskAction(id = ACTION_DENY, label = strings.denyLabel),
                            )
                    }
                val detailText =
                    if (event.detail.length <= MAX_INLINE_APPROVAL_CHARS && event.detail.isNotBlank()) {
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
                        agentLine = "${agent.name} · ${strings.modeLabel(rec.mode)}",
                        prompt = spec.prompt.lineSequence().firstOrNull()?.trim(),
                        request = listOf(event.summary, event.detail).filter { it.isNotBlank() }.joinToString("\n"),
                    )
                }
            }
            is ExecutorEvent.ApprovalWithdrawn -> {
                val pending = pendingApprovals[runId]?.takeIf { it.request.id == event.id }
                if (pending != null && pendingApprovals.remove(runId, pending)) {
                    appendLog(runId, rec.jobId, "approval withdrawn: ${pending.request.summary}")
                    restoreRunningTask(runId)
                }
            }
            is ExecutorEvent.Finished -> {
                pendingApprovals.remove(runId)
                activeHandles.remove(runId)
                val slot = activeSlots.remove(runId)
                onForegroundOwner(runId, false)

                val captureOk =
                    slot?.guestStageDir?.let { guestWork ->
                        runCatching {
                            ChangeStaging.captureGuestWorkCopy(store.runDir(rec.jobId, runId), guestWork)
                            true
                        }.getOrDefault(false)
                    } ?: true
                slot?.guestAttachDir?.let { LauncherData.deleteTree(it) }

                val now = clock()
                val (currentRec, paused, pendingInstruction) =
                    synchronized(queueLock) {
                        Triple(activeRecords.remove(runId) ?: rec, pausing.remove(runId), pendingInstructions.remove(runId))
                    }
                val ended =
                    when {
                        event.cancelled -> RunStatus.CANCELLED
                        event.failure == null && event.exitCode == 0 -> RunStatus.DONE
                        else -> RunStatus.FAILED
                    }
                val finalStatus = if (paused && ended != RunStatus.DONE) RunStatus.PAUSED else ended
                val elapsed = slot?.let { (now - it.startedAtMs).coerceAtLeast(0L) }
                val changedFiles =
                    if (captureOk && currentRec.stagingStatus == RunStagingStatus.STAGED) {
                        currentRec.workdir?.let { ChangeStaging.changedFiles(store.runDir(rec.jobId, runId), hostWorkdir(it)) }
                    } else {
                        null
                    }
                val prevMetrics = currentRec.metrics ?: RunMetrics()
                val finalMetrics =
                    prevMetrics.copy(
                        elapsedMs = elapsed,
                        ownedProcesses = 0,
                    )
                val finalRec =
                    currentRec.copy(
                        status = finalStatus,
                        finishedAtMs = now,
                        exitCode = event.exitCode,
                        summary = event.summary,
                        failure = event.failure,
                        stagingStatus = if (captureOk) currentRec.stagingStatus else RunStagingStatus.NONE,
                        timeline = currentRec.timeline + RunTimelineEvent(finalStatus.wire, now),
                        metrics = finalMetrics,
                        changedFiles = changedFiles,
                    )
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
                    finalStatus == RunStatus.FAILED &&
                        agent.capability.control.resumable &&
                        finalRec.sessionId != null &&
                        finalRec.resumedByRunId == null
                val shouldNotify =
                    finalStatus != RunStatus.PAUSED &&
                        when (spec.notify) {
                            NotifyPolicy.ALWAYS -> true
                            NotifyPolicy.ON_FAILURE -> finalStatus == RunStatus.FAILED
                            NotifyPolicy.ON_NEEDS_INPUT -> askedInput || finalStatus == RunStatus.FAILED
                        }
                if (shouldNotify) {
                    val redactedResult = strings.resultText(agent.name, finalStatus, event.failure)
                    taskCenter.update(taskId) {
                        it.copy(
                            state = taskState,
                            progress = TaskProgress.None,
                            detail = redactedResult,
                            result = redactedResult,
                            request = null,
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

                pendingInstruction?.let { sendAfterStop(finalRec, it) }

                drainQueue()
            }
        }
    }

    private fun redactedTitle(
        spec: JobSpec,
        project: AgentProject?,
    ): String {
        val base = spec.title.takeIf { it.isNotBlank() && it != spec.prompt } ?: spec.id
        return if (project != null) "${project.name} · $base" else base
    }

    private fun restoreRunningTask(runId: String) {
        val rec = activeRecords[runId] ?: return
        val running = rec.copy(status = RunStatus.RUNNING)
        activeRecords[runId] = running
        store.saveRun(running)
        taskCenter.update(taskIdFor(runId)) {
            it.copy(
                state = TaskState.RUNNING,
                detail = rec.agent,
                actions = emptyList(),
                request = null,
                log = recentLog(runId),
            )
        }
    }

    private fun recordApprovalDecision(
        runId: String,
        id: String,
        summary: String,
        decision: String,
        kind: String,
        args: List<String>,
    ) {
        val current = activeRecords[runId] ?: return
        val updated =
            current.copy(
                approvals = current.approvals + RunApprovalEvent(id, summary, decision, clock()),
                timeline = current.timeline + RunTimelineEvent(kind, clock(), args),
            )
        activeRecords[runId] = updated
        store.saveRun(updated)
    }

    private fun projectSkipArgs(err: Throwable): List<String> = listOf((err as ProjectException).problem.name)

    private fun recordSkipped(
        jobId: String?,
        spec: JobSpec,
        agentBin: String,
        mode: JobMode,
        revision: String,
        runId: String,
        skip: RunSkip,
        runLate: Boolean,
        title: String?,
        projectId: String? = spec.projectId,
        source: RunSource = RunSource.MANUAL,
        args: List<String> = emptyList(),
    ): RunRecord {
        val now = clock()
        val event = RunTimelineEvent("skipped-${skip.wire}", now, args)
        val rec =
            RunRecord(
                runId = runId,
                jobId = jobId,
                title = title,
                revision = revision,
                agent = agentBin,
                mode = mode,
                status = RunStatus.SKIPPED,
                startedAtMs = now,
                finishedAtMs = now,
                runLate = runLate,
                projectId = projectId,
                workdir = spec.workdir,
                source = source,
                prompt = spec.prompt,
                timeline = listOf(event),
            )
        store.saveRun(rec)
        if (spec.notify != NotifyPolicy.ON_NEEDS_INPUT) {
            val text = strings.eventText(event)
            taskCenter.upsert(
                TaskRecord(
                    id = taskIdFor(runId),
                    kind = TaskKind.AGENT_RUN,
                    title = redactedTitle(spec, projectId?.let { projectStore?.find(it) }),
                    state = TaskState.FAILED,
                    detail = text,
                    result = text,
                    startedAtMs = now,
                    finishedAtMs = now,
                    runLate = runLate,
                ),
                TaskCallbacks(onOpen = { onOpenJob(jobId, runId) }),
            )
        }
        return rec
    }

    private fun callbacksFor(
        runId: String,
        jobId: String?,
    ) = TaskCallbacks(
        onCancel = { cancelRun(runId) },
        onOpen = { onOpenJob(jobId, runId) },
        onAction = { actionId ->
            when (actionId) {
                ACTION_ALLOW -> answerPending(runId, allow = true, always = false)
                ACTION_ALWAYS -> answerPending(runId, allow = true, always = true)
                ACTION_ALLOW_ALL -> answerPending(runId, allow = true, session = true)
                ACTION_DENY -> answerPending(runId, allow = false)
                ACTION_RESUME -> resumeRun(jobId, runId)
            }
        },
        onReply = { actionId, text ->
            if (actionId == ACTION_REPLY) answerPendingQuestion(runId, text)
        },
    )

    private fun recordTimeline(
        runId: String,
        event: RunTimelineEvent,
    ) {
        val current = activeRecords[runId] ?: return
        val updated = current.copy(timeline = RunTimeline.add(current.timeline, event))
        activeRecords[runId] = updated
        store.saveRun(updated)
    }

    private fun appendLog(
        runId: String,
        jobId: String?,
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

    private fun taskIdFor(runId: String) = taskId(runId)

    companion object {
        fun taskId(runId: String) = "agent-job:$runId"

        const val ACTION_ALLOW = "job-allow"
        const val ACTION_ALWAYS = "job-always"
        const val ACTION_ALLOW_ALL = "job-allow-all"
        const val ACTION_DENY = "job-deny"
        const val ACTION_REPLY = "job-reply"
        const val ACTION_RESUME = "job-resume"
        const val MAX_INLINE_APPROVAL_CHARS = 280
        private const val MAX_TASK_LOG_LINES = 40
    }
}
