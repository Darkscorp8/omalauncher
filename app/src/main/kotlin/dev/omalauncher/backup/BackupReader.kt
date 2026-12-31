package dev.omalauncher.backup

import dev.omalauncher.backup.BackupException.Reason
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.crypto.SecretKey

data class Member(
    val path: String,
    val type: Type,
    val size: Long,
    val mode: Int,
    val target: String?,
    val sha256: String?,
) {
    enum class Type { FILE, DIRECTORY, LINK }
}

class BackupArchive internal constructor(
    private val file: File,
    private val header: Header,
    private val key: SecretKey?,
    val manifest: Manifest,
    val members: List<Member>,
) {
    val encrypted: Boolean get() = header.salt != null

    fun read(visit: (Member, InputStream) -> Unit) {
        walk(file, header, key) { tar ->
            var index = 0
            val buffer = ByteArray(BackupFormat.COPY_BYTES)
            while (true) {
                val entry = tar.nextEntry ?: break
                if (entry.name == BackupFormat.MANIFEST || entry.name == BackupFormat.CHECKSUMS) continue
                val member = members.getOrNull(index++) ?: throw changed()
                if (member.path != entry.name.removeSuffix("/")) throw changed()
                val digest = MessageDigest.getInstance("SHA-256")
                val content = DigestInputStream(tar.unclosed(), digest)
                visit(member, content)
                content.drainAll(buffer)
                if (member.sha256 != null && digest.digest().hex() != member.sha256) {
                    throw BackupException(Reason.CHECKSUM, "${member.path} changed after it was verified")
                }
            }
            if (index != members.size) throw changed()
        }
    }

    private fun changed() = BackupException(Reason.DAMAGED, "the backup changed after it was verified")
}

object BackupReader {
    fun open(
        file: File,
        passphrase: CharArray? = null,
        limits: Limits = Limits(),
    ): BackupArchive {
        val header = file.inputStream().buffered().use { Header.read(it) }
        val key =
            header.salt?.let {
                header.key(passphrase ?: throw BackupException(Reason.PASSPHRASE_NEEDED, "this backup is encrypted: a passphrase is needed"))
            }
        val (manifest, members) = walk(file, header, key) { tar -> inspect(tar, limits) }
        return BackupArchive(file, header, key, manifest, members)
    }

    private fun inspect(
        tar: TarArchiveInputStream,
        limits: Limits,
    ): Pair<Manifest, List<Member>> {
        val first = tar.nextEntry ?: throw BackupException(Reason.NOT_A_BACKUP, "the backup is empty")
        if (first.name != BackupFormat.MANIFEST || !first.isFile) {
            throw BackupException(Reason.NOT_A_BACKUP, "${BackupFormat.MANIFEST} must be the first entry")
        }
        if (first.size > BackupFormat.MAX_MANIFEST_BYTES) throw BackupException(Reason.LIMIT, "${BackupFormat.MANIFEST} is too large")
        val manifest = Manifest.parse(tar.exactly(first.size.toInt()))

        val members = ArrayList<Member>()
        val paths = HashSet<String>()
        var checksums: Map<String, String>? = null
        var bytes = 0L
        val buffer = ByteArray(BackupFormat.COPY_BYTES)
        while (true) {
            val entry = tar.nextEntry ?: break
            if (checksums != null) throw BackupException(Reason.DAMAGED, "${BackupFormat.CHECKSUMS} must be the last entry")
            if (entry.name == BackupFormat.CHECKSUMS) {
                if (!entry.isFile) throw BackupException(Reason.UNSAFE_ENTRY, "${BackupFormat.CHECKSUMS} must be a file")
                if (entry.size > BackupFormat.MAX_CHECKSUM_BYTES) throw BackupException(Reason.LIMIT, "${BackupFormat.CHECKSUMS} is too large")
                checksums = parseChecksums(tar.exactly(entry.size.toInt()))
                continue
            }
            if (members.size >= limits.maxEntries) throw BackupException(Reason.LIMIT, "the backup has more than ${limits.maxEntries} entries")
            val path = entry.name.removeSuffix("/")
            if (!isSafePath(path) || !paths.add(path)) throw BackupException(Reason.UNSAFE_ENTRY, "unsafe or repeated entry ${entry.name}")
            members +=
                when {
                    entry.isDirectory -> Member(path, Member.Type.DIRECTORY, 0, entry.mode, null, null)
                    entry.isSymbolicLink -> Member(path, Member.Type.LINK, 0, entry.mode, entry.linkName, null)
                    entry.isFile -> {
                        bytes += entry.size
                        if (bytes > limits.maxBytes) throw BackupException(Reason.LIMIT, "the backup holds more than ${limits.maxBytes} bytes")
                        Member(path, Member.Type.FILE, entry.size, entry.mode, null, tar.sha256(buffer))
                    }
                    else -> throw BackupException(Reason.UNSAFE_ENTRY, "${entry.name} is neither a file, a folder nor a link")
                }
        }

        val sums = checksums ?: throw BackupException(Reason.DAMAGED, "${BackupFormat.CHECKSUMS} is missing")
        val files = members.filter { it.type == Member.Type.FILE }
        files.firstOrNull { sums[it.path] != it.sha256 }?.let {
            throw BackupException(Reason.CHECKSUM, "${it.path} does not match ${BackupFormat.CHECKSUMS}")
        }
        (sums.keys - files.map { it.path }.toSet()).firstOrNull()?.let {
            throw BackupException(Reason.CHECKSUM, "${BackupFormat.CHECKSUMS} lists $it, which is not in the backup")
        }
        return manifest to members
    }

    private fun parseChecksums(bytes: ByteArray): Map<String, String> {
        val sums = LinkedHashMap<String, String>()
        for (line in String(bytes, Charsets.UTF_8).lines().filter { it.isNotEmpty() }) {
            val parts = line.split("  ", limit = 2)
            if (parts.size != 2 || !HEX.matches(parts[0])) throw BackupException(Reason.DAMAGED, "malformed line in ${BackupFormat.CHECKSUMS}")
            val path = parts[1]
            if (!isSafePath(path)) throw BackupException(Reason.UNSAFE_ENTRY, "unsafe path $path in ${BackupFormat.CHECKSUMS}")
            if (sums.put(path, parts[0]) != null) throw BackupException(Reason.DAMAGED, "$path is listed twice in ${BackupFormat.CHECKSUMS}")
        }
        return sums
    }

    private val HEX = Regex("[0-9a-f]{64}")
}

private fun <T> walk(
    file: File,
    header: Header,
    key: SecretKey?,
    body: (TarArchiveInputStream) -> T,
): T =
    try {
        file.inputStream().buffered().use { raw ->
            if (!Header.read(raw).bytes.contentEquals(header.bytes)) {
                throw BackupException(Reason.DAMAGED, "the backup changed while it was being read")
            }
            val payload = GZIPInputStream(if (key == null) raw else ChunkDecryptor(raw, key, header.bytes))
            TarArchiveInputStream(payload, "UTF-8").use { tar ->
                body(tar).also { payload.drainAll() }
            }
        }
    } catch (e: BackupException) {
        throw e
    } catch (e: IOException) {
        throw BackupException(Reason.DAMAGED, "the backup is damaged: ${e.message}").apply { initCause(e) }
    }

private fun InputStream.drainAll(buffer: ByteArray = ByteArray(BackupFormat.COPY_BYTES)) {
    while (read(buffer) >= 0) continue
}

private fun InputStream.sha256(buffer: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(this, digest).drainAll(buffer)
    return digest.digest().hex()
}

private fun InputStream.exactly(size: Int): ByteArray = ByteArray(size).also { DataInputStream(this).readFully(it) }

private fun InputStream.unclosed(): InputStream =
    object : FilterInputStream(this) {
        override fun close() {}
    }
