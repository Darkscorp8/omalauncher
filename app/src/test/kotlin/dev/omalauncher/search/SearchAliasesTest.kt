package dev.omalauncher.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SearchAliasesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun aliasesPersistWithVersionAndIsolateProfileKeys() {
        val file = File(temp.root, SearchAliases.FILE_NAME)
        val store = SearchAliases(file)
        store.addAlias("a:org.telegram.messenger/Main", "тг")
        store.addAlias("a:org.telegram.messenger/Main", "телега")
        store.addAlias("a:org.telegram.messenger/Main#10", "рабочий тг")

        val reloaded = SearchAliases(file)
        assertEquals(listOf("тг", "телега"), reloaded.aliasesFor("a:org.telegram.messenger/Main"))
        assertEquals(listOf("рабочий тг"), reloaded.aliasesFor("a:org.telegram.messenger/Main#10"))

        reloaded.reset()
        assertTrue(reloaded.all().isEmpty())
    }

    @Test fun savedScenariosRoundTripWithConfirmationFlags() {
        val file = File(temp.root, SavedScenarios.FILE_NAME)
        val store = SavedScenarios(file)
        store.save(SavedScenario("s1", "Update system", ScenarioKind.TERMINAL, "sudo pacman -Syu", requiresConfirm = true))
        store.save(SavedScenario("s2", "Open style", ScenarioKind.ACTION, "style", requiresConfirm = false))

        val reloaded = SavedScenarios(file)
        assertEquals(2, reloaded.list().size)
        assertTrue(reloaded.list().first { it.id == "s1" }.requiresConfirm)

        reloaded.remove("s1")
        assertEquals(listOf("s2"), reloaded.list().map { it.id })
    }
}
