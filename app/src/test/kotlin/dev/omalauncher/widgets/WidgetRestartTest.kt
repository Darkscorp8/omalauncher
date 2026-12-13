package dev.omalauncher.widgets

import android.content.ContextWrapper
import dev.omalauncher.theme.Toml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class WidgetRestartTest {
    @get:Rule val tmp = TemporaryFolder()

    private val widgets by lazy { File(tmp.root, "widgets").apply { mkdirs() } }
    private val state by lazy { File(tmp.root, "widget-state").apply { mkdirs() } }
    private val revisions by lazy { File(tmp.root, "widget-revisions").apply { mkdirs() } }
    private val home by lazy { File(tmp.root, "home/layout.toml") }
    private val marketFile by lazy { File(tmp.root, ".market.json") }
    private var counter = 0

    private fun identity() = WidgetIdentity(File(tmp.root, WidgetIdentity.FILE_NAME), state, revisions, newId = { "id${++counter}" }, clock = { 1_000L })

    private fun owl(name: String) = File(widgets, name).apply { writeText("widget $name") }

    private fun listing() = widgets.list().orEmpty().toSet()

    private fun spec(name: String) = WidgetSpec(File(widgets, name), "spec-$name", name.substringBefore('.'), page = 1, order = 0, program = null)

    private fun layoutFrom(seed: HomeSeed) = WidgetLayout(ContextWrapper(null), seed)

    private fun writeHome(
        layout: WidgetLayout,
        widgetsOnHome: List<String>,
    ): String {
        val items = mapOf(1 to widgetsOnHome.map { WidgetItem(spec(it)) })
        val snapshot = HomeFile.snapshot(layout.columnsOf(Screen.MAIN), items, { layout.cell(it) }, { it })
        val text = Toml.write(HomeFile.encode(emptyMap(), snapshot), HomeFile.HEADER)
        home.parentFile.mkdirs()
        home.writeText(text)
        return text
    }

    @Test fun aRenameAndARestartKeepOnePlacementAndItsValuesAndWriteTheSameHomeAgain() {
        owl("a.owl")
        owl("c.owl")
        val ids = identity().reconcile(listing()).ids
        val a = ids.getValue("a.owl")
        File(state, "$a.json").writeText("{\"values\":1}")
        val layout =
            layoutFrom(
                HomeSeed(
                    cells = mapOf(Screen.MAIN to mapOf("a.owl" to Cell(0, 0, 2, 2), "c.owl" to Cell(2, 0, 2, 2))),
                    pages = mapOf(Screen.MAIN to mapOf("a.owl" to 1, "c.owl" to 1)),
                ),
            )
        MarketRecords(marketFile).apply {
            installed["clock"] = Market.Installed("clock", "a.owl", "1.0", emptyList(), emptyMap(), pages = emptyList())
            save()
        }

        identity().begin(a, "b.owl")
        assertTrue(File(widgets, "a.owl").renameTo(File(widgets, "b.owl")))
        val outcome = identity().reconcile(listing())
        identity().applyOutcome(outcome, listOf(layout, MarketRecords(marketFile).apply { load() })) {}
        val text = writeHome(layout, listOf("b.owl", "c.owl"))

        val restarted = identity().reconcile(listing())
        assertEquals(a, restarted.ids.getValue("b.owl"))
        assertEquals(ids.getValue("c.owl"), restarted.ids.getValue("c.owl"))
        assertTrue(restarted.renames.isEmpty() && restarted.orphaned.isEmpty())
        assertEquals("{\"values\":1}", File(state, "$a.json").readText())

        val seed = HomeSeed.start(HomeAuthority.Start.Current, home.readText(), SavedCopies(layout = null, items = null, folders = null))
        val after = layoutFrom(seed)
        assertEquals(Cell(0, 0, 2, 2), after.cell("b.owl"))
        assertEquals(1, after.page("b.owl"))
        assertEquals(Cell(2, 0, 2, 2), after.cell("c.owl"))
        assertEquals(1, after.page("c.owl"))
        assertNull(after.cell("a.owl"))
        assertNull(after.page("a.owl"))

        val reloaded = MarketRecords(marketFile).apply { load() }
        assertEquals("b.owl", reloaded.installed.getValue("clock").file)

        assertEquals(text, writeHome(after, listOf("b.owl", "c.owl")))
    }
}
