package dev.omalauncher.wayland

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WaylandGlobalsTest {
    private val windows =
        object : WindowManagerHooks {
            override fun toplevelCreated(toplevel: XdgToplevel) = Unit

            override fun toplevelDestroyed(toplevel: XdgToplevel) = Unit

            override fun cursorChanged(cursor: GuestCursor) = Unit
        }

    private val primaryIface = "zwp_primary_selection_device_manager_v1"

    @Test fun thePrimarySelectionIsAdvertisedOnlyWhileTheSettingAllowsIt() {
        var allowed = false
        val server = WaylandServer("unused", windows) { allowed }
        val primary = server.globals.single { it.iface == primaryIface }
        assertFalse(primary.enabled())
        allowed = true
        assertTrue(primary.enabled())
    }

    @Test fun theOtherGlobalsAreAlwaysAdvertised() {
        val server = WaylandServer("unused", windows)
        assertTrue(server.globals.filter { it.iface != primaryIface }.all { it.enabled() })
    }
}
