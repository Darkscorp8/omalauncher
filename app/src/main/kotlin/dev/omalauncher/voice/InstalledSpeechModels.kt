package dev.omalauncher.voice

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.omalauncher.R
import dev.omalauncher.storage.AtomicFiles
import dev.omalauncher.storage.LauncherData
import dev.omalauncher.voice.ModelFiles.Part
import java.io.File

internal object InstalledSpeechModels {
    private const val TAG = "speech-models"

    private class Entry(
        val manifest: SpeechModelManifest,
        val recognizer: RecognizerModel?,
        val reader: VoiceModel?,
    )

    private val entries = LinkedHashMap<String, Entry>()

    var changes by mutableIntStateOf(0)
        private set

    fun recognizers(context: Context): List<RecognizerModel> = list(context).mapNotNull { it.recognizer }

    fun readers(context: Context): List<VoiceModel> = list(context).mapNotNull { it.reader }

    fun ids(context: Context): Set<String> = list(context).map { it.manifest.id }.toSet()

    @Synchronized
    private fun list(context: Context): List<Entry> {
        val found = LinkedHashMap<String, Entry>()
        val folders = LauncherData.speechModelsDir(context).listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
        for (folder in folders) {
            val text = runCatching { File(folder, SpeechModelManifest.FILE).readText() }.getOrNull() ?: continue
            val known = entries[folder.name]
            if (known != null && known.manifest.text == text) {
                found[folder.name] = known
                continue
            }
            val manifest =
                try {
                    SpeechModelManifest.parse(text, expectedId = folder.name)
                } catch (e: SpeechModelManifest.Refused) {
                    Log.w(TAG, "${folder.name}: ${e.message}")
                    continue
                }
            found[folder.name] = entryOf(manifest)
        }
        entries.clear()
        entries.putAll(found)
        return found.values.toList()
    }

    fun install(
        context: Context,
        manifest: SpeechModelManifest,
    ): ModelFiles {
        AtomicFiles.write(File(File(LauncherData.speechModelsDir(context), manifest.id), SpeechModelManifest.FILE), manifest.text.toByteArray())
        changes++
        val entry = list(context).first { it.manifest.id == manifest.id }
        return (entry.recognizer ?: entry.reader)!!.files
    }

    fun remove(
        context: Context,
        id: String,
    ) {
        LauncherData.deleteTree(File(LauncherData.speechModelsDir(context), id))
        changes++
    }

    private fun entryOf(manifest: SpeechModelManifest): Entry =
        when (val kind = manifest.kind) {
            is RecognizerKind -> {
                val parts = manifest.files.map { Part("${manifest.id}/${it.name}", it.url, it.size, it.sha256) } + SpeechModels.VAD_PART
                Entry(manifest, recognizer = modelOf(manifest, "speech", parts, Recognizer { kind.config(RoleFiles(File(it, manifest.id), manifest.roles)) }), reader = null)
            }
            is VoiceKind -> {
                val parts = manifest.files.map { Part(it.name, it.url, it.size, it.sha256) }
                val reader =
                    Reader(
                        speakers = manifest.speakers.size.coerceAtLeast(1),
                        speakerName = { _, speaker -> manifest.speakers.getOrElse(speaker) { manifest.name } },
                        config = { kind.config(RoleFiles(it, manifest.roles)) },
                        extra = kind::extra,
                    )
                Entry(manifest, recognizer = null, reader = modelOf(manifest, "voices/${manifest.id}", parts, reader))
            }
        }

    private fun <E : SpeechEngine> modelOf(
        manifest: SpeechModelManifest,
        folder: String,
        parts: List<Part>,
        engine: E,
    ): SpeechModel<E> {
        val files = ModelFiles("speech-${manifest.id}", manifest.name, folder, parts, pref = "model-${manifest.id}")
        return SpeechModel(
            id = manifest.id,
            label = { manifest.name },
            about = { it.getString(R.string.voice_model_about, manifest.description.ifEmpty { manifest.name }, files.size(it, files.size)) },
            delete = { it.getString(R.string.voice_model_delete, manifest.name, files.size(it, files.size)) },
            licence = { it.getString(R.string.voice_model_licence, manifest.licence) },
            languages = manifest.languages,
            multilingual = manifest.languages.size > 1,
            files = files,
            engine = engine,
        )
    }
}
