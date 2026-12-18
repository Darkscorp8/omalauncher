package dev.omalauncher.ui.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DrawerGestureTest {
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
}
