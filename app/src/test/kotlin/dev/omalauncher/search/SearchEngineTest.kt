package dev.omalauncher.search

import dev.omalauncher.widgets.lang.Compiler
import dev.omalauncher.widgets.lang.WNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SearchEngineTest {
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

    @Test fun everyPresetEngineBuildsAUrl() {
        for (engine in SearchUrls.ENGINES) {
            assertNotNull(engine.name, SearchUrls.buildWebSearchUrl(engine.template, "hello world"))
        }
        assertEquals(SearchUrls.ENGINES.size, SearchUrls.ENGINES.map { it.template }.toSet().size)
    }

    @Test fun stockDrawerCompilesCleanly() {
        val file = File("src/main/assets/widgets/drawer.owl").let { if (it.isFile) it else File("app/src/main/assets/widgets/drawer.owl") }
        val program = Compiler.compile(file.readText(), file.name)
        assertEquals(1, program.mix)
    }

    @Test fun drawerRequestsTheImageEvenWhenItShowsInitials() {
        val file = File("src/main/assets/widgets/drawer.owl").let { if (it.isFile) it else File("app/src/main/assets/widgets/drawer.owl") }
        val program = Compiler.compile(file.readText(), "ru")
        val component = findIcon(program.root + program.screen.orEmpty()) ?: error("AppIcon is not used")
        val outer = component.body.filterIsInstance<WNode.Element>().first { it.kind == "Box" }
        val tile = outer.children.filterIsInstance<WNode.Element>().first { it.kind == "Box" }
        assertTrue(tile.children.filterIsInstance<WNode.Element>().any { it.kind == "Image" })
        assertTrue(tile.children.filterIsInstance<WNode.If>().any { branch ->
            branch.then.filterIsInstance<WNode.Element>().any { it.kind == "Text" }
        })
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
