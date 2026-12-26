package dev.omalauncher.voice

import dev.omalauncher.linux.shellQuote
import org.json.JSONArray
import org.json.JSONObject

/**
 * Claude Code over stream-json both ways: `claude -p --input-format stream-json`, one user message per prompt,
 * its partial messages as the reply streams, and approvals through `--permission-prompt-tool stdio`.
 */
class ClaudeLink(
    write: (String) -> Unit,
) : AgentLink(write) {
    override val foldsPrompts = true
    override val instructed = true

    private var session: String? = null
    private val asked = HashMap<String, JSONObject>()
    private val taskByTool = HashMap<String, String>()
    private val stopRequests = HashMap<String, String>()
    private var stopping: String? = null
    private var interrupted = false

    override fun command(resume: String?) =
        "exec claude -p --input-format stream-json --output-format stream-json --verbose --include-partial-messages " +
            "--append-system-prompt ${shellQuote(VOICE_PROMPT)} --allowedTools Read,Glob,Grep,WebSearch,WebFetch " +
            "--permission-prompt-tool stdio" + (resume?.let { " --resume ${shellQuote(it)}" } ?: "")

    override fun open(resume: String?): List<LinkEvent> {
        session = resume
        // As the Agent SDK opens a session.
        send(json("type" to "control_request", "request_id" to "init", "request" to json("subtype" to "initialize")))
        // Claude Code says nothing until the first prompt.
        return listOf(LinkEvent.Ready)
    }

    override fun prompt(text: String) = send(json("type" to "user", "message" to json("role" to "user", "content" to text)))

    override fun cancel() {
        val id = "stop${System.nanoTime()}"
        stopping = id
        interrupted = true
        send(json("type" to "control_request", "request_id" to id, "request" to json("subtype" to "interrupt", "cancel_queued" to true)))
    }

    override fun canStopSubagent(id: String) = stopRefusal(id, stoppable = true) == null

    override fun stopSubagent(id: String): SubagentStopResult {
        stopRefusal(id, stoppable = true)?.let { return SubagentStopResult.Refused(it) }
        val request = "stop-task-${System.nanoTime()}"
        stopRequests[request] = id
        send(json("type" to "control_request", "request_id" to request, "request" to json("subtype" to "stop_task", "task_id" to id)))
        return SubagentStopResult.Stopped
    }

    override fun answer(
        id: String,
        allow: Boolean,
        always: Boolean,
        instead: String?,
    ): Boolean {
        val input = asked.remove(id) ?: JSONObject()
        val response =
            if (allow) {
                json("behavior" to "allow", "updatedInput" to input)
            } else {
                json("behavior" to "deny", "message" to (instead?.let { "The user said no, and said: $it" } ?: "The user said no to this."))
            }
        permit(id, response)
        return true
    }

    private fun send(message: JSONObject) = write(message.toString())

    private fun respond(response: JSONObject) = send(json("type" to "control_response", "response" to response))

    private fun permit(
        id: String,
        response: JSONObject,
    ) = respond(json("subtype" to "success", "request_id" to id, "response" to response))

    private fun question(
        id: String,
        input: JSONObject,
    ): List<LinkEvent> {
        val steps =
            input.optJSONArray("questions")?.objects().orEmpty().map { q ->
                val choices = q.optJSONArray("options")?.objects().orEmpty().map { QuestionForm.Choice(it.optString("label"), it.optString("label")) }
                QuestionForm.Step(q.optString("question"), q.optString("question"), choices, many = q.optBoolean("multiSelect"))
            }
        if (steps.isEmpty()) {
            permit(id, json("behavior" to "deny", "message" to "There was no question to ask."))
            return emptyList()
        }
        return ask(
            id,
            QuestionForm(steps) { result ->
                when (result) {
                    is QuestionForm.Result.Answered -> {
                        val answers = JSONObject()
                        for (k in result.content.keys()) {
                            val v = result.content.get(k)
                            answers.put(k, if (v is JSONArray) (0 until v.length()).joinToString(", ") { v.optString(it) } else v)
                        }
                        permit(id, json("behavior" to "allow", "updatedInput" to JSONObject(input.toString()).put("answers", answers)))
                    }
                    QuestionForm.Result.Declined -> permit(id, json("behavior" to "deny", "message" to "The user skipped the question."))
                    QuestionForm.Result.Withdrawn -> Unit
                }
            },
        )
    }

    override fun read(ev: JSONObject): List<LinkEvent> {
        val events = events(ev)
        return if (stopping == null) events else events.filterNot(LinkEvent::isProgress)
    }

    private fun events(ev: JSONObject): List<LinkEvent> {
        val out = ArrayList<LinkEvent>()
        ev.optString("session_id").takeIf { it.isNotEmpty() && it != session }?.let {
            session = it
            out += LinkEvent.Session(it)
        }
        when (ev.optString("type")) {
            "system" ->
                when (ev.optString("subtype")) {
                    "init" -> out += LinkEvent.Ready
                    "api_retry" -> out += LinkEvent.Retrying(ev.optString("error", "network"))
                    "task_started", "task_updated", "task_progress", "task_notification" ->
                        ev.idOrNull("task_id")?.let { out += taskEvent(ev, it) }
                }
            "stream_event" -> {
                if (ev.idOrNull("agent_id") != null || ev.idOrNull("parent_tool_use_id") != null) return out
                val e = ev.optJSONObject("event") ?: return out
                when (e.optString("type")) {
                    "content_block_delta" ->
                        when (e.optJSONObject("delta")?.optString("type")) {
                            "text_delta" -> out += LinkEvent.Text(e.getJSONObject("delta").optString("text"))
                            "thinking_delta" -> out += LinkEvent.Thinking(e.getJSONObject("delta").optString("thinking"))
                        }
                    "content_block_start" ->
                        if (e.optJSONObject("content_block")?.optString("type") == "tool_use") out += LinkEvent.Working
                }
            }
            // The whole message, tool inputs included: each tool call is a step.
            "assistant" ->
                ev.optJSONObject("message")?.optJSONArray("content")?.objects()?.filter { it.optString("type") == "tool_use" }?.forEach {
                    val name = it.optString("name")
                    val input = it.optJSONObject("input") ?: JSONObject()
                    val images = if (name == "Read") listOfNotNull(input.optString("file_path").takeIf(::isImage)) else emptyList()
                    out += LinkEvent.Step(Steps.label(name, input), images, nodeOf(ev))
                }
            "control_response" -> {
                val response = ev.optJSONObject("response") ?: JSONObject()
                val request = response.optString("request_id")
                if (request == stopping) stopping = null
                val node = stopRequests.remove(request)
                if (node != null && response.optString("subtype") == "error") {
                    out += LinkEvent.SubagentStopRefused(node, subagents[node]?.label.orEmpty(), response.optString("error"))
                }
            }
            "control_cancel_request" -> {
                val id = ev.optString("request_id")
                if (asked.remove(id) != null) out += LinkEvent.Withdrawn(id) else out += withdrawQuestion(id)
            }
            "result" -> {
                val stopped = interrupted
                interrupted = false
                out +=
                    if (ev.optString("terminal_reason").startsWith("aborted")) {
                        LinkEvent.Done(cancelled = true, stopped = stopped)
                    } else if (ev.optBoolean("is_error")) {
                        LinkEvent.Done(error = ev.optString("result").ifEmpty { ev.optString("subtype") })
                    } else {
                        LinkEvent.Done()
                    }
            }
            "control_request" -> {
                val id = ev.optString("request_id")
                val req = ev.optJSONObject("request") ?: JSONObject()
                if (req.optString("subtype") != "can_use_tool") {
                    respond(json("subtype" to "error", "request_id" to id, "error" to "not supported"))
                } else {
                    val name = req.optString("tool_name")
                    val input = req.optJSONObject("input") ?: JSONObject()
                    if (name == "AskUserQuestion") return out + question(id, input)
                    asked[id] = input
                    val detail = input.firstString("command", "file_path", "url", "pattern")
                    out += LinkEvent.Ask(id, Steps.label(name, input), detail, Steps.alwaysKey(name, input.optString("command")))
                }
            }
        }
        return out
    }

    private fun taskEvent(
        ev: JSONObject,
        id: String,
    ): List<LinkEvent> =
        when (ev.optString("subtype")) {
            "task_started" -> {
                ev.idOrNull("tool_use_id")?.let { taskByTool[it] = id }
                subagent(id, ev.idOrNull("parent_task_id"), ev.optString("description"), SubagentStatus.RUNNING, null)
            }
            "task_updated" -> {
                val patch = ev.optJSONObject("patch") ?: JSONObject()
                subagent(id, null, patch.optString("description"), patch.idOrNull("status")?.let(::claudeStatus), patch.optString("error"))
            }
            "task_progress" -> subagent(id, null, ev.optString("description"), null, ev.optString("summary"))
            else -> subagent(id, null, "", claudeStatus(ev.optString("status")), ev.optString("summary"))
        }

    private fun nodeOf(ev: JSONObject): String? =
        ev.idOrNull("agent_id") ?: ev.idOrNull("parent_tool_use_id")?.let { taskByTool[it] ?: it }

    private fun claudeStatus(wire: String): SubagentStatus =
        when (wire) {
            "pending", "running" -> SubagentStatus.RUNNING
            "completed" -> SubagentStatus.DONE
            "failed" -> SubagentStatus.FAILED
            "killed", "stopped" -> SubagentStatus.CANCELLED
            "paused" -> SubagentStatus.IDLE
            else -> SubagentStatus.UNKNOWN
        }
}
