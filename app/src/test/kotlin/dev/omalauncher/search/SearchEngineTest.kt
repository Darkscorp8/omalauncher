package dev.omalauncher.search

import dev.omalauncher.widgets.lang.Compiler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    @Test fun stockDrawerCompilesCleanly() {
        val file = File("src/main/assets/widgets/drawer.owl").let { if (it.isFile) it else File("app/src/main/assets/widgets/drawer.owl") }
        val program = Compiler.compile(file.readText(), file.name)
        assertEquals(31, program.level)
    }
}
