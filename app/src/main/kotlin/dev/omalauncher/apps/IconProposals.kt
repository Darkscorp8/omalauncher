package dev.omalauncher.apps

import dev.omalauncher.theme.Toml
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

class IconProposal(
    val id: String,
    val app: String,
    val image: File,
    val note: String,
    val folder: File,
)

object IconProposals {
    const val FILE = "proposal.toml"
    const val GUEST_DIR = ".config/omalauncher/icons/proposals"

    private const val MAX_TEXT_BYTES = 4096L
    private const val MAX_NOTE = 300
    private val ID = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")
    private val IMAGE = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}\\.(png|jpe?g|webp)")

    class Scan(
        val proposals: List<IconProposal>,
        val refused: List<String>,
    )

    class Refused(
        message: String,
    ) : Exception(message)

    fun scan(dir: File): Scan {
        val folders =
            dir.listFiles()
                ?.filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
                ?.sortedBy { it.name }
                .orEmpty()
        val proposals = ArrayList<IconProposal>()
        val refused = ArrayList<String>()
        for (folder in folders) {
            try {
                proposals += read(folder)
            } catch (e: Refused) {
                refused += "${folder.name}: ${e.message}"
            }
        }
        return Scan(proposals, refused)
    }

    fun read(folder: File): IconProposal {
        val id = folder.name
        if (!ID.matches(id)) throw Refused("the folder name is not made of letters, digits, - and _")
        if (folder.listFiles().orEmpty().any { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }) {
            throw Refused("has a folder inside it")
        }
        val text = regularFile(File(folder, FILE)) ?: throw Refused("has no $FILE")
        if (text.length() > MAX_TEXT_BYTES) throw Refused("$FILE is larger than 4 KB")
        val table =
            try {
                Toml.parse(text.readText())
            } catch (e: Toml.Error) {
                throw Refused("$FILE ${e.message}")
            }
        val app = table["app"] as? String ?: throw Refused("needs app = \"package/class\"")
        if (!IconOverrideFile.validKey(app)) throw Refused("app is not a package/class")
        val name = table["image"] as? String ?: throw Refused("needs image = \"file.png\", a file in the folder")
        if (!IMAGE.matches(name)) throw Refused("image must be a plain file name ending in .png, .jpg or .webp")
        val note = table["note"]?.let { it as? String ?: throw Refused("note must be text") }.orEmpty().trim()
        if (note.length > MAX_NOTE) throw Refused("note is longer than $MAX_NOTE characters")
        val image = regularFile(File(folder, name)) ?: throw Refused("the image $name is not a file in the folder")
        if (image.canonicalFile.parentFile != folder.canonicalFile) throw Refused("the image $name is outside the folder")
        if (image.length() > IconImages.MAX_BYTES) throw Refused("the image is larger than 2 MB")
        if (IconImages.formatOf(image.readBytes()) == null) throw Refused("the image $name is not a PNG, JPEG or WebP")
        return IconProposal(id, app, image, note, folder)
    }

    fun discard(proposal: IconProposal) {
        proposal.folder.listFiles().orEmpty().forEach { Files.deleteIfExists(it.toPath()) }
        proposal.folder.delete()
    }

    private fun regularFile(path: File): File? = path.takeIf { Files.isRegularFile(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
}
