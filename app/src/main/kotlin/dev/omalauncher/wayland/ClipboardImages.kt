package dev.omalauncher.wayland

import android.util.Log
import dev.omalauncher.system.copyUpTo
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private const val TAG = "wl.clipboard"

object ClipboardImages {
    const val MAX_BYTES = 32L * 1024 * 1024

    private val EXTENSIONS = linkedMapOf("image/png" to "png", "image/jpeg" to "jpg", "image/webp" to "webp")

    fun pick(offered: Collection<String>): String? = EXTENSIONS.keys.firstOrNull { it in offered }

    fun fileName(
        mime: String,
        time: LocalDateTime,
    ): String? = EXTENSIONS[mime]?.let { "clip-${time.format(NAME_TIME)}.$it" }

    private val NAME_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
}

class ClipboardImageStore(
    private val dir: File,
    private val maxBytes: Long = ClipboardImages.MAX_BYTES,
) {
    @Synchronized
    fun store(
        content: InputStream,
        mime: String,
        time: LocalDateTime = LocalDateTime.now(),
    ): File? {
        val name = ClipboardImages.fileName(mime, time) ?: return null
        val file = File(dir, name)
        val kept =
            try {
                dir.mkdirs()
                file.outputStream().use { content.copyUpTo(it, maxBytes) }
            } catch (e: IOException) {
                Log.w(TAG, "keeping the copied image failed", e)
                false
            }
        if (!kept) {
            file.delete()
            return null
        }
        dir.listFiles()?.forEach { if (it != file) it.delete() }
        return file
    }
}
