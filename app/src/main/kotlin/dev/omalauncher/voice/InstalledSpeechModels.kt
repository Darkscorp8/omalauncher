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
        val model: SpeechModel,
    )

    private val entries = LinkedHashMap<String, Entry>()

    var changes by mutableIntStateOf(0)
        private set

    @Synchronized
    fun list(context: Context): List<SpeechModel> {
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
            found[folder.name] = Entry(manifest, modelOf(manifest))
        }
        entries.clear()
        entries.putAll(found)
        return found.values.map { it.model }
    }

    fun manifest(
        context: Context,
        id: String,
    ): SpeechModelManifest? {
        list(context)
        return synchronized(this) { entries[id]?.manifest }
    }

    fun install(
        context: Context,
        manifest: SpeechModelManifest,
    ): SpeechModel {
        AtomicFiles.write(File(File(LauncherData.speechModelsDir(context), manifest.id), SpeechModelManifest.FILE), manifest.text.toByteArray())
        changes++
        return list(context).first { it.id == manifest.id }
    }

    fun remove(
        context: Context,
        id: String,
    ) {
        LauncherData.deleteTree(File(LauncherData.speechModelsDir(context), id))
        changes++
    }

    private fun modelOf(manifest: SpeechModelManifest): SpeechModel {
        val parts = manifest.files.map { Part("${manifest.id}/${it.name}", it.url, it.size, it.sha256) } + SpeechModels.VAD_PART
        val files = ModelFiles("speech-${manifest.id}", manifest.name, "speech", parts, pref = "model-${manifest.id}")
        return SpeechModel(
            id = manifest.id,
            label = { manifest.name },
            about = { it.getString(R.string.voice_model_about, manifest.description.ifEmpty { manifest.name }, files.size(it, files.size)) },
            delete = { it.getString(R.string.voice_model_delete, manifest.name, files.size(it, files.size)) },
            licence = { it.getString(R.string.voice_model_licence, manifest.licence) },
            languages = manifest.languages,
            multilingual = manifest.languages.size > 1,
            files = files,
            config = { base -> manifest.kind.config(File(base, manifest.id), manifest.roles) },
        )
    }
}
