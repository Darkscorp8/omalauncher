package dev.omalauncher.jobs

import android.os.Handler
import android.os.Looper
import dev.omalauncher.linux.Agent
import dev.omalauncher.linux.BackgroundWorkloadKind
import dev.omalauncher.linux.GuestOwner
import dev.omalauncher.linux.GuestPriorityController
import dev.omalauncher.linux.Proot
import dev.omalauncher.linux.headlessInvocation
import dev.omalauncher.linux.shellQuote
import dev.omalauncher.terminal.TerminalSession
import dev.omalauncher.voice.Act
import dev.omalauncher.voice.AgentLink
import dev.omalauncher.voice.AgentRun
import dev.omalauncher.voice.LinkEvent
import dev.omalauncher.voice.SubagentStopRefusal
import dev.omalauncher.voice.SubagentStopResult
import dev.omalauncher.voice.VOICE_LINKS
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

sealed interface ExecutorEvent {
    data class Session(
        val id: String,
    ) : ExecutorEvent

    data class Log(
        val line: String,
    ) : ExecutorEvent

    data class OutputText(
        val text: String,
    ) : ExecutorEvent

    data class Thinking(
        val text: String,
    ) : ExecutorEvent

    data class Step(
        val act: Act,
        val node: String? = null,
    ) : ExecutorEvent {
        val summary: String get() = "${act.verb.name.lowercase()}: ${act.what}".trim()
    }

    data class Subagent(
        val event: LinkEvent.Subagent,
    ) : ExecutorEvent

    data class ApprovalRequest(
        val id: String,
        val summary: String,
        val detail: String,
        val key: String,
        val choices: List<String>? = null,
    ) : ExecutorEvent

    data class Finished(
        val exitCode: Int,
        val summary: String?,
        val failure: RunFailure? = null,
        val cancelled: Boolean = false,
    ) : ExecutorEvent
}

interface AgentExecutorHandle {
    fun answerApproval(
        id: String,
        allow: Boolean,
        always: Boolean = false,
        instead: String? = null,
    )

    fun answerQuestion(
        id: String,
        answer: String?,
    )

    fun cancel()

    fun allowAllInSession() = Unit

    fun canStopSubagent(nodeId: String): Boolean = false

    fun stopSubagent(nodeId: String): SubagentStopResult = SubagentStopResult.Refused(SubagentStopRefusal.NOT_SUPPORTED)
}

interface AgentExecutor {
    fun start(
        runId: String,
        spec: JobSpec,
        agent: Agent,
        mode: JobMode,
        resumeSessionId: String?,
        onEvent: (ExecutorEvent) -> Unit,
    ): AgentExecutorHandle
}

class LinkExecutor(
    private val proot: Proot,
    private val alwaysAllow: AlwaysAllowStore,
    private val links: Map<String, ((String) -> Unit) -> AgentLink> = VOICE_LINKS,
    private val startProcess: ((String) -> Process)? = null,
    private val dispatch: ((() -> Unit) -> Unit)? = null,
    private val guestPriority: GuestPriorityController? = null,
) : AgentExecutor {
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "job-link-write").apply { isDaemon = true } }
    private val timers: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { Thread(it, "job-link-timeout").apply { isDaemon = true } }
    private val main by lazy { Handler(Looper.getMainLooper()) }

    override fun start(
        runId: String,
        spec: JobSpec,
        agent: Agent,
        mode: JobMode,
        resumeSessionId: String?,
        onEvent: (ExecutorEvent) -> Unit,
    ): AgentExecutorHandle {
        val factory = links[agent.bin] ?: error("no link for ${agent.bin}")
        val workdirPrefix = spec.workdir?.let { "cd ${shellQuote(it)} && " }.orEmpty()
        val processKey = "job-link:${spec.id}:${System.nanoTime()}"
        val processStarter: (String) -> Process =
            { cmd ->
                val p =
                    if (startProcess != null) {
                        startProcess(cmd)
                    } else {
                        proot.process(workdirPrefix + cmd, GuestOwner.Run(runId), keepChildren = true).redirectErrorStream(false).start()
                    }
                guestPriority?.registerProcess(processKey, p, BackgroundWorkloadKind.AGENT_JOB)
                p
            }
        val eventDispatch: (() -> Unit) -> Unit = dispatch ?: { block -> main.post(block) }

        var promptSent = false
        var finished = false
        var cancelled = false
        val output = StringBuilder()
        val approvals = StandingApprovals(alwaysAllow, agent.bin, spec.projectId ?: AlwaysAllowStore.NO_PROJECT)
        val allowAll = AtomicBoolean(false)
        lateinit var subagents: SubagentHold
        lateinit var run: AgentRun

        fun finish(
            exitCode: Int,
            failure: RunFailure?,
        ) {
            if (finished) return
            finished = true
            guestPriority?.unregisterProcess(processKey)
            subagents.unfinished().forEach { onEvent(ExecutorEvent.Subagent(it)) }
            run.stop()
            val text = output.toString().trim().ifEmpty { null }
            onEvent(ExecutorEvent.Finished(exitCode = exitCode, summary = text, failure = failure, cancelled = cancelled))
        }

        fun endTurn(done: LinkEvent.Done) {
            if (done.cancelled) cancelled = true
            finish(if (done.error == null && !done.cancelled) 0 else 1, done.error?.let { RunFailure.agentError(it) })
        }

        subagents =
            SubagentHold(
                quietMs = SUBAGENT_QUIET_MS,
                schedule = { delayMs, block -> timers.scheduleCancellable(delayMs) { eventDispatch(block) } },
                onQuiet = { unknown, done ->
                    unknown.forEach { onEvent(ExecutorEvent.Subagent(it)) }
                    endTurn(done)
                },
            )

        val timeout =
            RunTimeout(
                timers = timers,
                totalMs = TimeUnit.MINUTES.toMillis(spec.timeoutMinutes.toLong()),
                onExpired = {
                    eventDispatch {
                        if (!finished) {
                            cancelled = true
                            onEvent(ExecutorEvent.Log("timed out after ${spec.timeoutMinutes}m"))
                            run.cancel()
                            finish(124, RunFailure.timedOut(spec.timeoutMinutes))
                        }
                    }
                },
            )
        timeout.start()

        run =
            AgentRun.start(
                linkFactory = factory,
                resume = resumeSessionId,
                startProcess = processStarter,
                writer = writer,
                dispatch = eventDispatch,
                onEvents = { list ->
                    for (e in list) {
                        when (e) {
                            is LinkEvent.Session -> onEvent(ExecutorEvent.Session(e.id))
                            LinkEvent.Ready -> {
                                if (!promptSent) {
                                    promptSent = true
                                    run.prompt(spec.prompt)
                                }
                            }
                            is LinkEvent.Text -> {
                                output.append(e.text)
                                onEvent(ExecutorEvent.OutputText(e.text))
                            }
                            is LinkEvent.Step -> onEvent(ExecutorEvent.Step(e.act, e.node))
                            is LinkEvent.Subagent -> {
                                onEvent(ExecutorEvent.Subagent(e))
                                subagents.subagent(e)?.let(::endTurn)
                            }
                            is LinkEvent.SubagentStopRefused -> onEvent(ExecutorEvent.Log("stop refused for ${e.label}: ${e.message}"))
                            is LinkEvent.Ask -> {
                                when (mode) {
                                    JobMode.READ_ONLY -> {
                                        onEvent(ExecutorEvent.Log("denied (read-only): ${e.act.what}"))
                                        run.answer(e.id, allow = false, always = false, instead = null)
                                    }
                                    JobMode.FULL -> {
                                        onEvent(ExecutorEvent.Log("allowed (full): ${e.act.what}"))
                                        run.answer(e.id, allow = true, always = false, instead = null)
                                    }
                                    JobMode.ASK -> {
                                        val standing = if (allowAll.get()) "session" else if (approvals.covers(e.key)) "always" else null
                                        if (standing != null) {
                                            onEvent(ExecutorEvent.Log("allowed ($standing): ${e.act.what}"))
                                            run.answer(e.id, allow = true, always = false, instead = null)
                                        } else {
                                            approvals.asked(e.id, e.key)
                                            timeout.waitForUser(e.id)
                                            onEvent(
                                                ExecutorEvent.ApprovalRequest(
                                                    id = e.id,
                                                    summary = "${e.act.verb.name.lowercase()}: ${e.act.what}".trim(),
                                                    detail = e.detail,
                                                    key = e.key,
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                            is LinkEvent.Question -> {
                                if (mode == JobMode.ASK) {
                                    timeout.waitForUser(e.id)
                                    onEvent(
                                        ExecutorEvent.ApprovalRequest(
                                            id = e.id,
                                            summary = e.question,
                                            detail = e.question,
                                            key = "question:${e.id}",
                                            choices = e.choices,
                                        ),
                                    )
                                } else {
                                    run.answerQuestion(e.id, null)
                                }
                            }
                            is LinkEvent.Done -> subagents.turnEnded(e)?.let(::endTurn)
                            is LinkEvent.Failed -> finish(1, RunFailure.agentError(e.message))
                            LinkEvent.ResumeFailed -> onEvent(ExecutorEvent.Log("resume failed, starting fresh"))
                            is LinkEvent.Retrying -> onEvent(ExecutorEvent.Log("retrying: ${e.error}"))
                            is LinkEvent.Thinking -> if (e.text.isNotEmpty()) onEvent(ExecutorEvent.Thinking(e.text))
                            LinkEvent.Working -> Unit
                        }
                    }
                },
                onErrorLine = { line -> onEvent(ExecutorEvent.Log("stderr: $line")) },
                onExit = { code -> finish(code, if (code == 0 || cancelled) null else RunFailure.exit(code)) },
            )

        if (!promptSent) {
            promptSent = true
            run.prompt(spec.prompt)
        }

        return object : AgentExecutorHandle {
            override fun answerApproval(
                id: String,
                allow: Boolean,
                always: Boolean,
                instead: String?,
            ) {
                approvals.answered(id, allow, always)
                timeout.userAnswered(id)
                val took = run.answer(id, allow, always, instead)
                if (!took && instead != null) {
                    run.prompt(instead)
                }
            }

            override fun answerQuestion(
                id: String,
                answer: String?,
            ) {
                timeout.userAnswered(id)
                run.answerQuestion(id, answer)
            }

            override fun cancel() {
                timeout.cancel()
                cancelled = true
                run.cancel()
                finish(130, null)
            }

            override fun allowAllInSession() = allowAll.set(true)

            override fun canStopSubagent(nodeId: String) = run.link.canStopSubagent(nodeId)

            override fun stopSubagent(nodeId: String) = run.link.stopSubagent(nodeId)
        }
    }
}

class TerminalExecutor(
    private val proot: Proot,
    private val guestPriority: GuestPriorityController? = null,
) : AgentExecutor {
    private val timers: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor { Thread(it, "job-term-timeout").apply { isDaemon = true } }

    override fun start(
        runId: String,
        spec: JobSpec,
        agent: Agent,
        mode: JobMode,
        resumeSessionId: String?,
        onEvent: (ExecutorEvent) -> Unit,
    ): AgentExecutorHandle {
        val cmd = headlessInvocation(agent.bin, spec.prompt, spec.workdir)
        var finished = false
        var cancelled = false
        val transcript = StringBuilder()

        val processKey = "job-term:${spec.id}:${System.nanoTime()}"
        lateinit var session: TerminalSession
        session =
            TerminalSession.guest(
                proot = proot,
                owner = GuestOwner.Run(runId),
                command = cmd,
                cols = 120,
                rows = 40,
                onOutput = {
                    val snapshot = session.vt.text()
                    if (snapshot.isNotEmpty()) {
                        transcript.clear()
                        transcript.append(snapshot)
                    }
                },
                onExit = { code ->
                    guestPriority?.unregisterProcess(processKey)
                    if (!finished) {
                        finished = true
                        val text = transcript.toString().trim().ifEmpty { null }
                        text?.lines()?.forEach { onEvent(ExecutorEvent.Log(it)) }
                        onEvent(
                            ExecutorEvent.Finished(
                                exitCode = code,
                                summary = text?.lines()?.takeLast(5)?.joinToString("\n"),
                                failure = if (code == 0 || cancelled) null else RunFailure.exit(code),
                                cancelled = cancelled,
                            ),
                        )
                    }
                },
            )
        guestPriority?.registerProcess(processKey, session.pid, BackgroundWorkloadKind.AGENT_JOB)

        val timeout =
            RunTimeout(
                timers = timers,
                totalMs = TimeUnit.MINUTES.toMillis(spec.timeoutMinutes.toLong()),
                onExpired = {
                    if (!finished) {
                        cancelled = true
                        onEvent(ExecutorEvent.Log("timed out after ${spec.timeoutMinutes}m"))
                        session.close()
                    }
                },
            )
        timeout.start()

        return object : AgentExecutorHandle {
            override fun answerApproval(
                id: String,
                allow: Boolean,
                always: Boolean,
                instead: String?,
            ) = Unit

            override fun answerQuestion(
                id: String,
                answer: String?,
            ) = Unit

            override fun cancel() {
                timeout.cancel()
                cancelled = true
                session.close()
            }
        }
    }
}

internal class RunTimeout(
    private val timers: ScheduledExecutorService,
    private val totalMs: Long,
    private val onExpired: () -> Unit,
    private val clockMs: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
) {
    private val lock = Any()
    private val waitingFor = HashSet<String>()
    private var leftMs = totalMs
    private var runningSinceMs: Long? = null
    private var generation = 0
    private var future: ScheduledFuture<*>? = null
    private var finished = false

    fun start() {
        synchronized(lock) { resumeLocked() }
    }

    fun waitForUser(requestId: String) {
        synchronized(lock) {
            waitingFor.add(requestId)
            pauseLocked()
        }
    }

    fun userAnswered(requestId: String) {
        synchronized(lock) {
            waitingFor.remove(requestId)
            resumeLocked()
        }
    }

    fun cancel() {
        synchronized(lock) {
            finished = true
            runningSinceMs = null
            future?.cancel(false)
            future = null
        }
    }

    fun remainingMs(): Long =
        synchronized(lock) {
            leftMs - (runningSinceMs?.let { clockMs() - it } ?: 0L)
        }

    private fun pauseLocked() {
        val since = runningSinceMs ?: return
        leftMs -= clockMs() - since
        runningSinceMs = null
        generation++
        future?.cancel(false)
        future = null
    }

    private fun resumeLocked() {
        if (finished || runningSinceMs != null || waitingFor.isNotEmpty()) return
        runningSinceMs = clockMs()
        val gen = ++generation
        future = timers.schedule({ expire(gen) }, leftMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
    }

    private fun expire(gen: Int) {
        synchronized(lock) {
            if (finished || gen != generation || runningSinceMs == null) return
            finished = true
        }
        onExpired()
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
