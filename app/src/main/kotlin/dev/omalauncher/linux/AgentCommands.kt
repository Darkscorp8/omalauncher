package dev.omalauncher.linux

import android.content.Context
import dev.omalauncher.R
import dev.omalauncher.jobs.JobCoordinator
import dev.omalauncher.jobs.JobRunner
import dev.omalauncher.system.TaskCenter
import dev.omalauncher.system.TaskProgress
import dev.omalauncher.system.TaskCallbacks
import dev.omalauncher.system.TaskAction
import dev.omalauncher.system.TaskState
import dev.omalauncher.system.TaskKind
import dev.omalauncher.system.TaskRecord
import dev.omalauncher.jobs.JobStore
import dev.omalauncher.widgets.lang.Bool
import dev.omalauncher.widgets.lang.Json
import dev.omalauncher.widgets.lang.Lst
import dev.omalauncher.widgets.lang.Num
import dev.omalauncher.widgets.lang.Obj
import dev.omalauncher.widgets.lang.Str
import dev.omalauncher.widgets.lang.Value
import dev.omalauncher.widgets.lang.bool
import dev.omalauncher.widgets.runtime.battery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

class AgentCommands(
    private val context: Context,
    private val proot: Proot,
    private val phone: PhoneCommands,
    private val tasks: TaskCenter,
    private val consent: BridgeConsent,
    private val jobStore: (() -> JobStore)? = null,
    private val jobRunner: (() -> JobRunner)? = null,
    private val jobCoordinator: (() -> JobCoordinator)? = null,
) {
    private val inbox = phoneInbox(proot)

    fun all(request: String): Map<String, PhoneCommand> =
        linkedMapOf(
            "task" to { args -> taskCommand(request, args) },
            "job" to { args -> jobCommand(args) },
            "ask" to { args -> askCommand(request, args) },
            "mcp" to { args -> mcpCommand(request, args) },
        )

    private suspend fun jobCommand(args: List<String>): PhoneAnswer {
        val store = jobStore?.invoke() ?: return PhoneAnswer.Error("jobs unavailable")
        val runner = jobRunner?.invoke() ?: return PhoneAnswer.Error("jobs unavailable")
        val coord = jobCoordinator?.invoke()
        val sub = args.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("job: list|add|run|pause|resume|rm|logs")
        return when (sub) {
            "list" -> {
                val items =
                    store.currentEntries().map { e ->
                        Obj(
                            buildMap {
                                put("id", Str(e.spec.id))
                                put("title", Str(e.spec.title))
                                put("agent", Str(e.spec.agent))
                                put("mode", Str(e.spec.mode.wire))
                                put("paused", Bool(e.paused))
                                put("approved", Bool(e.approved))
                                put("schedule", Str(e.spec.schedule))
                                e.nextRunAtMs?.let { put("nextRunAtMs", Num(it.toDouble())) }
                                e.lastRun?.let { put("lastStatus", Str(it.status.wire)) }
                            },
                        )
                    }
                PhoneAnswer.Ok(Lst(items))
            }
            "add" -> {
                val rawId = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("job add <id> <agent> <schedule> <prompt>")
                val agent = args.getOrNull(2)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("job add <id> <agent> <schedule> <prompt>")
                val schedule = args.getOrNull(3) ?: return PhoneAnswer.Usage("job add <id> <agent> <schedule> <prompt>")
                val prompt = args.drop(4).filter { it.isNotEmpty() }.joinToString(" ")
                if (prompt.isEmpty()) return PhoneAnswer.Usage("job add <id> <agent> <schedule> <prompt>")
                dev.omalauncher.jobs.Schedule.parse(schedule).getOrElse {
                    return PhoneAnswer.Usage("invalid schedule: ${it.message}")
                }
                val id = dev.omalauncher.jobs.JobSpec.sanitizeId(rawId)
                val spec =
                    dev.omalauncher.jobs.JobSpec(
                        id = id,
                        title = id,
                        agent = agent,
                        prompt = prompt,
                        schedule = schedule,
                        paused = true,
                    )
                withContext(Dispatchers.IO) { store.saveFromGuest(spec) }
                coord?.reconcile()
                PhoneAnswer.Ok(Obj(mapOf("id" to Str(id), "paused" to Bool(true), "approved" to Bool(false))))
            }
            "run" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("job run <id>")
                val entry = store.find(id) ?: return PhoneAnswer.Error("no such job: $id")
                if (!entry.approved) return PhoneAnswer.Denied("job '$id' requires approval on the phone")
                val rec = runner.startJob(entry.spec, source = dev.omalauncher.jobs.RunSource.CLI) ?: return PhoneAnswer.Denied("job '$id' cannot start")
                PhoneAnswer.Ok(Obj(mapOf("runId" to Str(rec.runId), "status" to Str(rec.status.wire))))
            }
            "pause" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("job pause <id>")
                if (!store.setPaused(id, true)) return PhoneAnswer.Error("no such job: $id")
                coord?.reconcile()
                PhoneAnswer.Ok(Obj(mapOf("id" to Str(id), "paused" to Bool(true))))
            }
            "resume" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("job resume <id>")
                val entry = store.find(id) ?: return PhoneAnswer.Error("no such job: $id")
                if (!entry.approved) return PhoneAnswer.Denied("job '$id' requires approval on the phone")
                if (!store.setPaused(id, false)) return PhoneAnswer.Error("no such job: $id")
                coord?.reconcile()
                PhoneAnswer.Ok(Obj(mapOf("id" to Str(id), "paused" to Bool(false))))
            }
            "rm" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("job rm <id>")
                if (!store.delete(id)) return PhoneAnswer.Error("no such job: $id")
                coord?.reconcile()
                PhoneAnswer.Ok(Obj(mapOf("id" to Str(id), "deleted" to Bool(true))))
            }
            "logs" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("job logs <id>")
                val last = store.listRuns(id).firstOrNull() ?: return PhoneAnswer.Error("no runs for job: $id")
                val log = withContext(Dispatchers.IO) { store.readRunLog(id, last.runId) }
                PhoneAnswer.Ok(
                    Obj(
                        mapOf(
                            "runId" to Str(last.runId),
                            "status" to Str(last.status.wire),
                            "log" to Str(log),
                        ),
                    ),
                )
            }
            else -> PhoneAnswer.Usage("job: list|add|run|pause|resume|rm|logs")
        }
    }

    private suspend fun askCommand(
        request: String,
        args: List<String>,
    ): PhoneAnswer {
        val center = tasks
        val sep = args.indexOf("--")
        val optArgs = if (sep >= 0) args.subList(0, sep) else emptyList()
        val words = (if (sep >= 0) args.subList(sep + 1, args.size) else args).filter { it.isNotEmpty() }
        val question = words.joinToString(" ").trim()
        if (question.isEmpty()) return PhoneAnswer.Usage("ask: <question> [--options=a,b]")
        val options =
            optArgs
                .firstOrNull { it.startsWith("--options=") }
                ?.removePrefix("--options=")
                ?.split(',')
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: emptyList()

        val deferred = kotlinx.coroutines.CompletableDeferred<PhoneAnswer>()
        val taskId = "ask:${System.nanoTime()}"
        val actions =
            if (options.isNotEmpty()) {
                listOf(
                    TaskAction(
                        id = "reply",
                        label = context.getString(dev.omalauncher.R.string.voice_allow),
                        reply = true,
                        choices = options,
                    ),
                    TaskAction(
                        id = "deny",
                        label = context.getString(dev.omalauncher.R.string.voice_deny),
                    ),
                )
            } else {
                listOf(
                    TaskAction(
                        id = "allow",
                        label = context.getString(dev.omalauncher.R.string.voice_allow),
                        approves = true,
                    ),
                    TaskAction(
                        id = "deny",
                        label = context.getString(dev.omalauncher.R.string.voice_deny),
                    ),
                )
            }
        center.upsert(
            TaskRecord(
                id = taskId,
                kind = TaskKind.AGENT_RUN,
                title = context.getString(dev.omalauncher.R.string.jobs_ask_title),
                state = TaskState.WAITING_FOR_USER,
                detail = question,
                startedAtMs = System.currentTimeMillis(),
                actions = actions,
                canCancel = true,
            ),
            TaskCallbacks(
                onAction = { actionId ->
                    when (actionId) {
                        "allow" -> deferred.complete(PhoneAnswer.Ok(Str("yes")))
                        "deny" -> deferred.complete(PhoneAnswer.Denied("denied"))
                    }
                },
                onReply = { _, text ->
                    deferred.complete(PhoneAnswer.Ok(Str(text)))
                },
                onCancel = {
                    deferred.complete(PhoneAnswer.Denied("cancelled"))
                },
            ),
        )
        val result = awaitingUser(inbox, request, withdrawn(request)) { deferred.await() }
        center.remove(taskId)
        return result ?: PhoneAnswer.Withdrawn()
    }

    private suspend fun taskCommand(
        request: String,
        args: List<String>,
    ): PhoneAnswer {
        val center = tasks
        val sub = args.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("task: list|show|watch|stop")
        return when (sub) {
            "list" -> {
                consent.allowLegacy(BridgeConsent.GUEST_PRINCIPAL, "task.list")
                PhoneAnswer.Ok(Lst(center.snapshot().map(::taskToValue)))
            }
            "show" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("task show <id>")
                consent.allowLegacy(BridgeConsent.GUEST_PRINCIPAL, "task.show", id)
                val rec = center.find(id) ?: return PhoneAnswer.Error("no such task '$id'")
                PhoneAnswer.Ok(taskToValue(rec, includeLog = true))
            }
            "watch" -> {
                val targetId = args.getOrNull(1)?.takeIf { it.isNotEmpty() && it.toIntOrNull() == null }
                val rawSec = (if (targetId == null) args.getOrNull(1) else args.getOrNull(2))?.toLongOrNull() ?: 15L
                val timeoutMs = rawSec.coerceIn(1L, 30L) * 1000L
                consent.allowLegacy(BridgeConsent.GUEST_PRINCIPAL, "task.watch", targetId ?: "*")
                val initial = if (targetId != null) center.find(targetId) else null
                if (targetId != null && initial != null && initial.state.isTerminal) {
                    return PhoneAnswer.Ok(taskToValue(initial, includeLog = true))
                }
                val initialSnap = center.snapshot()
                val changed =
                    withTimeoutOrNull(timeoutMs) {
                        center.tasks.first { list ->
                            if (targetId != null) {
                                val current = list.firstOrNull { it.id == targetId }
                                current != null && (current != initial || current.state.isTerminal)
                            } else {
                                list != initialSnap
                            }
                        }
                    }
                return if (targetId != null) {
                    val rec = (changed ?: center.tasks.value).firstOrNull { it.id == targetId } ?: return PhoneAnswer.Error("no such task '$targetId'")
                    PhoneAnswer.Ok(taskToValue(rec, includeLog = true))
                } else {
                    PhoneAnswer.Ok(Lst((changed ?: center.tasks.value).map { taskToValue(it) }))
                }
            }
            "stop" -> {
                val id = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("task stop <id>")
                val dec = askConsent(request, "task.stop", id, R.string.consent_stop_title, tasks.find(id)?.title) ?: return PhoneAnswer.Withdrawn()
                if (dec != ConsentDecision.ALLOW) return PhoneAnswer.Denied("consent ${dec.wire} for task.stop")
                if (!center.cancel(id)) return PhoneAnswer.Error("cannot stop task '$id'")
                PhoneAnswer.Ok(Obj(mapOf("stopped" to Str(id))))
            }
            else -> PhoneAnswer.Usage("task: list|show|watch|stop")
        }
    }

    private suspend fun mcpCommand(
        request: String,
        args: List<String>,
    ): PhoneAnswer {
        val sub = args.getOrNull(0)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("mcp: tools|call <name> [json]")
        return when (sub) {
            "tools" -> {
                val tools = MCP_TOOLS.map { (name, desc) -> Obj(mapOf("name" to Str(name), "description" to Str(desc))) }
                PhoneAnswer.Ok(Lst(tools))
            }
            "call" -> {
                val tool = args.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return PhoneAnswer.Usage("mcp call <name> [json]")
                if (tool !in MCP_TOOLS) return PhoneAnswer.Usage("unknown mcp tool '$tool'")
                val readOnly = tool in READ_ONLY_TOOLS
                val dec =
                    if (readOnly) {
                        consent.allowLegacy(BridgeConsent.GUEST_PRINCIPAL, "mcp.$tool", tool)
                    } else {
                        askConsent(request, "mcp.$tool", tool, mcpConsentTitle(tool), null) ?: return PhoneAnswer.Withdrawn()
                    }
                if (dec != ConsentDecision.ALLOW) return PhoneAnswer.Denied("consent ${dec.wire} for mcp.$tool")
                val payload = args.getOrNull(2)?.takeIf { it.isNotEmpty() }?.let { Json.parseOrText(it) as? Obj }
                when (tool) {
                    "task_status" -> {
                        val list = tasks.snapshot().map { taskToValue(it) }
                        PhoneAnswer.Ok(Lst(list))
                    }
                    "notify" -> {
                        val title = (payload?.fields?.get("title") as? Str)?.v.orEmpty()
                        val text = (payload?.fields?.get("text") as? Str)?.v
                        phone.notify(title, text)
                    }
                    "capabilities" -> phone.capabilityAnswer(emptyList())
                    "battery" -> phone.battery()
                    "apps" -> phone.appsAnswer((payload?.fields?.get("query") as? Str)?.v?.takeIf { it.isNotBlank() })
                    "ask_user" -> {
                        val question = (payload?.fields?.get("question") as? Str)?.v ?: return PhoneAnswer.Usage("ask_user requires question")
                        val center = tasks
                        val id = "mcp-ask-${System.currentTimeMillis()}"
                        val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
                        center.upsert(
                            TaskRecord(
                                id = id,
                                kind = TaskKind.OTHER,
                                title = "Agent question",
                                state = TaskState.WAITING_FOR_USER,
                                detail = question,
                                startedAtMs = System.currentTimeMillis(),
                                actions = listOf(
                                    TaskAction("allow", "Allow", approves = true),
                                    TaskAction("deny", "Deny"),
                                ),
                            ),
                            TaskCallbacks(
                                onAction = { act ->
                                    val ok = act == "allow"
                                    center.update(id) {
                                        it.copy(
                                            state = if (ok) TaskState.DONE else TaskState.CANCELLED,
                                            result = if (ok) "Allowed" else "Denied",
                                        )
                                    }
                                    deferred.complete(ok)
                                },
                                onCancel = { deferred.complete(false) },
                            ),
                        )
                        val allowed = awaitingUser(inbox, request, withdrawn(request)) { deferred.await() }
                        if (allowed == null) {
                            center.remove(id)
                            return PhoneAnswer.Withdrawn()
                        }
                        PhoneAnswer.Ok(Obj(mapOf("allowed" to bool(allowed))))
                    }
                    else -> PhoneAnswer.Usage("unknown mcp tool '$tool'")
                }
            }
            else -> PhoneAnswer.Usage("mcp: tools|call <name> [json]")
        }
    }

    private fun withdrawn(request: String): () -> Boolean {
        val requester = request.substringAfterLast('-').toIntOrNull()?.let { proot.guestProcesses.refOf(it) }
        return { requester == null || !proot.guestProcesses.alive(requester) || !File(inbox, "$request.ack").exists() }
    }

    private suspend fun askConsent(
        request: String,
        operation: String,
        scope: String,
        titleRes: Int,
        detail: String?,
    ): ConsentDecision? {
        var cardId: String? = null
        try {
            return awaitingUser(inbox, request, withdrawn(request)) {
                consent.authorize(BridgeConsent.GUEST_PRINCIPAL, operation, scope) { promptId ->
                    cardId = promptId
                    val kept = context.getString(R.string.consent_kept, context.getString(R.string.qs_tile_activity))
                    tasks.upsert(
                        TaskRecord(
                            id = promptId,
                            kind = TaskKind.OTHER,
                            title = context.getString(titleRes),
                            state = TaskState.WAITING_FOR_USER,
                            detail = listOfNotNull(detail, kept).joinToString("\n"),
                            startedAtMs = System.currentTimeMillis(),
                            actions =
                                listOf(
                                    TaskAction(ACTION_ALLOW, context.getString(R.string.voice_allow), approves = true),
                                    TaskAction(ACTION_DENY, context.getString(R.string.voice_deny)),
                                ),
                        ),
                        TaskCallbacks(
                            onAction = { action -> consent.resolvePending(promptId, action == ACTION_ALLOW) },
                        ),
                    )
                }
            }
        } finally {
            cardId?.let(tasks::remove)
        }
    }

    private fun mcpConsentTitle(tool: String): Int =
        when (tool) {
            "notify" -> R.string.consent_notify_title
            "ask_user" -> R.string.consent_ask_title
            else -> error("no consent card for mcp tool $tool")
        }

    private fun taskToValue(
        task: TaskRecord,
        includeLog: Boolean = false,
    ): Value {
        val fields =
            mutableMapOf<String, Value>(
                "id" to Str(task.id),
                "kind" to Str(task.kind.wire),
                "title" to Str(task.title),
                "state" to Str(task.state.wire),
                "startedAt" to Num(task.startedAtMs.toDouble()),
                "canCancel" to bool(task.canCancel),
                "canResume" to bool(task.canResume),
                "runLate" to bool(task.runLate),
            )
        task.detail?.let { fields["detail"] = Str(it) }
        task.finishedAtMs?.let { fields["finishedAt"] = Num(it.toDouble()) }
        task.result?.let { fields["result"] = Str(it) }
        when (val p = task.progress) {
            is TaskProgress.Fraction -> {
                fields["progress"] = Num(p.current.toDouble())
                fields["total"] = Num(p.total.toDouble())
            }
            TaskProgress.Indeterminate -> fields["indeterminate"] = bool(true)
            TaskProgress.None -> Unit
        }
        if (includeLog && task.log.isNotEmpty()) {
            fields["log"] = Lst(task.log.takeLast(40).map(::Str))
        }
        return Obj(fields)
    }

    private companion object {
        private val MCP_TOOLS =
            linkedMapOf(
                "task_status" to "Read active and recent launcher tasks",
                "notify" to "Post a notification on the phone",
                "capabilities" to "Read phone capabilities",
                "battery" to "Read phone battery state",
                "apps" to "List the phone's apps; with query: a package, for the links and text it takes, or a link, for the apps that open it",
                "ask_user" to "Request user confirmation in Activity",
            )
        private val READ_ONLY_TOOLS = setOf("task_status", "capabilities", "battery", "apps")
        const val ACTION_ALLOW = "allow"
        const val ACTION_DENY = "deny"
    }
}
