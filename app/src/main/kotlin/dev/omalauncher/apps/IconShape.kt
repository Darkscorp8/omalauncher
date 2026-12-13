package dev.omalauncher.apps

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import dev.omalauncher.theme.Style
import kotlin.math.abs

enum class IconShape {
    NONE,
    CIRCLE,
    SQUIRCLE,
    ROUNDED,
    ;

    fun contains(
        x: Float,
        y: Float,
        size: Float,
    ): Boolean {
        val half = size / 2
        val dx = abs(x - half)
        val dy = abs(y - half)
        return when (this) {
            NONE -> true
            CIRCLE -> dx * dx + dy * dy <= half * half
            SQUIRCLE -> dx * dx * dx * dx + dy * dy * dy * dy <= half * half * half * half
            ROUNDED -> {
                val radius = size * ROUNDED_RADIUS
                val straight = half - radius
                dx <= straight || dy <= straight || (dx - straight) * (dx - straight) + (dy - straight) * (dy - straight) <= radius * radius
            }
        }
    }

    fun alphas(size: Int): IntArray {
        val side = size.toFloat()
        return IntArray(size * size) { i ->
            val x = i % size
            val y = i / size
            var hits = 0
            for (sy in 0..1) {
                for (sx in 0..1) {
                    if (contains(x + 0.25f + 0.5f * sx, y + 0.25f + 0.5f * sy, side)) hits++
                }
            }
            hits * 255 / 4
        }
    }

    companion object {
        private const val ROUNDED_RADIUS = 0.2f

        fun of(name: String) = valueOf(name.uppercase())
    }
}

data class IconLook(
    val shape: IconShape,
    val backplate: Boolean,
) {
    val plain get() = shape == IconShape.NONE && !backplate

    fun clip(size: Int): Bitmap? {
        if (plain) return null
        val alphas = shape.alphas(size)
        return createBitmap(size, size).apply { setPixels(IntArray(alphas.size) { (alphas[it] shl 24) or 0xffffff }, 0, size, 0, 0, size, size) }
    }

    companion object {
        val PLAIN = IconLook(IconShape.NONE, false)

        fun of(style: Style) = IconLook(IconShape.of(style[Style.ICON_SHAPE]), style[Style.ICON_BACKPLATE])
    }
}
