package dev.omalauncher.ui.kit

import dev.omalauncher.theme.GroupStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KitLayoutTest {
    @Test fun optionsShareOneRowWhenTheyFit() {
        assertEquals(listOf(listOf(0, 1, 2)), segmentRows(listOf(10, 10, 10), 30))
    }

    @Test fun optionsWrapIntoRowsInOrder() {
        assertEquals(listOf(listOf(0, 1), listOf(2)), segmentRows(listOf(10, 10, 10), 25))
    }

    @Test fun noOptionsMeansNoRows() {
        assertEquals(emptyList<List<Int>>(), segmentRows(emptyList(), 30))
    }

    @Test fun anOptionWiderThanTheSpaceCannotBeDrawn() {
        assertNull(segmentRows(listOf(10, 40), 30))
        assertTrue(segmentsFallBack(listOf(10, 40), 30))
    }

    @Test fun moreThanTwoRowsGiveWayToThePicker() {
        val widths = listOf(10, 10, 10, 10, 10, 10)
        assertFalse(segmentsFallBack(widths, 60))
        assertFalse(segmentsFallBack(widths, 30))
        assertTrue(segmentsFallBack(widths, 20))
    }

    @Test fun aMenuWithACurrentEntryReservesTheMarkerColumn() {
        assertTrue(listOf(MenuEntry.Item("a", {}, current = true)).hasCurrent())
        assertFalse(listOf(MenuEntry.Item("a", {}), MenuEntry.Separator).hasCurrent())
        assertFalse(emptyList<MenuEntry>().hasCurrent())
    }

    @Test fun labelStaysBesideTheControlOnlyWhenBothFit() {
        assertTrue(labelBeside(labelWidth = 100, controlWidth = 100, available = 208, gap = 8))
        assertFalse(labelBeside(labelWidth = 100, controlWidth = 100, available = 207, gap = 8))
    }

    @Test fun aCardGroupIsDrawnAsACardUnderTheDefaultLook() {
        assertEquals(GroupFrame.Card, groupFrame(GroupStyle.None, card = true))
    }

    @Test fun aPlainGroupHasNoFrameUnderTheDefaultLook() {
        assertEquals(GroupFrame.None, groupFrame(GroupStyle.None, card = false))
    }

    @Test fun theLookDecidesTheFrameOfAGroupWhenTheLookNamesOne() {
        assertEquals(GroupFrame.Lines, groupFrame(GroupStyle.Lines, card = false))
        assertEquals(GroupFrame.Lines, groupFrame(GroupStyle.Lines, card = true))
        assertEquals(GroupFrame.Card, groupFrame(GroupStyle.Cards, card = false))
        assertEquals(GroupFrame.Card, groupFrame(GroupStyle.Cards, card = true))
        assertEquals(GroupFrame.Outlined, groupFrame(GroupStyle.Outlined, card = false))
        assertEquals(GroupFrame.Outlined, groupFrame(GroupStyle.Outlined, card = true))
    }
}
