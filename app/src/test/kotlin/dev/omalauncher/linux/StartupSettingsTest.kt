package dev.omalauncher.linux

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StartupSettingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val file get() = File(folder.root, "startup.json")

    @Test
    fun linuxStartsAtLaunchUnlessTheChoiceIsSaved() {
        assertFalse(StartupSettings(file).linuxOnDemand)
    }

    @Test
    fun theChoiceSurvivesANewSettingsObject() {
        StartupSettings(file).saveLinuxOnDemand(true)
        assertTrue(StartupSettings(file).linuxOnDemand)
        StartupSettings(file).saveLinuxOnDemand(false)
        assertFalse(StartupSettings(file).linuxOnDemand)
    }

    @Test
    fun theFileIsVersioned() {
        StartupSettings(file).saveLinuxOnDemand(true)
        val written = JSONObject(file.readText())
        assertEquals(1, written.getInt("v"))
        assertTrue(written.getJSONObject("data").getBoolean("linuxOnDemand"))
    }

    @Test
    fun anUnreadableFileMeansTheDefault() {
        file.writeText("{not json")
        assertFalse(StartupSettings(file).linuxOnDemand)
    }
}
