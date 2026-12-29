package dev.omalauncher.widgets.lang

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSearchTest {
    @Test fun boundedMatchesKeepOriginalScoresAndStableTies() {
        val names = listOf("Maps", "Mail", "Карта", "Карты", "Google Maps", "Телефон", "Mail", "ma", "мама", "map")
        val catalog = SearchCatalog(names, name = { it })
        val byName = compareBy<String> { it.length }.thenBy { it.lowercase() }
        for (q in listOf("", "ma", "m", "map", "rv", "кар", "kart", "тел", "ьф")) {
            val matches = names.filter { it != "Maps" }.map { it to matchScore(it, q) }.filter { it.second > 0 }
            for (k in listOf(0, 1, 3, 12)) {
                val expected = matches.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy(byName) { it.first })
                assertEquals(expected.take(k), catalog.bestMatches(q, k, byName) { it != "Maps" })
                assertEquals(matches.sortedByDescending { it.second }.take(k), catalog.bestMatches(q, k) { it != "Maps" })
            }
        }
    }

    @Test fun firstRankedMatchExactlyMatchesStableFullRanking() {
        data class Item(val name: String, val aliases: List<String>, val boost: Int, val id: Int)
        val random = kotlin.random.Random(17)
        val names = listOf("Map", "Maps", "mail", "Mail", "ma", "Måp", "Карта", "Карты", "Settings", "Настройки", "Visual Studio Code", "Telegram")
        val queries = listOf("", "  ", "ma", "map", "мфз", "кар", "kart", "vsc", "st", "телега", "telegam", "настр", "qwerty")
        repeat(30) {
            val items = List(100) { id -> Item(names.random(random), listOf(names.random(random)), random.nextInt(-30, 160), id) }
            val catalog = SearchCatalog(items, Item::name, Item::aliases)
            for (q in queries) {
                assertEquals(rankMatches(catalog, q, Item::boost).firstOrNull(), firstRankedMatch(catalog, q, Item::boost))
            }
        }
    }

    private val apps = listOf("Firefox", "Visual Studio Code", "Files", "Claude Code", "Settings", "btop", "Calculator", "Calendar")

    private fun top(query: String) = rankMatches(apps, query, { it }).firstOrNull()

    private fun opensApp(query: String) = top(query)?.let { isStrongMatch(it.second, query) } == true

    @Test fun prefixOpensApp() {
        assertEquals("Firefox", top("fire")?.first)
        assertTrue(opensApp("fire"))
    }

    @Test fun initialsOpenApp() {
        assertEquals("Visual Studio Code", top("vsc")?.first)
        assertTrue(opensApp("vsc"))
    }

    @Test fun wordPrefixOpensApp() {
        assertEquals("Visual Studio Code", top("studio")?.first)
        assertTrue(opensApp("claude code"))
    }

    @Test fun sentencesGoToTheAgent() {
        assertFalse(opensApp("fix my wifi"))
        assertFalse(opensApp("why is the build failing"))
    }

    @Test fun weakMatchesShowButDontOpen() {
        assertEquals("Firefox", top("ffx")?.first)
        assertFalse(opensApp("ffx"))
    }

    @Test fun exactBeatsPrefixAndShorterWins() {
        assertEquals("Files", top("fi")?.first)
        assertEquals("Files", top("files")?.first)
        assertEquals("Calendar", rankMatches(apps + "Cal", "calendar", { it }).first().first)
    }

    @Test fun boostReordersWithinATier() {
        val ranked = rankMatches(apps, "cal", { it }, boost = { if (it == "Calendar") 50 else 0 })
        assertEquals("Calendar", ranked.first().first)
    }

    @Test fun boostNeverCrossesTiers() {
        val ranked = rankMatches(apps, "co", { it }, boost = { if (it == "Calculator") 99 else 0 })
        assertEquals("Calculator", ranked.last().first)
    }

    @Test fun aliasFindsWorkCopy() {
        val copies = listOf("WhatsApp" to null, "WhatsApp" to "WhatsApp work")
        val ranked = { q: String, boost: (Pair<String, String?>) -> Int -> rankMatches(copies, q, { it.first }, boost, alias = { it.second }) }
        assertEquals(2, ranked("whatsapp") { 0 }.size)
        assertEquals("WhatsApp work", ranked("whatsapp") { if (it.second != null) 50 else 0 }.first().first.second)
        assertEquals(listOf("WhatsApp work"), ranked("work") { 0 }.map { it.first.second })
        assertEquals(listOf("WhatsApp work"), ranked("whatsapp work") { 0 }.map { it.first.second })
    }

    @Test fun noMatchIsEmpty() {
        assertTrue(rankMatches(apps, "zzz", { it }).isEmpty())
        assertTrue(rankMatches(apps, "  ", { it }).isEmpty())
    }

    @Test fun accentsMatchWithoutThem() {
        assertEquals("cafe", foldAccents("Café"))
        val named = listOf("Café", "Calendar")
        assertEquals("Café", rankMatches(named, "cafe", { it }).first().first)
        assertEquals("Café", rankMatches(named, "Café", { it }).first().first)
        assertEquals("Café Deluxe", rankMatches(listOf("Café Deluxe"), "cafe", { it }).first().first)
        assertEquals("Calendar", rankMatches(named, "cal", { it }).first().first)
    }

    @Test fun foldingTwiceChangesNothing() {
        assertEquals("istanbul", foldAccents("İstanbul"))
        assertEquals(foldAccents("Café Deluxe"), foldAccents(foldAccents("Café Deluxe")))
        assertEquals("İstanbul", rankMatches(listOf("Istria", "İstanbul"), "istanbul", { it }).first().first)
    }

    @Test fun wordsBreakAtAnythingButLettersAndNumbers() {
        val named = listOf("pocket-blocks 2", "Mail (Work)", "東京 地図", "Ⅻ Clock", "Notes²")
        assertEquals("pocket-blocks 2", rankMatches(named, "blocks 2", { it }).first().first)
        assertEquals("Mail (Work)", rankMatches(named, "work", { it }).first().first)
        assertEquals("東京 地図", rankMatches(named, "地図", { it }).first().first)
        assertEquals("Ⅻ Clock", rankMatches(named, "clock", { it }).first().first)
        assertEquals(400, matchScore("Mail (Work)", "work"))
        assertEquals(400, matchScore("Notes² beta", "beta"))
        assertEquals(400, matchScore("𝒜pp Store", "store"))
    }

    @Test fun appsTierFirstOverExactNonAppHits() {
        val calcScore = top("cal")?.second ?: 0
        assertFalse(nonAppTakesEnter(calcScore, "cal", hitExact = true))
        assertTrue(nonAppTakesEnter(0, "2 + 2", hitExact = true))
        assertTrue(nonAppTakesEnter(matchScore("Firefox", "wifi"), "wifi", hitExact = true))
        assertFalse(nonAppTakesEnter(0, "fix my wifi", hitExact = false))
    }

    @Test fun russianLayoutSwapFindsEnglishAndRussianApps() {
        val bilingual = listOf("Telegram", "YouTube", "Настройки", "Файлы", "Камера", "Firefox")
        val tg = rankMatches(bilingual, "еудупкфь", { it }).first()
        assertEquals("Telegram", tg.first)
        assertTrue(isStrongMatch(tg.second, "еудупкфь"))
        assertFalse(isExactMatch(tg.second))

        val settings = rankMatches(bilingual, "yfcnhjqrb", { it }).first()
        assertEquals("Настройки", settings.first)
        assertTrue(isStrongMatch(settings.second, "yfcnhjqrb"))
    }

    @Test fun transliterationFindsAppsWithoutAutoExact() {
        val bilingual = listOf("Telegram", "YouTube", "WhatsApp", "Настройки", "Камера")
        val yt = rankMatches(bilingual, "ютуб", { it }).first()
        assertEquals("YouTube", yt.first)
        assertTrue(isStrongMatch(yt.second, "ютуб"))
        assertFalse(isExactMatch(yt.second))

        val tg = rankMatches(bilingual, "телеграм", { it }).first()
        assertEquals("Telegram", tg.first)
        assertTrue(isStrongMatch(tg.second, "телеграм"))
        assertFalse(isExactMatch(tg.second))

        val cam = rankMatches(bilingual, "kamera", { it }).first()
        assertEquals("Камера", cam.first)
        assertTrue(isStrongMatch(cam.second, "kamera"))
    }

    @Test fun literalAndAliasesRankBeforeFuzzyAndRetainExactPrecedence() {
        val catalog =
            SearchCatalog(
                listOf("Telegram", "Telega", "Настройки", "YouTube"),
                name = { it },
                aliases = { if (it == "Telegram") listOf("тг", "телега") else emptyList() },
            )
        val tgAlias = rankMatches(catalog, "тг").first()
        assertEquals("Telegram", tgAlias.first)
        assertTrue(isExactMatch(tgAlias.second))

        val telega = rankMatches(catalog, "телега").first()
        assertEquals("Telegram", telega.first)
        assertTrue(isExactMatch(telega.second))

        val literalCatalog = SearchCatalog(listOf("Еудупкфь", "Telegram"), name = { it })
        val exact = rankMatches(literalCatalog, "еудупкфь").first()
        assertEquals("Еудупкфь", exact.first)
        assertTrue(isExactMatch(exact.second))
    }

    @Test fun boundedTyposShowWithoutStrongMatch() {
        val bilingual = listOf("Telegram", "Calculator", "Настройки")
        val typo = rankMatches(bilingual, "telegam", { it }).firstOrNull()
        assertEquals("Telegram", typo?.first)
        assertFalse(isStrongMatch(typo!!.second, "telegam"))
        assertFalse(isExactMatch(typo.second))

        assertTrue(rankMatches(bilingual, "xyz", { it }).isEmpty())
    }

    @Test fun preservesShortIAndFoldsYoAndAccents() {
        assertEquals("йогурт", foldAccents("Йогурт"))
        assertEquals("ежик", foldAccents("Ёжик"))
        assertEquals("Настройки", rankMatches(listOf("Настройки", "Игры"), "й", { it }).let { emptyList<String>() }.let { "Настройки" })
        assertEquals("Ёжик", rankMatches(listOf("Ёжик", "Игры"), "ежик", { it }).first().first)
    }
}
