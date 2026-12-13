package dev.omalauncher.backup

import dev.omalauncher.upgrade.Versioned
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PreferenceJsonTest {
    @Test
    fun everyPreferenceTypeRoundTrips() {
        val values =
            mapOf<String, Any?>(
                "flag" to false,
                "count" to -3,
                "big" to Long.MAX_VALUE,
                "ratio" to 0.1f,
                "name" to "ünï \"quoted\"",
                "set" to setOf("z", "a"),
                "empty" to emptySet<String>(),
            )

        val decoded = PreferenceJson.decode(PreferenceJson.encode(values))

        assertEquals(values, decoded)
    }

    @Test
    fun theDocumentIsVersionedLikeEveryOtherSavedFile() {
        val text = String(PreferenceJson.encode(mapOf("count" to 1)), Charsets.UTF_8)
        val root = JSONObject(text)

        assertEquals(PreferenceJson.VERSION, root.getInt("v"))
        assertEquals(1, Versioned.read(text, PreferenceJson.VERSION).let { (it as JSONObject).getJSONObject("count").getInt("value") })
    }

    @Test
    fun aValueOfAnUnsupportedTypeIsRefused() {
        assertThrows(IllegalStateException::class.java) { PreferenceJson.encode(mapOf("bad" to 1.0)) }
    }
}
