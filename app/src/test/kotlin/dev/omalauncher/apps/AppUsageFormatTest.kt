package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUsageFormatTest {
    private val earlier =
        mapOf(
            "com.example.mail/.Main" to "2.5,1700000000000",
            "com.example.notes/.Edit@3" to "1.0,1600000000000",
        )

    @Test
    fun perAppPreferencesFromAnEarlierBuildMoveIntoOneDocument() {
        val loaded = AppUsageFormat.load(earlier)
        assertEquals(earlier, loaded.scores)
        assertEquals(earlier.keys, loaded.removed)
        val document = loaded.document!!
        assertEquals(earlier, AppUsageFormat.load(mapOf(AppUsageFormat.KEY to document)).scores)
    }

    @Test
    fun aMigratedDocumentIsReadAsItIs() {
        val loaded = AppUsageFormat.load(mapOf(AppUsageFormat.KEY to AppUsageFormat.encode(earlier)))
        assertEquals(earlier, loaded.scores)
        assertTrue(loaded.removed.isEmpty())
        assertNull(loaded.document)
    }

    @Test
    fun aDamagedDocumentIsNotReadAsOldData() {
        val loaded = AppUsageFormat.load(mapOf(AppUsageFormat.KEY to "{not json"))
        assertTrue(loaded.scores.isEmpty())
        assertNull(loaded.document)
    }

    @Test
    fun noUsageIsNothingToMigrate() {
        val loaded = AppUsageFormat.load(emptyMap())
        assertTrue(loaded.scores.isEmpty())
        assertTrue(loaded.removed.isEmpty())
        assertNull(loaded.document)
    }
}
