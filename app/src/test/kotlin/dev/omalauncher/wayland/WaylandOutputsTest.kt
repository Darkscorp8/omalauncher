package dev.omalauncher.wayland

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WaylandOutputsTest {
    private val windows =
        object : WindowManagerHooks {
            override fun toplevelCreated(toplevel: XdgToplevel) = Unit

            override fun toplevelDestroyed(toplevel: XdgToplevel) = Unit

            override fun cursorChanged(cursor: GuestCursor) = Unit
        }

    @Test fun fractionalScaleManagerIsAdvertised() {
        val server = WaylandServer("unused", windows)
        assertTrue(server.globals.any { it.iface == "wp_fractional_scale_manager_v1" && it.enabled() })
    }

    @Test fun syncOutputsAddsUpdatesAndRemovesSecondaryDisplays() {
        val server = WaylandServer("unused", windows)
        val phone = OutputInfo(1080, 2400, 3, 68, 151, 120_000, displayId = 0, name = "Phone", fractionalScale = 360)
        val hdmi = OutputInfo(1920, 1080, 1, 520, 290, 60_000, displayId = 2, name = "HDMI", fractionalScale = 180)

        server.syncOutputs(listOf(phone, hdmi))
        val globals = server.outputGlobals()
        assertEquals(2, globals.size)
        assertNotEquals(globals[0].first, globals[1].first)
        assertEquals(phone, server.outputFor(0))
        assertEquals(hdmi, server.outputFor(2))

        val hdmiUpdated = hdmi.copy(refreshMilliHz = 75_000, scale = 2, fractionalScale = 240)
        server.syncOutputs(listOf(phone, hdmiUpdated))
        assertEquals(2, server.outputGlobals().size)
        assertEquals(hdmiUpdated, server.outputFor(2))

        server.syncOutputs(listOf(phone))
        assertEquals(1, server.outputGlobals().size)
        assertEquals(phone, server.outputFor(2))
    }
}
