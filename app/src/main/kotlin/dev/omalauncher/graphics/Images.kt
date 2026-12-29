package dev.omalauncher.graphics

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.core.graphics.createBitmap
import com.caverock.androidsvg.RenderOptions
import com.caverock.androidsvg.SVG
import java.io.File
import java.io.FileDescriptor
import java.util.concurrent.Callable
import kotlin.math.roundToInt

data class Dimensions(
    val width: Int,
    val height: Int,
)

fun imageDimensions(file: File): Dimensions? = dimensionsOf { options -> BitmapFactory.decodeFile(file.path, options) }

fun imageDimensions(fd: FileDescriptor): Dimensions? = dimensionsOf { options -> BitmapFactory.decodeFileDescriptor(fd, null, options) }

fun imageDimensions(bytes: ByteArray): Dimensions? = dimensionsOf { options -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }

private fun dimensionsOf(read: (BitmapFactory.Options) -> Bitmap?): Dimensions? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    read(bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    return Dimensions(bounds.outWidth, bounds.outHeight)
}

fun sampleSize(
    size: Dimensions,
    minWidth: Int,
    minHeight: Int,
): Int {
    var sample = 1
    while (size.width / (sample * 2) >= minWidth && size.height / (sample * 2) >= minHeight) sample *= 2
    return sample
}

/** Running out of memory while decoding kills the process: [maxBytes] is checked before. */
fun decodeSampled(
    file: File,
    minWidth: Int,
    minHeight: Int = minWidth,
    maxBytes: Long = Long.MAX_VALUE,
): Bitmap? {
    val size = imageDimensions(file) ?: return null
    return decodeChecked(size, sampleSize(size, minWidth, minHeight), maxBytes) { options -> BitmapFactory.decodeFile(file.path, options) }
}

fun decodeSampled(
    bytes: ByteArray,
    minWidth: Int,
    minHeight: Int = minWidth,
    maxBytes: Long = Long.MAX_VALUE,
): Bitmap? {
    val size = imageDimensions(bytes) ?: return null
    return decodeChecked(size, sampleSize(size, minWidth, minHeight), maxBytes) { options -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }
}

fun decodeAt(
    file: File,
    size: Dimensions,
    sample: Int,
    maxBytes: Long = Long.MAX_VALUE,
): Bitmap? = decodeChecked(size, sample, maxBytes) { options -> BitmapFactory.decodeFile(file.path, options) }

fun decodeAt(
    fd: FileDescriptor,
    size: Dimensions,
    sample: Int,
    maxBytes: Long = Long.MAX_VALUE,
): Bitmap? = decodeChecked(size, sample, maxBytes) { options -> BitmapFactory.decodeFileDescriptor(fd, null, options) }

fun decodeAt(
    bytes: ByteArray,
    size: Dimensions,
    sample: Int,
    maxBytes: Long = Long.MAX_VALUE,
): Bitmap? = decodeChecked(size, sample, maxBytes) { options -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) }

private fun decodeChecked(
    size: Dimensions,
    sample: Int,
    maxBytes: Long,
    decode: (BitmapFactory.Options) -> Bitmap?,
): Bitmap? {
    if (4L * ceilDiv(size.width, sample) * ceilDiv(size.height, sample) > maxBytes) return null
    return decode(BitmapFactory.Options().apply { inSampleSize = sample })
}

private fun ceilDiv(
    a: Int,
    b: Int,
) = (a + b - 1) / b

fun decodeIcon(
    file: File,
    size: Int,
): Bitmap? {
    if (file.extension != "svg") return decodeSampled(file, size)
    return runCatching { renderSvg(file.inputStream().use { SVG.getFromInputStream(it) }, size, null) }.getOrNull()
}

fun decodeSvgIcon(
    svg: String,
    size: Int,
    color: Int,
): Bitmap? = runCatching { renderSvg(SVG.getFromString(svg), size, RenderOptions().css("svg { color: #%06x }".format(color and 0xffffff))) }.getOrNull()

fun decodeImageIcon(
    bytes: ByteArray,
    size: Int,
): Bitmap? {
    // A small PNG can hold a huge flat image.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= size) sample *= 2
    val src = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) }.getOrNull() ?: return null
    val scale = size.toFloat() / maxOf(src.width, src.height)
    val w = (src.width * scale).roundToInt().coerceAtLeast(1)
    val h = (src.height * scale).roundToInt().coerceAtLeast(1)
    return createBitmap(size, size).also { out ->
        Canvas(out).drawBitmap(src, null, Rect((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), Paint(Paint.FILTER_BITMAP_FLAG))
    }
}

private fun renderSvg(
    svg: SVG,
    size: Int,
    options: RenderOptions?,
): Bitmap {
    if (svg.documentViewBox == null && svg.documentWidth > 0 && svg.documentHeight > 0) {
        svg.setDocumentViewBox(0f, 0f, svg.documentWidth, svg.documentHeight)
    }
    svg.setDocumentWidth("100%")
    svg.setDocumentHeight("100%")
    return createBitmap(size, size).also { svg.renderToCanvas(Canvas(it), options) }
}

private const val MAX_SCREEN_SIDE = 8192

internal fun screenScale(
    width: Int,
    height: Int,
    side: Int,
): Float = minOf(side.toFloat() / minOf(width, height), MAX_SCREEN_SIDE.toFloat() / maxOf(width, height))

/** A hardware bitmap needs no upload on the first frame. */
fun decodeForScreen(
    file: File,
    context: Context,
): Bitmap? {
    val side = screenDecodeSide(context)
    return runCatching { decodeScreenSource(ImageDecoder.createSource(file), side) }.getOrNull()
}

internal fun screenDecodeSide(context: Context): Int {
    val screen = context.resources.displayMetrics
    return maxOf(screen.widthPixels, screen.heightPixels) * 3 / 4
}

private fun decodeScreenSource(source: ImageDecoder.Source, side: Int): Bitmap =
    ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        val w = info.size.width
        val h = info.size.height
        val scale = screenScale(w, h, side)
        if (scale < 1f) decoder.setTargetSize((w * scale).roundToInt(), (h * scale).roundToInt())
        decoder.allocator = ImageDecoder.ALLOCATOR_HARDWARE
    }

private val screenRasters by lazy {
    ScreenRasterCache(
        probe = ::imageFileRevision,
        decode = { file, revision, side ->
            runCatching {
                ImageFileSource(file, revision).read(discard = Bitmap::recycle) { input ->
                    val source = ImageDecoder.createSource(Callable {
                        AssetFileDescriptor(ParcelFileDescriptor.dup(input.fd), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                    })
                    decodeScreenSource(source, side)
                }
            }.getOrNull()
        },
        usable = { !it.isRecycled },
        discard = Bitmap::recycle,
    )
}

internal suspend fun sharedScreenRaster(file: File, side: Int): Bitmap? = screenRasters.get(file, side)

class WallpaperPosition(
    val scale: Float,
    val x: Float,
    val y: Float,
)

fun placeWallpaper(
    bmpW: Int,
    bmpH: Int,
    w: Int,
    h: Int,
    offset: Float,
): WallpaperPosition {
    val scale = maxOf(w.toFloat() / bmpW, h.toFloat() / bmpH)
    val hidden = bmpW * scale - w
    val travel = minOf(hidden, w / 2f)
    return WallpaperPosition(
        scale,
        x = -((hidden - travel) / 2 + travel * offset.coerceIn(0f, 1f)),
        y = -(bmpH * scale - h) / 2,
    )
}

fun DrawScope.drawWallpaper(
    image: ImageBitmap,
    offset: Float,
) {
    val at = placeWallpaper(image.width, image.height, size.width.toInt(), size.height.toInt(), offset)
    withTransform({
        clipRect()
        translate(at.x, at.y)
        scale(at.scale, at.scale, Offset.Zero)
    }) {
        drawImage(image, filterQuality = FilterQuality.Medium)
    }
}
