package dev.omalauncher.widgets

import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WidgetRenameStoresTest {
    private fun layout(vararg tiles: Pair<String, Pair<Cell, Int>>) =
        WidgetLayout(
            ContextWrapper(null),
            HomeSeed(
                cells = mapOf(Screen.MAIN to tiles.associate { (name, t) -> name to t.first }),
                pages = mapOf(Screen.MAIN to tiles.associate { (name, t) -> name to t.second }),
            ),
        )

    private fun spec(file: String) = WidgetSpec(File(file), "id-$file", file.substringBefore('.'), page = 1, order = 0, program = null)

    private fun installed(
        id: String,
        file: String,
        vararg pages: String,
    ) = Market.Installed(id, file, "1.0", emptyList(), emptyMap(), pages = pages.map { Market.PageFile(it, null) })

    @Test fun renameKeyMovesTheEntryAndReplacesWhateverTheNewNameHeld() {
        val map = mutableMapOf("a.owl" to 1, "b.owl" to 2)
        map.renameKey("a.owl", "b.owl")
        assertEquals(mapOf("b.owl" to 1), map)
    }

    @Test fun renameKeyOfAnAbsentEntryChangesNothing() {
        val map = mutableMapOf("c.owl" to 3)
        map.renameKey("a.owl", "b.owl")
        assertEquals(mapOf("c.owl" to 3), map)
    }

    @Test fun aRenamedTileTakesItsCellAndPageAndItsNeighboursKeepTheirs() {
        val layout = layout("a.owl" to (Cell(0, 0, 2, 2) to 1), "c.owl" to (Cell(2, 0, 2, 2) to 2))

        layout.renamed("a.owl", "b.owl")

        assertEquals(Cell(0, 0, 2, 2), layout.cell("b.owl"))
        assertEquals(1, layout.page("b.owl"))
        assertNull(layout.cell("a.owl"))
        assertNull(layout.page("a.owl"))
        assertEquals(Cell(2, 0, 2, 2), layout.cell("c.owl"))
        assertEquals(2, layout.page("c.owl"))
    }

    @Test fun aRenamedWidgetsShortcutKeepsItsPlaceAndNamesTheNewFile() {
        val layout = layout("owl:a.owl" to (Cell(1, 1, 1, 1) to 3))
        val shortcuts = Shortcuts(layout, HomeSeed())
        shortcuts.addOwl(spec("a.owl"), page = 3)

        shortcuts.renamed("a.owl", "b.owl")

        val moved = shortcuts.items.single()
        assertEquals("owl:b.owl", moved.key)
        assertEquals("b.owl", moved.owl)
        assertEquals(3, moved.page)
        assertEquals(Cell(1, 1, 1, 1), layout.cell("owl:b.owl"))
        assertNull(layout.cell("owl:a.owl"))
    }

    @Test fun renamingAFileWithoutAShortcutTouchesNoShortcut() {
        val shortcuts = Shortcuts(layout(), HomeSeed())
        shortcuts.addOwl(spec("x.owl"), page = 0)

        shortcuts.renamed("a.owl", "b.owl")

        assertEquals(listOf("owl:x.owl"), shortcuts.items.map { it.key })
    }

    @Test fun aRenamedStoreRecordKeepsItsFileAndThePageFilesOfAFaceFollowTheRename() {
        val records = mutableMapOf("clock" to installed("clock", "clock.owl"), "face" to installed("face", "face.owl", "face-2.owl"))

        assertTrue(renameInstalledFile(records, "face-2.owl", "face-two.owl"))

        assertEquals(listOf("face.owl", "face-two.owl"), records.getValue("face").files.map { it.file })
        assertEquals(installed("clock", "clock.owl"), records.getValue("clock"))
    }

    @Test fun aRenamedStoreRecordMovesItsOwnFile() {
        val records = mutableMapOf("clock" to installed("clock", "clock.owl"))

        assertTrue(renameInstalledFile(records, "clock.owl", "clock-2.owl"))

        assertEquals("clock-2.owl", records.getValue("clock").file)
    }

    @Test fun aRenameOfAFileNoStoreRecordNamesChangesNoRecord() {
        val records = mutableMapOf("clock" to installed("clock", "clock.owl"))

        assertFalse(renameInstalledFile(records, "other.owl", "x.owl"))

        assertEquals(installed("clock", "clock.owl"), records.getValue("clock"))
    }
}
