package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class CatalogSignatureTest {
    private data class Row(val id: Int, val label: String, val aliases: List<String>, val boost: Int)

    private val parts = listOf(
        "", "a", "q", "я", "И", "й", "Ё", "Ц", "З", "Ф", "К", "é", "e\u0301", "İ", "ı", "Å", "A\u030a", "ß", "𝒜", "猫", "🐈", "¹", "²", "१", " ", "-", "_", "/", ".", "!", "?", "+", ":", "\t", "\n", "\uFFFE", "\u0301", "\u0308", "\uFE0F", "\u200D",
    )

    private val exactRows = listOf(
        Row(0, "Café", listOf("cafe shop"), 3),
        Row(1, "Notes² beta", listOf("now-playing", "mail-work"), 22),
        Row(2, "Now Playing", listOf("notes"), 2),
        Row(3, "Еудупкфь", emptyList(), 0),
        Row(4, "Telegram", listOf("Телеграм"), 20),
        Row(5, "Телеграм", emptyList(), 9),
        Row(6, "Calculator", listOf("math"), 7),
        Row(7, "Calc Work", listOf("calc work", "𝒜pp Store"), 9),
        Row(8, "!!!", listOf("???", "+-"), 0),
        Row(9, "İstanbul", listOf("Cafe\u0301", "猫"), 18),
        Row(10, "Chrome", listOf("browser", "chrome work"), 40),
        Row(11, "App store", listOf("google drive"), 25),
        Row(12, "Google Drive", listOf("gd", "диск гугл"), 30),
        Row(13, "Калькулятор", listOf("счёт"), 12),
        Row(14, "A\u030a 𝒜", listOf("y\u0306", "и\u0306"), 5),
        Row(15, "abcdefgh", listOf("a-b-c", "note.s"), 4),
        Row(16, "👩‍💻 🐈️", listOf("computer", "cat"), 0),
    )

    private val exactQueries = listOf(
        "", " ", "c", "cafe", "cafè", "CAFE", "now playing", "now-playing", "_now-playing", "notes²", "beta", "mail work", "!!!", "??", "+-", "𝒜pp Store", "猫", "й", "и\u0306", "telegram", "телеграм", "ntktuhfv", "Еудупкфь", "chrme", "chrwme", "calclator", "calcltor", "calc", "cw", "gd", "gogle drve", "диск гугл", "Калькултор", "калькулятр", "a\u030a", "İstanbul", "xzzq", "notes\n", "work:", "\uFFFE", "\u0301", "\u0308", "\uFE0F", "\u200D", "👩‍💻", "🐈️", "abxdeygh", "xalculztor", "note.s", "a-b-c",
    )

    @Test fun indexedScoresAndBoundedResultsExactlyMatchDirectEvaluator() {
        val random = Random(20261229)
        fun text() = List(random.nextInt(0, 24)) { parts.random(random) }.joinToString("")
        val rows = exactRows + List(220) { i -> Row(i + 100, text(), List(random.nextInt(0, 4)) { text() }, random.nextInt(-20, 120)) }
        val catalog = SearchCatalog(rows, Row::label, Row::aliases)
        val queries = exactQueries + List(180) { text() } + rows.takeLast(80).map { it.label.take(5) }
        val tie = compareBy<Row> { it.label.length }.thenBy { it.id % 7 }
        for (q in queries) {
            val direct = PreparedMatchQuery(q)
            val expected = rows.map { it to direct.score(it.label, it.aliases) }.filter { it.second > 0 }
            val ranked = rankMatches(catalog, q, Row::boost)
            assertEquals(expected.toMap(), ranked.toMap())
            assertEquals(ranked.firstOrNull(), firstRankedMatch(catalog, q, Row::boost))
            val included = { row: Row -> row.id % 3 != 0 }
            var checked = 0
            val bounded = catalog.bestMatches(q, 12, tie) { checked++; included(it) }
            val expectedBounded = expected.filter { included(it.first) }
                .sortedWith(compareByDescending<Pair<Row, Int>> { it.second }.thenComparator { a, b -> tie.compare(a.first, b.first) }).take(12)
            assertEquals(expectedBounded, bounded)
            assertEquals(if (foldAccents(q.trim()).isEmpty()) 0 else rows.size, checked)
        }
    }

    @Test fun indexedCatalogRefreshReusesUnchangedTermsAndUpdatesChangedAliases() {
        val a = Row(1, "Café", listOf("coffee"), 0)
        val b = Row(2, "Telegram", listOf("chat"), 40)
        val before = SearchCatalog.reusable(listOf(a, b), Row::label, Row::aliases)
        val next = listOf(b.copy(boost = 12), a.copy(aliases = listOf("tea", "чай")))
        val refreshed = before.refresh(next, Row::label, Row::aliases)
        val fresh = SearchCatalog(next, Row::label, Row::aliases)
        for (q in exactQueries + listOf("coffee", "tea", "чай", "chat")) {
            assertEquals(rankMatches(fresh, q, Row::boost), rankMatches(refreshed, q, Row::boost))
        }
        assertTrue(refreshed.entries[0].baseBits == before.entries[1].baseBits)
    }
}
