package dev.omalauncher.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class IconProposalsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val app = "com.example.mail/com.example.mail.Main"
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(16)

    private fun proposals(): File = tmp.root.resolve("proposals").also { it.mkdirs() }

    private fun folder(name: String = "p1", toml: String = proposalToml(), image: ByteArray? = png, imageName: String = "mail.png"): File {
        val dir = proposals().resolve(name).also { it.mkdirs() }
        dir.resolve(IconProposals.FILE).writeText(toml)
        if (image != null) dir.resolve(imageName).writeBytes(image)
        return dir
    }

    private fun proposalToml(image: String = "mail.png", note: String = "  the mail icon from the mail app  ") =
        "app = \"$app\"\nimage = \"$image\"\nnote = \"$note\"\n"

    private fun refusal(folder: File): String =
        try {
            IconProposals.read(folder)
            throw AssertionError("expected ${folder.name} to be refused")
        } catch (e: IconProposals.Refused) {
            e.message.orEmpty()
        }

    @Test fun readsAValidProposalWithItsTrimmedNote() {
        val proposal = IconProposals.read(folder())
        assertEquals("p1", proposal.id)
        assertEquals(app, proposal.app)
        assertEquals("the mail icon from the mail app", proposal.note)
        assertEquals(File(proposals().resolve("p1"), "mail.png").canonicalPath, proposal.image.canonicalPath)
    }

    @Test fun scanListsValidFoldersAndSaysWhyTheOthersAreLeftOut() {
        folder("good")
        folder("bad.name")
        proposals().resolve("notoml").mkdirs()
        proposals().resolve("loose.txt").writeText("not a folder")
        val scan = IconProposals.scan(proposals())
        assertEquals(listOf("good"), scan.proposals.map { it.id })
        assertEquals(
            listOf(
                "bad.name: the folder name is not made of letters, digits, - and _",
                "notoml: has no proposal.toml",
            ),
            scan.refused,
        )
    }

    @Test fun refusesAProposalWithoutItsFile() {
        val dir = proposals().resolve("p2").also { it.mkdirs() }
        assertEquals("has no proposal.toml", refusal(dir))
    }

    @Test fun refusesAProposalThatIsTooLargeOrWithoutAnApp() {
        assertEquals("proposal.toml is larger than 4 KB", refusal(folder("big", toml = "note = \"" + "x".repeat(5000) + "\"\n")))
        assertEquals("needs app = \"package/class\"", refusal(folder("noapp", toml = "image = \"mail.png\"\n")))
        assertEquals("app is not a package/class", refusal(folder("badapp", toml = "app = \"mail\"\nimage = \"mail.png\"\n")))
    }

    @Test fun refusesAnImageNameThatLeavesTheFolder() {
        assertEquals(
            "image must be a plain file name ending in .png, .jpg or .webp",
            refusal(folder("escape", toml = proposalToml(image = "../mail.png"))),
        )
        assertEquals(
            "image must be a plain file name ending in .png, .jpg or .webp",
            refusal(folder("sub", toml = proposalToml(image = "sub/mail.png"))),
        )
    }

    @Test fun refusesAnImageThatIsNotInTheFolderOrNotAnImage() {
        assertEquals("the image missing.png is not a file in the folder", refusal(folder("nofile", toml = proposalToml(image = "missing.png"))))
        assertEquals(
            "the image mail.png is not a PNG, JPEG or WebP",
            refusal(folder("text", image = "hello, not a picture".toByteArray())),
        )
    }

    @Test fun refusesAnImageOverTheLimit() {
        assertEquals("the image is larger than 2 MB", refusal(folder("huge", image = png + ByteArray(IconImages.MAX_BYTES))))
    }

    @Test fun refusesANoteOverTheLimit() {
        assertEquals("note is longer than 300 characters", refusal(folder("long", toml = proposalToml(note = "x".repeat(301)))))
    }

    @Test fun refusesAnImageThatIsALinkOutOfTheFolder() {
        val dir = folder("link", image = null)
        val outside = tmp.root.resolve("outside.png").also { it.writeBytes(png) }
        try {
            Files.createSymbolicLink(dir.resolve("mail.png").toPath(), outside.toPath())
        } catch (e: Exception) {
            Assume.assumeNoException(e)
        }
        assertEquals("the image mail.png is not a file in the folder", refusal(dir))
    }

    @Test fun refusesAFolderInsideAProposal() {
        val dir = folder("nested")
        dir.resolve("inner").mkdirs()
        assertEquals("has a folder inside it", refusal(dir))
    }

    @Test fun discardRemovesTheProposalAndNothingElse() {
        val dir = folder("gone")
        val kept = tmp.root.resolve("kept.txt").also { it.writeText("keep") }
        val proposal = IconProposals.read(dir)
        IconProposals.discard(proposal)
        assertFalse(dir.exists())
        assertTrue(kept.exists())
        assertTrue(proposals().listFiles().orEmpty().isEmpty())
    }

    @Test fun discardOfASymlinkedImageRemovesTheLinkOnly() {
        val dir = folder("linked", image = null)
        val target = tmp.root.resolve("target.png").also { it.writeBytes(png) }
        try {
            Files.createSymbolicLink(dir.resolve("mail.png").toPath(), target.toPath())
        } catch (e: Exception) {
            Assume.assumeNoException(e)
        }
        IconProposals.discard(IconProposal("linked", app, dir.resolve("mail.png"), "", dir))
        assertFalse(dir.exists())
        assertTrue(target.exists())
    }

    @Test fun scanChangesNoFileAndNoIcon() {
        folder("p1")
        val before = snapshot(proposals())
        val scan = IconProposals.scan(proposals())
        assertEquals(1, scan.proposals.size)
        assertEquals(before, snapshot(proposals()))
    }

    private fun snapshot(dir: File): Map<String, String> =
        dir.walkTopDown().filter { it.isFile }.associate { it.relativeTo(dir).path to it.length().toString() + ":" + it.lastModified() }
}
