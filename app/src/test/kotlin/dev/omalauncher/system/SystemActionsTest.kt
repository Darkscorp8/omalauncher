package dev.omalauncher.system

import android.accessibilityservice.AccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SystemActionsTest {
    @Test fun theServiceIsUnsupportedInABuildWithoutItAndDisabledUntilConnected() {
        assertEquals(CapabilityFact(CapabilityState.UNSUPPORTED, CapabilityReason.BUILD), screenLockFact(declared = false, on = true))
        assertEquals(CapabilityFact(CapabilityState.DISABLED, CapabilityReason.OFF), screenLockFact(declared = true, on = false))
        assertEquals(CapabilityFact.AVAILABLE, screenLockFact(declared = true, on = true))
    }

    @Test fun eachWordNamesItsGlobalAction() {
        assertEquals(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, SystemAction.named("shade")?.globalAction)
        assertEquals(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, SystemAction.named("quick-settings")?.globalAction)
        assertEquals(AccessibilityService.GLOBAL_ACTION_RECENTS, SystemAction.named("recents")?.globalAction)
        assertEquals(AccessibilityService.GLOBAL_ACTION_POWER_DIALOG, SystemAction.named("power")?.globalAction)
    }

    @Test fun onlyTheExactWordsAreSystemActions() {
        assertNull(SystemAction.named("lock"))
        assertNull(SystemAction.named("Shade"))
        assertNull(SystemAction.named("shade.owl"))
    }
}
