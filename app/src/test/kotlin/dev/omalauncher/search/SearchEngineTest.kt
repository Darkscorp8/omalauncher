package dev.omalauncher.search

import dev.omalauncher.widgets.stockModules
import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.WNode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class SearchEngineTest {
    @org.junit.Test
    fun actionCatalogTracksLabelsProfilesAndVisibleApps() {
        val cache = ActionCatalog<Pair<String, String?>>({ it.first }, { it.second })
        val items = listOf("Maps" to "Maps work", "Clock" to null)
        val first = cache.forItems(items)
        org.junit.Assert.assertSame(first, cache.forItems(items.toList()))
        org.junit.Assert.assertEquals("Maps", dev.omalauncher.widgets.lang.rankMatches(first, "work").first().first.first)
        val changed = cache.forItems(listOf("Maps" to null))
        org.junit.Assert.assertTrue(dev.omalauncher.widgets.lang.rankMatches(changed, "work").isEmpty())
        org.junit.Assert.assertNotSame(changed, cache.forItems(listOf("Карты" to null)))
    }

    @Test fun detectsValidUrlsAndRejectsPlainText() {
        assertEquals("https://example.com", SearchUrls.detectUrl("https://example.com"))
        assertEquals("https://omalauncher.dev/docs", SearchUrls.detectUrl("omalauncher.dev/docs"))
        assertNull(SearchUrls.detectUrl("hello world"))
        assertNull(SearchUrls.detectUrl("calculator"))
    }

    @Test fun buildsWebSearchUrlFromTemplate() {
        assertEquals(
            "https://duckduckgo.com/?q=hello+world",
            SearchUrls.buildWebSearchUrl("https://duckduckgo.com/?q={q}", "hello world"),
        )
        assertNull(SearchUrls.buildWebSearchUrl("", "hello"))
        assertNull(SearchUrls.buildWebSearchUrl("ftp://bad/{q}", "hello"))
        assertNull(SearchUrls.buildWebSearchUrl("https://duckduckgo.com/", "hello"))
    }

    @Test fun providersKeepACyrillicQueryAndItsPunctuationInOneParameter() {
        for (engine in SearchUrls.ENGINES + SearchUrls.AI_ENGINES) {
            assertEquals(
                engine.template.replace("{q}", "%D1%8F+%26+C%2B%2B"),
                SearchUrls.buildWebSearchUrl(engine.template, " я & C++ "),
            )
        }
    }

    @Test fun everyPresetEngineBuildsAUrl() {
        for (engine in SearchUrls.ENGINES + SearchUrls.AI_ENGINES) {
            assertNotNull(engine.name, SearchUrls.buildWebSearchUrl(engine.template, "hello world"))
        }
        assertEquals(SearchUrls.ENGINES.size, SearchUrls.ENGINES.map { it.template }.toSet().size)
    }

    @Test fun anEngineOfYourOwnIsNamedAfterItsSite() {
        assertEquals("Google AI", SearchUrls.nameOf(SearchUrls.GOOGLE_AI, SearchUrls.AI_ENGINES))
        assertEquals("kagi.com", SearchUrls.nameOf("https://www.kagi.com/assistant?q={q}", SearchUrls.AI_ENGINES))
        assertNull(SearchUrls.nameOf("", SearchUrls.AI_ENGINES))
        assertNull(SearchUrls.nameOf("kagi.com", SearchUrls.AI_ENGINES))
    }

    @Test fun stockDrawerCompilesCleanly() {
        val file = File("src/main/assets/widgets/drawer.owl").let { if (it.isFile) it else File("app/src/main/assets/widgets/drawer.owl") }
        val program = Compiler.compile(file.readText(), "en", stockModules)
        assertEquals(4, program.mix)
    }

    @Test fun drawerRequestsTheImageEvenWhenItShowsInitials() {
        val file = File("src/main/assets/widgets/drawer.owl").let { if (it.isFile) it else File("app/src/main/assets/widgets/drawer.owl") }
        val program = Compiler.compile(file.readText(), "ru", stockModules)
        val component = findIcon(program.root + program.screen.orEmpty()) ?: error("AppIcon is not used")
        val outer = component.body.filterIsInstance<WNode.Element>().first { it.kind == "Box" }
        val tile = outer.children.filterIsInstance<WNode.Element>().first { it.kind == "Box" }
        assertTrue(tile.children.filterIsInstance<WNode.Element>().any { it.kind == "Image" })
        assertTrue(tile.children.filterIsInstance<WNode.If>().any { branch ->
            branch.then.filterIsInstance<WNode.Element>().any { it.kind == "Text" }
        })
    }

    private class Fake(
        override val id: String,
        override val deferred: Boolean = false,
        private val wait: Long = 0,
        private val answer: (String) -> String? = { it },
    ) : SearchSource {
        override val labelRes = 0
        val asked = mutableListOf<String>()

        override suspend fun query(text: String): List<SearchHit> {
            asked += text
            delay(wait)
            return listOfNotNull(answer(text)).map { SearchHit("$id:$it", id, it, onOpen = {}) }
        }
    }

    private fun ids(snapshot: SearchSnapshot) = snapshot.sections.map { it.id }

    @Test fun localResultsComeAtOnceAndSlowOnesJoinInTheirPlace() = runTest {
        val sources = listOf(Fake("calc"), Fake("slow", deferred = true, wait = 900), Fake("quick", deferred = true, wait = 10), Fake("off"))
        val engine = SearchEngine(sources) { "" }
        val seen = mutableListOf<Pair<Long, List<String>>>()
        engine.results(" a ", setOf("calc", "slow", "quick")).collect { seen += currentTime to ids(it) }
        val pause = SearchEngine.TYPING_PAUSE_MS
        assertEquals(listOf(0L to listOf("calc"), pause + 10 to listOf("calc", "quick"), pause + 900 to listOf("calc", "slow", "quick")), seen)
        assertEquals("a", engine.snapshot.query)
        assertEquals(emptyList<String>(), sources[3].asked)
    }

    @Test fun typingOnAsksOnlineSourcesOnceForTheLastText() = runTest {
        val online = Fake("suggest", deferred = true, wait = 500)
        val engine = SearchEngine(listOf(online)) { "" }
        val typed = flow {
            for (text in listOf("c", "ca", "cat")) {
                emit(text)
                delay(100)
            }
            delay(400)
            emit("cats")
        }
        typed.flatMapLatest { engine.results(it, setOf("suggest")) }.collect {}
        assertEquals(listOf("cat", "cats"), online.asked)
        assertEquals("cats", engine.snapshot.query)
        assertEquals(listOf("suggest:cats"), engine.snapshot.hitsById.keys.toList())
    }

    @Test fun aFailingSourceLeavesTheOthers() = runTest {
        val broken = Fake("broken", deferred = true, answer = { error("offline") })
        val engine = SearchEngine(listOf(Fake("calc"), broken, Fake("web", deferred = true))) { "" }
        engine.results("a", setOf("calc", "broken", "web")).collect {}
        assertEquals(listOf("calc", "web"), ids(engine.snapshot))
        engine.results("  ", setOf("calc")).collect {}
        assertEquals(SearchSnapshot.EMPTY, engine.snapshot)
    }

    @Test fun readySourcesDoNotBlockEachOtherOrDeferredSources() = runTest {
        val sources = listOf(Fake("slowLocal", wait = 1200), Fake("calc"), Fake("remote", deferred = true, wait = 10))
        val engine = SearchEngine(sources) { "" }
        val seen = mutableListOf<Pair<Long, List<String>>>()
        engine.results("cat", sources.map { it.id }.toSet()).collect { seen += currentTime to ids(it) }
        assertEquals(
            listOf(0L to listOf("calc"), SearchEngine.TYPING_PAUSE_MS + 10 to listOf("calc", "remote"), 1200L to listOf("slowLocal", "calc", "remote")),
            seen,
        )
    }

    @Test fun newQueryInvalidatesPreviousHitsBeforeSlowSourceCompletes() = runTest {
        val gate = CompletableDeferred<Unit>()
        val source = object : SearchSource {
            override val id = "local"
            override val labelRes = 0
            override suspend fun query(text: String): List<SearchHit> {
                if (text == "slow") gate.await()
                return listOf(SearchHit(text, id, text, onOpen = {}))
            }
        }
        val engine = SearchEngine(listOf(source)) { "" }
        engine.results("old", setOf(source.id)).collect {}
        assertTrue(engine.open("old"))
        val stale = mutableListOf<SearchSnapshot>()
        val older = launch { engine.results("slow", setOf(source.id)).collect { stale += it } }
        runCurrent()
        assertFalse(engine.open("old"))
        engine.results("new", setOf(source.id)).collect {}
        gate.complete(Unit)
        older.join()
        assertEquals("slow", stale.single().query)
        assertEquals("new", engine.snapshot.query)
        assertTrue(engine.open("new"))
        assertFalse(engine.open("slow"))
    }

    @Test fun aQueryWithoutAnyMatchesPublishesEmptySections() = runTest {
        val sources = listOf(Fake("emptyLocal", wait = 50, answer = { null }), Fake("emptyRemote", deferred = true, answer = { null }))
        val engine = SearchEngine(sources) { "" }
        val seen = mutableListOf<SearchSnapshot>()
        engine.results("cat", sources.map { it.id }.toSet()).collect { seen += it }
        assertEquals(1, seen.size)
        assertEquals("cat", seen.single().query)
        assertTrue(seen.single().sections.isEmpty())
    }

    private fun findIcon(nodes: List<WNode>): WNode.Use? {
        for (node in nodes) {
            if (node is WNode.Use && node.component == "AppIcon") return node
            val children = when (node) {
                is WNode.Element -> node.children
                is WNode.Use -> node.body
                is WNode.If -> node.then + node.orElse
                is WNode.For -> node.body
                is WNode.Lets -> node.children
                is WNode.Draw -> node.children.orEmpty()
            }
            findIcon(children)?.let { return it }
        }
        return null
    }

}
