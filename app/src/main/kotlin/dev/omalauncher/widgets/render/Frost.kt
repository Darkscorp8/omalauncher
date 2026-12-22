package dev.omalauncher.widgets.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import android.graphics.ImageDecoder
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.omalauncher.graphics.PixelsNative
import dev.omalauncher.ui.LocalEffectQuality
import dev.omalauncher.widgets.lang.num
import dev.omalauncher.system.AccountingAccuracy
import dev.omalauncher.system.MemoryBudget
import dev.omalauncher.system.MemoryPool
import dev.omalauncher.system.PoolRole
import dev.omalauncher.system.ReclaimStage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
        val file: String,
        val radius: Int,
        val scale: Int,
    )

    private val made = HashMap<Key, CompletableDeferred<ImageBitmap?>>()

    fun register(budget: MemoryBudget) {
        budget.registerPool(
            object : MemoryPool {
                override val id = "frost-blur"
                override val role = PoolRole.CACHE
                override val accuracy = AccountingAccuracy.EXACT
                override val stage = ReclaimStage.STAGE_1_OBSOLETE_AND_UNUSED

                override fun bytes(): Long = totalBytes()

                override fun entries(): Int = synchronized(made) { made.size }

                override fun reclaim(
                    targetBytes: Long,
                    aggressive: Boolean,
                ): Long = trimMemory()
            },
        )
    }

    fun totalBytes(): Long =
        synchronized(made) {
            var sum = 0L
            for (job in made.values) {
                val bmp = runCatching { if (job.isCompleted && !job.isCancelled) job.getCompleted() else null }.getOrNull() ?: continue
                sum += bmp.width.toLong() * bmp.height.toLong() * 4L
            }
            sum
        }

    fun trimMemory(): Long =
        synchronized(made) {
            var freed = 0L
            for (job in made.values) {
                val bmp = runCatching { if (job.isCompleted && !job.isCancelled) job.getCompleted() else null }.getOrNull() ?: continue
                freed += bmp.width.toLong() * bmp.height.toLong() * 4L
            }
            made.clear()
            freed
        }

    suspend fun get(
        file: File,
        radius: Int,
        scale: Int,
        context: Context,
    ): ImageBitmap? {
        val key = Key("${file.path}:${file.lastModified()}", radius, scale)
        val (job, mine) =
            synchronized(made) {
                made[key]?.let { it to false } ?: run {
                    made.keys.removeAll { it.file != key.file }
                    CompletableDeferred<ImageBitmap?>().also { made[key] = it } to true
                }
            }
        if (mine) {
            try {
                job.complete(withContext(Dispatchers.Default) { runCatching { make(file, radius, scale, context) }.getOrNull() })
            } finally {
                if (!job.isCompleted) {
                    synchronized(made) { if (made[key] === job) made.remove(key) }
                    job.complete(null)
                }
            }
        }
        return job.await()
    }

    private fun make(
        file: File,
        radius: Int,
        scale: Int,
        context: Context,
    ): ImageBitmap {
        val screen = context.resources.displayMetrics
        val side = min(screen.widthPixels, screen.heightPixels) / scale
        val bmp =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val factor = side.toFloat() / min(info.size.width, info.size.height)
                decoder.setTargetSize(max(1, (info.size.width * factor).roundToInt()), max(1, (info.size.height * factor).roundToInt()))
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        if (!PixelsNative.frostBlur(px, w, h, radius)) blur(px, w, h, radius)
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    /** Three box blurs come close to a gaussian. cpp/pixels.c does the same. */
    fun blur(
        px: IntArray,
        w: Int,
        h: Int,
        radius: Int,
    ) {
        val tmp = IntArray(w * h)
        repeat(3) {
            box(px, tmp, w, h, radius, 1, w)
            box(tmp, px, h, w, radius, w, 1)
        }
    }

    private fun box(
        src: IntArray,
        dst: IntArray,
        len: Int,
        lines: Int,
        r: Int,
        step: Int,
        stride: Int,
    ) {
        val n = 2 * r + 1
        for (line in 0 until lines) {
            val base = line * stride
            var a = 0
            var red = 0
            var g = 0
            var b = 0
            for (i in -r..r) {
                val c = src[base + i.coerceIn(0, len - 1) * step]
                a += c ushr 24
                red += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            for (i in 0 until len) {
                dst[base + i * step] = ((a / n) shl 24) or ((red / n) shl 16) or ((g / n) shl 8) or (b / n)
                val out = src[base + (i - r).coerceIn(0, len - 1) * step]
                val inn = src[base + (i + r + 1).coerceIn(0, len - 1) * step]
                a += (inn ushr 24) - (out ushr 24)
                red += ((inn shr 16) and 0xFF) - ((out shr 16) and 0xFF)
                g += ((inn shr 8) and 0xFF) - ((out shr 8) and 0xFF)
                b += (inn and 0xFF) - (out and 0xFF)
            }
        }
    }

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
    val image by produceState<ImageBitmap?>(null, file, radius, scale) { value = FrostCache.get(file, radius, scale, context) }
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

internal fun glassSample(
    x: Float,
    y: Float,
    width: Float,
    height: Float,
    radius: Float,
    band: Float,
): Offset {
    if (band <= 0f || radius <= 0f) return Offset(x, y)
    val dx = x - x.coerceIn(radius, max(radius, width - radius))
    val dy = y - y.coerceIn(radius, max(radius, height - radius))
    val length = kotlin.math.sqrt(dx * dx + dy * dy)
    if (length == 0f || radius - length >= band) return Offset(x, y)
    val t = (1f - (radius - length) / band).coerceIn(0f, 1f)
    val displacement = 0.85f * band * t * t / length
    return Offset(x + dx * displacement, y + dy * displacement)
}

private class GlassLens(bitmap: Bitmap) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    private val positions = FloatArray(SIDE * SIDE * 2)
    private val texture = FloatArray(positions.size)

    fun draw(canvas: Canvas, width: Float, height: Float, radius: Float, band: Float, placement: BackdropPlacement, pos: Offset) {
        var i = 0
        for (row in 0 until SIDE) {
            val y = coordinate(row, height, radius)
            for (col in 0 until SIDE) {
                val x = coordinate(col, width, radius)
                val sample = glassSample(x, y, width, height, radius, band)
                positions[i] = x
                texture[i++] = placement.left + (pos.x + sample.x) / placement.scale
                positions[i] = y
                texture[i++] = placement.top + (pos.y + sample.y) / placement.scale
            }
        }
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, positions.size, positions, 0, texture, 0, null, 0, indices, 0, indices.size, paint)
    }

    private fun coordinate(i: Int, extent: Float, radius: Float): Float =
        if (i <= STEPS) radius * i / STEPS else extent - radius * (SIDE - 1 - i) / STEPS

    companion object {
        private const val STEPS = 8
        private const val SIDE = 2 * (STEPS + 1)
        private val indices = ShortArray((SIDE - 1) * (SIDE - 1) * 6) { i ->
            val cell = i / 6
            val top = cell + cell / (SIDE - 1)
            when (i % 6) {
                0 -> top
                1, 4 -> top + SIDE
                2, 3 -> top + 1
                else -> top + SIDE + 1
            }.toShort()
        }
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
