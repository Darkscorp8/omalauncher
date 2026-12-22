package dev.omalauncher.system

import dev.omalauncher.jobs.AgentProject
import dev.omalauncher.linux.AGENTS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTargetsTest {
    private fun project(
        id: String,
        updated: Long,
        agent: String? = null,
    ) = AgentProject(id = id, name = id.uppercase(), workdir = "/root/$id", preferredAgent = agent, createdAtMs = 0L, updatedAtMs = updated)

    @Test
    fun theSelectedProjectComesFirstThenTheLatestThenTheDefaultAgent() {
        val agents = AGENTS.take(3)
        val projects = listOf(project("old", 1), project("mid", 2, agents[0].bin), project("new", 3), project("picked", 0))
        val offered = shareTargets(projects, "picked", agents, agents[2])
        assertEquals(
            listOf(ShareTarget.ToProject("picked"), ShareTarget.ToProject("new"), ShareTarget.ToProject("mid"), ShareTarget.ToAgent(agents[2].bin), ShareTarget.ToAgent(agents[0].bin)),
            offered.map { it.target },
        )
        assertEquals(listOf(agents[2].bin, agents[2].bin, agents[0].bin), offered.take(3).map { it.agent })
    }

    @Test
    fun nothingIsOfferedWithoutAnAgent() {
        assertTrue(shareTargets(listOf(project("a", 1)), "a", emptyList(), null).isEmpty())
    }

    @Test
    fun aShortcutsIdNamesItsTarget() {
        for (target in listOf(ShareTarget.ToProject("my-app"), ShareTarget.ToAgent("codex"))) assertEquals(target, ShareTarget.of(target.shortcutId))
        assertNull(ShareTarget.of("ask-agent"))
        assertNull(ShareTarget.of(null))
    }
}
