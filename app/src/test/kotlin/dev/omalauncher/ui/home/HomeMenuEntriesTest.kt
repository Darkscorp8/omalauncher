package dev.omalauncher.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMenuEntriesTest {
    private val alwaysShown =
        listOf(
            HomeMenuEntry.Settings,
            HomeMenuEntry.Widget,
            HomeMenuEntry.App,
            HomeMenuEntry.Panel,
            HomeMenuEntry.Wallpaper,
            HomeMenuEntry.Look,
            HomeMenuEntry.Workspaces,
            HomeMenuEntry.Widgets,
            HomeMenuEntry.Lock,
            HomeMenuEntry.Themes,
        )

    @Test fun everyEntryOfTheMenuBeforeIsShownWhateverTheUndoHistory() {
        for (canUndo in listOf(false, true)) {
            for (canRedo in listOf(false, true)) {
                val shown = homeMenuEntries(canUndo, canRedo)
                assertTrue(alwaysShown.all { it in shown })
            }
        }
    }

    @Test fun undoAndRedoAreShownOnlyWhenPossible() {
        assertFalse(HomeMenuEntry.Undo in homeMenuEntries(canUndo = false, canRedo = false))
        assertFalse(HomeMenuEntry.Redo in homeMenuEntries(canUndo = false, canRedo = false))
        assertTrue(HomeMenuEntry.Undo in homeMenuEntries(canUndo = true, canRedo = false))
        assertFalse(HomeMenuEntry.Redo in homeMenuEntries(canUndo = true, canRedo = false))
        assertFalse(HomeMenuEntry.Undo in homeMenuEntries(canUndo = false, canRedo = true))
        assertTrue(HomeMenuEntry.Redo in homeMenuEntries(canUndo = false, canRedo = true))
    }

    @Test fun theLookStripAndItsCustomizeRowAreAlwaysShown() {
        val shown = homeMenuEntries(canUndo = false, canRedo = false)
        assertTrue(HomeMenuEntry.Looks in shown)
        assertTrue(HomeMenuEntry.Customize in shown)
    }

    @Test fun theOrderKeepsUndoRedoBeforeSettings() {
        assertEquals(
            listOf(HomeMenuEntry.Undo, HomeMenuEntry.Redo, HomeMenuEntry.Settings),
            homeMenuEntries(canUndo = true, canRedo = true).take(3),
        )
    }
}
