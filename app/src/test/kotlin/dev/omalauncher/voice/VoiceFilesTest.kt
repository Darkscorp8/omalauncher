package dev.omalauncher.voice

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class VoiceFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val earlierSettings = "{\"agent\":\"claude\",\"approveAll\":true,\"typing\":false,\"rate\":1.25,\"sendAfter\":1500}"
    private val earlierTranscript = "[{\"who\":\"you\",\"text\":\"hi\"},{\"who\":\"claude\",\"text\":\"hello\"}]"
    private val earlierSession = "{\"id\":\"s-1\",\"at\":1700000000000,\"busy\":false}"

    @Test
    fun aSettingsFileFromAnEarlierBuildReadsAsItWas() {
        val file = File(tmp.root, "settings.json").apply { writeText(earlierSettings) }
        val settings = VoiceFiles.readFile(file) as JSONObject
        assertEquals("claude", settings.getString("agent"))
        assertTrue(settings.getBoolean("approveAll"))
        assertEquals(1.25, settings.getDouble("rate"), 0.0)
        assertEquals(1500L, settings.getLong("sendAfter"))
    }

    @Test
    fun aTranscriptAndASessionFromAnEarlierBuildRead() {
        val lines = VoiceFiles.decode(earlierTranscript) as JSONArray
        assertEquals("hello", lines.getJSONObject(1).getString("text"))
        val session = VoiceFiles.decode(earlierSession) as JSONObject
        assertEquals("s-1", session.getString("id"))
    }

    @Test
    fun aNewFileCarriesTheVersionAndReadsBack() {
        val text = VoiceFiles.encode(JSONObject().put("agent", "claude"))
        assertEquals(VoiceFiles.VERSION, JSONObject(text).getInt("v"))
        assertEquals("claude", (VoiceFiles.decode(text) as JSONObject).getString("agent"))
        val transcript = VoiceFiles.encode(JSONArray().put(JSONObject().put("who", "you")))
        assertEquals("you", ((VoiceFiles.decode(transcript) as JSONArray).getJSONObject(0)).getString("who"))
    }

    @Test
    fun aDamagedFileIsAbsent() {
        assertNull(VoiceFiles.decode("{not json"))
        assertNull(VoiceFiles.readFile(File(tmp.root, "missing.json")))
    }
}
