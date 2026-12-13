package dev.omalauncher.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream

class BackupExportTest {
    @get:Rule val tmp = TemporaryFolder()

    private val content = "launcher bytes".toByteArray()

    private fun plan(vararg items: Entry) = Plan(created = 1L, appVersionCode = 7, entries = items.toList(), left = emptyList(), notes = emptyList())

    private fun steady(path: String) = Entry("home-layout", Area.HOME, Item.Regular(path, content.size.toLong()) { ByteArrayInputStream(content) })

    private fun fileDestination(target: File) =
        object : BackupExport.Destination {
            override fun openWrite(): OutputStream = FileOutputStream(target)

            override fun openRead(): InputStream = FileInputStream(target)

            override fun remove() {
                target.delete()
            }
        }

    @Test
    fun aFileThatKeepsChangingIsRetriedOnceThenLeftOutAndSaidSo() {
        var opens = 0
        val changing =
            Entry("home-layout", Area.HOME, Item.Regular("launcher/home/moving.bin", 10L) {
                opens++
                ByteArrayInputStream(ByteArray(4))
            })
        val archive = File(tmp.root, "a.omabackup")

        val written = BackupExport.create(archive, plan(steady("launcher/home/still.bin"), changing), passphrase = null)

        assertEquals(2, opens)
        assertEquals(listOf("launcher/home/still.bin"), written.entries.map { it.item.path })
        assertEquals(listOf("home-layout: changed while it was copied, so it was left out (launcher/home/moving.bin)"), written.manifest().lost)
        val backup = BackupExport.check(archive, passphrase = null)
        assertEquals(listOf("launcher/home/still.bin"), backup.members.filter { it.type == Member.Type.FILE }.map { it.path })
        assertEquals(written.manifest().lost, backup.manifest.lost)
    }

    @Test
    fun aFileThatChangesOnceIsIncludedAfterTheRetry() {
        var opens = 0
        val flaky =
            Entry("home-layout", Area.HOME, Item.Regular("launcher/home/flaky.bin", content.size.toLong()) {
                opens++
                ByteArrayInputStream(if (opens == 1) ByteArray(2) else content)
            })
        val archive = File(tmp.root, "b.omabackup")

        val written = BackupExport.create(archive, plan(flaky), passphrase = null)

        assertEquals(2, opens)
        assertTrue(written.left.isEmpty())
        val backup = BackupExport.check(archive, passphrase = null)
        val seen = HashMap<String, ByteArray>()
        backup.read { member, input -> seen[member.path] = input.readBytes() }
        assertArrayEquals(content, seen.getValue("launcher/home/flaky.bin"))
    }

    @Test
    fun aMissingFileIsTreatedAsChangedWhileItWasCopied() {
        val gone = File(tmp.root, "gone.bin")
        val entry = Entry("home-layout", Area.HOME, Item.Regular.of("launcher/home/gone.bin", gone))
        val archive = File(tmp.root, "c.omabackup")

        val written = BackupExport.create(archive, plan(entry), passphrase = null)

        assertTrue(written.entries.isEmpty())
        assertEquals(1, written.left.size)
    }

    @Test
    fun publishCopiesTheCheckedArchiveAndKeepsItIntact() {
        val archive = File(tmp.root, "checked.omabackup")
        BackupExport.create(archive, plan(steady("launcher/home/a.bin")), passphrase = null)
        val target = File(tmp.root, "chosen.omabackup")

        BackupExport.publish(archive, fileDestination(target))

        assertArrayEquals(archive.readBytes(), target.readBytes())
        BackupExport.check(target, passphrase = null)
    }

    @Test
    fun publishFailsWhenTheSavedCopyDiffersFromTheCheckedArchive() {
        val archive = File(tmp.root, "checked.omabackup")
        BackupExport.create(archive, plan(steady("launcher/home/a.bin")), passphrase = null)
        val target = File(tmp.root, "damaged.omabackup")
        val damaging =
            object : BackupExport.Destination {
                override fun openWrite(): OutputStream = FlippingStream(FileOutputStream(target))

                override fun openRead(): InputStream = FileInputStream(target)

                override fun remove() {
                    target.delete()
                }
            }

        val failure = assertThrows(BackupException::class.java) { BackupExport.publish(archive, damaging) }

        assertEquals(BackupException.Reason.CHECKSUM, failure.reason)
    }

    @Test
    fun anEncryptedArchiveIsCheckedWithItsPassphrase() {
        val archive = File(tmp.root, "secret.omabackup")
        BackupExport.create(archive, plan(steady("launcher/home/a.bin")), "pass".toCharArray(), onProgress = { _, _ -> })
        assertFalse(BackupExport.check(archive, "pass".toCharArray()).members.isEmpty())
    }

    private class FlippingStream(
        private val out: OutputStream,
    ) : OutputStream() {
        private var index = 0

        override fun write(b: Int) {
            out.write(if (index++ == 40) b xor 0x01 else b)
        }

        override fun close() {
            out.close()
        }
    }
}
