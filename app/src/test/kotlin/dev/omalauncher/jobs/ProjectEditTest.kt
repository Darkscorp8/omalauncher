package dev.omalauncher.jobs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProjectEditTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = ProjectStore(File(tmp.root, "projects.json"), { guest -> File(tmp.root, guest.trimStart('/')) }) { 1L }

    private fun folder(path: String) = File(tmp.root, path.trimStart('/')).apply { mkdirs() }

    private fun problemOf(result: Result<AgentProject>) = (result.exceptionOrNull() as ProjectException).problem

    @Test
    fun aProjectNeedsANameWhenItIsCreated() {
        folder("/code/app")
        assertEquals(ProjectProblem.NAME_REQUIRED, problemOf(store().create("  ", "/code/app")))
    }

    @Test
    fun anEditCannotBlankTheName() {
        folder("/code/app")
        val store = store()
        val project = store.create("app", "/code/app", "claude").getOrThrow()
        assertEquals(ProjectProblem.NAME_REQUIRED, problemOf(store.update(project.id, name = "   ")))
        assertEquals("app", store.find(project.id)?.name)
    }

    @Test
    fun anEditToAMissingFolderIsRefusedAndChangesNothing() {
        folder("/code/app")
        val store = store()
        val project = store.create("app", "/code/app", "claude").getOrThrow()
        assertEquals(ProjectProblem.FOLDER_MISSING, problemOf(store.update(project.id, workdir = "/code/missing")))
        assertEquals("/code/app", store.find(project.id)?.workdir)
    }

    @Test
    fun anEditChangesNameFolderAndAgentAndSurvivesReopening() {
        folder("/code/app")
        folder("/code/other")
        val project = store().create("app", "/code/app", "claude").getOrThrow()
        store().update(project.id, name = "Renamed", workdir = "/code/other", preferredAgent = "codex").getOrThrow()
        val reopened = store().find(project.id)!!
        assertEquals("Renamed", reopened.name)
        assertEquals("/code/other", reopened.workdir)
        assertEquals("codex", reopened.preferredAgent)
    }

    @Test
    fun clearingTheAgentMakesTheDefaultAgainAndSurvivesReopening() {
        folder("/code/app")
        val store = store()
        val project = store.create("app", "/code/app", "claude").getOrThrow()
        store.update(project.id, clearPreferredAgent = true).getOrThrow()
        assertNull(store().find(project.id)?.preferredAgent)
    }
}
