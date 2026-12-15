package dev.omalauncher.dbus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LinuxNotificationsStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun persistsEnabledAndMutedAppsAcrossReload() {
        val file = temp.newFile("linux-notifications.json")
        file.delete()
        val store = LinuxNotificationsStore(file)
        assertTrue(store.enabled)
        assertTrue(store.mutedApps.isEmpty())

        store.setEnabled(false)
        store.mute("chromium")
        store.mute("Discord")
        assertTrue(store.isMuted("Chromium", "chromium"))
        assertTrue(store.isMuted("discord", null))
        assertFalse(store.isMuted("foot", "foot"))

        val reloaded = LinuxNotificationsStore(file)
        assertFalse(reloaded.enabled)
        assertEquals(listOf("chromium", "Discord"), reloaded.mutedApps)

        reloaded.unmute("CHROMIUM")
        assertEquals(listOf("Discord"), reloaded.mutedApps)
        assertFalse(reloaded.isMuted("Chromium", "chromium"))
    }
}
