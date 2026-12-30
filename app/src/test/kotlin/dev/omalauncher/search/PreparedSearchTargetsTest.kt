package dev.omalauncher.search

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class PreparedSearchTargetsTest {
    private val builtIn = SearchTargets.Source(SearchTargets.BUILT_IN_FILE, File("src/main/assets/search/builtin.toml").readText())

    private fun own(name: String, text: String) = SearchTargets.Source("search/$name.toml", text)

    private fun verify(base: SearchTargets.Source, prepared: SearchTargets.PreparedBuiltIn, own: List<SearchTargets.Source>) {
        val fresh = SearchTargets.load(listOf(base) + own)
        val reused = prepared.load(own)
        assertEquals(fresh.targets, reused.targets)
        assertEquals(fresh.problems, reused.problems)
    }

    @Test
    fun repeatedEditsAndDeletionAndBrokenOverridesKeepExactOrderAndDiagnostics() {
        val prepared = SearchTargets.PreparedBuiltIn(builtIn)
        val first = own("one", """
            [[target]]
            id = "youtube"
            name = "Tube"
            codes = ["clash"]
            [[target]]
            id = "new"
            name = "New"
            url = "https://example.org/search?q={q}"
            codes = ["clash"]
        """.trimIndent())
        val second = own("two", """
            [[target]]
            id = "youtube"
            package = "app.other.tube"
            [[target]]
            id = "telegram"
            intent = "share"
            [[target]]
            id = "new"
            url = "bad:{q}"
            maybe = "ignored"
            [[target]]
            id = "youtube"
            kind = "invalid"
        """.trimIndent())
        val invalid = own("one", "[[target]\n")
        for (files in listOf(emptyList(), listOf(first), listOf(first, second), listOf(second, first), listOf(invalid, second), listOf(second), emptyList())) {
            verify(builtIn, prepared, files)
        }
    }

    @Test
    fun baselineDiagnosticsAndValidMergeTablesRemainPrivate() {
        val base = SearchTargets.Source(SearchTargets.BUILT_IN_FILE, """
            unrelated = true
            [[target]]
            id = "x"
            name = "First"
            url = "https://example.org/?q={q}"
            names = ["a", "b"]
            codes = ["one", "two"]
            [[target]]
            id = "x"
            url = "javascript:{q}"
            [[target]]
            id = "y"
            name = "Y"
        """.trimIndent())
        val prepared = SearchTargets.PreparedBuiltIn(base)
        val first = prepared.load(emptyList())
        val row = first.targets.single()
        (row.names as MutableList<String>).clear()
        (row.codes as MutableList<String>).clear()
        (first.targets as MutableList<SearchTarget>).clear()
        (first.problems as MutableList<String>).clear()
        verify(base, prepared, emptyList())
        val overlay = own("x", "[[target]]\nid = \"x\"\nname = \"Renamed\"\n")
        verify(base, prepared, listOf(overlay))
        verify(base, prepared, emptyList())
    }
}
