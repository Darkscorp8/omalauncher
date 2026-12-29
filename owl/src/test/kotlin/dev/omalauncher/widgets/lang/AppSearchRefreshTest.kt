package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class AppSearchRefreshTest {
    private data class App(val name: String, val aliases: List<String>, val score: Int)

    @Test fun refreshMatchesFreshSearchAcrossMetadataChangesRenamesAndReordering() {
        val items = listOf(App("Calendar", listOf("Schedule"), 0), App("Calculator", emptyList(), 10), App("Фото", listOf("Pictures"), 0), App("Calendar", listOf("Schedule"), 5))
        val original = SearchCatalog.reusable(items, App::name, App::aliases)
        val updated = listOf(items[3].copy(score = 70), items[1], items[0].copy(name = "Notes", aliases = listOf("Memo")), App("Карты", listOf("Maps"), 30), items[2])
        val refreshed = original.refresh(updated, App::name, App::aliases)
        val fresh = SearchCatalog(updated, App::name, App::aliases)
        assertSame(updated[0], refreshed.entries[0].item)
        assertSame(original.entries[3].nameWords, refreshed.entries[0].nameWords)
        assertSame(original.entries[1], refreshed.entries[1])
        assertNotSame(original.entries[0].nameWords, refreshed.entries[2].nameWords)
        for (query in listOf("", "cal", "schedule", "memo", "maps", "fot", "фото", "кар", "xyz")) {
            assertEquals(rankMatches(fresh, query, App::score), rankMatches(refreshed, query, App::score))
            for (limit in listOf(0, 1, 3, 20)) {
                assertEquals(fresh.bestMatches(query, limit), refreshed.bestMatches(query, limit))
            }
        }
    }

    @Test fun aliasMutationDoesNotPoisonPreparedTerms() {
        val aliases = mutableListOf("Old Alias")
        val item = App("Unrelated", aliases, 0)
        val original = SearchCatalog.reusable(listOf(item), App::name, App::aliases)
        aliases[0] = "New Version"
        val refreshed = original.refresh(listOf(item), App::name, App::aliases)
        val fresh = SearchCatalog(listOf(item), App::name, App::aliases)
        assertEquals(rankMatches(fresh, "New Version"), rankMatches(refreshed, "New Version"))
        assertEquals(rankMatches(fresh, "Old Alias"), rankMatches(refreshed, "Old Alias"))
        assertNotSame(original.entries[0], refreshed.entries[0])
    }

    @Test fun ordinaryCatalogDoesNotKeepReusableRawAliasesAndLargeListChangesStillRank() {
        val items = List(40) { App("Name $it", listOf("Alias $it"), it) }
        val ordinary = SearchCatalog(items, App::name, App::aliases)
        assertEquals(List(40) { null }, ordinary.entries.map { it.terms })
        val reusable = SearchCatalog.reusable(items, App::name, App::aliases)
        val shorter = listOf(items[22].copy(score = 90))
        val refreshed = reusable.refresh(shorter, App::name, App::aliases)
        assertEquals(rankMatches(SearchCatalog(shorter, App::name, App::aliases), "Alias 22", App::score), rankMatches(refreshed, "Alias 22", App::score))
        assertSame(shorter[0], refreshed.entries[0].item)
    }

    private fun row(name: String, score: Int, icon: String, alias: String = "") = Obj(mapOf("name" to Str(name), "score" to Num(score.toDouble()), "icon" to Str(icon), "alias" to Str(alias)))

    private fun rank(items: List<Value>, query: String) =
        Builtins.all.getValue("rank").impl(Args(listOf(Lst(items), Str(query)), null)) as Lst

    @Test fun builtinReturnsCurrentRowsAndRanksUpdatedScoreRatherThanStaleData() {
        val first = row("Calendar", 0, "old")
        val second = row("Calculator", 1, "same")
        assertEquals(listOf(second, first), rank(listOf(first, second), "cal").items)
        val newer = row("Calendar", 8, "new")
        val result = rank(listOf(newer, second), "cal").items
        assertEquals(listOf(newer, second), result)
        assertSame(newer, result[0])
        val renamed = row("Notebook", 8, "new", "Memo")
        assertEquals(listOf(second), rank(listOf(renamed, second), "cal").items)
        assertEquals(listOf(renamed), rank(listOf(renamed, second), "Memo").items)
    }

    @Test fun registeredTransliterationRefreshesAnUnchangedList() {
        val item = row("qxzzkqzz", 0, "icon")
        val list = listOf<Value>(item)
        assertEquals(emptyList<Value>(), rank(list, "jvmpqf").items)
        LocaleSearchRules.registerTranslit(object : TranslitRule {
            override val id = "test-refresh-unique-translit"
            override fun variants(folded: String) = if (folded == "qxzzkqzz") listOf("jvmpqf") else emptyList()
        })
        assertEquals(listOf(item), rank(list, "jvmpqf").items)
    }
}
