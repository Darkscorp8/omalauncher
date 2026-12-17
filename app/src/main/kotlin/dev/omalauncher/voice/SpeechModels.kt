package dev.omalauncher.voice

import android.content.Context
import androidx.core.content.edit
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import java.io.File
import java.util.Locale

internal class SpeechModel(
    val id: String,
    val label: (Context) -> String,
    val about: (Context) -> String,
    val delete: (Context) -> String,
    val licence: ((Context) -> String)? = null,
    val languages: Set<String>,
    val multilingual: Boolean,
    val files: ModelFiles,
    val config: (File) -> OfflineRecognizerConfig,
) {
    fun speaks(locale: Locale): Boolean = SpeechModels.normalizeLanguage(locale.language) in languages

    fun dir(context: Context): File = files.dir(context)

    fun used(
        context: Context,
        locale: Locale,
    ): Boolean = speaks(locale) && files.used(context)

    fun revision(context: Context): String? = files.revision(context)
}

internal object SpeechModels {
    const val PHONE_RECOGNIZER = "phone"
    private const val PREF_MODEL_PREFIX = "voice.model."

    val VAD_PART =
        ModelFiles.Part(
            ParakeetModel.VAD,
            "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
            643_854,
            "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
            shared = true,
        )

    val BUILTIN: List<SpeechModel> by lazy { listOf(ParakeetModel.model) }

    fun all(context: Context): List<SpeechModel> = BUILTIN + InstalledSpeechModels.list(context)

    fun byId(
        context: Context,
        id: String,
    ): SpeechModel? = all(context).firstOrNull { it.id == id }

    fun normalizeLanguage(language: String): String = if (language == "in") "id" else language

    fun prefKey(locale: Locale): String = PREF_MODEL_PREFIX + normalizeLanguage(locale.language)

    fun preferredId(
        context: Context,
        locale: Locale,
    ): String? = context.getSharedPreferences(ModelFiles.PREFS, Context.MODE_PRIVATE).getString(prefKey(locale), null)

    fun setPreferred(
        context: Context,
        locale: Locale,
        modelId: String?,
        models: List<SpeechModel> = all(context),
    ) {
        context.getSharedPreferences(ModelFiles.PREFS, Context.MODE_PRIVATE).edit {
            val key = prefKey(locale)
            if (modelId == null) remove(key) else putString(key, modelId)
        }
        if (modelId != null && modelId != PHONE_RECOGNIZER) {
            models.firstOrNull { it.id == modelId }?.files?.setOn(context, true)
        }
    }

    fun activeFor(
        context: Context,
        locale: Locale,
        models: List<SpeechModel> = all(context),
    ): SpeechModel? =
        selectModel(
            models = models,
            language = locale.language,
            preferredId = preferredId(context, locale),
            isDownloaded = { it.files.downloaded(context) },
            isOn = { it.files.on(context) },
        )

    fun selectModel(
        models: List<SpeechModel>,
        language: String,
        preferredId: String?,
        isDownloaded: (SpeechModel) -> Boolean,
        isOn: (SpeechModel) -> Boolean,
    ): SpeechModel? {
        if (preferredId == PHONE_RECOGNIZER) return null
        val lang = normalizeLanguage(language)
        val eligible = models.filter { lang in it.languages && isDownloaded(it) && isOn(it) }
        if (preferredId != null) {
            eligible.firstOrNull { it.id == preferredId }?.let { return it }
        }
        return eligible.firstOrNull { !it.multilingual } ?: eligible.firstOrNull()
    }

    fun anyUsed(
        context: Context,
        locale: Locale,
    ): Boolean = activeFor(context, locale) != null
}
