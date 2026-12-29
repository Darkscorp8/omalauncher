package dev.omalauncher.widgets.render

import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import android.graphics.ImageDecoder
import android.os.ParcelFileDescriptor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.omalauncher.graphics.ImageFileRevision
import dev.omalauncher.graphics.ImageFileSource
import dev.omalauncher.graphics.PixelsNative
import dev.omalauncher.graphics.imageFileRevision
import dev.omalauncher.ui.LocalEffectQuality
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.system.AccountingAccuracy
import dev.omalauncher.system.MemoryBudget
import dev.omalauncher.system.MemoryPool
import dev.omalauncher.system.PoolRole
import dev.omalauncher.system.ReclaimStage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class Backdrop(
    val file: () -> File?,
    val offset: () -> Float,
) {
    companion object {
        const val CENTERED = 0.5f
    }
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

internal object FrostCache {
    private data class Key(
        val file: File,
        val revision: ImageFileRevision,
        val side: Int,
    )

    private val rasters = FrostRasters(
        decode = ::decodeBase,
        make = ::make,
        discard = { it.asAndroidBitmap().recycle() },
    )

    fun register(budget: MemoryBudget) {
        budget.registerPool(
            object : MemoryPool {
                override val id = "frost-blur"
                override val role = PoolRole.CACHE
                override val accuracy = AccountingAccuracy.EXACT
                override val stage = ReclaimStage.STAGE_1_OBSOLETE_AND_UNUSED

                override fun bytes(): Long = totalBytes()

                override fun entries(): Int = rasters.entries()

                override fun reclaim(
                    targetBytes: Long,
                    aggressive: Boolean,
                ): Long = trimMemory()
            },
        )
    }

    fun totalBytes(): Long = rasters.bytes()

    fun trimMemory(): Long = rasters.trim()

    suspend fun get(file: File, radius: Int, side: Int): ImageBitmap? =
        withContext(Dispatchers.Default) {
            val revision = imageFileRevision(file) ?: return@withContext null
            val image = rasters.get(Key(file, revision, side), radius)
            image?.takeIf { imageFileRevision(file) == revision }
        }

    private fun decodeBase(key: Key): FrostPixels? =
        runCatching {
            val source = ImageFileSource(key.file, key.revision)
            if (!source.current()) return null
            ParcelFileDescriptor.open(key.file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                if (!source.opened(fd.fileDescriptor)) return null
                val decoderSource = ImageDecoder.createSource(Callable {
                    AssetFileDescriptor(ParcelFileDescriptor.dup(fd.fileDescriptor), 0, AssetFileDescriptor.UNKNOWN_LENGTH)
                })
                val bitmap = ImageDecoder.decodeBitmap(decoderSource) { decoder, info, _ ->
                    val (w, h) = frostTarget(info.size.width, info.size.height, key.side) ?: throw IOException("wallpaper dimensions exceed memory limits")
                    decoder.setTargetSize(w, h)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                try {
                    if (!source.opened(fd.fileDescriptor) || !source.current()) return null
                    val w = bitmap.width
                    val h = bitmap.height
                    val pixels = IntArray(w * h)
                    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                    FrostPixels(w, h, pixels)
                } finally {
                    bitmap.recycle()
                }
            }
        }.getOrNull()

    private fun make(pixels: FrostPixels, radius: Int): FrostValue<ImageBitmap>? =
        runCatching {
            val (w, h, px) = pixels
            if (!PixelsNative.frostBlur(px, w, h, radius)) blur(px, w, h, radius)
            val bitmap = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
            FrostValue(bitmap.asImageBitmap(), bitmap.allocationByteCount.toLong())
        }.getOrNull()

    /** Three box blurs come close to a gaussian. cpp/pixels.c does the same. */
    fun blur(px: IntArray, w: Int, h: Int, radius: Int) = blurFrostPixels(px, w, h, radius)

    fun radius(
        dp: Double,
        density: Float,
        scale: Int,
    ) = (dp * density / scale).roundToInt().coerceIn(1, 24)
}

@Composable
internal fun Modifier.frost(
    p: Props,
    corner: () -> Float,
): Modifier = frost(p.observe("frost")?.num() ?: 0.0, corner = corner)

@Composable
fun Modifier.frost(
    dp: Double,
    refract: Boolean = false,
    corner: () -> Float,
): Modifier {
    if (!(dp > 0)) return this
    val backdrop = LocalBackdrop.current ?: return this
    val file = backdrop.file() ?: return this
    val quality = LocalEffectQuality.current
    val scale = quality.blurScale
    val radius = FrostCache.radius(dp, LocalDensity.current.density, scale)
    val context = LocalContext.current
    LocalConfiguration.current
    val screen = context.resources.displayMetrics
    val side = min(screen.widthPixels, screen.heightPixels) / scale
    val image by produceState<ImageBitmap?>(null, file, radius, side) { value = FrostCache.get(file, radius, side) }
    return then(FrostElement(image ?: return this, backdrop, corner, refract && quality.glassEffects))
}

private data class FrostElement(
    val image: ImageBitmap,
    val backdrop: Backdrop,
    val corner: () -> Float,
    val refract: Boolean,
) : ModifierNodeElement<FrostNode>() {
    override fun create() = FrostNode(image, backdrop, corner, refract)

    override fun update(node: FrostNode) {
        if (node.image !== image || !refract) node.lens = null
        node.refract = refract
        node.image = image
        node.backdrop = backdrop
        node.corner = corner
        node.invalidateDraw()
    }
}

private class FrostNode(
    var image: ImageBitmap,
    var backdrop: Backdrop,
    var corner: () -> Float,
    var refract: Boolean,
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode {
    private val clip = Path()
    var lens: GlassLens? = null

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) = invalidateDraw()

    override fun ContentDrawScope.draw() {
        val coords = requireLayoutCoordinates()
        val pos = coords.positionInWindow()
        val placement = windowPlacement(image, backdrop, coords)
        val r = corner().dp.toPx()
        clip.reset()
        clip.addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r)))
        clipPath(clip) {
            if (refract && size.minDimension > 0f && r > 0f) {
                val mesh = lens ?: GlassLens(image.asAndroidBitmap()).also { lens = it }
                val radius = min(r, size.minDimension / 2f)
                drawIntoCanvas {
                    mesh.draw(it.nativeCanvas, size.width, size.height, radius, min(radius, 14.dp.toPx()), placement, pos)
                }
            } else {
                drawWindowImage(image, placement, pos, FilterQuality.Low)
            }
        }
        drawContent()
    }
}

private class GlassLens(bitmap: Bitmap) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    private val mesh = GlassMesh()

    fun draw(canvas: Canvas, width: Float, height: Float, radius: Float, band: Float, placement: BackdropPlacement, pos: Offset) {
        mesh.update(width, height, radius, band, placement.left, placement.top, placement.scale, pos.x, pos.y)
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, mesh.positions.size, mesh.positions, 0, mesh.texture, 0, null, 0, GlassMesh.indices, 0, GlassMesh.indices.size, paint)
    }
}

fun Modifier.backdropImage(
    image: ImageBitmap,
    backdrop: Backdrop,
): Modifier = then(BackdropImageElement(image, backdrop))

private data class BackdropImageElement(
    val image: ImageBitmap,
    val backdrop: Backdrop,
) : ModifierNodeElement<BackdropImageNode>() {
    override fun create() = BackdropImageNode(image, backdrop)

    override fun update(node: BackdropImageNode) {
        node.image = image
        node.backdrop = backdrop
        node.invalidateDraw()
    }
}

private class BackdropImageNode(
    var image: ImageBitmap,
    var backdrop: Backdrop,
) : Modifier.Node(),
    DrawModifierNode,
    GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) = invalidateDraw()

    override fun ContentDrawScope.draw() {
        val coords = requireLayoutCoordinates()
        val placement = windowPlacement(image, backdrop, coords)
        clipRect { drawWindowImage(image, placement, coords.positionInWindow(), FilterQuality.Medium) }
        drawContent()
    }
}

private fun windowPlacement(
    image: ImageBitmap,
    backdrop: Backdrop,
    coords: LayoutCoordinates,
): BackdropPlacement {
    val screen = coords.findRootCoordinates().size
    return backdropPlacement(image.width.toFloat(), image.height.toFloat(), screen.width.toFloat(), screen.height.toFloat(), backdrop.offset())
}

private fun DrawScope.drawWindowImage(
    image: ImageBitmap,
    placement: BackdropPlacement,
    windowPos: Offset,
    quality: FilterQuality,
) {
    drawImage(
        image,
        dstOffset =
            IntOffset(
                (-placement.left * placement.scale - windowPos.x).roundToInt(),
                (-placement.top * placement.scale - windowPos.y).roundToInt(),
            ),
        dstSize = IntSize((image.width * placement.scale).roundToInt(), (image.height * placement.scale).roundToInt()),
        filterQuality = quality,
    )
}

internal class BackdropPlacement(
    val scale: Float,
    val left: Float,
    val top: Float,
)

internal fun backdropPlacement(
    imageW: Float,
    imageH: Float,
    windowW: Float,
    windowH: Float,
    offset: Float,
): BackdropPlacement {
    val scale = max(windowW / imageW, windowH / imageH)
    val srcW = windowW / scale
    val srcH = windowH / scale
    val travel = min(imageW - srcW, srcW / 2)
    val left = (imageW - srcW - travel) / 2 + travel * offset.coerceIn(0f, 1f)
    val top = (imageH - srcH) / 2
    return BackdropPlacement(scale, left, top)
}
