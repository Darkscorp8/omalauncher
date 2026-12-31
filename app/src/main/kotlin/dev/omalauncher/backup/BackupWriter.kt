package dev.omalauncher.backup

import dev.omalauncher.storage.AtomicFiles
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPOutputStream

sealed interface Item {
    val path: String

    class Regular(
        override val path: String,
        val size: Long,
        val mode: Int = 0b110_100_100,
        val open: () -> InputStream,
    ) : Item {
        companion object {
            fun of(
                path: String,
                file: File,
                mode: Int = 0b110_100_100,
            ) = Regular(path, file.length(), mode) { FileInputStream(file) }
        }
    }

    class Directory(
        override val path: String,
        val mode: Int = 0b111_101_101,
    ) : Item

    class Link(
        override val path: String,
        val target: String,
    ) : Item
}

class ChangedWhileBackingUp(
    val path: String,
) : IOException("$path changed while it was being backed up")

object BackupWriter {
    fun write(
        file: File,
        manifest: Manifest,
        items: List<Item>,
        passphrase: CharArray? = null,
        iterations: Int = BackupFormat.ITERATIONS,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
    ) {
        val paths = items.map { it.path }
        require(paths.all(::isSafePath) && paths.toSet().size == paths.size) {
            "backup paths must be unique and start with launcher/, prefs/ or guest/"
        }
        require(passphrase == null || passphrase.isNotEmpty()) { "a backup passphrase must not be empty" }
        require(iterations in 1..BackupFormat.MAX_ITERATIONS) { "iterations must be in 1..${BackupFormat.MAX_ITERATIONS}" }
        val total = items.sumOf { (it as? Item.Regular)?.size ?: 0L }
        val progress = Progress(total, onProgress)
        val salt = passphrase?.let { ByteArray(BackupFormat.SALT_BYTES).also(SecureRandom()::nextBytes) }
        val header = Header(salt, iterations)
        AtomicFiles.write(file) { out ->
            out.write(header.bytes)
            val key = passphrase?.let { header.key(it) }
            val payload: OutputStream = if (key == null) out else ChunkEncryptor(out, key, header.bytes)
            TarArchiveOutputStream(GZIPOutputStream(payload), "UTF-8").use { tar ->
                tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
                tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX)
                tar.setAddPaxHeadersForNonAsciiNames(true)
                tar.putBytes(BackupFormat.MANIFEST, manifest.toJson())
                val buffer = ByteArray(BackupFormat.COPY_BYTES)
                val sums = items.mapNotNull { tar.putItem(it, progress, buffer) }
                tar.putBytes(BackupFormat.CHECKSUMS, sums.joinToString("") { "$it\n" }.toByteArray(Charsets.UTF_8))
            }
        }
    }

    private fun TarArchiveOutputStream.putBytes(
        name: String,
        bytes: ByteArray,
    ) {
        val entry = TarArchiveEntry(name)
        entry.size = bytes.size.toLong()
        entry.mode = 0b110_100_100
        putArchiveEntry(entry)
        write(bytes)
        closeArchiveEntry()
    }

    private class Progress(
        val total: Long,
        val report: (done: Long, total: Long) -> Unit,
    ) {
        var done = 0L

        fun advance(bytes: Int) {
            done += bytes
            report(done, total)
        }
    }

    private fun TarArchiveOutputStream.putItem(
        item: Item,
        progress: Progress,
        buffer: ByteArray,
    ): String? =
        when (item) {
            is Item.Regular -> {
                val entry = TarArchiveEntry(item.path)
                entry.size = item.size
                entry.mode = item.mode
                putArchiveEntry(entry)
                val digest = MessageDigest.getInstance("SHA-256")
                val input =
                    try {
                        item.open()
                    } catch (e: FileNotFoundException) {
                        throw ChangedWhileBackingUp(item.path)
                    }
                input.use { copyExactly(it, this, item.size, digest, item.path, progress, buffer) }
                closeArchiveEntry()
                "${digest.digest().hex()}  ${item.path}"
            }
            is Item.Directory -> {
                val entry = TarArchiveEntry("${item.path}/")
                entry.mode = item.mode
                putArchiveEntry(entry)
                closeArchiveEntry()
                null
            }
            is Item.Link -> {
                val entry = TarArchiveEntry(item.path, TarConstants.LF_SYMLINK)
                entry.linkName = item.target
                putArchiveEntry(entry)
                closeArchiveEntry()
                null
            }
        }

    private fun copyExactly(
        input: InputStream,
        out: OutputStream,
        size: Long,
        digest: MessageDigest,
        path: String,
        progress: Progress,
        buffer: ByteArray,
    ) {
        var left = size
        while (left > 0) {
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (n < 0) throw ChangedWhileBackingUp(path)
            out.write(buffer, 0, n)
            digest.update(buffer, 0, n)
            left -= n
            progress.advance(n)
        }
        if (input.read() >= 0) throw ChangedWhileBackingUp(path)
    }
}
