package dev.omalauncher.voice

import dev.omalauncher.R
import dev.omalauncher.voice.ModelFiles.Part
import java.io.File

internal object SupertonicModel {
    private const val HF = "https://huggingface.co/csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11/resolve/cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4"
    private const val MODEL = "supertonic-3-tts-int8"

    private val PARTS =
        listOf(
            Part("$MODEL/duration_predictor.int8.onnx", "$HF/duration_predictor.int8.onnx", 3_700_147, "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db"),
            Part("$MODEL/text_encoder.int8.onnx", "$HF/text_encoder.int8.onnx", 36_416_150, "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff"),
            Part("$MODEL/vector_estimator.int8.onnx", "$HF/vector_estimator.int8.onnx", 78_400_833, "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd"),
            Part("$MODEL/vocoder.int8.onnx", "$HF/vocoder.int8.onnx", 25_991_073, "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152"),
            Part("$MODEL/tts.json", "$HF/tts.json", 8_253, "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09"),
            Part("$MODEL/unicode_indexer.bin", "$HF/unicode_indexer.bin", 262_144, "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30"),
            Part("$MODEL/voice.bin", "$HF/voice.bin", 517_168, "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8"),
        )

    private val ROLES =
        mapOf(
            "duration_predictor" to listOf("duration_predictor.int8.onnx"),
            "text_encoder" to listOf("text_encoder.int8.onnx"),
            "vector_estimator" to listOf("vector_estimator.int8.onnx"),
            "vocoder" to listOf("vocoder.int8.onnx"),
            "tts_json" to listOf("tts.json"),
            "unicode_indexer" to listOf("unicode_indexer.bin"),
            "voice_style" to listOf("voice.bin"),
        )

    val files = ModelFiles("supertonic", "Supertonic", "tts", PARTS, pref = "supertonic")

    private val LANGUAGES = setOf("en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et", "fi", "fr", "hi", "hr", "hu", "id", "it", "lt", "lv", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi")

    /** Its voices: female 1-5, then male 1-5 (sherpa-onnx merges F1..F5, M1..M5 in name order). */
    private const val VOICES = 10
    private const val FEMALE = 5

    val model =
        VoiceModel(
            id = "supertonic",
            label = { it.getString(R.string.voice_reading_supertonic) },
            about = { it.getString(R.string.voice_supertonic_about, files.size(it, files.size)) },
            delete = { it.getString(R.string.voice_supertonic_delete, files.size(it, files.size)) },
            languages = LANGUAGES,
            multilingual = true,
            files = files,
            engine =
                Reader(
                    speakers = VOICES,
                    speakerName = { resources, speaker ->
                        if (speaker < FEMALE) resources.getString(R.string.voice_female, speaker + 1) else resources.getString(R.string.voice_male, speaker - FEMALE + 1)
                    },
                    config = { VoiceKind.SUPERTONIC.config(RoleFiles(File(it, MODEL), ROLES)) },
                    extra = VoiceKind.SUPERTONIC::extra,
                ),
        )
}
