package dev.omalauncher.voice

import android.content.Context
import androidx.annotation.MainThread
import dev.omalauncher.storage.LauncherData
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

internal object SpeechModelProposals {
    const val GUEST_DIR = "speech/proposals"

    class Proposal(
        val manifest: SpeechModelManifest,
        val folder: File,
    )

    class Scan(
        val proposals: List<Proposal>,
        val refused: List<String>,
    )

    fun scan(
        dir: File,
        taken: Set<String>,
    ): Scan {
        val folders =
            dir.listFiles()
                ?.filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
                ?.sortedBy { it.name }
                .orEmpty()
        val proposals = ArrayList<Proposal>()
        val refused = ArrayList<String>()
        for (folder in folders) {
            try {
                if (folder.name in taken) throw SpeechModelManifest.Refused("is in your list already")
                proposals += read(folder)
            } catch (e: SpeechModelManifest.Refused) {
                refused += "${folder.name}: ${e.message}"
            }
        }
        return Scan(proposals, refused)
    }

    fun read(folder: File): Proposal {
        if (folder.listFiles().orEmpty().any { it.name != SpeechModelManifest.FILE }) throw SpeechModelManifest.Refused("has more in it than ${SpeechModelManifest.FILE}")
        val file = File(folder, SpeechModelManifest.FILE)
        if (!Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) throw SpeechModelManifest.Refused("has no ${SpeechModelManifest.FILE}")
        if (file.length() > SpeechModelManifest.MAX_BYTES) throw SpeechModelManifest.Refused("${SpeechModelManifest.FILE} is larger than ${SpeechModelManifest.MAX_BYTES / 1024} KB")
        return Proposal(SpeechModelManifest.parse(file.readText(), expectedId = folder.name), folder)
    }

    @MainThread
    fun accept(
        context: Context,
        proposal: Proposal,
    ) {
        val model = InstalledSpeechModels.install(context, proposal.manifest)
        discard(proposal)
        model.files.download(context)
    }

    fun discard(proposal: Proposal) {
        proposal.folder.listFiles().orEmpty().forEach { Files.deleteIfExists(it.toPath()) }
        proposal.folder.delete()
    }

    fun dir(context: Context): File = LauncherData.speechProposalsDir(context)
}
