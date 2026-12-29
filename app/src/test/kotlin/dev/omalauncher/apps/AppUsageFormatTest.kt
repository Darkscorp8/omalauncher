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
    fun typedScoresUseTheSameVersionedDocumentWithoutIntermediateMaps() {
        val scores = linkedMapOf(
            "com.example.mail/.Main" to (2.5 to 1700000000000L),
            "quotes\" slash/ backslash\\ newline\n unicode猫" to (1e-100 to Long.MIN_VALUE),
            "negative" to (-0.0 to Long.MAX_VALUE),
            "nonfinite-old-data" to (Double.NaN to 0L),
            "infinite-old-data" to (Double.POSITIVE_INFINITY to 1L),
        )
        val expected = scores.mapValues { (_, value) -> "${value.first},${value.second}" }
        val legacy = AppUsageFormat.encode(expected)
        val direct = AppUsageFormat.encodeScores(scores)
        assertEquals(AppUsageFormat.load(mapOf(AppUsageFormat.KEY to legacy)).scores, AppUsageFormat.load(mapOf(AppUsageFormat.KEY to direct)).scores)
        scores.remove("negative")
        assertEquals(scores.mapValues { (_, value) -> "${value.first},${value.second}" },
            AppUsageFormat.load(mapOf(AppUsageFormat.KEY to AppUsageFormat.encodeScores(scores))).scores)
        scores.clear()
        assertEquals(emptyMap<String, String>(), AppUsageFormat.load(mapOf(AppUsageFormat.KEY to AppUsageFormat.encodeScores(scores))).scores)
    }

    @Test
    fun noUsageIsNothingToMigrate() {
        val loaded = AppUsageFormat.load(emptyMap())
        assertTrue(loaded.scores.isEmpty())
        assertTrue(loaded.removed.isEmpty())
        assertNull(loaded.document)
    }
}
