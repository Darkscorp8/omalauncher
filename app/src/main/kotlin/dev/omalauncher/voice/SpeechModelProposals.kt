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

    class Refusal(
        val message: String,
        val kind: SpeechModelKind?,
    )

    class Scan(
        val proposals: List<Proposal>,
        val refused: List<Refusal>,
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
        val refused = ArrayList<Refusal>()
        for (folder in folders) {
            try {
                val proposal = read(folder)
                if (folder.name in taken) throw SpeechModelManifest.Refused("is in your list already", proposal.manifest.kind)
                proposals += proposal
            } catch (e: SpeechModelManifest.Refused) {
                refused += Refusal("${folder.name}: ${e.message}", e.kind)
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
        val files = InstalledSpeechModels.install(context, proposal.manifest)
        discard(proposal)
        files.download(context)
    }

    fun discard(proposal: Proposal) {
        proposal.folder.listFiles().orEmpty().forEach { Files.deleteIfExists(it.toPath()) }
        proposal.folder.delete()
    }

    fun dir(context: Context): File = LauncherData.speechProposalsDir(context)
}
