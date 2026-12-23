package dev.omalauncher.voice

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLinkTest {
    private val written = ArrayList<JSONObject>()
    private val write: (String) -> Unit = { written += JSONObject(it) }

    @Test fun claudeStreamsATurn() {
        val link = ClaudeLink(write)
        link.open(null)
        assertEquals("initialize", written.single().getJSONObject("request").getString("subtype"))
        link.prompt("hi")
        assertEquals("hi", written.last().getJSONObject("message").getString("content"))
        val events =
            listOf(
                """{"type":"system","subtype":"init","session_id":"s1"}""",
                """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Two plus"}},"session_id":"s1","parent_tool_use_id":null}""",
                """{"type":"stream_event","event":{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","name":"Read"}},"session_id":"s1","parent_tool_use_id":null}""",
                """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Read","input":{"file_path":"/root/.config/omalauncher/widgets/.preview/a.owl.png"}}]},"session_id":"s1","parent_tool_use_id":null}""",
                """{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"nope"}},"session_id":"s1","parent_tool_use_id":"t9"}""",
                """{"type":"result","subtype":"success","is_error":false,"session_id":"s1"}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Session("s1"),
                LinkEvent.Ready,
                LinkEvent.Text("Two plus"),
                LinkEvent.Working,
                LinkEvent.Step(Act(Act.Verb.Read, "a.owl.png"), listOf("/root/.config/omalauncher/widgets/.preview/a.owl.png")),
                LinkEvent.Done(),
            ),
            events,
        )
        assertTrue(link.command("s1").endsWith("--resume 's1'"))
    }

    @Test fun claudeAsksAndIsAnswered() {
        val link = ClaudeLink(write)
        val ask =
            link.read(
                """{"type":"control_request","request_id":"r1","request":{"subtype":"can_use_tool","tool_name":"Bash","input":{"command":"cd w && rm -rf build","description":"Clean"}}}""",
            ).single() as LinkEvent.Ask
        assertEquals(LinkEvent.Ask("r1", Act(Act.Verb.Run, "Clean"), "cd w && rm -rf build", "Bash:cd rm"), ask)
        assertTrue(link.answer("r1", false, false, "keep it"))
        val resp = written.last().getJSONObject("response")
        assertEquals("r1", resp.getString("request_id"))
        assertEquals("deny", resp.getJSONObject("response").getString("behavior"))
        assertTrue(resp.getJSONObject("response").getString("message").endsWith("keep it"))
        link.read("""{"type":"control_request","request_id":"r2","request":{"subtype":"can_use_tool","tool_name":"Read","input":{"file_path":"/a"}}}""")
        link.answer("r2", true, false, null)
        val allow = written.last().getJSONObject("response").getJSONObject("response")
        assertEquals("/a", allow.getJSONObject("updatedInput").getString("file_path"))
    }

    @Test fun claudeFailedTurn() {
        val link = ClaudeLink(write)
        assertEquals(
            listOf(LinkEvent.Done(error = "Not logged in · Please run /login")),
            link.read("""{"type":"result","subtype":"success","is_error":true,"result":"Not logged in · Please run /login"}"""),
        )
    }

    @Test fun acpOpensPromptsAndAsks() {
        val link = AcpLink(write, "grok agent stdio")
        link.open(null)
        assertEquals("initialize", written.last().getString("method"))
        link.prompt("build it")
        assertEquals(1, written.size)
        assertTrue(link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""").isEmpty())
        assertEquals("session/new", written.last().getString("method"))
        assertEquals(listOf(LinkEvent.Session("g1"), LinkEvent.Ready), link.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"g1"}}"""))
        val prompt = written.last()
        assertEquals("session/prompt", prompt.getString("method"))
        val text = prompt.getJSONObject("params").getJSONArray("prompt").getJSONObject(0).getString("text")
        assertTrue("the first prompt says how to talk", text.startsWith("(You are talking") && text.endsWith("build it"))
        link.prompt("and again")
        assertEquals(prompt.toString(), written.last().toString())

        assertEquals(
            listOf(LinkEvent.Text("On it.")),
            link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"g1","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"On it."}}}}"""),
        )
        assertEquals(
            listOf(LinkEvent.Working, LinkEvent.Step(Act(Act.Verb.Read, "p.png"), listOf("/root/p.png"))),
            link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"g1","update":{"sessionUpdate":"tool_call","toolCallId":"t1","title":"Read p.png","kind":"read","locations":[{"path":"/root/p.png"}]}}}"""),
        )
        val ask =
            link.read(
                """{"jsonrpc":"2.0","id":7,"method":"session/request_permission","params":{"sessionId":"g1","toolCall":{"title":"rm","kind":"execute","rawInput":{"command":"rm -rf b"}},"options":[{"optionId":"a1","kind":"allow_once"},{"optionId":"a2","kind":"allow_always"},{"optionId":"r1","kind":"reject_once"}]}}""",
            ).single() as LinkEvent.Ask
        assertEquals(LinkEvent.Ask("p7", Act(Act.Verb.Run, "rm"), "rm -rf b", "Bash:rm"), ask)
        assertFalse("ACP can't take words with a refusal", link.answer("p7", true, true, null))
        assertEquals(7, written.last().getInt("id"))
        assertEquals("the app keeps the always itself", "a1", written.last().getJSONObject("result").getJSONObject("outcome").getString("optionId"))

        link.read("""{"jsonrpc":"2.0","id":8,"method":"fs/read_text_file","params":{}}""")
        assertEquals(-32601, written.last().getJSONObject("error").getInt("code"))

        assertEquals(listOf(LinkEvent.Done()), link.read("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}"""))
        assertEquals("and again", written.last().getJSONObject("params").getJSONArray("prompt").getJSONObject(0).getString("text"))
    }

    private fun grokAtWork(): AcpLink {
        val link = VOICE_LINKS.getValue("grok")(write) as AcpLink
        link.open(null)
        link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        link.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"g1"}}""")
        link.prompt("play it")
        link.prompt("what's going on?")
        assertEquals("_x.ai/interject", written.last().getString("method"))
        assertEquals("what's going on?", written.last().getJSONObject("params").getString("text"))
        return link
    }

    private fun lastPrompt() = written.last { it.optString("method") == "session/prompt" }.getJSONObject("params").getJSONArray("prompt").getJSONObject(0).getString("text")

    @Test fun grokTakesAMessageIntoTheRunningTask() {
        val link = grokAtWork()
        assertEquals(listOf(LinkEvent.Folded), link.read("""{"jsonrpc":"2.0","id":4,"result":{"result":{"status":"queued"}}}"""))
        assertEquals(listOf(LinkEvent.Done()), link.read("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}"""))
        link.prompt("next")
        assertEquals("next", lastPrompt())
    }

    @Test fun grokWithoutInterjectGetsTheMessageAfterTheTask() {
        val link = grokAtWork()
        assertTrue(link.read("""{"jsonrpc":"2.0","id":4,"error":{"code":-32601,"message":"Method not found"}}""").isEmpty())
        assertTrue(lastPrompt().endsWith("play it"))
        link.read("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}""")
        assertEquals("what's going on?", lastPrompt())
    }

    @Test fun grokAnswersAMessageThatCameAsTheTaskEnded() {
        val link = grokAtWork()
        assertEquals(listOf(LinkEvent.Done()), link.read("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"end_turn"}}"""))
        assertTrue(link.read("""{"jsonrpc":"2.0","id":4,"result":{"result":{"status":"queued"}}}""").isEmpty())
        fun ended(prompt: String) = link.read("""{"jsonrpc":"2.0","method":"_x.ai/session_notification","params":{"sessionId":"g1","update":{"sessionUpdate":"turn_completed","prompt_id":"$prompt","stop_reason":"end_turn"}}}""")
        assertTrue(ended("6033476a").isEmpty())
        assertEquals(listOf(LinkEvent.Done()), ended("interject-fallback-01a2"))
        assertTrue(ended("interject-fallback-01a2").isEmpty())
    }

    @Test fun grokStoppedTakesTheNextMessageAsANewPrompt() {
        val link = grokAtWork()
        link.cancel()
        assertTrue("a stopped message isn't sent again", link.read("""{"jsonrpc":"2.0","id":4,"error":{"code":-32601,"message":"Method not found"}}""").isEmpty())
        link.prompt("something else")
        assertEquals("Grok drops what's put into a stopped turn", "session/cancel", written.last().getString("method"))
        assertEquals(listOf(LinkEvent.Done(cancelled = true, stopped = true)), link.read("""{"jsonrpc":"2.0","id":3,"result":{"stopReason":"cancelled"}}"""))
        assertEquals("something else", lastPrompt())
    }

    @Test fun grokStepsSayWhatTheyDo() {
        fun step(
            name: String,
            kind: String,
            input: String,
        ) = AcpLink(write, "grok agent stdio")
            .read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"g1","update":{"sessionUpdate":"tool_call","toolCallId":"c1","title":"$name","rawInput":$input,"_meta":{"x.ai/tool":{"version":1,"name":"$name","kind":"$kind"}}}}}""")
            .last()
        assertEquals(LinkEvent.Step(Act(Act.Verb.Run, "List widgets")), step("run_terminal_command", "execute", """{"command":"ls w","description":"List widgets"}"""))
        assertEquals(LinkEvent.Step(Act(Act.Verb.Run, "ls w")), step("run_terminal_command", "execute", """{"command":"ls w"}"""))
        assertEquals(LinkEvent.Step(Act(Act.Verb.Read, "a.owl")), step("read_file", "read", """{"target_file":"/root/w/a.owl"}"""))
        assertEquals(LinkEvent.Step(Act(Act.Verb.Read, "p.png"), listOf("/root/w/p.png")), step("read_file", "read", """{"target_file":"w/p.png"}"""))
        assertEquals(LinkEvent.Step(Act(Act.Verb.Read, "w")), step("list_dir", "list", """{"target_directory":"/root/w"}"""))
        assertEquals(LinkEvent.Step(Act(Act.Verb.Search, "tower")), step("grep", "search", """{"pattern":"tower"}"""))
        assertEquals(LinkEvent.Step(Act(Act.Verb.Tool, "todo_write")), step("todo_write", "other", "{}"))
    }

    @Test fun thinkingIsWork() {
        assertEquals(
            listOf(LinkEvent.Thinking("Hmm")),
            AcpLink(write, "grok agent stdio").read(
                """{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"g1","update":{"sessionUpdate":"agent_thought_chunk","content":{"type":"text","text":"Hmm"}}}}""",
            ),
        )
        assertEquals(
            listOf(LinkEvent.Thinking("Hmm")),
            ClaudeLink(write).read(
                """{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Hmm"}},"parent_tool_use_id":null}""",
            ),
        )
    }

    @Test fun acpAsksAboutAnEditNamedInItsDiff() {
        val link = AcpLink(write, "hermes-acp")
        // Hermes 0.23.1: no locations, the path in rawInput.arguments and in the diff, and a title of its own.
        val ask =
            link.read(
                """{"jsonrpc":"2.0","id":0,"method":"session/request_permission","params":{"options":[{"kind":"allow_once","name":"Allow once","optionId":"allow_once"},{"kind":"reject_once","name":"Deny","optionId":"deny"}],"sessionId":"h1","toolCall":{"content":[{"newText":"hello\n","path":"/tmp/eval/AGENTS.md","type":"diff"}],"kind":"edit","rawInput":{"tool":"write_file","arguments":{"path":"/tmp/eval/AGENTS.md","content":"hello\n"}},"status":"pending","title":"Approve edit: /tmp/eval/AGENTS.md","toolCallId":"edit-approval-1"}}}""",
            ).single() as LinkEvent.Ask
        assertEquals(LinkEvent.Ask("p0", Act(Act.Verb.Edit, "AGENTS.md"), "/tmp/eval/AGENTS.md", "acp:edit"), ask)
    }

    @Test fun acpAsksTheUserAQuestion() {
        val link = AcpLink(write, "hermes-acp")
        link.open(null)
        // Forms are offered: without them Hermes asks as a permission request with its choices as "allow" options.
        assertTrue(written.last().getJSONObject("params").getJSONObject("clientCapabilities").getJSONObject("elicitation").has("form"))
        // Hermes's clarify tool (acp_adapter/elicitation.py build_clarify_elicitation).
        val question =
            link.read(
                """{"jsonrpc":"2.0","id":4,"method":"elicitation/create","params":{"sessionId":"h1","mode":"form","message":"Which theme?","requestedSchema":{"type":"object","properties":{"answer":{"type":"string","enum":["Nord (Recommended)","Gruvbox"]}},"required":["answer"]}}}""",
            )
        assertEquals(listOf(LinkEvent.Question("q4", "Which theme?", listOf("Nord (Recommended)", "Gruvbox"))), question)
        link.answerQuestion("q4", "the dark one")
        assertEquals(4, written.last().getInt("id"))
        val result = written.last().getJSONObject("result")
        assertEquals("accept", result.getString("action"))
        assertEquals("the dark one", result.getJSONObject("content").getString("answer"))

        link.read(
            """{"jsonrpc":"2.0","id":5,"method":"elicitation/create","params":{"sessionId":"h1","mode":"form","message":"Which?","requestedSchema":{"type":"object","properties":{"answer":{"type":"array","items":{"type":"string","enum":["a","b"]}}}}}}""",
        )
        link.answerQuestion("q5", "a")
        assertEquals("a", written.last().getJSONObject("result").getJSONObject("content").getJSONArray("answer").getString(0))
        assertEquals(listOf(LinkEvent.Question("q6", "Name?", emptyList())), link.read("""{"jsonrpc":"2.0","id":6,"method":"elicitation/create","params":{"message":"Name?","requestedSchema":{"properties":{"name":{"type":"string"}}}}}"""))
        link.answerQuestion("q6", null)
        assertEquals("decline", written.last().getJSONObject("result").getString("action"))

        assertTrue(
            link.read("""{"jsonrpc":"2.0","id":7,"method":"elicitation/create","params":{"message":"Sign up","requestedSchema":{"properties":{"a":{"type":"string"},"b":{"type":"string"}}}}}""").isEmpty(),
        )
        assertEquals(7, written.last().getInt("id"))
        assertEquals("decline", written.last().getJSONObject("result").getString("action"))
    }

    @Test fun acpDropsCopilotsFileNotice() {
        val link = AcpLink(write, "copilot --acp")
        fun chunk(text: String) = link.read(JSONObject().put("jsonrpc", "2.0").put("method", "session/update").put("params", JSONObject().put("update", JSONObject().put("sessionUpdate", "agent_message_chunk").put("content", JSONObject().put("type", "text").put("text", text)))).toString())
        assertTrue(chunk("Info: /root/work/voicetest.txt").isEmpty())
        assertEquals(listOf(LinkEvent.Text("Info: the file is ready.")), chunk("Info: the file is ready."))
        assertEquals(listOf(LinkEvent.Text("I created it.")), chunk("I created it."))
    }

    @Test fun acpResumesOrStartsOver() {
        val link = AcpLink(write, "grok agent stdio")
        link.open("old")
        link.read("""{"jsonrpc":"2.0","id":1,"result":{}}""")
        assertEquals("session/load", written.last().getString("method"))
        assertTrue(
            link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"old"}}}}""").isEmpty(),
        )
        assertEquals(listOf(LinkEvent.ResumeFailed), link.read("""{"jsonrpc":"2.0","id":2,"error":{"code":-32002,"message":"not found"}}"""))
        assertEquals("session/new", written.last().getString("method"))
    }

    @Test fun codexStreamsATurnAndAsks() {
        val link = CodexLink(write)
        link.open(null)
        assertEquals("initialize", written.last().getString("method"))
        assertFalse(written.last().has("jsonrpc"))
        link.read("""{"id":1,"result":{"userAgent":"codex"}}""")
        assertEquals("initialized", written[written.size - 2].getString("method"))
        val start = written.last()
        assertEquals("thread/start", start.getString("method"))
        assertEquals("untrusted", start.getJSONObject("params").getString("approvalPolicy"))
        assertEquals(VOICE_PROMPT, start.getJSONObject("params").getString("developerInstructions"))
        link.prompt("hi")
        assertEquals("thread/start", written.last().getString("method"))
        assertEquals(listOf(LinkEvent.Session("t1"), LinkEvent.Ready), link.read("""{"id":2,"result":{"thread":{"id":"t1"}}}"""))
        val turn = written.last()
        assertEquals("turn/start", turn.getString("method"))
        assertEquals("hi", turn.getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text"))
        link.read("""{"id":3,"result":{"turn":{"id":"u1","status":"inProgress"}}}""")

        val events =
            listOf(
                """{"method":"item/agentMessage/delta","params":{"threadId":"t1","turnId":"u1","itemId":"m1","delta":"Looking."}}""",
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"commandExecution","id":"c1","command":"/bin/bash -lc 'cat notes.md'","commandActions":[{"type":"read","command":"cat notes.md","name":"notes.md","path":"/root/notes.md"}]}}}""",
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"reasoning","id":"r1"}}}""",
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"commandExecution","id":"c2","command":"/bin/bash -lc 'rm -rf build && make'","commandActions":[{"type":"unknown","command":"rm -rf build && make"}]}}}""",
                """{"id":0,"method":"item/commandExecution/requestApproval","params":{"threadId":"t1","turnId":"u1","itemId":"c2","command":"/bin/bash -lc 'rm -rf build && make'"}}""",
                """{"method":"item/agentMessage/delta","params":{"threadId":"t1","turnId":"u1","itemId":"m2","delta":"Done."}}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Text("Looking."),
                LinkEvent.Working,
                LinkEvent.Step(Act(Act.Verb.Read, "notes.md")),
                LinkEvent.Working,
                LinkEvent.Step(Act(Act.Verb.Run, "rm -rf build && make")),
                LinkEvent.Ask("c0", Act(Act.Verb.Run, "rm -rf build && make"), "rm -rf build && make", Steps.commandKey("rm -rf build && make")),
                LinkEvent.Text("\n\nDone."),
            ),
            events,
        )
        assertFalse(link.answer("c0", allow = true, always = true, instead = null))
        assertEquals(0, written.last().getInt("id"))
        assertEquals("acceptForSession", written.last().getJSONObject("result").getString("decision"))
        link.read("""{"id":1,"method":"item/tool/requestUserInput","params":{}}""")
        assertEquals(-32601, written.last().getJSONObject("error").getInt("code"))

        link.prompt("again")
        assertEquals("item/tool/requestUserInput isn't supported", written.last().getJSONObject("error").getString("message"))
        link.cancel()
        assertEquals("turn/interrupt", written.last().getString("method"))
        assertEquals("u1", written.last().getJSONObject("params").getString("turnId"))
        assertEquals(
            listOf(LinkEvent.Done(cancelled = true, stopped = true)),
            link.read("""{"method":"turn/completed","params":{"threadId":"t1","turn":{"id":"u1","status":"interrupted","error":null}}}"""),
        )
        assertEquals("turn/interrupt", written.last().getString("method"))
    }

    @Test fun codexFailsResumesAndRetries() {
        val link = CodexLink(write)
        link.open("old")
        link.read("""{"id":1,"result":{}}""")
        assertEquals("thread/resume", written.last().getString("method"))
        assertEquals("old", written.last().getJSONObject("params").getString("threadId"))
        assertEquals(listOf(LinkEvent.ResumeFailed), link.read("""{"id":2,"error":{"code":-32600,"message":"no rollout found"}}"""))
        assertEquals("thread/start", written.last().getString("method"))
        link.read("""{"id":3,"result":{"thread":{"id":"t2"}}}""")
        link.prompt("hi")
        link.read("""{"id":4,"result":{"turn":{"id":"u1"}}}""")
        assertEquals(
            listOf(LinkEvent.Retrying("stream disconnected")),
            link.read("""{"method":"error","params":{"error":{"message":"stream disconnected"},"willRetry":true,"threadId":"t2","turnId":"u1"}}"""),
        )
        assertTrue(link.read("""{"method":"error","params":{"error":{"message":"401"},"willRetry":false,"threadId":"t2","turnId":"u1"}}""").isEmpty())
        assertEquals(
            listOf(LinkEvent.Done(error = "Not logged in")),
            link.read("""{"method":"turn/completed","params":{"threadId":"t2","turn":{"id":"u1","status":"failed","error":{"message":"Not logged in"}}}}"""),
        )
        assertEquals("ls -la", CodexLink.unwrap("/bin/bash -lc 'ls -la'"))
        assertEquals("echo \"a b\"", CodexLink.unwrap("bash -c 'echo \"a b\"'"))
        assertEquals("git status", CodexLink.unwrap("git status"))
    }

    @Test fun ompsErrorDetailsAndCommandTitle() {
        val link = AcpLink(write, "omp acp")
        link.open(null)
        link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        link.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"s1"}}""")
        link.prompt("hi")
        val call = """{"kind":"execute","title":"${'$'} ls -la","rawInput":{"command":"ls -la","cwd":"/root"}}"""
        assertEquals(
            listOf(LinkEvent.Working, LinkEvent.Step(Act(Act.Verb.Run, "ls -la"))),
            link.read("""{"jsonrpc":"2.0","method":"session/update","params":{"sessionId":"s1","update":{"sessionUpdate":"tool_call",${call.drop(1)}}}"""),
        )
        assertEquals(
            listOf(LinkEvent.Done(error = "No model selected. Use /login, set an API key environment variable.")),
            link.read(
                """{"jsonrpc":"2.0","id":3,"error":{"code":-32603,"message":"Internal error","data":{"details":"No model selected.\n\nUse /login, set an API key environment variable."}}}""",
            ),
        )
    }

    @Test fun piStreamsATurnOneAtATime() {
        val link = PiLink(write)
        assertEquals(listOf(LinkEvent.Ready), link.open(null))
        link.prompt("list files")
        link.prompt("and then?")
        // The second waits: Pi refuses a prompt while it works.
        assertEquals(listOf("prompt"), written.map { it.getString("type") })
        assertEquals("list files", written.last().getString("message"))
        val events =
            listOf(
                """{"id":"v1","type":"response","command":"prompt","success":true,"data":{"disposition":"started"}}""",
                """{"type":"message_update","assistantMessageEvent":{"type":"thinking_delta","contentIndex":0,"delta":"hmm"}}""",
                """{"type":"tool_execution_start","toolCallId":"c1","toolName":"bash","args":{"command":"ls"}}""",
                """{"type":"tool_execution_start","toolCallId":"c2","toolName":"read","args":{"path":"w/a.png"}}""",
                """{"type":"message_update","assistantMessageEvent":{"type":"text_delta","contentIndex":1,"delta":"One file."}}""",
                """{"type":"message_end","message":{"role":"assistant","content":[],"stopReason":"stop"}}""",
                """{"type":"agent_settled","aborted":false}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Working,
                LinkEvent.Step(Act(Act.Verb.Run, "ls")),
                LinkEvent.Working,
                LinkEvent.Step(Act(Act.Verb.Read, "a.png"), listOf("/root/w/a.png")),
                LinkEvent.Text("One file."),
                LinkEvent.Done(),
            ),
            events,
        )
        assertEquals(listOf("get_state", "prompt"), written.drop(1).map { it.getString("type") })
        assertEquals("and then?", written.last().getString("message"))
        assertEquals(
            listOf(LinkEvent.Session("/root/.pi/agent/sessions/x/s.jsonl")),
            link.read("""{"id":"v2","type":"response","command":"get_state","success":true,"data":{"sessionFile":"/root/.pi/agent/sessions/x/s.jsonl","messageCount":4}}"""),
        )
        link.cancel()
        assertEquals("abort", written.last().getString("type"))
        assertEquals(listOf(LinkEvent.Done(cancelled = true, stopped = true)), link.read("""{"type":"agent_settled","aborted":true}"""))
        link.read("""{"type":"extension_ui_request","id":"u1","method":"confirm","title":"Sure?"}""")
        assertTrue(written.last().getBoolean("cancelled"))
        assertFalse(link.answer("x", true, false, null))
    }

    @Test fun piFailsAndResumes() {
        val link = PiLink(write)
        link.open(null)
        link.prompt("hi")
        assertEquals(
            listOf(LinkEvent.Done(error = "No API key found for the selected model.")),
            link.read("""{"id":"v1","type":"response","command":"prompt","success":false,"error":"No API key found for the selected model.\n\nUse /login to log into a provider."}"""),
        )
        link.prompt("again")
        link.read("""{"id":"v3","type":"response","command":"prompt","success":true,"data":{"disposition":"started"}}""")
        link.read("""{"type":"message_end","message":{"role":"assistant","content":[],"stopReason":"error","errorMessage":"404: model not found"}}""")
        assertEquals(listOf(LinkEvent.Retrying("529 overloaded")), link.read("""{"type":"auto_retry_start","attempt":1,"errorMessage":"529 overloaded"}"""))
        assertEquals(listOf(LinkEvent.Done(error = "404: model not found")), link.read("""{"type":"agent_settled","aborted":false}"""))

        written.clear()
        val resumed = PiLink(write)
        assertTrue(resumed.open("/s/old.jsonl").isEmpty())
        assertEquals("/s/old.jsonl", written.single().getString("sessionPath"))
        assertTrue(resumed.read("""{"id":"v1","type":"response","command":"switch_session","success":true,"data":{"cancelled":false}}""").isEmpty())
        assertEquals(
            listOf(LinkEvent.ResumeFailed, LinkEvent.Ready),
            resumed.read("""{"id":"v2","type":"response","command":"get_state","success":true,"data":{"messageCount":0}}"""),
        )
        val failed = PiLink(write)
        failed.open("/nope/x.jsonl")
        assertEquals(
            listOf(LinkEvent.ResumeFailed, LinkEvent.Ready),
            failed.read("""{"id":"v1","type":"response","command":"switch_session","success":false,"error":"ENOENT"}"""),
        )
    }

    @Test fun alwaysCoversEachProgram() {
        val always = setOf(Steps.alwaysKey("Bash", "cd ~/w && curl -s x | head -c 3; echo"))
        assertEquals(setOf("cd", "curl", "head", "echo"), Steps.programs("cd ~/w && curl -s x | head -c 3; echo"))
        assertTrue(Steps.covered(Steps.alwaysKey("Bash", "curl y | head"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "cd w && rm -rf build"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "FOO=1 cd x; echo $(whoami)"), always))
    }

    @Test fun aProgramAllowedOnceDoesntCoverWhatItsArgumentsRun() {
        val always = setOf(Steps.alwaysKey("Bash", "cat notes.txt"), Steps.alwaysKey("Bash", "ls -la"))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "cat <(rm -rf ~/x)"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "ls >(sh)"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "{ rm -rf ~; }"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "ls; ( rm -rf ~ )"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "if true; then rm -rf ~; fi"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "cat <<EOF\nrm\nEOF"), always))
        assertTrue(Steps.covered(Steps.alwaysKey("Bash", "cat a.txt | ls"), always))
    }

    @Test fun aCommandThatRunsOthersIsAllowedOnlyExactly() {
        for (command in listOf("env rm -rf ~", "/usr/bin/env rm -rf ~", "\"env\" rm -rf ~", "xargs rm", "find . -exec rm {} +", "python3 -c 'import os'", "sh -c 'rm -rf ~'")) {
            assertTrue(command, Steps.commandKey(command).startsWith(Steps.EXACT_COMMAND))
        }
        val always = setOf(Steps.alwaysKey("Bash", "python3 build.py"))
        assertTrue(Steps.covered(Steps.alwaysKey("Bash", " python3 build.py "), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "python3 build.py --clean"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "python3 -c 'import shutil'"), always))
    }

    @Test fun anOldGrantOfAWrapperCoversNothingNew() {
        val always = setOf("Bash:env sh", "Bash:find")
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "env rm -rf ~"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "find . -delete"), always))
    }

    @Test fun aProgramAllowedByNameDoesntCoverAFileOfThatNameOrAnExpansion() {
        val always = setOf(Steps.alwaysKey("Bash", "cat notes.txt"), Steps.alwaysKey("Bash", "./build.sh --fast"))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "./cat notes.txt"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "/tmp/x/cat notes.txt"), always))
        assertFalse(Steps.covered(Steps.alwaysKey("Bash", "other/build.sh"), always))
        assertTrue(Steps.covered(Steps.alwaysKey("Bash", "./build.sh"), always))
        for (command in listOf("\$X -rf ~", "\${CMD} -rf ~", "ca* notes.txt", "~/bin/cat x", "\"my tool\" x")) {
            assertTrue(command, Steps.commandKey(command).startsWith(Steps.EXACT_COMMAND))
        }
    }

    @Test fun aLineThatIsntJsonIsDroppedBeforeTheLinkSeesIt() {
        assertEquals(null, AgentLink.parse("Loading model..."))
        assertTrue(ClaudeLink(write).read("Loading model...").isEmpty())
    }

    private fun ClaudeLink.feed(vararg lines: String): List<LinkEvent> = lines.flatMap { read(it) }

    @Test fun nestedSubagentsBuildATwoLevelTree() {
        val link = ClaudeLink(write)
        val events =
            link.feed(
                """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Agent","input":{"description":"Map the repo","prompt":"look"}}]},"parent_tool_use_id":null,"session_id":"s1"}""",
                """{"type":"system","subtype":"task_started","task_id":"a1","tool_use_id":"toolu_A","description":"Map the repo","subagent_type":"Explore","spawn_depth":1,"session_id":"s1"}""",
                """{"type":"system","subtype":"task_started","task_id":"b1","parent_task_id":"a1","tool_use_id":"toolu_B","description":"Read the parser","spawn_depth":2,"session_id":"s1"}""",
                """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Read","input":{"file_path":"/w/w.kt"}}]},"agent_id":"a1","parent_tool_use_id":"toolu_A","session_id":"s1"}""",
                """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Grep","input":{"pattern":"fun parse"}}]},"agent_id":"b1","parent_tool_use_id":"toolu_B","session_id":"s1"}""",
                """{"type":"system","subtype":"task_notification","task_id":"b1","status":"completed","summary":"Parser read","output_file":"/o/b1","session_id":"s1"}""",
                """{"type":"system","subtype":"task_notification","task_id":"a1","status":"completed","summary":"Repo mapped","output_file":"/o/a1","session_id":"s1"}""",
                """{"type":"result","subtype":"success","is_error":false,"session_id":"s1"}""",
            )
        assertEquals(
            listOf(
                LinkEvent.Session("s1"),
                LinkEvent.Step(Act(Act.Verb.Subtask, "Map the repo")),
                LinkEvent.Subagent("a1", null, "Map the repo", SubagentStatus.RUNNING),
                LinkEvent.Subagent("b1", "a1", "Read the parser", SubagentStatus.RUNNING),
                LinkEvent.Step(Act(Act.Verb.Read, "w.kt"), emptyList(), "a1"),
                LinkEvent.Step(Act(Act.Verb.Search, "fun parse"), emptyList(), "b1"),
                LinkEvent.Subagent("b1", "a1", "Read the parser", SubagentStatus.DONE, "Parser read"),
                LinkEvent.Subagent("a1", null, "Map the repo", SubagentStatus.DONE, "Repo mapped"),
                LinkEvent.Done(),
            ),
            events,
        )
    }

    @Test fun eventsWithoutAParentStayTopLevelAndTheAgentToolIsASubtask() {
        val link = ClaudeLink(write)
        val events =
            link.feed(
                """{"type":"system","subtype":"task_started","task_id":"x1","parent_task_id":null,"tool_use_id":"toolu_X","description":"One","session_id":"s1"}""",
                """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Task","input":{"description":"Two"}},{"type":"tool_use","name":"Agent","input":{"description":"Three"}}]},"parent_tool_use_id":null,"session_id":"s1"}""",
            )
        assertEquals(
            listOf(
                LinkEvent.Session("s1"),
                LinkEvent.Subagent("x1", null, "One", SubagentStatus.RUNNING),
                LinkEvent.Step(Act(Act.Verb.Subtask, "Two")),
                LinkEvent.Step(Act(Act.Verb.Subtask, "Three")),
            ),
            events,
        )
    }

    @Test fun aMessageWithoutAgentIdIsAttributedThroughTheCallThatStartedIt() {
        val link = ClaudeLink(write)
        val events =
            link.feed(
                """{"type":"system","subtype":"task_started","task_id":"c1","tool_use_id":"toolu_C","description":"Older","session_id":"s1"}""",
                """{"type":"assistant","message":{"content":[{"type":"tool_use","name":"Bash","input":{"command":"ls"}}]},"parent_tool_use_id":"toolu_C","session_id":"s1"}""",
            )
        assertEquals(LinkEvent.Step(Act(Act.Verb.Run, "ls"), emptyList(), "c1"), events.last())
    }

    @Test fun subagentTextIsStillNotForwarded() {
        val link = ClaudeLink(write)
        val events =
            link.feed(
                """{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"inner"}},"agent_id":"a1","session_id":"s1"}""",
            )
        assertEquals(listOf(LinkEvent.Session("s1")), events)
    }

    @Test fun progressAndNotificationsEmitOnlyWhatChanged() {
        val link = ClaudeLink(write)
        val events =
            link.feed(
                """{"type":"system","subtype":"task_started","task_id":"p1","tool_use_id":"toolu_P","description":"Scan","session_id":"s1"}""",
                """{"type":"system","subtype":"task_progress","task_id":"p1","description":"Scan","summary":"3 files","session_id":"s1"}""",
                """{"type":"system","subtype":"task_progress","task_id":"p1","description":"Scan","summary":"3 files","session_id":"s1"}""",
                """{"type":"system","subtype":"task_progress","task_id":"p1","description":"Scan","summary":"9 files","session_id":"s1"}""",
                """{"type":"system","subtype":"task_updated","task_id":"p1","patch":{"status":"paused"},"session_id":"s1"}""",
                """{"type":"system","subtype":"task_notification","task_id":"p1","status":"stopped","summary":"Stopped","session_id":"s1"}""",
                """{"type":"system","subtype":"task_started","task_id":"q1","description":"Build","session_id":"s1"}""",
                """{"type":"system","subtype":"task_notification","task_id":"q1","status":"failed","summary":"No","session_id":"s1"}""",
            )
        assertEquals(
            listOf(
                LinkEvent.Session("s1"),
                LinkEvent.Subagent("p1", null, "Scan", SubagentStatus.RUNNING),
                LinkEvent.Subagent("p1", null, "Scan", SubagentStatus.RUNNING, "3 files"),
                LinkEvent.Subagent("p1", null, "Scan", SubagentStatus.RUNNING, "9 files"),
                LinkEvent.Subagent("p1", null, "Scan", SubagentStatus.IDLE, "9 files"),
                LinkEvent.Subagent("p1", null, "Scan", SubagentStatus.CANCELLED, "Stopped"),
                LinkEvent.Subagent("q1", null, "Build", SubagentStatus.RUNNING),
                LinkEvent.Subagent("q1", null, "Build", SubagentStatus.FAILED, "No"),
            ),
            events,
        )
    }

    @Test fun claudeTaskEventsThatNameNoTaskAreIgnored() {
        val link = ClaudeLink(write)
        val events =
            link.feed(
                """{"type":"system","subtype":"task_started","description":"Ghost","session_id":"s1"}""",
                """{"type":"system","subtype":"task_started","task_id":"","description":"Ghost","session_id":"s1"}""",
                """{"type":"system","subtype":"task_progress","description":"Ghost","summary":"3 files","session_id":"s1"}""",
                """{"type":"system","subtype":"task_updated","patch":{"status":"paused"},"session_id":"s1"}""",
                """{"type":"system","subtype":"task_notification","status":"completed","summary":"Done","session_id":"s1"}""",
            )
        assertEquals(listOf(LinkEvent.Session("s1")), events)
        assertFalse(link.canStopSubagent(""))
    }

    private fun codexInTurn(): CodexLink {
        val link = CodexLink(write)
        link.open(null)
        link.read("""{"id":1,"result":{"userAgent":"codex"}}""")
        link.read("""{"id":2,"result":{"thread":{"id":"t1"}}}""")
        link.prompt("map it")
        link.read("""{"id":3,"result":{"turn":{"id":"u1","status":"inProgress"}}}""")
        return link
    }

    @Test fun codexSubagentsBuildATwoLevelTreeAndTheMainTurnEndsOnlyOnItsOwn() {
        val link = codexInTurn()
        val events =
            listOf(
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"collabAgentToolCall","id":"k1","tool":"spawnAgent","status":"inProgress","senderThreadId":"t1","receiverThreadIds":["t2"],"prompt":"Map the repo\nlist every file","model":"gpt-5","agentsStates":{}}}}""",
                """{"method":"thread/started","params":{"thread":{"id":"t2","parentThreadId":"t1"}}}""",
                """{"method":"item/started","params":{"threadId":"t2","turnId":"u2","item":{"type":"commandExecution","id":"c9","command":"/bin/bash -lc 'ls'","commandActions":[{"type":"listFiles","command":"ls","path":"/root/w"}]}}}""",
                """{"method":"item/agentMessage/delta","params":{"threadId":"t2","turnId":"u2","itemId":"m9","delta":"Child text"}}""",
                """{"method":"item/started","params":{"threadId":"t2","turnId":"u2","item":{"type":"collabAgentToolCall","id":"k2","tool":"spawnAgent","status":"inProgress","senderThreadId":"t2","receiverThreadIds":["t3"],"prompt":"Read the parser","agentsStates":{"t3":{"status":"running"}}}}}""",
                """{"method":"item/started","params":{"threadId":"t3","turnId":"u3","item":{"type":"webSearch","id":"w1","query":"kotlin parser"}}}""",
                """{"method":"turn/completed","params":{"threadId":"t2","turn":{"id":"u2","status":"completed","error":null}}}""",
                """{"method":"item/completed","params":{"threadId":"t1","turnId":"u1","item":{"type":"collabAgentToolCall","id":"k1","tool":"spawnAgent","status":"completed","senderThreadId":"t1","receiverThreadIds":["t2"],"prompt":"Map the repo\nlist every file","agentsStates":{"t2":{"status":"completed","message":"Mapped 40 files"}}}}}""",
                """{"method":"turn/completed","params":{"threadId":"t1","turn":{"id":"u1","status":"completed","error":null}}}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Subagent("t2", null, "Map the repo", SubagentStatus.RUNNING),
                LinkEvent.Working,
                LinkEvent.Step(Act(Act.Verb.Read, "w"), emptyList(), "t2"),
                LinkEvent.Subagent("t3", "t2", "Read the parser", SubagentStatus.RUNNING),
                LinkEvent.Working,
                LinkEvent.Step(Act(Act.Verb.SearchWeb, "kotlin parser"), emptyList(), "t3"),
                LinkEvent.Subagent("t2", null, "Map the repo", SubagentStatus.DONE),
                LinkEvent.Subagent("t2", null, "Map the repo", SubagentStatus.DONE, "Mapped 40 files"),
                LinkEvent.Done(),
            ),
            events,
        )
    }

    @Test fun codexChildOutputNeitherSpeaksNorEndsTheMainTurn() {
        val link = codexInTurn()
        val sent = written.size
        assertTrue(
            link.read("""{"method":"item/agentMessage/delta","params":{"threadId":"t2","turnId":"u2","itemId":"m9","delta":"Child text"}}""").isEmpty(),
        )
        assertTrue(
            link.read("""{"method":"error","params":{"error":{"message":"stream disconnected"},"willRetry":true,"threadId":"t2","turnId":"u2"}}""").isEmpty(),
        )
        assertEquals(
            listOf(LinkEvent.Subagent("t2", null, "", SubagentStatus.FAILED)),
            link.read("""{"method":"turn/completed","params":{"threadId":"t2","turn":{"id":"u2","status":"failed","error":{"message":"boom"}}}}"""),
        )
        link.prompt("next")
        assertEquals(sent, written.size)
        assertEquals(listOf(LinkEvent.Done()), link.read("""{"method":"turn/completed","params":{"threadId":"t1","turn":{"id":"u1","status":"completed","error":null}}}"""))
        assertEquals("turn/start", written.last().getString("method"))
        assertEquals("next", written.last().getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text"))
    }

    @Test fun codexEventsWithoutAParentStayTopLevelAndUnknownFieldsAreIgnored() {
        val link = codexInTurn()
        val events =
            listOf(
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","extra":true,"item":{"type":"collabAgentToolCall","id":"k4","tool":"spawnAgent","status":"inProgress","senderThreadId":"t1","receiverThreadIds":["t4"],"prompt":"Check\nthe build","futureField":{"x":1},"agentsStates":{}}}}""",
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"subAgentActivity","id":"a1","kind":"started","agentThreadId":"t5","agentPath":"/root/reviewer","model":"gpt-5","futureField":1}}}""",
                """{"method":"thread/started","params":{"thread":{"id":"t6"}}}""",
                """{"method":"item/completed","params":{"threadId":"t1","turnId":"u1","item":{"type":"subAgentActivity","id":"a1","kind":"rewound","agentThreadId":"t5","agentPath":"/root/reviewer"}}}""",
                """{"method":"thread/started","params":{"thread":{"id":"t6","parentThreadId":"t5"}}}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Subagent("t4", null, "Check", SubagentStatus.RUNNING),
                LinkEvent.Subagent("t5", null, "/root/reviewer", SubagentStatus.RUNNING),
                LinkEvent.Subagent("t6", "t5", "", SubagentStatus.RUNNING),
            ),
            events,
        )
    }

    @Test fun codexAgentStatesMapToTheSharedStatuses() {
        val link = codexInTurn()
        val events =
            listOf(
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"collabAgentToolCall","id":"k5","tool":"spawnAgent","status":"inProgress","senderThreadId":"t1","receiverThreadIds":["a","b","c","d","e","f"],"prompt":"Check","agentsStates":{"a":{"status":"running"},"b":{"status":"pendingInit"},"c":{"status":"completed","message":"ok"},"d":{"status":"errored","message":"boom"},"e":{"status":"interrupted"},"f":{"status":"shutdown"}}}}}""",
                """{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"subAgentActivity","id":"a2","kind":"completed","agentThreadId":"a","agentPath":"/root/a"}}}""",
            ).flatMap(link::read)
        assertEquals(
            listOf(
                LinkEvent.Subagent("a", null, "Check", SubagentStatus.RUNNING),
                LinkEvent.Subagent("b", null, "Check", SubagentStatus.RUNNING),
                LinkEvent.Subagent("c", null, "Check", SubagentStatus.DONE, "ok"),
                LinkEvent.Subagent("d", null, "Check", SubagentStatus.FAILED, "boom"),
                LinkEvent.Subagent("e", null, "Check", SubagentStatus.CANCELLED),
                LinkEvent.Subagent("f", null, "Check", SubagentStatus.UNKNOWN),
                LinkEvent.Subagent("a", null, "Check", SubagentStatus.DONE),
            ),
            events,
        )
    }

    @Test fun acpAdvertisesSubagentsAsItsOptIn() {
        val link = AcpLink(write, "grok agent stdio")
        link.open(null)
        assertTrue(written.last().getJSONObject("params").getJSONObject("clientCapabilities").has("subagents"))
    }

    @Test fun acpSubagentUpdatesBuildATreeAndMapTheirState() {
        val link = AcpLink(write, "grok agent stdio")
        link.open(null)
        link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        assertEquals(listOf(LinkEvent.Session("g1"), LinkEvent.Ready), link.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"g1"}}"""))

        fun update(params: String) = link.read("""{"jsonrpc":"2.0","method":"session/update","params":$params}""")
        val start = """{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c1","title":"Map the repo","description":"Lists files","capabilities":{"cancel":{}},"state":{"state":"running"}}}"""
        assertEquals(listOf(LinkEvent.Subagent("c1", null, "Map the repo", SubagentStatus.RUNNING)), update(start))
        assertTrue(update(start).isEmpty())
        assertEquals(
            listOf(LinkEvent.Subagent("c1", null, "Map the repo", SubagentStatus.NEEDS_ACTION)),
            update("""{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c1","state":{"state":"requires_action"}}}"""),
        )
        assertEquals(
            listOf(LinkEvent.Subagent("c2", "c1", "Read the parser", SubagentStatus.RUNNING)),
            update("""{"sessionId":"c1","update":{"sessionUpdate":"subagent_update","sessionId":"c2","title":"Read the parser","state":{"state":"running","futureField":1},"futureField":true}}"""),
        )
        assertTrue(update("""{"sessionId":"c1","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Inner"}}}""").isEmpty())
        assertEquals(
            listOf(LinkEvent.Working, LinkEvent.Step(Act(Act.Verb.Read, "x.kt"), emptyList(), "c1")),
            update("""{"sessionId":"c1","update":{"sessionUpdate":"tool_call","toolCallId":"t7","title":"Read x.kt","kind":"read","locations":[{"path":"/root/x.kt"}]}}"""),
        )
        assertEquals(listOf(LinkEvent.Text("Mapping.")), update("""{"sessionId":"g1","update":{"sessionUpdate":"agent_message_chunk","content":{"type":"text","text":"Mapping."}}}"""))
        assertEquals(
            listOf(LinkEvent.Subagent("c1", null, "Map the repo", SubagentStatus.IDLE)),
            update("""{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c1","state":{"state":"idle","stopReason":"end_turn"}}}"""),
        )
        assertEquals(
            listOf(LinkEvent.Subagent("c1", null, "Map the repo", SubagentStatus.CANCELLED)),
            update("""{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c1","state":{"state":"idle","stopReason":"cancelled"}}}"""),
        )
        assertEquals(
            listOf(LinkEvent.Subagent("c1", null, "Map the repo", SubagentStatus.FAILED)),
            update("""{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c1","state":{"state":"idle","stopReason":"error"}}}"""),
        )
        assertEquals(
            listOf(LinkEvent.Subagent("c1", null, "Map the repo", SubagentStatus.UNKNOWN)),
            update("""{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c1","state":{"state":"unknown"}}}"""),
        )
        assertTrue(update("""{"sessionId":"g1","update":{"sessionUpdate":"plan","entries":[]}}""").isEmpty())
    }

    @Test fun claudeStopsOneWorkingSubagentByItsTaskId() {
        val link = ClaudeLink(write)
        link.feed(
            """{"type":"system","subtype":"task_started","task_id":"s1","tool_use_id":"toolu_1","description":"Scan","session_id":"s1"}""",
            """{"type":"system","subtype":"task_started","task_id":"s2","description":"Build","session_id":"s1"}""",
        )
        assertTrue(link.canStopSubagent("s1"))
        assertEquals(SubagentStopResult.Refused(SubagentStopRefusal.UNKNOWN_SUBAGENT), link.stopSubagent("nope"))
        val sent = written.size
        assertEquals(SubagentStopResult.Stopped, link.stopSubagent("s1"))
        assertEquals(sent + 1, written.size)
        val request = written.last()
        assertEquals("control_request", request.getString("type"))
        assertEquals("stop_task", request.getJSONObject("request").getString("subtype"))
        assertEquals("s1", request.getJSONObject("request").getString("task_id"))
        val requestId = request.getString("request_id")
        assertEquals(
            listOf(LinkEvent.SubagentStopRefused("s1", "Scan", "task not found")),
            link.read("""{"type":"control_response","response":{"subtype":"error","request_id":"$requestId","error":"task not found"}}"""),
        )
        assertTrue(link.canStopSubagent("s1"))
        assertEquals(emptyList<LinkEvent>(), link.read("""{"type":"control_response","response":{"subtype":"success","request_id":"$requestId"}}"""))
    }

    @Test fun claudeStopEndsTheSubagentWhenItReportsItStopped() {
        val link = ClaudeLink(write)
        link.feed("""{"type":"system","subtype":"task_started","task_id":"s1","description":"Scan","session_id":"s1"}""")
        assertEquals(SubagentStopResult.Stopped, link.stopSubagent("s1"))
        assertEquals(
            listOf(LinkEvent.Subagent("s1", null, "Scan", SubagentStatus.CANCELLED, "Stopped")),
            link.feed("""{"type":"system","subtype":"task_notification","task_id":"s1","status":"stopped","summary":"Stopped","session_id":"s1"}"""),
        )
        assertFalse(link.canStopSubagent("s1"))
        assertEquals(SubagentStopResult.Refused(SubagentStopRefusal.NOT_WORKING), link.stopSubagent("s1"))
    }

    @Test fun codexStopsOneChildByItsThreadAndItsTurn() {
        val link = codexInTurn()
        link.read("""{"method":"item/started","params":{"threadId":"t1","turnId":"u1","item":{"type":"collabAgentToolCall","id":"k1","tool":"spawnAgent","status":"inProgress","senderThreadId":"t1","receiverThreadIds":["t2"],"prompt":"Map the repo","agentsStates":{"t2":{"status":"running"}}}}}""")
        assertFalse(link.canStopSubagent("t2"))
        assertEquals(SubagentStopResult.Refused(SubagentStopRefusal.NOT_SUPPORTED), link.stopSubagent("t2"))
        assertEquals(emptyList<LinkEvent>(), link.read("""{"method":"turn/started","params":{"threadId":"t2","turn":{"id":"u2","status":"inProgress"}}}"""))
        assertTrue(link.canStopSubagent("t2"))
        val sent = written.size
        assertEquals(SubagentStopResult.Stopped, link.stopSubagent("t2"))
        assertEquals(sent + 1, written.size)
        val request = written.last()
        assertEquals("turn/interrupt", request.getString("method"))
        assertEquals("t2", request.getJSONObject("params").getString("threadId"))
        assertEquals("u2", request.getJSONObject("params").getString("turnId"))
        assertEquals(
            listOf(LinkEvent.SubagentStopRefused("t2", "Map the repo", "no turn to interrupt")),
            link.read("""{"id":${request.getInt("id")},"error":{"message":"no turn to interrupt"}}"""),
        )
        assertEquals(
            listOf(LinkEvent.Subagent("t2", null, "Map the repo", SubagentStatus.CANCELLED)),
            link.read("""{"method":"turn/completed","params":{"threadId":"t2","turn":{"id":"u2","status":"interrupted","error":null}}}"""),
        )
        assertFalse(link.canStopSubagent("t2"))
        assertEquals(SubagentStopResult.Refused(SubagentStopRefusal.NOT_WORKING), link.stopSubagent("t2"))
    }

    @Test fun acpStopsOnlyAChildThatAdvertisesCancel() {
        val link = AcpLink(write, "grok agent stdio")
        link.open(null)
        link.read("""{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":1}}""")
        link.read("""{"jsonrpc":"2.0","id":2,"result":{"sessionId":"g1"}}""")
        fun update(params: String) = link.read("""{"jsonrpc":"2.0","method":"session/update","params":$params}""")
        update("""{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c1","title":"Map the repo","capabilities":{"cancel":{}},"state":{"state":"running"}}}""")
        update("""{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c2","title":"Read the parser","capabilities":{},"state":{"state":"running"}}}""")
        assertTrue(link.canStopSubagent("c1"))
        assertEquals(SubagentStopResult.Stopped, link.stopSubagent("c1"))
        assertEquals("session/cancel", written.last().getString("method"))
        assertEquals("c1", written.last().getJSONObject("params").getString("sessionId"))
        assertFalse(link.canStopSubagent("c2"))
        assertEquals(SubagentStopResult.Refused(SubagentStopRefusal.NOT_SUPPORTED), link.stopSubagent("c2"))
        assertEquals(
            listOf(LinkEvent.Subagent("c1", null, "Map the repo", SubagentStatus.CANCELLED)),
            update("""{"sessionId":"g1","update":{"sessionUpdate":"subagent_update","sessionId":"c1","state":{"state":"idle","stopReason":"cancelled"}}}"""),
        )
        assertEquals(SubagentStopResult.Refused(SubagentStopRefusal.NOT_WORKING), link.stopSubagent("c1"))
    }

    @Test fun aLinkWithoutSubagentsRefusesAStop() {
        assertFalse(PiLink(write).canStopSubagent("x"))
        assertEquals(SubagentStopResult.Refused(SubagentStopRefusal.NOT_SUPPORTED), PiLink(write).stopSubagent("x"))
        assertTrue(written.isEmpty())
    }
}
