package dev.omalauncher.linux

import org.junit.Assert.assertEquals
import org.junit.Test

class ProcShimActivityTest {
    private val events = mutableListOf<Boolean>()
    private val activity = ProcShimActivity { events.add(it) }

    @Test
    fun visibleLauncherDoesNotWakeStoppedLinux() {
        activity.screenStarted()
        activity.screenStopped()
        activity.screenStarted()
        assertEquals(emptyList<Boolean>(), events)
        activity.linuxChanged(true)
        activity.linuxChanged(false)
        activity.screenStopped()
        activity.screenStarted()
        activity.linuxChanged(true)
        assertEquals(listOf(true, false, true), events)
    }

    @Test
    fun onlyLastScreenStopsUpdates() {
        activity.linuxChanged(true)
        activity.screenStarted()
        activity.screenStarted()
        activity.screenStopped()
        assertEquals(listOf(true), events)
        activity.screenStopped()
        activity.screenStopped()
        activity.screenStarted()
        assertEquals(listOf(true, false, true), events)
    }

    @Test
    fun backgroundStartDoesNotWakeUntilScreenReturns() {
        activity.linuxChanged(true)
        activity.linuxChanged(true)
        assertEquals(emptyList<Boolean>(), events)
        activity.screenStarted()
        activity.linuxChanged(false)
        activity.linuxChanged(false)
        activity.screenStopped()
        assertEquals(listOf(true, false), events)
    }
}
