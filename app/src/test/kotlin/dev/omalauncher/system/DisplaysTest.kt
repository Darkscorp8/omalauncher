package dev.omalauncher.system

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DisplaysTest {
    @Test fun mirrorOnlyAndPrivateDisplaysAreRejected() {
        val candidates =
            listOf(
                DisplayCandidate(Display.DEFAULT_DISPLAY, isValid = true, isPrivate = false, isOff = false, launchAllowed = true),
                DisplayCandidate(2, isValid = true, isPrivate = true, isOff = false, launchAllowed = true),
                DisplayCandidate(3, isValid = true, isPrivate = false, isOff = false, launchAllowed = false),
                DisplayCandidate(4, isValid = true, isPrivate = false, isOff = true, launchAllowed = true),
                DisplayCandidate(5, isValid = false, isPrivate = false, isOff = false, launchAllowed = true),
            )
        assertNull(selectExternalDisplayId(candidates))
    }

    @Test fun firstEligibleExternalDisplayIsSelected() {
        val candidates =
            listOf(
                DisplayCandidate(Display.DEFAULT_DISPLAY, isValid = true, isPrivate = false, isOff = false, launchAllowed = true),
                DisplayCandidate(2, isValid = true, isPrivate = false, isOff = false, launchAllowed = false),
                DisplayCandidate(3, isValid = true, isPrivate = false, isOff = false, launchAllowed = true),
                DisplayCandidate(4, isValid = true, isPrivate = false, isOff = false, launchAllowed = true),
            )
        assertEquals(3, selectExternalDisplayId(candidates))
    }

    @Test fun outputInfoComputesScaleAndFractionalScaleFromDensity() {
        val phone = outputInfoFromMetrics(0, "Phone", 1080, 2400, density = 2.625f, xdpi = 420f, refreshMilliHz = 120_000)
        assertEquals(2, phone.scale)
        assertEquals(315, phone.fractionalScale)
        assertEquals(120_000, phone.refreshMilliHz)
        assertEquals(0, phone.displayId)

        val hdmi = outputInfoFromMetrics(2, "HDMI-1", 1920, 1080, density = 1.5f, xdpi = 160f, refreshMilliHz = 60_000)
        assertEquals(1, hdmi.scale)
        assertEquals(180, hdmi.fractionalScale)
        assertEquals(60_000, hdmi.refreshMilliHz)
        assertEquals(2, hdmi.displayId)
        assertEquals("HDMI-1", hdmi.name)
    }
}
