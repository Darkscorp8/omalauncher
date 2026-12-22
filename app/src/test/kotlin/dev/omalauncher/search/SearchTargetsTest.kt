package dev.omalauncher.search

import dev.omalauncher.theme.Style
import dev.omalauncher.theme.StyleFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SearchTargetsTest {
    private val builtInText = File("src/main/assets/search/builtin.toml").readText()
    private val builtIn = SearchTargets.Source(SearchTargets.BUILT_IN_FILE, builtInText)
    private val shipped = SearchTargets.load(listOf(builtIn))

    private fun own(text: String) = SearchTargets.Source("search/mine.toml", text)

    private fun find(
        text: String,
        targets: List<SearchTarget> = shipped.targets,
        installed: (String) -> Boolean = { true },
    ) = SearchTargets.find(text, targets) { it.reachable(installed) }

    @Test fun theShippedTargetsLoadWithoutProblems() {
        assertEquals(emptyList<String>(), shipped.problems)
        val codes = shipped.targets.flatMap { it.codes }
        assertEquals(codes.size, codes.toSet().size)
        val names = shipped.targets.flatMap { it.names }
        assertEquals(names.size, names.toSet().size)
    }

    @Test fun aCodeAnywhereNamesTheTarget() {
        val found = find("!yt funny cats")!!
        assertEquals("youtube", found.target.id)
        assertEquals("https://www.youtube.com/results?search_query=funny%20cats", found.target.webUrl(found.query))
        assertEquals("https://github.com/search?q=owl", find("owl !GH")?.let { it.target.webUrl(it.query) })
        assertEquals("https://www.youtube.com", find("!yt")?.let { it.target.webUrl(it.query) })
        assertNull(find("wow! yt"))
        assertNull(find("!nosuch cats"))
    }

    @Test fun aNameInFrontNamesTheTarget() {
        assertEquals("ozon" to "красные наушники", find("Озон красные наушники")?.let { it.target.id to it.query })
        assertEquals("yandex-maps" to "кафе", find("яндекс карты: кафе")?.let { it.target.id to it.query })
        assertEquals("yandex" to "погода", find("яндекс погода")?.let { it.target.id to it.query })
        assertNull("the name alone is the app itself", find("ozon"))
        assertNull(find("озонатор воды"))
        assertNull(find("купить на ozon"))
    }

    @Test fun aNameOfAnAppThatIsNotInstalledIsPlainText() {
        assertNull(find("netflix that show", installed = { false }))
        assertEquals("netflix", find("that show !nf", installed = { false })?.target?.id)
    }

    @Test fun anAgentsFileAddsATarget() {
        val loaded = SearchTargets.load(listOf(builtIn, own("[[target]]\nid = \"kagi\"\nname = \"Kagi\"\nurl = \"https://kagi.com/search?q={q}\"\ncodes = [\"k\"]\nsuggest = true\n")))
        assertEquals(emptyList<String>(), loaded.problems)
        assertEquals("kagi", find("!k owls", loaded.targets)?.target?.id)
        assertTrue(loaded.targets.last().suggest)
        assertFalse(loaded.targets.last().builtIn)
    }

    @Test fun aFileChangesOnlyTheKeysItSets() {
        val loaded = SearchTargets.load(listOf(builtIn, own("[[target]]\nid = \"youtube\"\npackage = \"app.other.tube\"\n[[target]]\nid = \"telegram\"\nintent = \"share\"\n")))
        assertEquals(emptyList<String>(), loaded.problems)
        val youtube = loaded.targets.single { it.id == "youtube" }
        assertEquals("app.other.tube", youtube.pkg)
        assertEquals(listOf("yt", "youtube"), youtube.codes)
        val telegram = loaded.targets.single { it.id == "telegram" }
        assertEquals(TextIntent.SHARE, telegram.intent)
        assertNull(telegram.url)
        assertEquals(shipped.targets.map { it.id }, loaded.targets.map { it.id })
    }

    @Test fun everyMistakeIsReportedAndTheRestStillLoads() {
        fun problems(text: String) = SearchTargets.load(listOf(builtIn, own(text))).also { assertTrue(it.targets.size >= shipped.targets.size) }.problems.single()
        assertTrue("needs an id" in problems("[[target]]\nname = \"x\""))
        assertTrue("needs a name" in problems("[[target]]\nid = \"x\"\nurl = \"https://x.com/{q}\""))
        assertTrue("either url or intent" in problems("[[target]]\nid = \"x\"\nname = \"x\""))
        assertTrue("needs {q}" in problems("[[target]]\nid = \"x\"\nname = \"x\"\nurl = \"https://x.com/\""))
        assertTrue("intent needs package" in problems("[[target]]\nid = \"x\"\nname = \"x\"\nintent = \"share\""))
        assertTrue("can't be a javascript" in problems("[[target]]\nid = \"x\"\nname = \"x\"\nurl = \"javascript:{q}\""))
        assertTrue("isn't a key" in problems("[[target]]\nid = \"youtube\"\nlabel = \"x\""))
        assertTrue("keeping it as it was" in problems("[[target]]\nid = \"youtube\"\nkind = \"video\""))
        assertTrue("nothing in it was applied" in problems("[[target]\n"))
        assertTrue("outside a [[target]]" in problems("name = \"x\"\n[[target]]\nid = \"youtube\"\nname = \"Tube\""))
        assertTrue(problems("[[target]\n").startsWith(SearchTargets.PROBLEM_PREFIX))
    }

    @Test fun theRowHoldsInstalledTargetsByUseWithoutTheOnesTurnedOff() {
        val installed = setOf("ru.ozon.app.android", "com.wildberries.ru", "com.google.android.youtube", "org.telegram.messenger")
        val row = SearchTargets.suggested(shipped.targets, listOf("wildberries"), installed::contains) { if (it.id == "youtube") 1.0 else 0.0 }
        assertEquals(listOf(TargetKind.SEARCH, TargetKind.SEND), row.keys.toList())
        assertEquals(listOf("youtube", "ozon"), row.getValue(TargetKind.SEARCH).map { it.id })
        assertEquals(listOf("telegram"), row.getValue(TargetKind.SEND).map { it.id })
    }

    @Test fun whatTheDialogWritesReadsBack() {
        val id = SearchTargets.idOf("My Shop!", setOf("my-shop"))
        assertEquals("my-shop-2", id)
        val text = SearchTargets.encode(listOf(linkedMapOf("id" to id, "name" to "My Shop!", "url" to "https://shop.example/?q={q}", "suggest" to true, "codes" to listOf("ms"))))
        val loaded = SearchTargets.load(listOf(own(text)))
        assertEquals(emptyList<String>(), loaded.problems)
        assertEquals("My Shop!", loaded.targets.single().name)
        assertEquals("target", SearchTargets.idOf("магазин", emptySet()))
    }

    @Test fun targetsTurnedOffAreAStyleSetting() {
        val decoded = StyleFile.decode(mapOf("search.apps-off" to listOf("ozon", "Uber")))
        assertEquals(listOf("ozon", "uber"), decoded.style[Style.SEARCH_APPS_OFF])
        assertEquals(1, StyleFile.decode(mapOf("search.apps-off" to "ozon")).problems.size)
    }

    @Test fun thePromptNamesTheFilesAndTheCheck() {
        val prompt = searchTargetPromptText()
        for (part in listOf("search/builtin.toml", "search/<id>.toml", "errors.txt", "omalauncher apps")) assertTrue(part, part in prompt)
    }
}
