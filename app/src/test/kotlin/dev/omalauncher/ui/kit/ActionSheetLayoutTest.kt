package dev.omalauncher.ui.kit

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionSheetLayoutTest {
    private val painter =
        object : Painter() {
            override val intrinsicSize = Size.Unspecified

            override fun DrawScope.onDraw() {}
        }

    private fun action(
        label: String,
        group: String? = null,
        collapsed: Boolean = false,
        danger: Boolean = false,
    ) = SheetItem.Action(label, {}, group = group, collapsed = collapsed, danger = danger)

    private fun icon(label: String) = SheetItem.Icon(painter, label, {})

    @Test fun noItemsMeansAnEmptyLayout() {
        assertEquals(SheetLayout(emptyList(), emptyList(), emptyList(), emptyList()), sheetLayout(emptyList()))
    }

    @Test fun iconsKeepTheirOrder() {
        val items = listOf(icon("a"), action("x"), icon("b"))
        assertEquals(listOf("a", "b"), sheetLayout(items).icons.map { it.label })
    }

    @Test fun groupsAppearInTheOrderTheirNamesFirstAppear() {
        val items = listOf(action("one", "tiles"), action("two", "home"), action("three", "tiles"))
        val groups = sheetLayout(items).groups
        assertEquals(listOf<String?>("tiles", "home"), groups.map { it.title })
        assertEquals(listOf("one", "three"), groups[0].rows.map { it.label })
        assertEquals(listOf("two"), groups[1].rows.map { it.label })
    }

    @Test fun rowsWithoutAGroupFormAnUntitledGroup() {
        val groups = sheetLayout(listOf(action("plain"), action("named", "x"))).groups
        assertEquals(listOf<String?>(null, "x"), groups.map { it.title })
    }

    @Test fun collapsedRowsLeaveTheGroupsAndGoToMore() {
        val items = listOf(action("edit", "main"), action("pause", "main", collapsed = true), action("usage", collapsed = true))
        val layout = sheetLayout(items)
        assertEquals(listOf("edit"), layout.groups.single().rows.map { it.label })
        assertEquals(listOf("pause", "usage"), layout.more.map { it.label })
    }

    @Test fun aGroupOfOnlyCollapsedRowsIsNotShown() {
        val layout = sheetLayout(listOf(action("pause", "maintenance", collapsed = true)))
        assertTrue(layout.groups.isEmpty())
        assertEquals(listOf("pause"), layout.more.map { it.label })
    }

    @Test fun dangerRowsComeLastOutsideEveryGroup() {
        val items =
            listOf(
                action("remove", "main", danger = true),
                action("edit", "main"),
                action("pause", collapsed = true),
                action("delete", collapsed = true, danger = true),
            )
        val layout = sheetLayout(items)
        assertEquals(listOf("edit"), layout.groups.single().rows.map { it.label })
        assertEquals(listOf("pause"), layout.more.map { it.label })
        assertEquals(listOf("remove", "delete"), layout.danger.map { it.label })
    }

    @Test fun aDangerRowIsNeverCollapsedIntoMore() {
        val layout = sheetLayout(listOf(action("delete", collapsed = true, danger = true)))
        assertTrue(layout.more.isEmpty())
        assertEquals(listOf("delete"), layout.danger.map { it.label })
    }

    @Test fun aRowHasNoChevronUnlessItOpensAPage() {
        assertFalse(SheetItem.Action("plain", {}).opensPage)
        val rows = sheetLayout(listOf(action("plain"), SheetItem.Action("page", {}, opensPage = true))).groups.single().rows
        assertEquals(listOf(false, true), rows.map { it.opensPage })
    }

    @Test fun rowsKeepTheirValueAndDangerFlag() {
        val row = SheetItem.Action("size", {}, value = "2×1", danger = false)
        val layout = sheetLayout(listOf(row))
        assertEquals("2×1", layout.groups.single().rows.single().value)
    }
}
