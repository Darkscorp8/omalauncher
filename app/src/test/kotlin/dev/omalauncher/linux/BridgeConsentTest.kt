package dev.omalauncher.linux

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class BridgeConsentTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun legacyCommandsAllowWhileUnattendedSensitiveCommandsRequireGrantAndAudit() = runBlocking {
        var now = 1_000L
        val dir = tmp.newFolder("consent")
        val consent = BridgeConsent(dir, clock = { now })
        val refuse: (String) -> Unit = { consent.resolvePending(it, allowed = false) }

        assertEquals(ConsentDecision.ALLOW, consent.allowLegacy(BridgeConsent.GUEST_PRINCIPAL, "battery"))
        assertEquals(ConsentDecision.DENY, consent.authorize(BridgeConsent.GUEST_PRINCIPAL, "task.stop", "t1", onPrompt = refuse))

        consent.grant(BridgeConsent.GUEST_PRINCIPAL, "task.stop", "t1", ttlMs = 5_000L)
        assertEquals(ConsentDecision.ALLOW, consent.authorize(BridgeConsent.GUEST_PRINCIPAL, "task.stop", "t1", onPrompt = refuse))

        now = 7_000L
        assertEquals(ConsentDecision.DENY, consent.authorize(BridgeConsent.GUEST_PRINCIPAL, "task.stop", "t1", onPrompt = refuse))

        val reloaded = BridgeConsent(dir, clock = { now })
        reloaded.load()
        assertEquals(4, reloaded.audit.value.size)
        assertTrue(reloaded.audit.value.any { it.operation == "task.stop" && it.decision == ConsentDecision.DENY })
    }

    @Test
    fun unansweredPromptWaitsForTheUserAndTheAnswerDecidesIt() = runBlocking {
        val consent = BridgeConsent(tmp.newFolder("wait"))
        var promptId: String? = null
        val decision = async { consent.authorize(BridgeConsent.GUEST_PRINCIPAL, "task.stop", "t1") { promptId = it } }

        assertNull(withTimeoutOrNull(200L) { decision.await() })
        consent.resolvePending(promptId!!, allowed = true)

        assertEquals(ConsentDecision.ALLOW, decision.await())
        assertEquals(1, consent.grants.value.size)
        assertTrue(consent.audit.value.any { it.operation == "task.stop" && it.decision == ConsentDecision.ALLOW && it.reason == "approved" })
    }

    @Test
    fun revokeAllBumpsGenerationAndDeniesPendingPrompts() = runBlocking {
        val dir = tmp.newFolder("revoke")
        val consent = BridgeConsent(dir)
        consent.grant(BridgeConsent.GUEST_PRINCIPAL, "mcp.notify", "*")
        assertEquals(1, consent.grants.value.size)

        consent.revokeAll()
        assertEquals(0, consent.grants.value.size)

        val pending = async { consent.authorize(BridgeConsent.GUEST_PRINCIPAL, "mcp.notify", "*") { } }
        yield()
        consent.revokeAll()
        assertEquals(ConsentDecision.DENY, pending.await())
    }

    @Test
    fun automationTokensAreDisabledByDefaultAndRejectReplayNonces() {
        val dir = tmp.newFolder("auto")
        val tokens = AutomationTokens(dir)
        val raw = tokens.createToken()
        assertFalse(tokens.validate(raw, "n1"))

        tokens.setEnabled(true)
        assertTrue(tokens.validate(raw, "n1"))
        assertFalse(tokens.validate(raw, "n1"))
        assertTrue(tokens.validate(raw, "n2"))
        assertFalse(tokens.validate("wrong-token", "n3"))

        val reloaded = AutomationTokens(dir)
        reloaded.load()
        assertTrue(reloaded.enabled.value)
        assertEquals(1, reloaded.tokenCount.value)
        assertTrue(reloaded.validate(raw, "n4"))
    }

    @Test
    fun mcpConnectorWritesConfigForClaudeCodexAndOpencode() {
        val home = tmp.newFolder("home")
        val connector = McpConnector(home) { setOf("claude", "codex", "opencode") }
        val connected = connector.connectInstalled()
        assertEquals(listOf("claude", "codex", "opencode"), connected)

        val claudeJson = JSONObject(File(home, ".claude.json").readText())
        val claudeEntry = claudeJson.getJSONObject("mcpServers").getJSONObject("omalauncher")
        assertEquals("stdio", claudeEntry.getString("type"))
        assertEquals("omalauncher", claudeEntry.getString("command"))

        val codexToml = File(home, ".codex/config.toml").readText()
        assertTrue("[mcp_servers.omalauncher]" in codexToml)
        assertTrue("command = \"omalauncher\"" in codexToml)

        val opencodeJson = JSONObject(File(home, ".config/opencode/opencode.json").readText())
        val ocEntry = opencodeJson.getJSONObject("mcp").getJSONObject("servers").getJSONObject("omalauncher")
        assertEquals("local", ocEntry.getString("type"))
    }
}
