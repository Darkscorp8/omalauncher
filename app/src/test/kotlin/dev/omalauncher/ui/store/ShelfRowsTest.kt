package dev.omalauncher.ui.store

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import dev.omalauncher.widgets.lang.LocaleSearchRules
import dev.omalauncher.widgets.lang.PreparedMatchQuery
import dev.omalauncher.widgets.lang.PreparedMatchText
import dev.omalauncher.widgets.lang.TranslitRule
import dev.omalauncher.widgets.market.Catalog
import dev.omalauncher.widgets.market.CatalogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ShelfRowsTest {
    private data class Row(val market: String, val e: CatalogEntry) {
        val key get() = "$market/${e.key}"
    }

    private val names = listOf("Mail", "Café", "Часы", "Телеграм", "İstanbul", "𝒜pp Store", "now-playing", "猫", "Notes² beta")
    private val queries = listOf("", "  ", "mail", "cafe", "тел", "ntktuhfv", "Часы", "app", "now playing", "猫", "beta", "xyzq")
    private val categories = listOf(null, "other", "media", "time", "dev", "new-category", "z-other", "a-other")

    private fun entry(id: Int, random: Random): CatalogEntry = CatalogEntry(
        id = "author/item$id",
        name = names.random(random),
        author = names.random(random),
        version = listOf("1.0", "2", "1.1", "1.0.2", "dev").random(random),
        description = names.random(random) + " " + names.random(random),
        license = "", path = "entry.owl", sha256 = "", size = null, requires = emptyMap(), commands = emptyList(), preview = null,
        owl = if (random.nextBoolean()) 1 else Int.MAX_VALUE,
        category = categories.random(random),
        added = listOf("2026-12-20", "2026-12-01", "2026-12-29", null).random(random),
        new = random.nextBoolean(),
        source = listOf(null, "a.example", "b.example").random(random),
    )

    @Test fun matchesOldShelfAcrossSourcesDuplicateIdsAllTabsAndQueries() {
        val random = Random(731)
        repeat(10) { iteration ->
            val apps = iteration % 2 == 0
            val primary = List(40) { Row("primary", entry(it % 15, random)) }
            val secondary = if (apps) emptyList() else List(19) { Row("face", entry(it % 10, random)) }
            val all = primary + secondary + primary.take(2)
            val installed = all.mapNotNull { if (random.nextBoolean()) it.key to "1.0" else null }.toMap()
            val query = mutableStateOf("")
            val tab = mutableStateOf(ALL)
            val shelf = ShelfRows({ all }, Row::e, Row::key, { it.market == "primary" }, apps, !apps, { installed[it.key] }, { query.value }, { tab.value })
            val installedKeys = all.filter { installed[it.key] != null }.mapTo(HashSet()) { it.key }
            val updates = all.count { it.e.supported && installed[it.key]?.let { v -> Catalog.compareVersions(it.e.version, v) > 0 } == true }
            for (q in queries) for (t in listOf(ALL, NEW, INSTALLED, FULL_SCREEN, OTHER, "time", "a-other")) {
                query.value = q
                tab.value = t
                val trimmed = q.trim()
                val main = all.filter { it.market == "primary" }
                val expectedTabs = buildList {
                    val n = all.count { it.key in installedKeys }
                    add(ALL to if (apps) main.size - n else main.size)
                    add(NEW to all.count { it.e.new })
                    if (!apps) add(FULL_SCREEN to secondary.size)
                    val known = { c: String -> Catalog.CATEGORIES.indexOf(c).takeIf { it >= 0 } ?: Int.MAX_VALUE }
                    main.mapNotNull { it.e.category }.filter { it != OTHER }.groupingBy { it }.eachCount().entries
                        .sortedWith(compareBy({ -it.value }, { known(it.key) }, { it.key })).forEach { (c, n) -> add(c to n) }
                    main.count { it.e.category == null }.takeIf { it > 0 }?.let { add(OTHER to it) }
                    add(INSTALLED to n)
                }
                val candidates = all.filter {
                    val isPrimary = it.market == "primary"
                    when (t) {
                        ALL -> isPrimary || trimmed.isNotEmpty()
                        NEW -> it.e.new
                        INSTALLED -> it.key in installedKeys
                        FULL_SCREEN -> !isPrimary
                        OTHER -> isPrimary && it.e.category == null
                        else -> isPrimary && it.e.category == t
                    }
                }
                val expected = when {
                    trimmed.isNotEmpty() -> {
                        val m = PreparedMatchQuery(trimmed)
                        candidates.map { it to searchRank(m, it.e) }.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first }
                    }
                    t == NEW -> candidates.sortedByDescending { it.e.added }
                    else -> candidates
                }
                val featuring = apps && t == ALL && trimmed.isEmpty()
                val featured = if (featuring) all.filter { it.e.supported && it.key !in installedKeys }.take(5) else emptyList()
                assertEquals(expectedTabs, shelf.tabs)
                assertEquals(updates, shelf.updates)
                assertEquals(installedKeys, shelf.installedKeys)
                assertEquals(expected, shelf.shown)
                assertEquals(expected.firstOrNull(), shelf.first)
                assertEquals(featuring, shelf.featuring)
                assertEquals(featured, shelf.featured)
                assertEquals(expected.filter { !featuring || it.key !in installedKeys } - featured.toSet(), shelf.displayed)
            }
        }
    }

    @Test fun cachedShelfDoesNotRepeatCatalogOrInstalledChecksOnDisplayOnlyReads() {
        val random = Random(41)
        val rows = mutableStateOf(List(50) { Row("primary", entry(it, random)) })
        val installed = mutableStateMapOf<String, String>()
        installed[rows.value[0].key] = "0"
        val query = mutableStateOf("")
        val tab = mutableStateOf(ALL)
        var sourceReads = 0
        var installedChecks = 0
        val shelf = ShelfRows({ sourceReads++; rows.value }, Row::e, Row::key, { true }, true, false,
            { installedChecks++; installed[it.key] }, { query.value }, { tab.value })
        val first = shelf.displayed
        val tabs = shelf.tabs
        shelf.updates
        repeat(20) {
            assertSame(first, shelf.displayed)
            assertSame(tabs, shelf.tabs)
            shelf.updates
            shelf.featured
        }
        assertEquals(1, sourceReads)
        assertEquals(50, installedChecks)
        query.value = "cafe"
        shelf.displayed
        assertEquals(1, sourceReads)
        assertEquals(50, installedChecks)
        val snap = Snapshot.takeMutableSnapshot()
        try {
            snap.enter {
                installed.clear()
                query.value = ""
                assertEquals(emptySet<String>(), shelf.installedKeys)
            }
        } finally {
            snap.dispose()
        }
        assertEquals(setOf(rows.value[0].key), shelf.installedKeys)
        Snapshot.withMutableSnapshot { rows.value = rows.value.drop(1) }
        assertTrue(rows.value[0] in shelf.all)
        assertEquals(emptySet<String>(), shelf.installedKeys)
    }

    @Test fun boundedPreparedTermsPreserveExactScoresAndFallback() {
        val random = Random(190)
        val textCache = ShelfSearchTerms(maxEntries = 11, maxChars = 80, maxText = 20)
        val entries = List(60) { entry(it, random) } + entry(100, random).copy(description = "cafe ".repeat(100))
        for (q in queries) {
            val matcher = PreparedMatchQuery(q)
            for (e in entries) {
                assertEquals(searchRank(matcher, e), textCache.rank(matcher, e))
                assertTrue(textCache.retainedEntries <= 11)
                assertTrue(textCache.retainedChars <= 80)
            }
        }
        val catalog = Any()
        textCache.useCatalog(catalog)
        assertEquals(0, textCache.retainedEntries)
        textCache.rank(PreparedMatchQuery("mail"), entries[0])
        val count = textCache.retainedEntries
        textCache.useCatalog(catalog)
        assertEquals(count, textCache.retainedEntries)
        textCache.useCatalog(Any())
        assertEquals(0, textCache.retainedEntries)
        assertEquals(0, textCache.retainedChars)
        val disabled = ShelfSearchTerms(maxEntries = 0)
        assertEquals(searchRank(PreparedMatchQuery("mail"), entries[0]), disabled.rank(PreparedMatchQuery("mail"), entries[0]))
        assertEquals(0, disabled.retainedEntries)
    }

    @Test fun preparedTextRefusesStaleTransliterationRulesWithoutLosingScore() {
        val source = "zzstoretokenq"
        val query = "zzstorevariantq"
        val old = PreparedMatchText(source)
        LocaleSearchRules.registerTranslit(object : TranslitRule {
            override val id = "shelf-rows-test-revision"
            override fun variants(folded: String): List<String> = if (folded == source) listOf(query) else emptyList()
        })
        val matcher = PreparedMatchQuery(query)
        assertEquals(400, matcher.score(source))
        assertEquals(matcher.score(source), matcher.score(old))
        assertEquals(matcher.score(source), matcher.score(PreparedMatchText(source)))
    }
}
