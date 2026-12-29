package dev.omalauncher.upgrade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ManagedFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private val base get() = tmp.root
    private val files get() = ManagedFiles(base, File(base, "managed.json"))

    private fun seeded(
        name: String,
        text: String,
    ) = Managed.text(File(base, name), Policy.Seeded) { text }

    private fun owned(
        name: String,
        text: String,
    ) = Managed.text(File(base, name), Policy.Owned) { text }

    private fun read(name: String) = File(base, name).readText()

    @Test fun unchangedAssetsSkipReadingTheApkButEditedDefaultsStayEdited() {
        val file = File(base, "a.owl")
        val bytes = "stock".toByteArray()
        var reads = 0
        val asset = Managed(file, Policy.Seeded, assetDigest = dev.omalauncher.widgets.lang.sha256Hex(bytes)) {
            reads++
            bytes
        }
        files.sync(listOf(asset))
        files.sync(listOf(asset))
        assertEquals(1, reads)
        file.writeText("mine")
        files.sync(listOf(asset))
        assertEquals("mine", file.readText())
        assertEquals(1, reads)
    }

    @Test fun learnedAssetDigestsAvoidRereadsButNeverSurviveAssetManagerChange() {
        val cache = ManagedAssetDigests()
        val firstManager = Any()
        val secondManager = Any()
        val path = "icons/example.png"
        val file = File(base, "icon.png")
        var reads = 0
        fun asset(owner: Any, content: String) = Managed(file, Policy.Owned,
            assetDigest = cache.get(owner, path),
            onContentDigest = { cache.remember(owner, path, it) },
        ) {
            reads++
            content.toByteArray()
        }
        assertTrue(files.sync(listOf(asset(firstManager, "one"))))
        assertTrue(files.sync(listOf(asset(firstManager, "one"))))
        assertEquals(1, reads)
        file.writeText("edited")
        assertTrue(files.sync(listOf(asset(firstManager, "one"))))
        assertEquals("one", file.readText())
        assertEquals(2, reads)
        assertTrue(files.sync(listOf(asset(secondManager, "two"))))
        assertEquals("two", file.readText())
        assertEquals(3, reads)
        assertTrue(files.sync(listOf(asset(secondManager, "two"))))
        assertEquals(3, reads)
    }

    @Test fun largeFilesUseTheSameHashAndDetectEqualSizeEdits() {
        val name = "large.bin"
        val original = ByteArray(2 * 1024 * 1024) { (it * 13).toByte() }
        val file = File(base, name)
        val originalHash = dev.omalauncher.widgets.lang.sha256Hex(original)
        var reads = 0
        val seeded = Managed(file, Policy.Seeded, assetDigest = originalHash) {
            reads++
            original
        }
        assertTrue(files.sync(listOf(seeded)))
        assertTrue(files.sync(listOf(seeded)))
        assertTrue(files.isUntouched(file))
        assertEquals(1, reads)
        val modified = original.clone().apply { this[lastIndex] = (this[lastIndex] + 1).toByte() }
        val originalTime = file.lastModified()
        file.writeBytes(modified)
        file.setLastModified(originalTime)
        assertFalse(files.isUntouched(file))
        assertTrue(files.sync(listOf(seeded)))
        assertTrue(modified.contentEquals(file.readBytes()))
        assertEquals(1, reads)
    }

    @Test fun writesNewFiles() {
        files.sync(listOf(seeded("a.conf", "v1"), owned("bin/shim", "#!/bin/sh")))
        assertEquals("v1", read("a.conf"))
        assertEquals("#!/bin/sh", read("bin/shim"))
    }

    @Test fun updatesUneditedDefaults() {
        files.sync(listOf(seeded("a.conf", "v1")))
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("v2", read("a.conf"))
    }

    @Test fun keepsEditedDefaults() {
        files.sync(listOf(seeded("a.conf", "v1")))
        File(base, "a.conf").writeText("mine")
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("mine", read("a.conf"))
        files.sync(listOf(seeded("a.conf", "v3")))
        assertEquals("mine", read("a.conf"))
    }

    @Test fun neverAdoptsFilesThatWereThereFirst() {
        File(base, "a.conf").writeText("theirs")
        files.sync(listOf(seeded("a.conf", "v1")))
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("theirs", read("a.conf"))
    }

    @Test fun doesNotBringBackDeletedDefaults() {
        files.sync(listOf(seeded("a.conf", "v1")))
        File(base, "a.conf").delete()
        files.sync(listOf(seeded("a.conf", "v2")))
        assertFalse(File(base, "a.conf").exists())
    }

    @Test fun alwaysRewritesOwnedFiles() {
        files.sync(listOf(owned("shim", "v1")))
        File(base, "shim").writeText("broken")
        files.sync(listOf(owned("shim", "v2")))
        assertEquals("v2", read("shim"))
    }

    @Test fun removesDroppedFilesUnlessEdited() {
        files.sync(listOf(seeded("old.desktop", "x"), seeded("edited.desktop", "y"), seeded("kept.desktop", "z")))
        File(base, "edited.desktop").writeText("mine")
        files.sync(listOf(seeded("kept.desktop", "z")))
        assertFalse(File(base, "old.desktop").exists())
        assertEquals("mine", read("edited.desktop"))
        assertEquals("z", read("kept.desktop"))
    }

    @Test fun forgetAllStartsOver() {
        files.sync(listOf(seeded("a.conf", "v1")))
        files.forgetAll()
        File(base, "a.conf").delete()
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("v2", read("a.conf"))
    }

    @Test fun executableFlag() {
        files.sync(listOf(Managed.text(File(base, "run"), Policy.Owned, executable = true) { "#!/bin/sh" }))
        assertTrue(File(base, "run").canExecute())
    }

    @Test fun aFailedWriteRemovesNothingAndRetries() {
        files.sync(listOf(seeded("a.conf", "v1"), seeded("b.conf", "x")))
        val broken = Managed(File(base, "a.conf"), Policy.Seeded) { error("asset missing") }
        assertFalse(files.sync(listOf(broken)))
        assertEquals("x", read("b.conf"))
        files.sync(listOf(seeded("a.conf", "v2")))
        assertEquals("v2", read("a.conf"))
        assertFalse(File(base, "b.conf").exists())
    }
}
