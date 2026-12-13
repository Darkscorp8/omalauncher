package dev.omalauncher.backup

import java.io.IOException

object BackupFormat {
    const val FORMAT = 1
    const val ENVELOPE = 1
    val MAGIC = "OMAB".toByteArray(Charsets.US_ASCII)
    const val MANIFEST = "omabackup.json"
    const val CHECKSUMS = "SHA256SUMS"
    val ROOTS = setOf("launcher", "prefs", "guest")
    const val ITERATIONS = 600_000
    const val MAX_ITERATIONS = 10_000_000
    const val SALT_BYTES = 16
    const val CHUNK_BYTES = 64 * 1024
    const val TAG_BYTES = 16
    const val MAX_MANIFEST_BYTES = 1 shl 20
    const val MAX_CHECKSUM_BYTES = 256 shl 20
    const val COPY_BYTES = 64 * 1024
}

data class Limits(
    val maxEntries: Int = 500_000,
    val maxBytes: Long = 64L shl 30,
)

class BackupException(
    val reason: Reason,
    message: String,
) : IOException(message) {
    enum class Reason { NOT_A_BACKUP, NEWER_FORMAT, PASSPHRASE_NEEDED, PASSPHRASE_WRONG, DAMAGED, CHECKSUM, UNSAFE_ENTRY, LIMIT, CHANGED }
}

internal fun isSafePath(path: String): Boolean {
    if (path.isEmpty() || path.length > 4096 || path.startsWith("/") || path.endsWith("/")) return false
    if (path.any { it == '\\' || it < ' ' }) return false
    val parts = path.split('/')
    if (parts.any { it.isEmpty() || it == "." || it == ".." }) return false
    return parts.first() in BackupFormat.ROOTS
}

internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
