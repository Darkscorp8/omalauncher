package dev.omalauncher.voice

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineParaformerModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKittenModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

private const val THREADS = 4

internal class ModelRole(
    val name: String,
    val required: Boolean = true,
    val many: Boolean = false,
) {
    override fun toString(): String =
        when {
            many && required -> "$name (one or a list)"
            many -> "$name (optional, one or a list)"
            required -> name
            else -> "$name (optional)"
        }
}

internal class RoleFiles(
    private val dir: File,
    private val roles: Map<String, List<String>>,
) {
    operator fun get(role: String): String = roles[role].orEmpty().joinToString(",") { File(dir, it).path }
}

internal sealed interface SpeechModelKind {
    val wire: String
    val roles: List<ModelRole>

    companion object {
        val all: List<SpeechModelKind> = RecognizerKind.entries + VoiceKind.entries

        fun of(wire: String): SpeechModelKind? = all.firstOrNull { it.wire == wire }
    }
}

private fun required(vararg names: String) = names.map { ModelRole(it) }

internal enum class RecognizerKind(
    override val wire: String,
    override val roles: List<ModelRole>,
    private val modelType: String = "",
) : SpeechModelKind {
    TRANSDUCER("transducer", required("encoder", "decoder", "joiner", "tokens")),
    NEMO_TRANSDUCER("nemo_transducer", required("encoder", "decoder", "joiner", "tokens"), modelType = "nemo_transducer"),
    NEMO_CTC("nemo_ctc", required("model", "tokens")),
    PARAFORMER("paraformer", required("model", "tokens")),
    SENSE_VOICE("sense_voice", required("model", "tokens")),
    ;

    fun config(files: RoleFiles): OfflineRecognizerConfig {
        val model = OfflineModelConfig(tokens = files["tokens"], modelType = modelType, numThreads = THREADS)
        when (this) {
            TRANSDUCER, NEMO_TRANSDUCER -> model.transducer = OfflineTransducerModelConfig(encoder = files["encoder"], decoder = files["decoder"], joiner = files["joiner"])
            NEMO_CTC -> model.nemo = OfflineNemoEncDecCtcModelConfig(model = files["model"])
            PARAFORMER -> model.paraformer = OfflineParaformerModelConfig(model = files["model"])
            SENSE_VOICE -> model.senseVoice = OfflineSenseVoiceModelConfig(model = files["model"])
        }
        return OfflineRecognizerConfig(modelConfig = model)
    }
}

private val RULES = listOf(ModelRole("rule_fsts", required = false, many = true), ModelRole("rule_fars", required = false, many = true))

internal enum class VoiceKind(
    override val wire: String,
    roles: List<ModelRole>,
) : SpeechModelKind {
    VITS("vits", required("model", "tokens") + ModelRole("lexicon", required = false)),
    MATCHA("matcha", required("model", "vocoder", "tokens") + ModelRole("lexicon", many = true)),
    KOKORO("kokoro", required("model", "voices", "tokens") + ModelRole("lexicon", many = true)),
    KITTEN("kitten", required("model", "voices", "tokens") + ModelRole("lexicon", many = true)),
    SUPERTONIC("supertonic", required("duration_predictor", "text_encoder", "vector_estimator", "vocoder", "tts_json", "unicode_indexer", "voice_style")),
    ;

    override val roles: List<ModelRole> = roles + RULES

    fun config(files: RoleFiles): OfflineTtsConfig {
        val model = OfflineTtsModelConfig(numThreads = THREADS)
        when (this) {
            VITS -> model.vits = OfflineTtsVitsModelConfig(model = files["model"], lexicon = files["lexicon"], tokens = files["tokens"])
            MATCHA -> model.matcha = OfflineTtsMatchaModelConfig(acousticModel = files["model"], vocoder = files["vocoder"], lexicon = files["lexicon"], tokens = files["tokens"])
            KOKORO -> model.kokoro = OfflineTtsKokoroModelConfig(model = files["model"], voices = files["voices"], tokens = files["tokens"], lexicon = files["lexicon"])
            KITTEN -> model.kitten = OfflineTtsKittenModelConfig(model = files["model"], voices = files["voices"], tokens = files["tokens"], lexicon = files["lexicon"])
            SUPERTONIC ->
                model.supertonic =
                    OfflineTtsSupertonicModelConfig(
                        durationPredictor = files["duration_predictor"],
                        textEncoder = files["text_encoder"],
                        vectorEstimator = files["vector_estimator"],
                        vocoder = files["vocoder"],
                        ttsJson = files["tts_json"],
                        unicodeIndexer = files["unicode_indexer"],
                        voiceStyle = files["voice_style"],
                    )
        }
        return OfflineTtsConfig(model = model, ruleFsts = files["rule_fsts"], ruleFars = files["rule_fars"])
    }

    fun extra(language: String): Map<String, String>? = if (this == SUPERTONIC) mapOf("lang" to language) else null
}
