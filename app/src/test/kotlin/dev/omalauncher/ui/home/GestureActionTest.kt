package dev.omalauncher.ui.home

import dev.omalauncher.actions.LauncherWord
import dev.omalauncher.system.SystemAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureActionTest {
    @Test fun theSavedWordsReadBackAsTheyWereWritten() {
        for (text in listOf("none", "lock", "launcher:drawer", "launcher:store:apps", "launcher:page:3", "shade", "quick-settings", "recents", "power", "my-panel.owl")) {
            assertEquals(text, GestureAction.of(text).text())
        }
    }

    @Test fun aQuickViewNamesAWidgetFileAndNeedsNoService() {
        assertEquals(GestureAction.QuickView("weather.owl"), GestureAction.of("quick:weather.owl"))
        assertEquals("quick:weather.owl", GestureAction.of("quick:weather.owl").text())
        assertFalse(GestureAction.of("quick:weather.owl").needsService)
        assertEquals(GestureAction.None, GestureAction.of("quick:"))
    }

    @Test fun aLauncherWordThisBuildDoesNotKnowDoesNothing() {
        assertEquals(GestureAction.None, GestureAction.of("launcher:nope"))
        assertEquals(GestureAction.None, GestureAction.of("launcher:page:x"))
    }

    @Test fun aNameThatIsNoActionIsAPanel() {
        assertEquals(GestureAction.Panel("shade.owl"), GestureAction.of("shade.owl"))
        assertEquals(GestureAction.Device(SystemAction.SHADE), GestureAction.of("shade"))
    }

    @Test fun lockIsTheLockWordAndNeedsTheService() {
        assertEquals(GestureAction.Launcher(LauncherWord.Lock), GestureAction.of("lock"))
        assertEquals(GestureAction.Launcher(LauncherWord.Lock), GestureAction.of("launcher:lock"))
        assertTrue(GestureAction.of("lock").needsService)
    }

    @Test fun onlyLockAndTheSystemActionsNeedTheService() {
        for (text in listOf("shade", "quick-settings", "recents", "power")) assertTrue(text, GestureAction.of(text).needsService)
        for (text in listOf("launcher:drawer", "my.owl", "none")) assertFalse(text, GestureAction.of(text).needsService)
    }

    @Test fun theWordsAreTheOnesWidgetsUse() {
        assertEquals(LauncherWord.Style, LauncherWord.of("themes"))
        assertEquals(LauncherWord.AppStore, LauncherWord.of("store:apps"))
        assertEquals(LauncherWord.Page(3), LauncherWord.of("page:3"))
        assertNull(LauncherWord.of("page:x"))
        assertNull(LauncherWord.of("nope"))
    }
}
