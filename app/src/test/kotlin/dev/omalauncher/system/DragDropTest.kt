package dev.omalauncher.system

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.atomic.AtomicInteger

class DragDropTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeGrant : DragGrantHandle {
        val releases = AtomicInteger(0)

        override fun release() {
            releases.incrementAndGet()
        }
    }

    @Test
    fun localTileMovesAreRejectedByExternalDropValidator() {
        val proposal =
            DragDropValidator.propose(
                DropSourceKind.LOCAL_TILE,
                listOf(DropItem.Text("hello")),
                DropTargetSpec("search", DropTargetKind.SEARCH),
            )
        assertFalse(proposal.accepted)
        assertNull(proposal.action)
    }

    @Test
    fun untrustedNamesAreSanitized() {
        assertEquals("passwd", DropNameSanitizer.sanitize("../../etc/passwd"))
        assertEquals("secret.txt", DropNameSanitizer.sanitize("C:\\Users\\test\\secret.txt"))
        assertEquals("a_b_c", DropNameSanitizer.sanitize("a\u0000b:c"))
        assertEquals("dropped-file", DropNameSanitizer.sanitize(".."))
        assertEquals("dropped-file", DropNameSanitizer.sanitize("   "))
        assertEquals(DropLimits.MAX_NAME_LENGTH, DropNameSanitizer.sanitize("a".repeat(200)).length)
    }

    @Test
    fun emptyAndOverLimitDropsAreRejectedBeforeAccepting() {
        val emptyProposal =
            DragDropValidator.propose(
                DropSourceKind.EXTERNAL_TEXT,
                listOf(DropItem.Text("")),
                DropTargetSpec("search", DropTargetKind.SEARCH),
            )
        assertFalse(emptyProposal.accepted)

        val tooMany = (1..25).map { DropItem.UriItem("content://x/$it", "f$it.txt", "text/plain", 10L) }
        val manyProposal =
            DragDropValidator.propose(
                DropSourceKind.EXTERNAL_URI,
                tooMany,
                DropTargetSpec("agent", DropTargetKind.AGENT_PROJECT),
            )
        assertFalse(manyProposal.accepted)

        val oversized = listOf(DropItem.UriItem("content://x/1", "huge.bin", "application/octet-stream", DropLimits.MAX_FILE_BYTES + 1))
        val sizeProposal =
            DragDropValidator.propose(
                DropSourceKind.EXTERNAL_URI,
                oversized,
                DropTargetSpec("agent", DropTargetKind.AGENT_PROJECT),
            )
        assertFalse(sizeProposal.accepted)
    }

    @Test
    fun readOnlyEditorTargetRejectsDrop() {
        val proposal =
            DragDropValidator.propose(
                DropSourceKind.EXTERNAL_TEXT,
                listOf(DropItem.Text("hello")),
                DropTargetSpec("editor", DropTargetKind.EDITOR, readOnly = true),
            )
        assertFalse(proposal.accepted)
    }

    @Test
    fun terminalDetectsNewlinesWithoutAppendingEnter() {
        val proposal =
            DragDropValidator.propose(
                DropSourceKind.EXTERNAL_TEXT,
                listOf(DropItem.Text("rm -rf /\necho hi")),
                DropTargetSpec("term", DropTargetKind.TERMINAL),
            )
        assertTrue(proposal.accepted)
        assertEquals(DropActionKind.PASTE_TEXT, proposal.action)
        assertTrue(proposal.hasNewlines)
    }

    @Test
    fun widgetRequiresDeclaredMimeSupport() {
        val noDecl =
            DragDropValidator.propose(
                DropSourceKind.EXTERNAL_URI,
                listOf(DropItem.UriItem("content://a/1", "pic.png", "image/png", 100L)),
                DropTargetSpec("w1", DropTargetKind.WIDGET, acceptedMimes = emptyList()),
            )
        assertFalse(noDecl.accepted)

        val mismatch =
            DragDropValidator.propose(
                DropSourceKind.EXTERNAL_URI,
                listOf(DropItem.UriItem("content://a/1", "pic.png", "image/png", 100L)),
                DropTargetSpec("w1", DropTargetKind.WIDGET, acceptedMimes = listOf("text/plain")),
            )
        assertFalse(mismatch.accepted)

        val match =
            DragDropValidator.propose(
                DropSourceKind.EXTERNAL_URI,
                listOf(DropItem.UriItem("content://a/1", "pic.png", "image/png", 100L)),
                DropTargetSpec("w1", DropTargetKind.WIDGET, acceptedMimes = listOf("image/*")),
            )
        assertTrue(match.accepted)
        assertEquals(DropActionKind.DELIVER_TO_WIDGET, match.action)
    }

    @Test
    fun misreportedSizeAbortsAndCleansPartialAndReleasesGrant() {
        val root = tmp.newFolder("staging")
        val dest = File(root, "partial.bin")
        val grant = FakeGrant()
        val oversizedStream = ByteArrayInputStream(ByteArray(1024))
        var threw = false
        try {
            withDragGrant(grant) {
                DragDropStaging.copyBounded(oversizedStream, dest, maxFileBytes = 512)
            }
        } catch (_: IOException) {
            threw = true
        }
        assertTrue(threw)
        assertFalse(dest.exists())
        assertEquals(1, grant.releases.get())
    }

    @Test
    fun multiItemFailureCleansAllPartialFilesAndReleasesGrant() =
        runBlocking {
            val root = tmp.newFolder("staging-multi")
            val tasks = TaskCenter()
            val importer = DragDropImporter(root, tasks)
            val grant = FakeGrant()
            val sources =
                listOf(
                    DropImportSource("first.txt", "text/plain") { ByteArrayInputStream("ok".toByteArray()) },
                    DropImportSource("second.txt", "text/plain") {
                        object : InputStream() {
                            override fun read(): Int = throw IOException("permission lost")
                        }
                    },
                )
            val res = importer.importSources(sources, grant, "Test import")
            assertTrue(res.isFailure)
            assertEquals(1, grant.releases.get())
            assertEquals(0, root.listFiles()?.size ?: 0)
            val record = tasks.tasks.value.single()
            assertEquals(TaskState.FAILED, record.state)
        }

    @Test
    fun cancelledFirstDropLeavesSecondDropIndependent() =
        runBlocking {
            val root = tmp.newFolder("staging-cancel")
            val tasks = TaskCenter()
            val importer = DragDropImporter(root, tasks)
            val grant1 = FakeGrant()
            val grant2 = FakeGrant()
            val cancelSources =
                listOf(
                    DropImportSource("a.txt", "text/plain") {
                        object : InputStream() {
                            override fun read(): Int = throw CancellationException("cancelled")
                        }
                    },
                )
            var cancelled = false
            try {
                importer.importSources(cancelSources, grant1, "First")
            } catch (_: CancellationException) {
                cancelled = true
            }
            assertTrue(cancelled)
            assertEquals(1, grant1.releases.get())
            assertEquals(0, root.listFiles()?.size ?: 0)

            val okSources = listOf(DropImportSource("../evil.txt", "text/plain") { ByteArrayInputStream("good".toByteArray()) })
            val second = importer.importSources(okSources, grant2, "Second")
            assertTrue(second.isSuccess)
            assertEquals(1, grant2.releases.get())
            val staged = second.getOrThrow().single()
            assertEquals("evil.txt", staged.originalName)
            assertTrue(staged.stagedFile.isFile)
            assertEquals("good", staged.stagedFile.readText())
        }
}
