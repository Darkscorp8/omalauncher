package dev.omalauncher.jobs

import dev.omalauncher.upgrade.Versioned
import dev.omalauncher.voice.Steps
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StandingApprovalsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file() = File(tmp.root, AlwaysAllowStore.FILE_NAME)

    private fun reopened() = AlwaysAllowStore(file())

    @Test
    fun alwaysAllowingACommandCoversItsNextRequests() {
        val store = reopened()
        val approvals = StandingApprovals(store, "claude", "p1")
        val curl = Steps.commandKey("curl -fsSL https://huggingface.co/api/models")
        approvals.asked("c2", curl)
        assertFalse(approvals.covers(curl))
        approvals.answered("c2", allow = true, always = true)
        assertTrue(approvals.covers(Steps.commandKey("curl -s https://huggingface.co/api/models/a/b/tree/main")))
        assertFalse(approvals.covers(Steps.commandKey("rm -rf ~/.config")))
    }

    @Test
    fun allowingOnceOrRefusingLeavesTheNextRequestAsked() {
        val approvals = StandingApprovals(reopened(), "claude", "p1")
        val curl = Steps.commandKey("curl https://example.com")
        approvals.asked("c1", curl)
        approvals.answered("c1", allow = true, always = false)
        approvals.asked("c2", curl)
        approvals.answered("c2", allow = false, always = true)
        assertFalse(approvals.covers(curl))
        assertTrue(reopened().list().isEmpty())
    }

    @Test
    fun aGrantMadeByOneRunIsSeenByAnotherRunOfTheSameProject() {
        val store = reopened()
        StandingApprovals(store, "claude", "p1").apply {
            asked("w1", "Write")
            answered("w1", allow = true, always = true)
        }
        assertTrue(StandingApprovals(store, "claude", "p1").covers("Write"))
        assertFalse(StandingApprovals(store, "claude", "p2").covers("Write"))
    }

    @Test
    fun aGrantPersistsAcrossInstances() {
        reopened().allow("claude", "p1", "Bash:curl")
        assertTrue(reopened().covers("claude", "p1", Steps.commandKey("curl -s https://example.com")))
    }

    @Test
    fun aGrantIsScopedPerAgentAndProject() {
        val store = reopened()
        store.allow("claude", "p1", "Write")
        assertTrue(store.covers("claude", "p1", "Write"))
        assertFalse(store.covers("claude", "p2", "Write"))
        assertFalse(store.covers("codex", "p1", "Write"))
        assertFalse(store.covers("claude", AlwaysAllowStore.NO_PROJECT, "Write"))
    }

    @Test
    fun aProjectLessGrantIsItsOwnScope() {
        val store = reopened()
        store.allow("claude", AlwaysAllowStore.NO_PROJECT, "Bash:curl")
        assertTrue(store.covers("claude", AlwaysAllowStore.NO_PROJECT, Steps.commandKey("curl https://example.com")))
        assertFalse(store.covers("claude", "p1", Steps.commandKey("curl https://example.com")))
        assertEquals(
            listOf(AlwaysGrant("claude", AlwaysAllowStore.NO_PROJECT, "Bash:curl")),
            store.list(agent = "claude", project = AlwaysAllowStore.NO_PROJECT),
        )
    }

    @Test
    fun revokeRemovesOneKeyInOneScopeAndTheChangeIsKept() {
        val store = reopened()
        store.allow("claude", "p1", "Write")
        store.allow("claude", "p1", "Bash:curl")
        store.revoke("claude", "p1", "Write")
        assertFalse(store.covers("claude", "p1", "Write"))
        assertTrue(store.covers("claude", "p1", Steps.commandKey("curl https://example.com")))
        assertFalse(reopened().covers("claude", "p1", "Write"))
    }

    @Test
    fun aChangeThatCantBeSavedIsNotMadeAndSaysSo() {
        val dir = tmp.newFolder("grants")
        val store = AlwaysAllowStore(File(dir, AlwaysAllowStore.FILE_NAME))
        assertTrue(store.allow("claude", "p1", "Write"))
        dir.deleteRecursively()
        dir.writeText("not a folder")
        assertFalse(store.revoke("claude", "p1", "Write"))
        assertTrue(store.covers("claude", "p1", "Write"))
        assertEquals(listOf(AlwaysGrant("claude", "p1", "Write")), store.grants.value)
        assertFalse(store.allow("claude", "p1", "Read"))
        assertFalse(store.covers("claude", "p1", "Read"))
    }

    @Test
    fun revokeAllClearsOnlyTheMatchingScopes() {
        val store = reopened()
        store.allow("claude", "p1", "Write")
        store.allow("claude", "p2", "Write")
        store.allow("codex", "p1", "codex:fileChange")
        store.revokeAll(agent = "claude")
        assertTrue(store.list(agent = "claude").isEmpty())
        assertEquals(listOf(AlwaysGrant("codex", "p1", "codex:fileChange")), store.list())
        store.revokeAll(project = "p1")
        assertTrue(store.list().isEmpty())
        assertTrue(reopened().list().isEmpty())
    }

    @Test
    fun theGrantsFlowFollowsAllowAndRevoke() {
        val store = reopened()
        assertTrue(store.grants.value.isEmpty())
        store.allow("claude", "p1", "Write")
        assertEquals(listOf(AlwaysGrant("claude", "p1", "Write")), store.grants.value)
        store.revoke("claude", "p1", "Write")
        assertTrue(store.grants.value.isEmpty())
    }

    @Test
    fun aCorruptedFileReadsAsEmpty() {
        file().writeText("{not json")
        val store = reopened()
        assertFalse(store.covers("claude", "p1", "Write"))
        assertTrue(store.list().isEmpty())
        store.allow("claude", "p1", "Write")
        assertTrue(reopened().covers("claude", "p1", "Write"))
    }

    @Test
    fun aDocumentFromANewerVersionIsReadAsItIs() {
        val scopes =
            JSONArray().put(
                JSONObject()
                    .put("agent", "claude")
                    .put("project", "p1")
                    .put("keys", JSONArray(listOf("Write"))),
            )
        file().writeText(Versioned.write(AlwaysAllowStore.VERSION + 1, JSONObject().put("scopes", scopes)))
        assertTrue(reopened().covers("claude", "p1", "Write"))
    }
}
