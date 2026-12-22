package dev.omalauncher.system

import org.junit.Assert.assertEquals
import org.junit.Test

class SystemBubblesTest {
    private fun support(
        sdk: Int = 37,
        notifications: Boolean = true,
        enabled: Boolean = true,
        all: Boolean = true,
    ) = systemBubbleSupport(sdk, notifications, { enabled }, { all })

    @Test
    fun theFirstThingInTheWayIsTheReasonShown() {
        assertEquals(SystemBubbleSupport.READY, support())
        assertEquals(SystemBubbleSupport.UNSUPPORTED, support(sdk = 30, notifications = false))
        assertEquals(SystemBubbleSupport.NO_NOTIFICATIONS, support(notifications = false, all = false))
        assertEquals(SystemBubbleSupport.NOT_ALLOWED, support(enabled = false))
        assertEquals(SystemBubbleSupport.NOT_ALLOWED, support(all = false))
    }
}
