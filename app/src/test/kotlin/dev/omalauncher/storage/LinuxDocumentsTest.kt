package dev.omalauncher.storage

import dev.omalauncher.backup.BackupSections
import dev.omalauncher.backup.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

class LinuxDocumentsTest {
    @get:Rule val dir = TemporaryFolder()

    private fun setupLinux(): File {
        val filesDir = dir.root
        File(filesDir, "arch/root").mkdirs()
        return filesDir
    }

    @Test
    fun defaultsOffAndUnavailableWithoutLinux() {
        val store = LinuxDocuments(dir.root, JvmPosixOps)
        assertFalse(store.isLinuxAvailable())
        assertTrue(store.enabledFolders().isEmpty())
        assertEquals(LinuxDocuments.SUGGESTED_FOLDERS, store.folders().map { it.name })
        assertTrue(store.folders().all { !it.enabled && !it.writable })
    }

    @Test
    fun onlySuggestedFoldersCanBeEnabled() {
        setupLinux()
        val store = LinuxDocuments(dir.root, JvmPosixOps)
        var threw = false
        try {
            store.setEnabled(".ssh", true)
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun enableListsEligibleFilesAndHidesLinksAndStaging() {
        val filesDir = setupLinux()
        val downloads = File(filesDir, "arch/root/Downloads").apply { mkdirs() }
        File(downloads, "sub").mkdirs()
        File(downloads, "sub/a.txt").writeText("hello")
        File(downloads, "report.pdf").writeText("pdf")
        File(downloads, ".omalauncher-stage-123.tmp").writeText("temp")
        File(filesDir, "secret.txt").writeText("secret")
        Files.createSymbolicLink(File(downloads, "escape").toPath(), File(filesDir, "secret.txt").toPath())

        val store = LinuxDocuments(filesDir, JvmPosixOps)
        store.setEnabled("Downloads", true)
        assertTrue(store.isLinuxAvailable())
        val folder = store.enabledFolders().single()
        assertEquals("Downloads", folder.name)
        assertFalse(folder.writable)

        val rootDocId = store.rootDocumentId(folder)
        assertFalse(rootDocId.contains("arch"))
        assertFalse(rootDocId.contains(filesDir.path))

        val children = store.listChildren(rootDocId)
        assertEquals(listOf("sub", "report.pdf"), children.map { it.file.name })
        val sub = children[0]
        assertTrue(sub.stat.isDirectory)
        assertTrue(store.isChildDocument(rootDocId, sub.encodedId))

        val subChildren = store.listChildren(sub.encodedId)
        assertEquals(listOf("a.txt"), subChildren.map { it.file.name })
        assertTrue(store.isChildDocument(rootDocId, subChildren[0].encodedId))
        assertEquals("hello", store.openReadStream(subChildren[0].encodedId).bufferedReader().readText())
    }

    @Test
    fun hardLinksAreRejectedAndHidden() {
        val filesDir = setupLinux()
        val docs = File(filesDir, "arch/root/Documents").apply { mkdirs() }
        val hard = File(docs, "hard.txt").apply { writeText("linked") }
        val normal = File(docs, "normal.txt").apply { writeText("ok") }

        val customOps =
            object : PosixOps {
                override fun lstat(path: Path): PosixStat? {
                    val st = JvmPosixOps.lstat(path) ?: return null
                    return if (path.fileName?.toString() == "hard.txt") st.copy(nlink = 2) else st
                }

                override fun openReadStream(path: Path): InputStream {
                    val st = lstat(path) ?: throw FileNotFoundException()
                    if (st.nlink > 1) throw FileNotFoundException("hard link")
                    return JvmPosixOps.openReadStream(path)
                }
            }

        val store = LinuxDocuments(filesDir, customOps)
        store.setEnabled("Documents", true)
        val rootId = store.rootDocumentId(store.enabledFolders().single())

        val listed = store.listChildren(rootId)
        assertEquals(listOf("normal.txt"), listed.map { it.file.name })

        val forgedHardId =
            LinuxDocuments.encodeDocumentId(
                store.installGeneration(),
                store.enabledFolders().single(),
                hard.name,
            )
        var rejected = false
        try {
            store.resolve(forgedHardId)
        } catch (_: FileNotFoundException) {
            rejected = true
        }
        assertTrue(rejected)
        assertFalse(store.isChildDocument(rootId, forgedHardId))
        assertEquals("ok", store.openReadStream(listed.single().encodedId).bufferedReader().readText())
        assertTrue(normal.exists())
    }

    @Test
    fun traversalAndInvalidIdsFailClosed() {
        val filesDir = setupLinux()
        val store = LinuxDocuments(filesDir, JvmPosixOps)
        store.setEnabled("Pictures", true)
        val folder = store.enabledFolders().single()
        val gen = store.installGeneration()

        val badPayloads = listOf("../secret", "a/../b", "/etc/passwd", "a\\b", "a\u0000b", ".omalauncher-stage-1")
        for (payload in badPayloads) {
            val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.toByteArray(StandardCharsets.UTF_8))
            val badId = "d:$gen:${folder.generation}:Pictures:$encoded"
            assertNull(store.decodeDocumentId(badId))
            assertFalse(store.isChildDocument(store.rootDocumentId(folder), badId))
        }
        assertNull(store.decodeDocumentId("not-an-id"))
        assertNull(store.decodeDocumentId("d:999:${folder.generation}:Pictures:"))
    }

    @Test
    fun disableAndReinstallRotateIdsAndInvalidateStaleGrants() {
        val filesDir = setupLinux()
        val projects = File(filesDir, "arch/root/Projects").apply { mkdirs() }
        File(projects, "readme.md").writeText("v1")
        val invalidated = ArrayList<List<String>>()
        val store = LinuxDocuments(filesDir, JvmPosixOps) { _, docs -> invalidated += docs }

        store.setEnabled("Projects", true)
        val folder1 = store.enabledFolders().single()
        val root1 = store.rootDocumentId(folder1)
        val file1 = store.listChildren(root1).single().encodedId

        store.setEnabled("Projects", false)
        assertEquals(listOf(root1), invalidated.last())
        assertNull(store.decodeDocumentId(file1))

        store.setEnabled("Projects", true)
        val folder2 = store.enabledFolders().single()
        assertNotEquals(folder1.generation, folder2.generation)
        assertNull(store.decodeDocumentId(file1))

        val file2 = store.listChildren(store.rootDocumentId(folder2)).single().encodedId
        store.rotateInstallation()
        assertTrue(store.enabledFolders().isEmpty())
        assertNull(store.decodeDocumentId(file2))

        val reopened = LinuxDocuments(filesDir, JvmPosixOps)
        assertTrue(reopened.enabledFolders().isEmpty())
        assertNull(reopened.decodeDocumentId(file2))
    }

    @Test
    fun readOnlyRejectsWritesAndWritableStagesAndCommitsAtomically() {
        val filesDir = setupLinux()
        val store = LinuxDocuments(filesDir, JvmPosixOps)
        store.setEnabled("Documents", true)
        val roFolder = store.enabledFolders().single()
        val roRoot = store.rootDocumentId(roFolder)

        var roBlocked = false
        try {
            store.createDocument(roRoot, isDir = false, "a.txt")
        } catch (_: SecurityException) {
            roBlocked = true
        }
        assertTrue(roBlocked)

        store.setWritable("Documents", true)
        val created1 = store.createDocument(roRoot, isDir = false, "note.txt")
        val created2 = store.createDocument(roRoot, isDir = false, "note.txt")
        assertEquals("note.txt", created1.file.name)
        assertEquals("note (1).txt", created2.file.name)

        val staged = store.prepareStagedWrite(created1.encodedId, truncate = true)
        staged.stageFile.writeText("first")
        assertTrue(store.commitStagedWrite(staged))
        assertEquals("first", created1.file.readText())

        val stagedDiscard = store.prepareStagedWrite(created1.encodedId, truncate = false)
        assertEquals("first", stagedDiscard.stageFile.readText())
        stagedDiscard.stageFile.writeText("corrupted partial")
        store.discardStagedWrite(stagedDiscard)
        assertEquals("first", created1.file.readText())

        val stagedConflict = store.prepareStagedWrite(created1.encodedId, truncate = true)
        stagedConflict.stageFile.writeText("stale client")
        created1.file.writeText("concurrent guest edit")
        assertFalse(store.commitStagedWrite(stagedConflict))
        assertEquals("concurrent guest edit", created1.file.readText())

        val renamed = store.renameDocument(created1.encodedId, "final.txt")
        assertEquals("final.txt", renamed.file.name)
        store.deleteDocument(renamed.encodedId)
        assertFalse(renamed.file.exists())

        store.setWritable("Documents", false)
        assertNull(store.decodeDocumentId(created2.encodedId))
    }

    @Test
    fun listingSupportsCancellation() {
        val filesDir = setupLinux()
        val downloads = File(filesDir, "arch/root/Downloads").apply { mkdirs() }
        File(downloads, "a.txt").writeText("a")
        val store = LinuxDocuments(filesDir, JvmPosixOps)
        store.setEnabled("Downloads", true)
        val rootId = store.rootDocumentId(store.enabledFolders().single())
        var cancelled = false
        try {
            store.listChildren(rootId) { true }
        } catch (_: LinuxDocuments.CancelledException) {
            cancelled = true
        }
        assertTrue(cancelled)
    }

    @Test
    fun backupSectionIsDeviceBound() {
        val section = BackupSections.byId("linux-documents")
        assertEquals(Kind.DEVICE_BOUND, section?.kind)
        assertEquals(listOf(LinuxDocuments.FILE_NAME), section?.paths?.toList())
    }
}
