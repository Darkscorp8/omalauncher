package dev.omalauncher.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dev.omalauncher.R
import dev.omalauncher.voice.ModelFiles.Part
import java.io.File
import java.util.Locale

internal object ParakeetModel {
    private const val HF = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/ed5d745623472f97cfc2e6c2916ee248798fc5a8"
    const val MODEL = "parakeet-tdt-0.6b-v3-int8"
    const val VAD = "silero_vad.onnx"

    private val PARTS =
        listOf(
            Part("$MODEL/encoder.int8.onnx", "$HF/encoder.int8.onnx", 652_282_294, "1afbe69c1ffdabee94755f42e4daf1d93549131a3da11356bda84fcef0f2c479"),
            Part("$MODEL/decoder.int8.onnx", "$HF/decoder.int8.onnx", 11_845_274, "0222a86147299d4dee90edf95b6d13827edb42ad8b7c9cf0b2582f030937c0b5"),
            Part("$MODEL/joiner.int8.onnx", "$HF/joiner.int8.onnx", 6_355_277, "cbd02f3696e9944970111fb439d9c3fd365a80374565f13f2b9c7007d253fc98"),
            Part("$MODEL/tokens.txt", "$HF/tokens.txt", 93_939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
            SpeechModels.VAD_PART,
        )

    val files = ModelFiles("parakeet", "Parakeet", "speech", PARTS, pref = "parakeet")

    /** Parakeet TDT 0.6B v3's languages; it tells them apart itself. */
    private val LANGUAGES = setOf("bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it", "lv", "lt", "mt", "pl", "pt", "ro", "sk", "sl", "es", "sv", "ru", "uk")

    val model =
        RecognizerModel(
            id = "parakeet",
            label = { it.getString(R.string.voice_recognition_parakeet) },
            about = { it.getString(R.string.voice_parakeet_about, files.size(it, files.size)) },
            delete = { it.getString(R.string.voice_parakeet_delete, files.size(it, files.size)) },
            languages = LANGUAGES,
            multilingual = true,
            files = files,
            engine = Recognizer { baseDir ->
                val dir = File(baseDir, MODEL)
                OfflineRecognizerConfig(
                    modelConfig =
                        OfflineModelConfig(
                            transducer = OfflineTransducerModelConfig(encoder = "$dir/encoder.int8.onnx", decoder = "$dir/decoder.int8.onnx", joiner = "$dir/joiner.int8.onnx"),
                            tokens = "$dir/tokens.txt",
                            modelType = "nemo_transducer",
                            numThreads = 4,
                        ),
                )
            },
        )

    fun speaks(locale: Locale) = model.speaks(locale)

    fun dir(context: Context) = model.dir(context)

    fun used(
        context: Context,
        locale: Locale,
    ) = model.used(context, locale)
}
