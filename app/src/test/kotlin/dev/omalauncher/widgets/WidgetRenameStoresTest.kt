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

    @Test fun review_existingShortcutDropPersistsAndReleasesGridCell() {
        val key = "app:demo"
        val grid = layout(key to (Cell(1, 1, 1, 1) to 1))
        val shortcuts = Shortcuts(grid, HomeSeed(folders = listOf(FolderEntry("folder", 1))))
        shortcuts.items += Shortcut("app:first", 1, "First", folder = "folder")
        shortcuts.items += Shortcut("app:second", 1, "Second", folder = "folder")
        shortcuts.items += Shortcut(key, 1, "Demo")
        var saved = false
        shortcuts.onSave = { saved = true }
        shortcuts.addAppToFolder("folder", "demo", "Demo", null, 0)
        assertEquals("folder", shortcuts.items.single { it.key == key }.folder)
        assertTrue("Drop left saved=$saved and cell=" + grid.cell(key), saved && grid.cell(key) == null)
    }

    @Test fun review_existingComponentAndProfileDropPersistsMovesAndSameFolderNoOps() {
        val personalKey = "app:com.example.app"
        val workKey = "app:com.example.app@10"
        val siblingKey = "app:com.example.sibling"
        val grid = layout(
            personalKey to (Cell(1, 1, 1, 1) to 1),
            workKey to (Cell(2, 1, 1, 1) to 1),
            siblingKey to (Cell(3, 1, 1, 1) to 1),
        )
        val shortcuts = Shortcuts(grid, HomeSeed(folders = listOf(FolderEntry("folder", 1))))
        shortcuts.items += Shortcut("app:first", 1, "First", folder = "folder")
        shortcuts.items += Shortcut("app:second", 1, "Second", folder = "folder")
        shortcuts.items += Shortcut(personalKey, 1, "App", profile = null)
        shortcuts.items += Shortcut(workKey, 1, "App Work", profile = 10L)
        shortcuts.items += Shortcut(siblingKey, 1, "Sibling")
        var saveCount = 0
        shortcuts.onSave = { saveCount++ }

        shortcuts.addAppToFolder("folder", "com.example.app", "App Work", null, 10, 10L)
        assertEquals(1, saveCount)
        assertEquals("folder", shortcuts.items.single { it.key == workKey }.folder)
        assertEquals(null, grid.cell(workKey))
        assertEquals(Cell(1, 1, 1, 1), grid.cell(personalKey))
        assertEquals(Cell(3, 1, 1, 1), grid.cell(siblingKey))

        shortcuts.addAppToFolder("folder", "com.example.app", "App Work", null, 10, 10L)
        assertEquals("Dropping into same folder must not save again", 1, saveCount)
    }

    @Test fun homeGridUsesCurrentFolderOrderAndExternalPagesAfterMoves() {
        val grid = layout()
        val folders = listOf(FolderEntry("folder", 2), FolderEntry("empty", 3), FolderEntry("hidden", 4, stack = "stack"))
        val shortcuts = Shortcuts(grid, HomeSeed(folders = folders))
        val top = Shortcut("app:top", 1, "Top")
        val a = Shortcut("app:a", 2, "A", folder = "folder")
        val b = Shortcut("app:b", 2, "B", profile = 3L, folder = "folder")
        val stacked = Shortcut("app:stacked", 1, "Stacked", stack = "stack")
        val hidden = Shortcut("app:hidden", 4, "Hidden", folder = "hidden")
        shortcuts.items.addAll(listOf(top, a, b, stacked, hidden))
        assertEquals(listOf(top, Folder("folder", 2, listOf(a, b)), Folder("empty", 3, emptyList())), shortcuts.onGrid(Screen.MAIN))
        grid.setPage(top.key, 8, Screen.LANDSCAPE)
        grid.setPage("folder", 9, Screen.LANDSCAPE)
        val alternate = shortcuts.onGrid(Screen.LANDSCAPE)
        assertEquals(top.copy(page = 8), alternate.first())
        assertEquals(Folder("folder", 9, listOf(a, b)), alternate[1])
        shortcuts.items.remove(b)
        shortcuts.items.add(1, b)
        assertEquals(Folder("folder", 2, listOf(b, a)), shortcuts.onGrid(Screen.MAIN)[1])
        shortcuts.items[1] = b.copy(folder = null)
        assertEquals(listOf(top, b.copy(folder = null), Folder("folder", 2, listOf(a)), Folder("empty", 3, emptyList())), shortcuts.onGrid(Screen.MAIN))
    }

    @Test fun review_folderDropSurvivesSerializationAndHistoryUndo() {
        val key = "app:demo@10"
        val cell = Cell(1, 1, 1, 1)
        val grid = layout(key to (cell to 1))
        val shortcuts = Shortcuts(grid, HomeSeed(folders = listOf(FolderEntry("folder", 1))))
        shortcuts.items += Shortcut("app:first", 1, "First", folder = "folder")
        shortcuts.items += Shortcut("app:second", 1, "Second", folder = "folder")
        shortcuts.items += Shortcut("app:demo", 1, "Personal")
        shortcuts.items += Shortcut(key, 1, "Work", profile = 10L)
        val tmp = kotlin.io.path.createTempDirectory("folder-history").toFile()
        try {
            fun history() = HomeHistory(File(tmp, "history"), File(tmp, "widgets"))
            val disk = File(tmp, "layout.toml")
            fun decode(text: String) = HomeSeed.fromFile(HomeFile.decode(dev.omalauncher.theme.Toml.parse(text), 5))
            shortcuts.onSave = {
                val view = HomeFile.snapshot(5, shortcuts.onGrid().groupBy { it.page }, { grid.cell(it) }, { it })
                val table = HomeFile.encode(emptyMap(), view, items = shortcuts.items.map { it.toAppItem() })
                disk.writeText(dev.omalauncher.theme.Toml.write(table))
                history().record(disk.readText())
            }
            shortcuts.onSave()
            shortcuts.addAppToFolder("folder", "demo", "Work", null, 10, 10L)
            val after = decode(disk.readText())
            assertEquals(after.folders.single().key, after.items.single { it.item.key == key }.folder)
            assertNull(after.items.single { it.item.key == "app:demo" }.folder)
            assertNull(after.cells[Screen.MAIN]?.get(key))
            val undo = history().step(-1, disk.readText()) as HomeHistory.Step.To
            val before = decode(undo.text)
            assertNull(before.items.single { it.item.key == key }.folder)
            assertEquals(cell, before.cells[Screen.MAIN]?.get(key))
        } finally {
            tmp.deleteRecursively()
        }
    }
}
