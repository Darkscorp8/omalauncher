package dev.omalauncher.voice

import android.content.Context
import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import java.io.File
import java.util.Locale

internal sealed interface SpeechEngine

internal class Recognizer(
    val config: (File) -> OfflineRecognizerConfig,
) : SpeechEngine

internal class Reader(
    val speakers: Int,
    val speakerName: (Resources, Int) -> String,
    val config: (File) -> OfflineTtsConfig,
    val extra: (String) -> Map<String, String>? = { null },
) : SpeechEngine

internal class SpeechModel<out E : SpeechEngine>(
    val id: String,
    val label: (Context) -> String,
    val about: (Context) -> String,
    val delete: (Context) -> String,
    val licence: ((Context) -> String)? = null,
    val languages: Set<String>,
    val multilingual: Boolean,
    val files: ModelFiles,
    val engine: E,
) {
    fun speaks(locale: Locale): Boolean = SpeechModelChoice.normalizeLanguage(locale.language) in languages

    fun dir(context: Context): File = files.dir(context)

    fun used(
        context: Context,
        locale: Locale,
    ): Boolean = speaks(locale) && files.used(context)

    fun revision(context: Context): String? = files.revision(context)
}

internal typealias RecognizerModel = SpeechModel<Recognizer>

internal typealias VoiceModel = SpeechModel<Reader>

internal fun VoiceModel.voiceName(speaker: Int): String = "$id:$speaker"

internal fun VoiceModel.speaker(voiceName: String?): Int? =
    voiceName
        ?.takeIf { it.startsWith("$id:") }
        ?.removePrefix("$id:")
        ?.toIntOrNull()
        ?.takeIf { it in 0 until engine.speakers }

internal abstract class SpeechModelChoice<E : SpeechEngine>(
    private val prefPrefix: String,
) {
    abstract val builtin: List<SpeechModel<E>>

    protected abstract fun added(context: Context): List<SpeechModel<E>>

    var changes by mutableIntStateOf(0)
        private set

    fun all(context: Context): List<SpeechModel<E>> = builtin + added(context)

    private fun prefs(context: Context) = context.getSharedPreferences(ModelFiles.PREFS, Context.MODE_PRIVATE)

    private fun prefKey(locale: Locale): String = prefPrefix + normalizeLanguage(locale.language)

    fun setPreferred(
        context: Context,
        locale: Locale,
        model: SpeechModel<E>?,
    ) {
        prefs(context).edit { putString(prefKey(locale), model?.id ?: PHONE) }
        model?.files?.setOn(context, true)
        changes++
    }

    fun activeFor(
        context: Context,
        locale: Locale,
        models: List<SpeechModel<E>> = all(context),
    ): SpeechModel<E>? =
        selectModel(
            models = models,
            language = locale.language,
            preferredId = prefs(context).getString(prefKey(locale), null),
            isDownloaded = { it.files.downloaded(context) },
            isOn = { it.files.on(context) },
        )

    fun selectModel(
        models: List<SpeechModel<E>>,
        language: String,
        preferredId: String?,
        isDownloaded: (SpeechModel<E>) -> Boolean,
        isOn: (SpeechModel<E>) -> Boolean,
    ): SpeechModel<E>? {
        if (preferredId == PHONE) return null
        val lang = normalizeLanguage(language)
        val eligible = models.filter { lang in it.languages && isDownloaded(it) && isOn(it) }
        if (preferredId != null) {
            eligible.firstOrNull { it.id == preferredId }?.let { return it }
        }
        return eligible.firstOrNull { !it.multilingual } ?: eligible.firstOrNull()
    }

    companion object {
        const val PHONE = "phone"

        fun normalizeLanguage(language: String): String = if (language == "in") "id" else language
    }
}

internal object SpeechModels : SpeechModelChoice<Recognizer>("voice.model.") {
    val VAD_PART =
        ModelFiles.Part(
            ParakeetModel.VAD,
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
            643_854,
            "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
            shared = true,
        )

    override val builtin: List<RecognizerModel> by lazy { listOf(ParakeetModel.model) }

    override fun added(context: Context): List<RecognizerModel> = InstalledSpeechModels.recognizers(context)

    fun anyUsed(
        context: Context,
        locale: Locale,
    ): Boolean = activeFor(context, locale) != null
}

internal object VoiceModels : SpeechModelChoice<Reader>("voice.reader.") {
    override val builtin: List<VoiceModel> by lazy { listOf(SupertonicModel.model) }

    override fun added(context: Context): List<VoiceModel> = InstalledSpeechModels.readers(context)
}
