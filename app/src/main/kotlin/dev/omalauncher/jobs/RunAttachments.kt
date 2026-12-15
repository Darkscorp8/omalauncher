package dev.omalauncher.jobs

import dev.omalauncher.storage.LauncherData
import java.io.File
import java.io.InputStream

data class AttachmentSource(
    val name: String,
    val mimeType: String? = null,
    val openStream: () -> InputStream,
)

object RunAttachments {
    const val DEFAULT_MAX_FILE_BYTES = 10L * 1024L * 1024L
    const val DEFAULT_MAX_TOTAL_BYTES = 25L * 1024L * 1024L

    fun sanitizeName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = base.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.')
        return cleaned.ifEmpty { "attachment" }.take(96)
    }

    fun stage(
        runDir: File,
        sources: List<AttachmentSource>,
        maxFileBytes: Long = DEFAULT_MAX_FILE_BYTES,
        maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    ): Result<List<RunAttachment>> {
        if (sources.isEmpty()) return Result.success(emptyList())
        val dir = File(runDir, "attachments").apply { mkdirs() }
        val staged = ArrayList<RunAttachment>(sources.size)
        var total = 0L
        return runCatching {
            val buf = ByteArray(16 * 1024)
            for (src in sources) {
                val baseName = sanitizeName(src.name)
                var dest = File(dir, baseName)
                var idx = 2
                while (dest.exists()) {
                    val dot = baseName.lastIndexOf('.')
                    val candidate =
                        if (dot > 0) {
                            "${baseName.substring(0, dot)}-$idx${baseName.substring(dot)}"
                        } else {
                            "$baseName-$idx"
                        }
                    dest = File(dir, candidate)
                    idx++
                }
                var written = 0L
                src.openStream().use { input ->
                    dest.outputStream().use { out ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            written += n
                            total += n
                            if (written > maxFileBytes) {
                                error("attachment ${src.name} exceeds ${maxFileBytes / (1024 * 1024)} MiB limit")
                            }
                            if (total > maxTotalBytes) {
                                error("total attachments exceed ${maxTotalBytes / (1024 * 1024)} MiB limit")
                            }
                            out.write(buf, 0, n)
                        }
                    }
                }
                staged +=
                    RunAttachment(
                        name = src.name,
                        stagedPath = dest.absolutePath,
                        bytes = written,
                        mimeType = src.mimeType,
                    )
            }
            staged
        }.onFailure {
            LauncherData.deleteTree(dir)
        }
    }

    fun promptWithAttachments(
        prompt: String,
        attachments: List<RunAttachment>,
    ): String {
        if (attachments.isEmpty()) return prompt
        val list = attachments.joinToString("\n") { "- ${it.name}: ${it.stagedPath} (${it.bytes} bytes)" }
        return "$prompt\n\nStaged attachments (read-only private copies):\n$list"
    }
}
