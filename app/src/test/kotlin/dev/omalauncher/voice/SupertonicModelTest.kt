package dev.omalauncher.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class SupertonicModelTest {
    @Test
    fun speaksEveryLauncherLanguageButChinese() {
        // "in" is how Android still names Indonesian.
        for (language in listOf("en", "de", "es", "fr", "in", "id", "it", "ja", "pt", "ru", "tr", "uk", "vi")) assertTrue(language, SupertonicModel.model.speaks(Locale(language)))
        assertFalse(SupertonicModel.model.speaks(Locale("zh")))
        assertEquals("id", SpeechModelChoice.normalizeLanguage("in"))
    }

    @Test
    fun aVoiceIsSavedBesideTheEnginesVoiceNames() {
        val model = SupertonicModel.model
        assertEquals(10, model.engine.speakers)
        assertEquals("supertonic:3", model.voiceName(3))
        for (sid in 0 until model.engine.speakers) assertEquals(sid, model.speaker(model.voiceName(sid)))
        assertNull(model.speaker("de-de-x-deb-local"))
        assertNull(model.speaker(null))
        assertNull(model.speaker("supertonic:10"))
        assertNull(model.speaker("supertonic:x"))
    }

    @Test
    fun itIsLoadedFromItsOwnFolder() {
        val config = SupertonicModel.model.engine.config(File("/tts")).model.supertonic
        assertEquals(File("/tts/supertonic-3-tts-int8/vocoder.int8.onnx").path, config.vocoder)
        assertEquals(File("/tts/supertonic-3-tts-int8/voice.bin").path, config.voiceStyle)
        assertEquals(mapOf("lang" to "ru"), SupertonicModel.model.engine.extra("ru"))
    }

    @Test
    fun downloadIsTheSevenFiles() {
        assertEquals(145_295_768L, SupertonicModel.files.size)
    }
}
