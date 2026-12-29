package dev.omalauncher.graphics

import androidx.annotation.WorkerThread
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

object Thumbnails {
    private const val MAX_IMAGE_BYTES = 4L * 1024 * 1024

    private val cache = ThumbnailCache(
        probe = ::imageFileRevision,
        decode = ::decodeThumbnail,
        discard = { it.asAndroidBitmap().recycle() },
    )

    fun cached(name: String, width: Int): ImageBitmap? = cache.cached(name, width)

    fun forget(name: String, width: Int) = cache.forget(name, width)

    @WorkerThread
    suspend fun load(name: String, file: File, width: Int): ImageBitmap? = cache.load(name, file, width)

    private fun decodeThumbnail(file: File, revision: ImageFileRevision, width: Int): ThumbnailPayload<ImageBitmap>? =
        runCatching {
            val source = ImageFileSource(file, revision)
            val bitmap = source.read(discard = android.graphics.Bitmap::recycle) { input ->
                val size = imageDimensions(input.fd) ?: return@read null
                val sample = thumbnailSample(size, width, MAX_IMAGE_BYTES) ?: return@read null
                input.channel.position(0)
                decodeAt(input.fd, size, sample, MAX_IMAGE_BYTES)
            } ?: return null
            val bytes = bitmap.allocationByteCount.toLong()
            if (bytes !in 1L..MAX_IMAGE_BYTES) {
                bitmap.recycle()
                return null
            }
            ThumbnailPayload(bitmap.asImageBitmap(), bytes)
        }.getOrNull()
}
