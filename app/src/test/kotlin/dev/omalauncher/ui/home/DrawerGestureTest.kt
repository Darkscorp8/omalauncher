package dev.omalauncher.ui.home

import dev.omalauncher.search.InputModeKind
import dev.omalauncher.search.PromptTarget
import dev.omalauncher.theme.LauncherStyle
import dev.omalauncher.theme.Style
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import androidx.compose.ui.text.input.TextFieldValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DrawerGestureTest {
    @Test
    fun choosingATargetKeepsTheDraftAndClosingGoesBackToSearch() {
        val previous = LauncherStyle.style
        try {
            LauncherStyle.style = previous.with(Style.SEARCH_INPUT_MODE, Style.INPUT_MODE_WEB)
            val state = LauncherState()
            assertEquals(PromptTarget.Drawer, state.promptTarget)
            state.prompt = TextFieldValue("Москва", TextRange(2))
            assertTrue(state.showsDrawerResults)
            assertEquals("Москва", state.panelQuery)
            for (target in InputModeKind.entries + PromptTarget.Background) {
                state.targetOverride = target
                assertEquals(target, state.promptTarget)
                assertFalse(state.showsDrawerResults)
                assertEquals("", state.panelQuery)
                assertEquals("Москва", state.query)
                assertEquals(TextRange(2), state.prompt.selection)
            }
            state.targetOverride = InputModeKind.TERMINAL
            state.resetPrompt()
            assertEquals(PromptTarget.Drawer, state.promptTarget)
            assertEquals("", state.query)
            assertEquals(TextFieldValue(), state.prompt)
        } finally {
            LauncherStyle.style = previous
        }
    }

    @Test
    fun theWordBeingTypedStaysMarkedForTheKeyboardUntilTheTextIsReplaced() {
        val state = LauncherState()
        val typing = TextFieldValue("пог", TextRange(3), composition = TextRange(0, 3))
        state.prompt = typing
        assertEquals("пог", state.query)
        assertEquals(typing, state.prompt)
        state.query = "погода"
        assertEquals(TextFieldValue("погода", TextRange(6)), state.prompt)
    }

    @Test
    fun fastReleaseSettlesAfterApplyingTheFinalDrag() =
        runTest {
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val state = LauncherState()
                state.dragBy(0.08f)
                state.dragBy(0.18f)
                state.settle(-400f)
                advanceUntilIdle()
                assertEquals(1f, state.drawer.value, 0f)
                state.dragBy(-0.5f)
                state.settle(900f)
                advanceUntilIdle()
                assertEquals(0f, state.drawer.value, 0f)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun zeroVelocityKeepsTheLastDragDirectionAfterSlop() {
        assertTrue(shouldOpenDrawer(0.13f, 0f, true))
        assertFalse(shouldOpenDrawer(0.13f, 0f, false))
        assertFalse(shouldOpenDrawer(0.03f, 0f, true))
    }

    @Test
    fun aSwipeRunsItsActionWhenItGoesFarEnoughOrIsFlung() {
        assertTrue(swipeCompletes(-0.15f, 0f))
        assertFalse(swipeCompletes(-0.05f, 0f))
        assertTrue(swipeCompletes(-0.05f, -1200f))
        assertFalse(swipeCompletes(-0.05f, 1200f))
        assertTrue(swipeCompletes(0.2f, 300f))
        assertFalse(swipeCompletes(0f, -2000f))
    }

    @Test
    fun onlyAPanelOrTheDrawerWordIsDraggedOpen() {
        assertTrue(GestureAction.of("drawer.owl").opensDrawer)
        assertTrue(GestureAction.of("launcher:drawer").opensDrawer)
        assertFalse(GestureAction.of("lock").opensDrawer)
        assertFalse(GestureAction.of("none").opensDrawer)
    }
}
