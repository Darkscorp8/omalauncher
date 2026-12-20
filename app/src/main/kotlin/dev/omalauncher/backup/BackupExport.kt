package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

object BackupExport {
    interface Destination {
        fun openWrite(): OutputStream

        fun openRead(): InputStream

        fun remove()
    }

    private data class Fingerprint(
        val length: Long,
        val sha256: String,
    )

    fun create(
        file: File,
        plan: Plan,
        passphrase: CharArray?,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
    ): Plan {
        var current = plan
        val retried = HashSet<String>()
        while (true) {
            try {
                BackupWriter.write(file, current.manifest(), current.entries.map { it.item }, passphrase, onProgress = onProgress)
                return current
            } catch (e: ChangedWhileBackingUp) {
                if (retried.add(e.path)) continue
                current = current.dropping(e.path)
            }
        }
    }

    fun check(
        file: File,
        passphrase: CharArray?,
    ): BackupArchive {
        val backup = BackupReader.open(file, passphrase)
        backup.read { _, input -> input.drain() }
        return backup
    }

    fun publish(
        checked: File,
        destination: Destination,
    ) {
        val expected = checked.inputStream().use(::fingerprint)
        destination.openWrite().use { out -> checked.inputStream().use { it.copyTo(out) } }
        val saved = destination.openRead().use(::fingerprint)
        if (saved != expected) throw BackupException(Reason.CHECKSUM, "the saved file does not match the checked backup")
    }

    private fun fingerprint(input: InputStream): Fingerprint {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BackupFormat.COPY_BYTES)
        var length = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
            length += n
        }
        return Fingerprint(length, digest.digest().hex())
    }

    private fun InputStream.drain() {
        val buffer = ByteArray(BackupFormat.COPY_BYTES)
        while (read(buffer) >= 0) continue
    }
}
