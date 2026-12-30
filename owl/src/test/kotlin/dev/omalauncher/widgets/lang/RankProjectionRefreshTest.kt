package dev.omalauncher.widgets.lang

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RankProjectionRefreshTest {
    private class Row(val id: Int, var name: String, val aliases: MutableList<String>, var boost: Int)

    @Test
    fun refreshAndDirectItemsMatchFreshCatalogAcrossMutations() {
        val random = Random(421)
        val words = listOf("App", "App Café", "Cafe\u0301", "İstanbul", "𐐀App", "Йога", "Ёжик", "a.b", "👨‍👩‍👧", "αβγ", "你好", "", "A123", "same", "same")
        val queries = words + listOf("cafe", "app caf", "йог", "ghbdtn", "zh", "smae", "12", "  ", "😀")
        val all = List(120) { i ->
            Row(i, words.random(random), MutableList(if (i % 3 == 0) 0 else random.nextInt(4)) { words.random(random) }, random.nextInt(-30, 130))
        }
        var rows: List<Row> = all
        var nameCalls = 0
        var aliasCalls = 0
        val name: (Row) -> String = { nameCalls++; it.name }
        val aliases: (Row) -> List<String> = { aliasCalls++; it.aliases }
        var catalog = SearchCatalog.reusable(rows, name, aliases)
        repeat(32) { turn ->
            rows = when (turn % 8) {
                0 -> rows.shuffled(random)
                1 -> rows.map { if (random.nextBoolean()) Row(it.id, it.name, it.aliases.toMutableList(), it.boost) else it }
                2 ->
                    rows.onEach {
                        if (random.nextInt(4) == 0) it.name = words.random(random)
                        if (random.nextInt(4) == 0) {
                            it.aliases.clear()
                            it.aliases += words.random(random)
                        }
                    }
                3 -> rows.take(10)
                4 -> all.shuffled(random)
                5 -> rows + rows.take(12)
                6 -> rows.reversed()
                else -> rows
            }
            nameCalls = 0
            aliasCalls = 0
            catalog = catalog.refresh(rows, name, aliases)
            assertEquals(rows.size, nameCalls)
            assertEquals(rows.size, aliasCalls)
            rows.indices.forEach { assertSame(rows[it], catalog.entries[it].item) }
            val fresh = SearchCatalog(rows, { it.name }, { it.aliases })
            for (query in queries.shuffled(random).take(12)) {
                val score = { r: Row -> r.boost }
                val expected = rankMatches(fresh, query, score)
                assertEquals(expected, rankMatches(catalog, query, score))
                val boosted = ArrayList<Row>()
                val actual = rankItems(catalog, query) { r -> boosted += r; r.boost }
                assertEquals(expected.map { it.first }, actual)
                val expectedBoosted = ArrayList<Row>()
                rankMatches(fresh, query) { r -> expectedBoosted += r; r.boost }
                assertEquals(expectedBoosted, boosted)
                assertEquals(firstRankedMatch(fresh, query, score), firstRankedMatch(catalog, query, score))
            }
        }
    }

    @Test
    fun duplicateTermsPreserveLastPreparedEntryAndSeparateAliasedKeys() {
        val plain1 = Row(1, "same", mutableListOf(), 0)
        val plain2 = Row(2, "same", mutableListOf(), 0)
        val blank1 = Row(3, "same", mutableListOf(""), 0)
        val blank2 = Row(4, "same", mutableListOf(""), 0)
        val named = Row(5, "same", mutableListOf("unique-alias"), 0)
        val rows = listOf(plain1, plain2, blank1, blank2, named)
        val old = SearchCatalog.reusable(rows, { it.name }, { it.aliases })
        val lastByTerms = old.entries.associateBy { it.terms }
        val refreshed = old.refresh(rows.reversed(), { it.name }, { it.aliases })
        for (entry in refreshed.entries) assertSame(lastByTerms.getValue(entry.terms).translits, entry.translits)
        assertEquals(listOf(named), rankItems(refreshed, "unique-alias") { 0 })
        assertEquals(rows.reversed(), rankItems(refreshed, "same") { 0 })
        assertTrue(rankItems(refreshed, " ") { error("must not evaluate boost") }.isEmpty())
    }

    @Test
    fun directItemsKeepTierKindLengthAndStableSourceTies() {
        val exact = Row(0, "app", mutableListOf(), -10)
        val prefix = Row(1, "apple", mutableListOf(), 99)
        val alias = Row(2, "other", mutableListOf("app"), 0)
        val shortAlias = Row(3, "a", mutableListOf("app"), 0)
        val same1 = Row(4, "same", mutableListOf("app"), 0)
        val same2 = Row(5, "same", mutableListOf("app"), 0)
        val items = listOf(prefix, alias, same1, exact, shortAlias, same2)
        val c = SearchCatalog.reusable(items, { it.name }, { it.aliases })
        assertEquals(listOf(shortAlias, exact, same1, same2, alias, prefix), rankItems(c, "app") { it.boost })
    }
}
