package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Random
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

class BackupTamperTest {
    @get:Rule val tmp = TemporaryFolder()

    private val manifest = Manifest(source = Manifest.Source.APP, created = 1L, sections = emptyList())
    private val plainHeader = BackupFormat.MAGIC + byteArrayOf(BackupFormat.ENVELOPE.toByte(), 0)
    private val part = BackupFormat.CHUNK_BYTES + BackupFormat.TAG_BYTES
    private val encryptedHeader = 6 + BackupFormat.SALT_BYTES + 4

    private fun pass() = "pass".toCharArray()

    private fun bigData() = ByteArray(3 * BackupFormat.CHUNK_BYTES + 1000).also { Random(7).nextBytes(it) }

    private fun writeEncrypted(name: String, data: ByteArray): File {
        val file = File(tmp.root, name)
        BackupWriter.write(
            file,
            manifest,
            listOf(Item.Regular("guest/data.bin", data.size.toLong()) { ByteArrayInputStream(data) }),
            pass(),
            iterations = 1_000,
        )
        return file
    }

    private fun craft(
        file: File,
        entries: List<Pair<String, ByteArray>>,
    ) {
        val payload = ByteArrayOutputStream()
        GZIPOutputStream(payload).use { gz ->
            TarArchiveOutputStream(gz, "UTF-8").use { tar ->
                for ((name, bytes) in entries) {
                    val entry = TarArchiveEntry(name, true)
                    entry.size = bytes.size.toLong()
                    tar.putArchiveEntry(entry)
                    tar.write(bytes)
                    tar.closeArchiveEntry()
                }
            }
        }
        file.writeBytes(plainHeader + payload.toByteArray())
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun body(vararg extra: Pair<String, ByteArray>) = listOf(BackupFormat.MANIFEST to manifest.toJson()) + extra

    private fun refusal(file: File, passphrase: CharArray? = null): Reason =
        (assertThrows(BackupException::class.java) { BackupReader.open(file, passphrase) }).reason

    @Test
    fun wrongPassphraseIsRefused() {
        val file = writeEncrypted("wrong.omabackup", bigData())
        assertEquals(Reason.PASSPHRASE_WRONG, refusal(file, "guess".toCharArray()))
    }

    @Test
    fun anEncryptedBackupNeedsAPassphrase() {
        assertEquals(Reason.PASSPHRASE_NEEDED, refusal(writeEncrypted("none.omabackup", bigData())))
    }

    @Test
    fun aChangedByteInsideAPartIsDamaged() {
        val file = writeEncrypted("flipped.omabackup", bigData())
        val bytes = file.readBytes()
        bytes[encryptedHeader + 2 * part + 100] = (bytes[encryptedHeader + 2 * part + 100].toInt() xor 1).toByte()
        file.writeBytes(bytes)
        assertEquals(Reason.DAMAGED, refusal(file, pass()))
    }

    @Test
    fun aBackupCutOffAfterItsPartsIsDamaged() {
        val file = writeEncrypted("cut.omabackup", bigData())
        file.writeBytes(file.readBytes().copyOf(encryptedHeader + 2 * part))
        assertEquals(Reason.DAMAGED, refusal(file, pass()))
    }

    @Test
    fun bytesAddedAfterTheLastPartAreDamaged() {
        val file = writeEncrypted("extra.omabackup", bigData())
        file.writeBytes(file.readBytes() + byteArrayOf(0))
        assertEquals(Reason.DAMAGED, refusal(file, pass()))
    }

    @Test
    fun aChangedFileInAPlainBackupFailsItsChecksum() {
        val file = File(tmp.root, "plain.omabackup")
        BackupWriter.write(file, manifest, listOf(Item.Regular("launcher/a.txt", 19) { "hello-world-content".byteInputStream() }))
        val bytes = file.readBytes()
        val tar = GZIPInputStream(ByteArrayInputStream(bytes, plainHeader.size, bytes.size - plainHeader.size)).readBytes()
        val at = String(tar, Charsets.ISO_8859_1).indexOf("hello-world-content")
        "hello-world-CONTENT".toByteArray().copyInto(tar, at)
        val out = ByteArrayOutputStream().apply { GZIPOutputStream(this).use { it.write(tar) } }
        file.writeBytes(plainHeader + out.toByteArray())
        assertEquals(Reason.CHECKSUM, refusal(file))
    }

    @Test
    fun aNewerEnvelopeIsRefused() {
        val file = File(tmp.root, "envelope.omabackup")
        BackupWriter.write(file, manifest, emptyList())
        val bytes = file.readBytes()
        bytes[4] = 2
        file.writeBytes(bytes)
        assertEquals(Reason.NEWER_FORMAT, refusal(file))
    }

    @Test
    fun aNewerManifestFormatIsRefusedBeforeAnythingElseIsRead() {
        val file = File(tmp.root, "format.omabackup")
        BackupWriter.write(file, manifest.copy(format = BackupFormat.FORMAT + 1), emptyList())
        assertEquals(Reason.NEWER_FORMAT, refusal(file))
    }

    @Test
    fun aFileThatIsNotABackupIsRefused() {
        val text = File(tmp.root, "text.omabackup").apply { writeText("not a backup at all") }
        val empty = File(tmp.root, "empty.omabackup").apply { writeBytes(ByteArray(0)) }
        assertEquals(Reason.NOT_A_BACKUP, refusal(text))
        assertEquals(Reason.NOT_A_BACKUP, refusal(empty))
    }

    @Test
    fun unsafeEntriesAreRefused() {
        val content = "x".toByteArray()
        val names =
            listOf(
                "launcher/../../escape",
                "/launcher/absolute",
                "guest//double",
                "other/outside",
                "omabackup.json",
                "launcher/a/../b",
            )
        for (name in names) {
            val file = File(tmp.root, "unsafe.omabackup")
            craft(file, body(name to content))
            assertEquals(name, Reason.UNSAFE_ENTRY, refusal(file))
        }
        val repeated = File(tmp.root, "repeated.omabackup")
        craft(repeated, body("launcher/a" to content, "launcher/a" to content))
        assertEquals(Reason.UNSAFE_ENTRY, refusal(repeated))
    }

    @Test
    fun manifestMustBeTheFirstEntry() {
        val file = File(tmp.root, "order.omabackup")
        craft(file, listOf("launcher/a" to "x".toByteArray()))
        assertEquals(Reason.NOT_A_BACKUP, refusal(file))
    }

    @Test
    fun aBackupWithoutChecksumsIsDamaged() {
        val file = File(tmp.root, "nosums.omabackup")
        craft(file, body("launcher/a" to "x".toByteArray()))
        assertEquals(Reason.DAMAGED, refusal(file))
    }

    @Test
    fun checksumsListingAMissingFileIsAMismatch() {
        val file = File(tmp.root, "ghost.omabackup")
        val sums = "${sha("x".toByteArray())}  launcher/a\n${sha(ByteArray(0))}  launcher/ghost\n".toByteArray()
        craft(file, body("launcher/a" to "x".toByteArray(), BackupFormat.CHECKSUMS to sums))
        assertEquals(Reason.CHECKSUM, refusal(file))
    }

    @Test
    fun tooManyEntriesAreRefused() {
        val file = File(tmp.root, "many.omabackup")
        BackupWriter.write(
            file,
            manifest,
            listOf(Item.Regular("launcher/a", 1) { ByteArrayInputStream(ByteArray(1)) }, Item.Regular("launcher/b", 1) { ByteArrayInputStream(ByteArray(1)) }),
        )
        val limited = assertThrows(BackupException::class.java) { BackupReader.open(file, null, Limits(maxEntries = 1)) }
        assertEquals(Reason.LIMIT, limited.reason)
    }

    @Test
    fun tooManyBytesAreRefused() {
        val file = File(tmp.root, "big.omabackup")
        BackupWriter.write(file, manifest, listOf(Item.Regular("launcher/a", 100) { ByteArrayInputStream(ByteArray(100)) }))
        val limited = assertThrows(BackupException::class.java) { BackupReader.open(file, null, Limits(maxBytes = 10)) }
        assertEquals(Reason.LIMIT, limited.reason)
    }
}
