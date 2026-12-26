package dev.omalauncher.widgets

import android.content.ComponentName
import dev.omalauncher.theme.Toml
import dev.omalauncher.widgets.android.AndroidWidgetBinding
import dev.omalauncher.widgets.android.AndroidWidgetIds
import dev.omalauncher.widgets.android.BoundWidgetInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StackTest {
    @Rule @JvmField
    val tmp = TemporaryFolder()

    @Test fun stackItemClampsActiveIndexAndFallsBack() {
        val a1 = AndroidWidgetItem("aw-1", ComponentName("com.example", "com.example.Clock"), page = 1)
        val a2 = AndroidWidgetItem("aw-2", ComponentName("com.example", "com.example.Clock"), page = 1)
        val stack = StackItem("st-1", listOf(a1, a2), active = 5, page = 1)
        assertEquals(1, stack.activeIndex)
        assertEquals(a2, stack.activeMember)
        assertTrue(stack.hides(a1.key))
        assertFalse(stack.hides(a2.key))
        assertFalse(stack.copy(active = 0).hides(a1.key))

        val empty = StackItem("st-2", emptyList(), active = 2, page = 1)
        assertEquals(0, empty.activeIndex)
        assertEquals(null, empty.activeMember)
    }

    @Test fun onlyWidgetsAndStacksTakeATileAndNoStackGoesIntoAnother() {
        val a = AndroidWidgetItem("aw-1", ComponentName("com.example", "com.example.Clock"), page = 1)
        val b = AndroidWidgetItem("aw-2", ComponentName("com.example", "com.example.Clock"), page = 1)
        val stack = StackItem("st-1", listOf(b), page = 1)
        assertTrue(canStack(a, b))
        assertTrue(canStack(a, stack))
        assertFalse(canStack(stack, a))
        assertFalse(canStack(a, a))
    }

    @Test fun movingAMemberKeepsTheShownOneShown() {
        val a = AndroidWidgetItem("aw-1", ComponentName("com.example", "com.example.Clock"), page = 1)
        val b = AndroidWidgetItem("aw-2", ComponentName("com.example", "com.example.Clock"), page = 1)
        val c = AndroidWidgetItem("aw-3", ComponentName("com.example", "com.example.Clock"), page = 1)
        val stack = StackItem("st-1", listOf(a, b, c), active = 1, page = 1)

        val moved = stack.moved(0, 2)
        assertEquals(listOf(b, c, a), moved.members)
        assertEquals(b, moved.activeMember)

        val shownMoved = stack.moved(1, 0)
        assertEquals(listOf(b, a, c), shownMoved.members)
        assertEquals(0, shownMoved.activeIndex)

        assertEquals(stack, stack.moved(0, 3))
        assertEquals(stack, stack.moved(2, 2))
    }

    @Test fun homeSeedWalksStackAndExcludesChildrenFromTopLevel() {
        val text =
            """
            version = 2
            columns = 6
            [[page]]
            tiles = [
              { stack = "st-1", x = 1, y = 2, w = 4, h = 3, active = 1, tiles = [
                { widget = "10-today.owl" },
                { androidwidget = "aw-1", provider = "com.example/.Clock" },
                { androidwidget = "aw-2", provider = "com.example/.Clock" }
              ] }
            ]
            """.trimIndent()
        val seed = HomeSeed.fromText(text)
        assertEquals(1, seed.pages[Screen.MAIN]?.get("stack:st-1"))
        assertEquals(Cell(1, 2, 4, 3), seed.cells[Screen.MAIN]?.get("stack:st-1"))
        assertEquals(null, seed.cells[Screen.MAIN]?.get("10-today.owl"))
        assertEquals(null, seed.cells[Screen.MAIN]?.get("androidwidget:aw-1"))
    }

    @Test fun undoAndRestoreKeepStackAndBindingsForSameProvider() {
        val idsFile = File(tmp.root, AndroidWidgetIds.FILE_NAME)
        val ids = AndroidWidgetIds(idsFile)
        ids.bind("aw-1", 101, "com.example/.Clock", null)
        ids.bind("aw-2", 102, "com.example/.Clock", null)

        val orphaned =
            ids.reconcile(
                hostIds = setOf(101, 102),
                boundInfo = { BoundWidgetInfo("com.example/.Clock", null) },
                activePlacements = setOf("aw-1", "aw-2"),
            )
        assertTrue(orphaned.isEmpty())
        assertEquals(AndroidWidgetBinding(101, "com.example/.Clock", null), ids.binding("aw-1"))
        assertEquals(AndroidWidgetBinding(102, "com.example/.Clock", null), ids.binding("aw-2"))

        val before =
            Toml.write(
                HomeFile.encode(
                    emptyMap(),
                    HomeLayout(
                        6,
                        listOf(
                            TilePage(
                                listOf(
                                    StackTile(
                                        id = "st-1",
                                        tiles =
                                            listOf(
                                                AndroidWidgetTile("aw-1", "com.example/.Clock"),
                                                AndroidWidgetTile("aw-2", "com.example/.Clock"),
                                            ),
                                        active = 1,
                                        cell = Cell(0, 0, 3, 2),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
                HomeFile.HEADER,
            )
        val after =
            Toml.write(
                HomeFile.encode(
                    emptyMap(),
                    HomeLayout(
                        6,
                        listOf(
                            TilePage(
                                listOf(
                                    StackTile(
                                        id = "st-1",
                                        tiles = listOf(AndroidWidgetTile("aw-1", "com.example/.Clock")),
                                        active = 0,
                                        cell = Cell(0, 0, 3, 2),
                                    ),
                                ),
                            ),
                        ),
                    ),
                ),
                HomeFile.HEADER,
            )

        val history = HomeHistory(File(tmp.root, "history"), File(tmp.root, "widgets"))
        history.record(before)
        history.record(after)
        val step = history.step(-1, after)
        assertTrue(step is HomeHistory.Step.To)
        val restored = HomeFile.decode(Toml.parse((step as HomeHistory.Step.To).text), 6)
        val tile = (restored.layout.pages.single() as TilePage).tiles.single() as StackTile
        assertEquals(2, tile.tiles.size)
        assertEquals(1, tile.active)
        assertNotNull(ids.binding("aw-2"))
    }
}
