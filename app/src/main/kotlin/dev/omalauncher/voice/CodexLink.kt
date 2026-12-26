package dev.omalauncher.voice

import dev.omalauncher.linux.Proot
import org.json.JSONArray
import org.json.JSONObject

/**
 * Codex's app-server protocol (`codex app-server`, what its editor extensions use): JSON-RPC on stdio, without
 * the "jsonrpc" field. item/agentMessage/delta streams the reply, item/started shows each tool call, and with the
 * "untrusted" approval policy it asks before anything but a command it knows only reads.
 */
class CodexLink(
    write: (String) -> Unit,
    private val cwd: String = Proot.GUEST_HOME,
) : RpcLink(write, jsonrpc = false) {
    override val instructed = true

    private var thread: String? = null
    private var turn: String? = null
    private val childTurns = HashMap<String, String>()
    private val asked = HashMap<String, Any>()

    /** Codex's approval of a file change only names the item. */
    private val acts = HashMap<String, Act>()

    private var message: String? = null

    override fun command(resume: String?) = "exec codex app-server"

    override fun open(resume: String?): List<LinkEvent> {
        val info = json("name" to "omalauncher_voice", "title" to "Omalauncher Voice", "version" to "1")
        call("initialize", json("clientInfo" to info)) { _, error ->
            if (error != null) return@call listOf(LinkEvent.Failed(error.optString("message")))
            notify("initialized")
            if (resume != null) {
                call("thread/resume", threadParams().put("threadId", resume)) { result, e ->
                    if (e == null && started(result) != null) return@call becomeReady()
                    listOf(LinkEvent.ResumeFailed).also { startThread() }
                }
            } else {
                startThread()
            }
            emptyList()
        }
        return emptyList()
    }

    private fun threadParams() = json("cwd" to cwd, "approvalPolicy" to "untrusted", "developerInstructions" to VOICE_PROMPT)

    private fun startThread() {
        call("thread/start", threadParams()) { result, error ->
            val id = started(result) ?: return@call listOf(LinkEvent.Failed(error?.optString("message").orEmpty()))
            listOf(LinkEvent.Session(id)) + becomeReady()
        }
    }

    private fun started(result: JSONObject?) = result?.optJSONObject("thread")?.optString("id")?.takeIf { it.isNotEmpty() }?.also { thread = it }

    override fun startTurn(text: String) {
        message = null
        turn = null
        acts.clear()
        call("turn/start", json("threadId" to thread, "input" to JSONArray().put(json("type" to "text", "text" to text)))) { result, error ->
            if (error != null) return@call ended(LinkEvent.Done(error = error.optString("message")))
            turn = result?.optJSONObject("turn")?.optString("id")
            if (stopping) interrupt()
            emptyList()
        }
    }

    private fun ended(done: LinkEvent.Done): List<LinkEvent> {
        turn = null
        return finished(done)
    }

    override fun cancel() {
        dropQueued()
        interrupt()
    }

    private fun interrupt() {
        val t = turn ?: return
        call("turn/interrupt", json("threadId" to thread, "turnId" to t)) { _, _ -> emptyList() }
    }

    override fun canStopSubagent(id: String) = stopRefusal(id, stoppable = childTurns.containsKey(id)) == null

    override fun stopSubagent(id: String): SubagentStopResult {
        val turnId = childTurns[id]
        stopRefusal(id, stoppable = turnId != null)?.let { return SubagentStopResult.Refused(it) }
        call("turn/interrupt", json("threadId" to id, "turnId" to turnId)) { _, error ->
            error?.let { listOf(LinkEvent.SubagentStopRefused(id, subagents[id]?.label.orEmpty(), it.optString("message"))) }.orEmpty()
        }
        return SubagentStopResult.Stopped
    }

    override fun answer(
        id: String,
        allow: Boolean,
        always: Boolean,
        instead: String?,
    ): Boolean {
        val rpcId = asked.remove(id) ?: return false
        reply(rpcId, json("decision" to if (!allow) "decline" else if (always) "acceptForSession" else "accept"))
        return false
    }

    override fun handle(
        method: String,
        id: Any?,
        params: JSONObject,
    ): List<LinkEvent>? {
        val node = params.idOrNull("threadId")?.takeIf { it != thread }
        if (node != null) (params.optJSONObject("turn")?.idOrNull("id") ?: params.idOrNull("turnId"))?.let { childTurns[node] = it }
        return when (method) {
            "item/agentMessage/delta" ->
                if (node != null) {
                    emptyList()
                } else {
                    val item = params.optString("itemId")
                    val gap = if (message != null && message != item) "\n\n" else ""
                    message = item
                    listOf(LinkEvent.Text(gap + params.optString("delta")))
                }
            "item/started" -> itemStarted(params, node)
            "item/completed" -> params.optJSONObject("item")?.let { subagentEvents(it, params) }.orEmpty()
            "thread/started" -> threadStarted(params)
            "turn/completed" -> {
                val t = params.optJSONObject("turn") ?: JSONObject()
                if (node != null) {
                    childTurns.remove(node)
                    subagent(node, null, "", codexTurn(t.optString("status")), null)
                } else {
                    val status = t.optString("status")
                    val error = t.optJSONObject("error")?.optString("message")?.ifEmpty { null }
                    ended(LinkEvent.Done(error = if (status == "failed") error ?: "" else null, cancelled = status == "interrupted"))
                }
            }
            "error" ->
                if (node == null && params.optBoolean("willRetry")) {
                    listOf(LinkEvent.Retrying(params.optJSONObject("error")?.optString("message").orEmpty().ifEmpty { "network" }))
                } else {
                    emptyList()
                }
            "item/commandExecution/requestApproval" ->
                ask("c", id) {
                    val command = unwrap(params.optString("command"))
                    val act = acts[params.optString("itemId")] ?: Act(Act.Verb.Run, command.take(60))
                    LinkEvent.Ask(it, act, command, Steps.commandKey(command))
                }
            "item/fileChange/requestApproval" ->
                ask("f", id) { LinkEvent.Ask(it, acts[params.optString("itemId")] ?: Act(Act.Verb.Edit), params.optString("reason"), "codex:fileChange") }
            "item/tool/requestUserInput" -> if (id == null) null else question(id, params)
            "serverRequest/resolved" -> {
                val key = asked.entries.firstOrNull { it.value == params.opt("requestId") }?.key
                if (key != null) {
                    asked.remove(key)
                    listOf(LinkEvent.Withdrawn(key))
                } else {
                    withdrawQuestion("u${params.opt("requestId")}")
                }
            }
            // Its other questions (MCP forms, more permissions): not something to answer by voice.
            else -> null
        }
    }

    private fun itemStarted(
        params: JSONObject,
        node: String?,
    ): List<LinkEvent> {
        val item = params.optJSONObject("item") ?: return emptyList()
        val events = subagentEvents(item, params)
        val step = act(item) ?: return events
        acts[item.optString("id")] = step
        val images = if (item.optString("type") == "imageView") listOf(item.optString("path")) else emptyList()
        return events + listOf(LinkEvent.Working, LinkEvent.Step(step, images, node))
    }

    private fun subagentEvents(
        item: JSONObject,
        params: JSONObject,
    ): List<LinkEvent> =
        when (item.optString("type")) {
            "collabAgentToolCall" -> spawnOrTalk(item)
            "subAgentActivity" -> activity(item, params.idOrNull("threadId")?.takeIf { it != thread })
            else -> emptyList()
        }

    private fun spawnOrTalk(item: JSONObject): List<LinkEvent> {
        val parent = item.idOrNull("senderThreadId")?.takeIf { it != thread }
        val label = if (item.optString("tool") == "spawnAgent") item.optString("prompt").lineSequence().firstOrNull().orEmpty().trim() else ""
        val states = item.optJSONObject("agentsStates") ?: JSONObject()
        return (item.optJSONArray("receiverThreadIds")?.strings() ?: emptyList()).flatMap { child ->
            val state = states.optJSONObject(child)
            subagent(child, parent, label, state?.idOrNull("status")?.let(::codexStatus), state?.optString("message"))
        }
    }

    private fun activity(
        item: JSONObject,
        parent: String?,
    ): List<LinkEvent> {
        val child = item.idOrNull("agentThreadId") ?: return emptyList()
        val label = if (subagents.containsKey(child)) "" else item.optString("agentPath")
        return subagent(child, parent, label, codexActivity(item.optString("kind")), null)
    }

    private fun threadStarted(params: JSONObject): List<LinkEvent> {
        val started = params.optJSONObject("thread") ?: return emptyList()
        val child = started.idOrNull("id") ?: return emptyList()
        val parent = started.idOrNull("parentThreadId") ?: return emptyList()
        return subagent(child, parent.takeIf { it != thread }, "", null, null)
    }

    private fun codexStatus(wire: String): SubagentStatus =
        when (wire) {
            "pendingInit", "running" -> SubagentStatus.RUNNING
            "completed" -> SubagentStatus.DONE
            "errored" -> SubagentStatus.FAILED
            "interrupted" -> SubagentStatus.CANCELLED
            else -> SubagentStatus.UNKNOWN
        }

    private fun codexActivity(kind: String): SubagentStatus? =
        when (kind) {
            "started", "interacted" -> SubagentStatus.RUNNING
            "interrupted" -> SubagentStatus.CANCELLED
            "completed" -> SubagentStatus.DONE
            else -> null
        }

    private fun codexTurn(status: String): SubagentStatus? =
        when (status) {
            "completed" -> SubagentStatus.DONE
            "failed" -> SubagentStatus.FAILED
            "interrupted" -> SubagentStatus.CANCELLED
            else -> null
        }

    private fun ask(
        prefix: String,
        rpcId: Any?,
        ask: (String) -> LinkEvent.Ask,
    ): List<LinkEvent> {
        if (rpcId == null) return emptyList()
        if (stopping) {
            reply(rpcId, json("decision" to "cancel"))
            return emptyList()
        }
        val id = prefix + rpcId
        asked[id] = rpcId
        return listOf(ask(id))
    }

    private fun question(
        rpcId: Any,
        params: JSONObject,
    ): List<LinkEvent>? {
        val questions = params.optJSONArray("questions")?.objects().orEmpty()
        if (stopping || questions.isEmpty() || questions.any { it.optBoolean("isSecret") }) return null
        val steps =
            questions.map { q ->
                val choices = q.optJSONArray("options")?.objects().orEmpty().map { QuestionForm.Choice(it.optString("label"), it.optString("label")) }
                QuestionForm.Step(q.optString("id"), q.optString("question"), choices)
            }
        return ask(
            "u$rpcId",
            QuestionForm(steps) { result ->
                val answers = JSONObject()
                if (result is QuestionForm.Result.Answered) {
                    for (k in result.content.keys()) answers.put(k, json("answers" to JSONArray().put(result.content.get(k))))
                }
                if (result != QuestionForm.Result.Withdrawn) reply(rpcId, json("answers" to answers))
            },
        )
    }

    private fun act(item: JSONObject): Act? =
        when (item.optString("type")) {
            "commandExecution" -> {
                // What it understood the command to do, when that's one plain read, listing or search.
                val action = item.optJSONArray("commandActions")?.objects()?.singleOrNull()
                when (action?.optString("type")) {
                    "read" -> Act(Act.Verb.Read, action.optString("name").ifEmpty { fileName(action.optString("path")) })
                    "listFiles" -> Act(Act.Verb.Read, fileName(action.optString("path").ifEmpty { "." }))
                    "search" -> Act(Act.Verb.Search, action.optString("query").take(50))
                    else -> Act(Act.Verb.Run, unwrap(item.optString("command")).take(60))
                }
            }
            "fileChange" -> {
                val change = item.optJSONArray("changes")?.objects()?.firstOrNull()
                val verb =
                    when (change?.optJSONObject("kind")?.optString("type")) {
                        "add" -> Act.Verb.Write
                        "delete" -> Act.Verb.Delete
                        else -> Act.Verb.Edit
                    }
                if (change == null) Act(Act.Verb.Edit) else Act(verb, fileName(change.optString("path")))
            }
            "webSearch" -> Act(Act.Verb.SearchWeb, item.optString("query").take(50))
            "imageView" -> Act(Act.Verb.Read, fileName(item.optString("path")))
            "mcpToolCall", "dynamicToolCall" -> Act(Act.Verb.Tool, item.optString("tool").take(60))
            else -> null
        }

    companion object {
        /** The command inside Codex's shell wrapper: `/bin/bash -lc 'ls -la'` is `ls -la`. */
        fun unwrap(command: String): String {
            val m = Regex("^(?:\\S*/)?(?:ba|z)?sh -l?c (.+)$", RegexOption.DOT_MATCHES_ALL).find(command.trim()) ?: return command.trim()
            val inner = m.groupValues[1].trim()
            return if (inner.length >= 2 && inner.first() == inner.last() && inner.first() in "'\"") inner.substring(1, inner.length - 1) else inner
        }
    }
}
