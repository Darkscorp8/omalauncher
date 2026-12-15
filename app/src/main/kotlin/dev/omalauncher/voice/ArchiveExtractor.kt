package dev.omalauncher.voice

import dev.omalauncher.storage.AtomicFiles
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

internal object ArchiveExtractor {
    const val DEFAULT_MAX_EXTRACTED_BYTES = 2L * 1024 * 1024 * 1024
    const val DEFAULT_MAX_ENTRIES = 1024

    fun extractTarBz2(
        archiveFile: File,
        targetDir: File,
        expectedFiles: List<String>,
        maxExtractedBytes: Long = DEFAULT_MAX_EXTRACTED_BYTES,
        maxEntries: Int = DEFAULT_MAX_ENTRIES,
        cancelled: () -> Boolean = { false },
    ) {
        val staging = File(targetDir, ".extracting")
        staging.deleteRecursively()
        staging.mkdirs()
        val stagingCanonical = staging.canonicalFile
        try {
            var entries = 0
            var totalBytes = 0L
            TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(archiveFile.inputStream(), 1 shl 16))).use { tar ->
                val buffer = ByteArray(256 * 1024)
                while (true) {
                    if (cancelled()) throw IOException("cancelled")
                    val entry = tar.nextEntry ?: break
                    entries++
                    if (entries > maxEntries) throw IOException("archive has too many entries")
                    if (entry.isSymbolicLink || entry.isLink) throw IOException("archive link not allowed: ${entry.name}")
                    val rel = entry.name.trimStart('/').trimEnd('/')
                    if (rel.isEmpty() || rel == ".") continue
                    val segments = rel.split('/', '\\')
                    if (segments.any { it == ".." || it.isEmpty() }) throw IOException("invalid archive path: ${entry.name}")
                    val dest = File(stagingCanonical, segments.joinToString(File.separator)).canonicalFile
                    if (dest != stagingCanonical && !dest.path.startsWith(stagingCanonical.path + File.separator)) {
                        throw IOException("archive path escapes target: ${entry.name}")
                    }
                    if (entry.isDirectory) {
                        dest.mkdirs()
                        continue
                    }
                    if (!entry.isFile) throw IOException("unsupported archive entry: ${entry.name}")
                    dest.parentFile?.mkdirs()
                    FileOutputStream(dest).use { out ->
                        while (true) {
                            if (cancelled()) throw IOException("cancelled")
                            val n = tar.read(buffer)
                            if (n < 0) break
                            totalBytes += n
                            if (totalBytes > maxExtractedBytes) throw IOException("archive exceeds size limit")
                            out.write(buffer, 0, n)
                        }
                    }
                }
            }
            for (rel in expectedFiles) {
                val src = File(stagingCanonical, rel)
                if (!src.isFile || src.length() <= 0L) throw IOException("missing expected file: $rel")
            }
            for (rel in expectedFiles) {
                val src = File(stagingCanonical, rel)
                val target = File(targetDir, rel)
                target.parentFile?.mkdirs()
                AtomicFiles.publish(src, target)
            }
        } finally {
            staging.deleteRecursively()
        }
    }
}
