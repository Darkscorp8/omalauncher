package dev.omalauncher.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

class UiLookTest {
    @Test fun densityScalesSpaceAsItsThreeValues() {
        assertEquals(1f, UiLook(Style()).spaceScale, 0f)
        assertEquals(0.75f, UiLook(Style().with(Style.UI_DENSITY, "compact")).spaceScale, 0f)
        assertEquals(1.25f, UiLook(Style().with(Style.UI_DENSITY, "roomy")).spaceScale, 0f)
    }

    @Test fun textScaleScalesTextSizes() {
        assertEquals(14f, UiLook(Style()).textSize(14.sp).value, 0f)
        assertEquals(14f * 1.3f, UiLook(Style().with(Style.UI_TEXT_SCALE, 1.3)).textSize(14.sp).value, 0.001f)
    }

    @Test fun lowerCaseLowersLabelsOnly() {
        assertEquals("Edit Tile", UiLook(Style()).label("Edit Tile"))
        assertEquals("edit tile", UiLook(Style().with(Style.UI_CASE, "lower")).label("Edit Tile"))
    }

    @Test fun verbatimLabelKeepsDataAsItIsUnderLower() {
        val lower = UiLook(Style().with(Style.UI_CASE, "lower"))
        assertEquals("Edit Tile", lower.label("Edit Tile", verbatim = true))
        assertEquals("/home/Me/Notes.md", lower.label("/home/Me/Notes.md", verbatim = true))
        assertEquals("edit tile", lower.label("Edit Tile", verbatim = false))
        assertEquals("Edit Tile", UiLook(Style()).label("Edit Tile", verbatim = true))
    }

    @Test fun chipsDialogsAndSheetsDefaultToTodaysLook() {
        val look = UiLook(Style())
        assertEquals(14f, look.chipCorners.value, 0f)
        assertEquals(24f, look.dialogCorners.value, 0f)
        assertEquals(0.5f, look.menuDim, 0f)
    }

    @Test fun aDialogIsFilledWithTheSurfaceUnlessItsSettingSaysOtherwise() {
        assertEquals(Palette.surface, UiLook(Style()).dialogBackground)
        assertEquals(Color(0xFF112233), UiLook(Style().with(Style.DIALOGS_BACKGROUND, "#112233")).dialogBackground)
    }
}
