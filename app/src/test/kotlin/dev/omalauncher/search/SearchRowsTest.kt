package dev.omalauncher.search

import dev.omalauncher.widgets.lang.PreparedMatchQuery
import dev.omalauncher.widgets.lang.matchScore
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

class SearchRowsTest {
    private data class Row(val id: Int, val name: String, val alias: String, val description: String, val missing: Boolean, val aur: Boolean, val profile: Long?)

    private val names = listOf("Telegram", "Телеграм", "Café", "Cafe\u0301", "İstanbul", "𝒜pp Store", "Notes² beta", "Chrome", "Chrome work", "Часы", "猫", "🐈", "now-playing", "Now Playing", "Mail", "mail")
    private val queries = listOf("", " ", "mail", "тел", "ntktuhfv", "телеграм", "telegram", "cafe", "istanbul", "chrme", "nw", "now playing", "beta", "猫", "🐈", "work", "No Match", "  Chrome  ", "app", "Store\n")
    private val random = Random(301)
    private fun rows(size: Int) = List(size) { i ->
        Row(i, names.random(random), names.random(random), names.random(random) + " " + names.random(random), random.nextBoolean(), random.nextBoolean(), if (i % 4 == 0) 2L else null)
    }

    @Test fun preparedQueryScoresMatchDirectScoresForUnicodeAndAliases() {
        for (query in queries) {
            val matcher = PreparedMatchQuery(query)
            for (name in names) for (alias in names) {
                assertEquals(matchScore(name, query, listOf(alias)), matcher.score(name, listOf(alias)))
                assertEquals(matchScore(name, query), matcher.score(name))
            }
        }
        assertEquals(600, PreparedMatchQuery("cafe").score("Café"))
        assertEquals(400, PreparedMatchQuery("beta").score("Notes² beta"))
    }

    @Test fun iconRowsPreserveMissingGroupsProfilesUnicodeAndStableTies() {
        repeat(8) {
            val rows = rows(80)
            for (query in queries.map(String::trim)) for (filterMissing in listOf(false, true)) {
                val expected = rows.filter { query.isEmpty() || matchScore(it.name, query) > 0 }
                    .filter { !filterMissing || it.missing }
                    .sortedWith(compareByDescending<Row> { it.missing }
                        .thenByDescending { if (query.isEmpty()) 0 else matchScore(it.name, query) }
                        .thenBy { it.name.lowercase() })
                var missingReads = 0
                val actual = iconSearchRows(rows, query, filterMissing, Row::name, { it.name.lowercase() }) {
                    missingReads++
                    it.missing
                }
                assertEquals(expected, actual.rows)
                assertEquals(rows.count { it.missing }, actual.missingCount)
                assertEquals(rows.size, missingReads)
            }
        }
    }

    @Test fun catalogRankingPreservesWeightsAndInputOrderForEqualScores() {
        repeat(8) {
            val rows = rows(80)
            for (query in queries) {
                fun old(row: Row) = maxOf(matchScore(row.name, query) * 2, matchScore(row.alias, query), matchScore(row.description, query))
                val expected = rows.filter { old(it) > 0 }.sortedByDescending(::old)
                var calls = 0
                val matcher = PreparedMatchQuery(query)
                val actual = rankedSearchRows(rows) {
                    calls++
                    maxOf(matcher.score(it.name) * 2, matcher.score(it.alias), matcher.score(it.description))
                }
                assertEquals(expected, actual)
                assertEquals(rows.size, calls)
            }
        }
    }

    @Test fun catalogRankingPreservesSelectedSortOrderForTiesWithoutSortingMisses() {
        val rows = rows(200)
        val tieOrder = compareByDescending<Row> { it.profile }.thenBy { it.aur }
        for (query in queries) {
            fun old(row: Row) = maxOf(matchScore(row.name, query), matchScore(row.alias, query))
            val expected = rows.filter { old(it) > 0 }.sortedWith(tieOrder).sortedByDescending(::old)
            val matcher = PreparedMatchQuery(query)
            assertEquals(expected, rankedSearchRows(rows, tieOrder) { maxOf(matcher.score(it.name), matcher.score(it.alias)) })
        }
    }

    @Test fun packageRankingPreservesRepositoryNameAndStableInputTiesIncludingZeroScores() {
        repeat(8) {
            val rows = rows(100)
            for (query in queries) for (limit in listOf(0, 8, 100, 120)) {
                val expected = rows.sortedWith(compareByDescending<Row> { matchScore(it.name, query) }
                    .thenByDescending { matchScore(it.description, query) }
                    .thenBy { it.aur }.thenBy { it.name }).take(limit)
                assertEquals(expected, packageSearchRows(rows, query, Row::name, Row::description, Row::aur, limit))
            }
        }
    }
}
