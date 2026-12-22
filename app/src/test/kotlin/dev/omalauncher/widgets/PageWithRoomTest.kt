package dev.omalauncher.widgets

import android.content.ComponentName
import android.content.ContextWrapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PageWithRoomTest {
    private val layout =
        WidgetLayout(
            ContextWrapper(null),
            HomeSeed(cells = emptyMap(), pages = emptyMap()),
        )

    private fun widget(
        id: String,
        page: Int,
        size: Pair<Int, Int>,
    ) = AndroidWidgetItem(id = id, provider = ComponentName("app", "app.Widget"), profile = null, label = id, page = page, size = size, minSize = 1 to 1, resizable = true)

    private val full = widget("full", 1, 4 to 6)

    private val added = widget("added", 1, 2 to 2)

    private fun itemsOn(page: Int) = listOf(full).filter { it.page == page }

    @Test fun aHomeNotMeasuredYetLeavesTheSpotToTheFirstDrawing() {
        assertNull(layout.pageWithRoom(added, listOf(1), ::itemsOn))
        assertNull(layout.cell(added.key))
    }

    @Test fun theAskedPageIsTakenWhenItHasRoom() {
        layout.place(emptyList(), 4, 6)
        val asked = added.copy(page = 2)
        assertEquals(2, layout.pageWithRoom(asked, listOf(1, 2), ::itemsOn))
        assertNotNull(layout.cell(asked.key))
    }

    @Test fun aFullPageSendsItToTheNextOneWithRoom() {
        layout.set(full.key, Cell(0, 0, 4, 6))
        layout.place(listOf(full), 4, 6)
        assertEquals(3, layout.pageWithRoom(added, listOf(1, 3), ::itemsOn))
    }

    @Test fun withEveryPageFullItGetsANewOne() {
        layout.set(full.key, Cell(0, 0, 4, 6))
        layout.place(listOf(full), 4, 6)
        assertEquals(2, layout.pageWithRoom(added, listOf(1), ::itemsOn))
    }
}
