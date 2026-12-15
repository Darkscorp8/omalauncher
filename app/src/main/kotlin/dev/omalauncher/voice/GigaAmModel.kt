package dev.omalauncher.voice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import dev.omalauncher.R
import dev.omalauncher.voice.ModelFiles.Part
import java.io.File

internal object GigaAmModel {
    private const val HF = "https://huggingface.co/csukuangfj/sherpa-onnx-nemo-transducer-giga-am-v2-russian-2025-04-19/resolve/main"
    const val MODEL = "giga-am-v2-russian"

    private val PARTS =
        listOf(
            Part("$MODEL/encoder.int8.onnx", "$HF/encoder.int8.onnx", 236_314_144, "b51efc61e3c0037ad1cb804079975468de3d175324fe8323aef5be4f5c6a38a1"),
            Part("$MODEL/decoder.onnx", "$HF/decoder.onnx", 3_331_651, "208e24cc150fb0ebca3fab169502796daa12e0255dcf7b4acf65015c436e9f76"),
            Part("$MODEL/joiner.onnx", "$HF/joiner.onnx", 1_440_448, "4b02eced18e033fc5173e6c47b6ab166b5efea8d35c3f33a6755ff0d622fb5b0"),
            Part("$MODEL/tokens.txt", "$HF/tokens.txt", 196, "17cc514451bcceac9c280068c71502f8448f99e9fb1456b8d0761651fd0392f2"),
            SpeechModels.VAD_PART,
        )

    val files = ModelFiles("gigaam", "speech", PARTS, pref = "gigaam")

    val model =
        SpeechModel(
            id = "gigaam",
            labelRes = R.string.voice_recognition_gigaam,
            aboutRes = R.string.voice_gigaam_about,
            deleteRes = R.string.voice_gigaam_delete,
            licenceRes = R.string.voice_gigaam_licence,
            languages = setOf("ru"),
            multilingual = false,
            files = files,
            config = { baseDir ->
                val dir = File(baseDir, MODEL)
                OfflineRecognizerConfig(
                    modelConfig =
                        OfflineModelConfig(
                            transducer = OfflineTransducerModelConfig(encoder = "$dir/encoder.int8.onnx", decoder = "$dir/decoder.onnx", joiner = "$dir/joiner.onnx"),
                            tokens = "$dir/tokens.txt",
                            modelType = "nemo_transducer",
                            numThreads = 4,
                        ),
                )
            },
        )
}
