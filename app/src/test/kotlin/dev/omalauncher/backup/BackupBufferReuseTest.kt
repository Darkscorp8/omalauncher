package dev.omalauncher.backup

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.Random

class BackupBufferReuseTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun hexKeepsEveryUnsignedByteAndLeadingZero() {
        val data = ByteArray(256) { it.toByte() }
        assertEquals(data.joinToString("") { "%02x".format(it) }, data.hex())
        assertEquals("", byteArrayOf().hex())
    }

    @Test
    fun mixedMemberSizesPartialReadsAndProgressStayExact() {
        val block = BackupFormat.COPY_BYTES
        val sizes = listOf(block + 19, 1, 0, block - 1, 2 * block + 7, 2, block, 0, 31)
        val data = sizes.mapIndexed { index, size -> ByteArray(size).also { Random(index.toLong()).nextBytes(it) } }
        val manifest = Manifest(Manifest.Source.APP, 1L, listOf("guest"))
        val items = listOf(Item.Directory("guest/home"), Item.Link("guest/home/link", "target")) +
            data.mapIndexed { index, bytes -> Item.Regular("guest/home/$index", bytes.size.toLong()) { ByteArrayInputStream(bytes) } }
        val expectedProgress = mutableListOf<Pair<Long, Long>>()
        val total = sizes.sum().toLong()
        var done = 0L
        for (size in sizes) {
            var left = size
            while (left > 0) {
                val n = minOf(left, block)
                done += n
                left -= n
                expectedProgress += done to total
            }
        }
        for (encrypted in listOf(false, true)) {
            val passphrase = if (encrypted) "pass".toCharArray() else null
            val file = tmp.newFile("mixed-$encrypted")
            val progress = mutableListOf<Pair<Long, Long>>()
            BackupWriter.write(file, manifest, items, passphrase, iterations = 1000) { bytes, all -> progress += bytes to all }
            assertEquals(expectedProgress, progress)
            val archive = BackupReader.open(file, passphrase)
            assertEquals(manifest, archive.manifest)
            assertEquals(items.map { it.path }, archive.members.map { it.path })
            val files = archive.members.filter { it.type == Member.Type.FILE }
            assertEquals(data.map { MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { b -> "%02x".format(b) } }, files.map { it.sha256 })
            var seen = 0
            archive.read { member, input ->
                if (member.type == Member.Type.FILE) {
                    val bytes = data[seen++]
                    if (seen % 3 == 0) assertArrayEquals(bytes, input.readBytes())
                    else if (bytes.isNotEmpty()) assertEquals(bytes[0].toInt() and 255, input.read())
                }
            }
            assertEquals(data.size, seen)
            seen = 0
            archive.read { member, input ->
                if (member.type == Member.Type.FILE) assertArrayEquals(data[seen++], input.readBytes())
            }
            assertEquals(data.size, seen)
            assertTrue(file.length() > 0)
        }
    }
}
