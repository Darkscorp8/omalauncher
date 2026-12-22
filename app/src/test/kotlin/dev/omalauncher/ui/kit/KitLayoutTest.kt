package dev.omalauncher.ui.kit

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.omalauncher.theme.ButtonStyle
import dev.omalauncher.theme.GroupStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KitLayoutTest {
    @Test fun pairedTilesRequireRoomForTheWidestTranslatedLabelAndBothInsets() {
        assertTrue(tilesFit(width = 300, gap = 12, inset = 12, widestLabel = 120))
        assertFalse(tilesFit(width = 299, gap = 12, inset = 12, widestLabel = 120))
        assertFalse(tilesFit(width = 300, gap = 12, inset = 12, widestLabel = 156))
    }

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

    @Test fun aProgressFillStaysOnItsTrack() {
        assertEquals(0f, progressFill(-0.2f), 0f)
        assertEquals(0.4f, progressFill(0.4f), 0f)
        assertEquals(1f, progressFill(1.5f), 0f)
    }

    @Test fun rowsKeepATouchTargetEvenWithoutACard() {
        assertEquals(48.dp, ROW_TOUCH)
    }

    @Test fun longMenusLeaveSpaceAroundTheListEvenInLandscape() {
        assertEquals(480.dp, menuMaxHeight(1200.dp))
        assertEquals(198.4f, menuMaxHeight(320.dp).value, 0.01f)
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

    @Test fun aLabelRowInAParentWithoutAWidthLimitTakesItsOwnWidth() {
        assertEquals(208, labelRowWidth(Constraints(), natural = 208))
        assertEquals(320, labelRowWidth(Constraints(minWidth = 320), natural = 208))
        assertEquals(400, labelRowWidth(Constraints(maxWidth = 400), natural = 208))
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

    @Test fun aCardGroupGivesItsRowsTheCardsPaddingOnlyWhenItsFrameTakesIt() {
        assertTrue(rowsTakeCardPadding(card = true, frame = GroupFrame.Card))
        assertTrue(rowsTakeCardPadding(card = true, frame = GroupFrame.Outlined))
        assertFalse(rowsTakeCardPadding(card = true, frame = GroupFrame.Lines))
        assertFalse(rowsTakeCardPadding(card = false, frame = GroupFrame.Card))
        assertFalse(rowsTakeCardPadding(card = false, frame = GroupFrame.None))
    }

    @Test fun dialogButtonsAreSeparatedOnlyWhenTheStyleFramesThem() {
        assertEquals(0.dp, dialogButtonGap(ButtonStyle.Bracket))
        assertEquals(0.dp, dialogButtonGap(ButtonStyle.Text))
        assertEquals(8.dp, dialogButtonGap(ButtonStyle.Outline))
        assertEquals(8.dp, dialogButtonGap(ButtonStyle.Filled))
        assertEquals(8.dp, dialogButtonGap(ButtonStyle.Tonal))
    }
}
